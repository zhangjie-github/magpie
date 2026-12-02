package com.nasplayer.ui.server

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nasplayer.data.Protocol
import com.nasplayer.data.ServerConfig
import com.nasplayer.remote.RemoteRegistry
import com.nasplayer.ui.components.ProtocolIcon
import com.nasplayer.ui.theme.NasColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ServerEditScreen(
    existing: ServerConfig?,
    prefill: ServerConfig? = null,
    onBack: () -> Unit,
    onSave: (ServerConfig) -> Unit
) {
    val scope = rememberCoroutineScope()
    val source = existing ?: prefill
    val key = existing?.id ?: prefill?.let { "new-${it.protocol}-${it.host}-${it.port}" } ?: "new"

    var protocol by remember(key) { mutableStateOf(source?.protocol ?: Protocol.SMB) }
    var name by remember(key) { mutableStateOf(source?.name.orEmpty()) }
    var host by remember(key) { mutableStateOf(source?.host.orEmpty()) }
    var portText by remember(key) { mutableStateOf((source?.port ?: Protocol.SMB.defaultPort).toString()) }
    var rootPath by remember(key) { mutableStateOf(source?.normalizedRoot ?: "/") }
    var username by remember(key) { mutableStateOf(source?.username.orEmpty()) }
    var password by remember(key) { mutableStateOf(source?.password.orEmpty()) }
    var domain by remember(key) { mutableStateOf(source?.domain.orEmpty()) }
    var secure by remember(key) { mutableStateOf(source?.secure ?: false) }
    var anonymous by remember(key) { mutableStateOf(source?.anonymous ?: false) }
    var passwordVisible by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var testing by remember { mutableStateOf(false) }
    var testResult by remember { mutableStateOf<String?>(null) }
    var testSucceeded by remember { mutableStateOf(false) }

    fun switchProtocol(target: Protocol) {
        if (target == protocol) return
        val previousDefault = when (protocol) {
            Protocol.WEBDAV -> if (secure) 443 else 80
            else -> protocol.defaultPort
        }
        if (portText.trim() == previousDefault.toString() || portText.isBlank()) {
            portText = when (target) {
                Protocol.WEBDAV -> if (secure) 443 else 80
                else -> target.defaultPort
            }.toString()
        }
        protocol = target
        if (!target.supportsAnonymous) anonymous = false
        if (!target.supportsSecure) secure = false
        testResult = null
    }

    fun buildConfig(): ServerConfig? {
        val rawHost = host.trim()
            .removePrefix("smb://")
            .removePrefix("ftp://")
            .removePrefix("sftp://")
            .removePrefix("http://")
            .removePrefix("https://")
            .trim()
            .trimEnd('/')
        if (rawHost.isBlank()) {
            error = "请填写主机地址（IP 或域名）"
            return null
        }
        var parsedHost = rawHost
        var parsedPort = portText.toIntOrNull() ?: 0
        val colonIndex = rawHost.lastIndexOf(':')
        if (colonIndex > 0 && !rawHost.contains("]")) {
            val maybePort = rawHost.substring(colonIndex + 1).toIntOrNull()
            if (maybePort != null) {
                parsedHost = rawHost.substring(0, colonIndex)
                parsedPort = maybePort
            }
        }
        if (parsedPort !in 1..65535) {
            parsedPort = when (protocol) {
                Protocol.WEBDAV -> if (secure) 443 else 80
                else -> protocol.defaultPort
            }
        }
        error = null
        return ServerConfig(
            id = existing?.id ?: UUID.randomUUID().toString(),
            name = name.trim().ifBlank { parsedHost },
            protocol = protocol,
            host = parsedHost,
            port = parsedPort,
            rootPath = rootPath.trim().ifBlank { "/" },
            username = username.trim(),
            password = password,
            domain = domain.trim(),
            secure = secure,
            anonymous = anonymous,
            lastConnectedAt = existing?.lastConnectedAt ?: 0L
        )
    }

    fun runTest() {
        val config = buildConfig() ?: return
        testing = true
        testResult = null
        scope.launch {
            val result = runCatching {
                withContext(Dispatchers.IO) {
                    RemoteRegistry.ephemeral(config).use { it.test() }
                }
            }
            testing = false
            testSucceeded = result.isSuccess
            testResult = result.fold(
                onSuccess = { "连接成功，可以浏览目录" },
                onFailure = { it.message ?: "连接失败" }
            )
        }
    }

    Scaffold(
        containerColor = NasColors.Bg,
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        if (existing == null) "添加设备" else "编辑设备",
                        style = MaterialTheme.typography.titleLarge
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.Rounded.ArrowBack, contentDescription = "返回")
                    }
                },
                actions = {
                    TextButton(onClick = {
                        val config = buildConfig()
                        if (config != null) onSave(config)
                    }) {
                        Text("保存", color = NasColors.Primary)
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = NasColors.Bg,
                    titleContentColor = NasColors.TextPrimary
                )
            )
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .imePadding(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 40.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            item {
                Text(
                    "协议类型",
                    style = MaterialTheme.typography.labelMedium,
                    color = NasColors.TextSecondary,
                    modifier = Modifier.padding(top = 8.dp, bottom = 2.dp)
                )
            }
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ProtocolOption(Protocol.SMB, protocol == Protocol.SMB) { switchProtocol(Protocol.SMB) }
                        ProtocolOption(Protocol.WEBDAV, protocol == Protocol.WEBDAV) { switchProtocol(Protocol.WEBDAV) }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ProtocolOption(Protocol.FTP, protocol == Protocol.FTP) { switchProtocol(Protocol.FTP) }
                        ProtocolOption(Protocol.SFTP, protocol == Protocol.SFTP) { switchProtocol(Protocol.SFTP) }
                    }
                }
            }

            item { Spacer(Modifier.height(6.dp)) }

            item {
                Field(
                    label = "名称（可选）",
                    value = name,
                    onValueChange = { name = it },
                    placeholder = "例如：客厅 NAS"
                )
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Field(
                        label = "主机地址",
                        value = host,
                        onValueChange = { host = it },
                        placeholder = "192.168.1.10",
                        keyboard = KeyboardOptions(keyboardType = KeyboardType.Uri),
                        modifier = Modifier.weight(2f)
                    )
                    Field(
                        label = "端口",
                        value = portText,
                        onValueChange = { input -> portText = input.filter { it.isDigit() }.take(5) },
                        keyboard = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f)
                    )
                }
            }
            item {
                Field(
                    label = if (protocol == Protocol.SMB) "共享目录" else "根路径（可选）",
                    value = rootPath,
                    onValueChange = { rootPath = it },
                    placeholder = if (protocol == Protocol.SMB) "media" else "/dav"
                )
            }

            if (protocol.supportsAnonymous) {
                item {
                    ToggleRow(
                        title = "匿名登录",
                        subtitle = "无需账号密码，直接访问公开目录",
                        checked = anonymous,
                        onCheckedChange = { anonymous = it }
                    )
                }
            }

            if (!anonymous) {
                item {
                    Field(
                        label = "用户名",
                        value = username,
                        onValueChange = { username = it },
                        placeholder = if (protocol == Protocol.WEBDAV) "可选" else "账号"
                    )
                }
                item {
                    Field(
                        label = "密码",
                        value = password,
                        onValueChange = { password = it },
                        placeholder = "密码",
                        visualTransformation = if (passwordVisible) VisualTransformation.None else PasswordVisualTransformation(),
                        trailing = {
                            IconButton(onClick = { passwordVisible = !passwordVisible }) {
                                Icon(
                                    if (passwordVisible) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                    contentDescription = "显示密码",
                                    tint = NasColors.TextSecondary
                                )
                            }
                        }
                    )
                }
            }

            if (protocol.supportsDomain) {
                item {
                    Field(
                        label = "域（可选）",
                        value = domain,
                        onValueChange = { domain = it },
                        placeholder = "WORKGROUP"
                    )
                }
            }

            if (protocol.supportsSecure) {
                item {
                    ToggleRow(
                        title = "使用 HTTPS",
                        subtitle = "加密连接，建议公网 WebDAV 开启",
                        checked = secure,
                        onCheckedChange = {
                            secure = it
                            if (portText == "80" || portText == "443" || portText.isBlank()) {
                                portText = if (it) "443" else "80"
                            }
                        }
                    )
                }
            }

            item {
                Button(
                    onClick = { runTest() },
                    enabled = !testing,
                    modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = NasColors.SurfaceHigh,
                        contentColor = NasColors.Primary
                    )
                ) {
                    if (testing) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = NasColors.Primary
                        )
                        Spacer(Modifier.width(10.dp))
                        Text("正在连接…")
                    } else {
                        Text("测试连接")
                    }
                }
            }

            item {
                val message = testResult
                if (message != null) {
                    Text(
                        message,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (testSucceeded) NasColors.Teal else NasColors.Danger,
                        modifier = Modifier.padding(horizontal = 4.dp)
                    )
                }
                val err = error
                if (err != null) {
                    Text(
                        err,
                        style = MaterialTheme.typography.bodySmall,
                        color = NasColors.Danger,
                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp)
                    )
                }
            }

            item {
                Button(
                    onClick = {
                        val config = buildConfig()
                        if (config != null) onSave(config)
                    },
                    modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = NasColors.Primary,
                        contentColor = Color(0xFF04121F)
                    )
                ) {
                    Text("保存并返回", style = MaterialTheme.typography.labelLarge)
                }
            }
        }
    }
}

@Composable
private fun Field(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String = "",
    keyboard: KeyboardOptions = KeyboardOptions.Default,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    modifier: Modifier = Modifier,
    trailing: (@Composable () -> Unit)? = null
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        placeholder = {
            if (placeholder.isNotEmpty()) {
                Text(placeholder, color = NasColors.TextSecondary.copy(alpha = 0.65f))
            }
        },
        singleLine = true,
        keyboardOptions = keyboard,
        visualTransformation = visualTransformation,
        trailingIcon = trailing,
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        colors = OutlinedTextFieldDefaults.colors(
            focusedContainerColor = NasColors.Surface,
            unfocusedContainerColor = NasColors.Surface,
            focusedBorderColor = NasColors.Primary,
            unfocusedBorderColor = NasColors.Outline,
            focusedTextColor = NasColors.TextPrimary,
            unfocusedTextColor = NasColors.TextPrimary,
            focusedLabelColor = NasColors.Primary,
            unfocusedLabelColor = NasColors.TextSecondary,
            cursorColor = NasColors.Primary
        )
    )
}

@Composable
private fun RowScope.ProtocolOption(protocol: Protocol, selected: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(14.dp)
    Column(
        modifier = Modifier
            .weight(1f)
            .clip(shape)
            .background(if (selected) NasColors.Primary.copy(alpha = 0.10f) else NasColors.Surface)
            .border(1.dp, if (selected) NasColors.Primary else NasColors.Outline, shape)
            .clickable(onClick = onClick)
            .padding(12.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            ProtocolIcon(protocol, size = 30)
            Spacer(Modifier.width(8.dp))
            Text(
                protocol.label,
                style = MaterialTheme.typography.titleSmall,
                color = if (selected) NasColors.Primary else NasColors.TextPrimary
            )
            Spacer(Modifier.weight(1f))
            if (selected) {
                Icon(Icons.Rounded.Check, contentDescription = null, tint = NasColors.Primary, modifier = Modifier.size(16.dp))
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            protocol.hint,
            style = MaterialTheme.typography.labelSmall,
            color = NasColors.TextSecondary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun ToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(NasColors.Surface)
            .border(1.dp, NasColors.Outline, RoundedCornerShape(14.dp))
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium, color = NasColors.TextPrimary)
            Text(subtitle, style = MaterialTheme.typography.labelSmall, color = NasColors.TextSecondary)
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color(0xFF04121F),
                checkedTrackColor = NasColors.Primary,
                uncheckedThumbColor = NasColors.TextSecondary,
                uncheckedTrackColor = NasColors.SurfaceHigh,
                uncheckedBorderColor = NasColors.Outline
            )
        )
    }
}
