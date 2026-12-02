package com.nasplayer.ui.scan

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nasplayer.remote.DiscoveredServer
import com.nasplayer.remote.LanScanner
import com.nasplayer.ui.components.EmptyState
import com.nasplayer.ui.components.NasCard
import com.nasplayer.ui.components.ProtocolIcon
import com.nasplayer.ui.components.SectionLabel
import com.nasplayer.ui.theme.NasColors
import kotlinx.coroutines.CancellationException

/**
 * 局域网扫描页：mDNS 与网段探测的结果增量展示，
 * 点击某条结果会带着协议、地址和端口跳到添加设备页。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ScanScreen(
    onBack: () -> Unit,
    onPick: (DiscoveredServer) -> Unit
) {
    val context = LocalContext.current
    val scanner = remember(context) { LanScanner(context) }
    var results by remember { mutableStateOf<List<DiscoveredServer>>(emptyList()) }
    var status by remember { mutableStateOf("正在准备扫描…") }
    var scanning by remember { mutableStateOf(true) }
    var scanKey by remember { mutableIntStateOf(0) }

    DisposableEffect(scanner) {
        onDispose { scanner.close() }
    }

    LaunchedEffect(scanKey) {
        results = emptyList()
        scanning = true
        status = "正在搜索局域网中的文件服务器…"
        try {
            scanner.scan().collect { event ->
                when (event) {
                    is LanScanner.Event.Found -> {
                        val list = results.toMutableList()
                        val index = list.indexOfFirst { it.key == event.server.key }
                        if (index >= 0) {
                            // 端口扫描后到的条目可能覆盖掉 mDNS 的友好名称，保留原名称
                            val keptName = list[index].name.takeIf { it != list[index].host }
                            list[index] = event.server.copy(name = keptName ?: event.server.name)
                        } else {
                            list += event.server
                        }
                        results = list.sortedWith(
                            compareBy<DiscoveredServer> { it.protocol.ordinal }
                                .thenBy { it.host }
                                .thenBy { it.port }
                        )
                    }

                    is LanScanner.Event.Status -> {
                        status = event.text
                        if (event.done) scanning = false
                    }
                }
            }
        } catch (t: CancellationException) {
            throw t
        } catch (t: Throwable) {
            status = t.message?.takeIf { it.isNotBlank() } ?: "扫描失败"
        } finally {
            scanning = false
        }
    }

    Scaffold(
        containerColor = NasColors.Bg,
        topBar = {
            TopAppBar(
                title = { Text("扫描局域网", style = MaterialTheme.typography.titleLarge) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.Rounded.ArrowBack, contentDescription = "返回")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = NasColors.Bg,
                    titleContentColor = NasColors.TextPrimary,
                    navigationIconContentColor = NasColors.TextPrimary
                )
            )
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 40.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            item {
                ScanStatusCard(
                    status = status,
                    scanning = scanning,
                    onRescan = { scanKey++ }
                )
            }

            if (results.isNotEmpty()) {
                item { SectionLabel("发现 ${results.size} 个服务") }
                items(results, key = { it.key }) { server ->
                    DiscoveredCard(server = server, onClick = { onPick(server) })
                }
            }

            if (results.isEmpty()) {
                item {
                    EmptyState(
                        icon = Icons.Rounded.Wifi,
                        title = if (scanning) "正在搜索…" else "没有发现设备",
                        message = if (scanning) {
                            "正在监听 mDNS 广播并探测当前网段，请稍候。"
                        } else {
                            "请确认手机与 NAS 连接同一局域网，或返回后手动添加设备。"
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun ScanStatusCard(
    status: String,
    scanning: Boolean,
    onRescan: () -> Unit
) {
    NasCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(NasColors.Primary.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    Icons.Rounded.Wifi,
                    contentDescription = null,
                    tint = NasColors.Primary,
                    modifier = Modifier.size(22.dp)
                )
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    "局域网扫描",
                    style = MaterialTheme.typography.titleMedium,
                    color = NasColors.TextPrimary
                )
                Spacer(Modifier.height(3.dp))
                Text(
                    status,
                    style = MaterialTheme.typography.bodySmall,
                    color = NasColors.TextSecondary
                )
            }
            if (scanning) {
                CircularProgressIndicator(
                    modifier = Modifier.size(20.dp),
                    strokeWidth = 2.dp,
                    color = NasColors.Primary
                )
            } else {
                IconButton(onClick = onRescan) {
                    Icon(
                        Icons.Rounded.Refresh,
                        contentDescription = "重新扫描",
                        tint = NasColors.Primary
                    )
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        Text(
            "自动探测同一网段的 SMB(445)、FTP(21)、SFTP(22)，并监听 WebDAV / Bonjour 广播",
            style = MaterialTheme.typography.labelSmall,
            color = NasColors.TextSecondary
        )
    }
}

@Composable
private fun DiscoveredCard(server: DiscoveredServer, onClick: () -> Unit) {
    NasCard(onClick = onClick) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            ProtocolIcon(server.protocol)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    server.name,
                    style = MaterialTheme.typography.titleMedium,
                    color = NasColors.TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(3.dp))
                Text(
                    "${server.protocol.label} · ${server.host}:${server.port}",
                    style = MaterialTheme.typography.labelSmall,
                    color = NasColors.TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Icon(
                Icons.Rounded.Add,
                contentDescription = "添加",
                tint = NasColors.Primary,
                modifier = Modifier.size(20.dp)
            )
        }
    }
}
