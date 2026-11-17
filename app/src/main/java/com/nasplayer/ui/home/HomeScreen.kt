package com.nasplayer.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.NetworkCheck
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nasplayer.NasApp
import com.nasplayer.data.AppData
import com.nasplayer.data.PlaybackRecord
import com.nasplayer.data.RemoteEntry
import com.nasplayer.data.ServerConfig
import com.nasplayer.remote.RemoteRegistry
import com.nasplayer.ui.components.EmptyState
import com.nasplayer.ui.components.FileIcon
import com.nasplayer.ui.components.NasCard
import com.nasplayer.ui.components.ProtocolIcon
import com.nasplayer.ui.components.SectionLabel
import com.nasplayer.ui.components.Tag
import com.nasplayer.ui.theme.NasColors
import com.nasplayer.util.Formatters
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun HomeScreen(
    data: AppData,
    onOpenServer: (ServerConfig) -> Unit,
    onAddServer: () -> Unit,
    onEditServer: (ServerConfig) -> Unit,
    onOpenHistory: (PlaybackRecord) -> Unit
) {
    val context = LocalContext.current
    val store = remember(context) { (context.applicationContext as NasApp).store }
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    var testingId by remember { mutableStateOf<String?>(null) }
    var pendingDelete by remember { mutableStateOf<ServerConfig?>(null) }

    fun testConnection(server: ServerConfig) {
        if (testingId != null) return
        testingId = server.id
        scope.launch {
            val result = runCatching {
                withContext(Dispatchers.IO) {
                    RemoteRegistry.ephemeral(server).use { it.test() }
                }
            }
            testingId = null
            val message = if (result.isSuccess) {
                "「${server.title}」连接成功"
            } else {
                "连接失败：${result.exceptionOrNull()?.message ?: "未知错误"}"
            }
            snackbar.showSnackbar(message)
        }
    }

    Scaffold(
        containerColor = NasColors.Bg,
        snackbarHost = { SnackbarHost(snackbar) },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = onAddServer,
                containerColor = NasColors.Primary,
                contentColor = Color(0xFF04121F),
                icon = { Icon(Icons.Rounded.Add, contentDescription = null) },
                text = { Text("添加设备") }
            )
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .statusBarsPadding(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 110.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            item {
                Column(Modifier.fillMaxWidth().padding(top = 16.dp, bottom = 6.dp)) {
                    Row(verticalAlignment = Alignment.Bottom) {
                        Text(
                            "喜鹊",
                            style = MaterialTheme.typography.displaySmall,
                            color = NasColors.TextPrimary
                        )
                        Spacer(Modifier.width(9.dp))
                        Text(
                            text = "MAGPIE",
                            style = MaterialTheme.typography.labelSmall,
                            color = NasColors.Primary,
                            letterSpacing = 2.sp,
                            modifier = Modifier.padding(bottom = 7.dp)
                        )
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "直连家庭存储 · 无需下载 · 随点随播",
                        style = MaterialTheme.typography.bodySmall,
                        color = NasColors.TextSecondary
                    )
                }
            }

            item { HeroCard() }

            item {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    SectionLabel("我的设备")
                    if (data.servers.isNotEmpty()) {
                        Text(
                            "${data.servers.size} 台",
                            style = MaterialTheme.typography.labelSmall,
                            color = NasColors.TextSecondary
                        )
                    }
                }
            }

            if (data.servers.isEmpty()) {
                item {
                    EmptyState(
                        icon = Icons.Rounded.Storage,
                        title = "还没有添加设备",
                        message = "支持 SMB / WebDAV / FTP / SFTP，添加 NAS 地址后即可浏览并播放其中的影片。"
                    )
                }
            } else {
                items(data.servers, key = { it.id }) { server ->
                    ServerCard(
                        server = server,
                        testing = testingId == server.id,
                        onOpen = { onOpenServer(server) },
                        onEdit = { onEditServer(server) },
                        onTest = { testConnection(server) },
                        onDelete = { pendingDelete = server }
                    )
                }
            }

            if (data.history.isNotEmpty()) {
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        SectionLabel("继续观看")
                        TextButton(onClick = { store.clearHistory() }) {
                            Text("清空", style = MaterialTheme.typography.labelSmall, color = NasColors.TextSecondary)
                        }
                    }
                }
                items(data.history, key = { it.serverId + it.path }) { record ->
                    HistoryRow(
                        record = record,
                        serverName = data.servers.firstOrNull { it.id == record.serverId }?.title ?: "已移除的设备",
                        onClick = { onOpenHistory(record) }
                    )
                }
            }
        }
    }

    pendingDelete?.let { server ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            containerColor = NasColors.SurfaceHigh,
            title = { Text("删除设备", color = NasColors.TextPrimary) },
            text = {
                Text(
                    "确定删除「${server.title}」吗？该设备的播放记录也会被清除。",
                    color = NasColors.TextSecondary
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    store.removeServer(server.id)
                    RemoteRegistry.invalidate(server.id)
                    pendingDelete = null
                }) { Text("删除", color = NasColors.Danger) }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = null }) { Text("取消") }
            }
        )
    }
}

@Composable
private fun HeroCard() {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(
                Brush.linearGradient(
                    listOf(Color(0xFF16314C), Color(0xFF132430), Color(0xFF101A24))
                )
            )
            .border(1.dp, NasColors.Primary.copy(alpha = 0.16f), RoundedCornerShape(20.dp))
            .padding(18.dp)
    ) {
        Column {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Tag("SMB2/3")
                Tag("WebDAV", NasColors.Teal)
                Tag("FTP", NasColors.Amber)
                Tag("SFTP", NasColors.Purple)
            }
            Spacer(Modifier.height(14.dp))
            Text("把 NAS 变成随身影院", style = MaterialTheme.typography.titleLarge, color = NasColors.TextPrimary)
            Spacer(Modifier.height(5.dp))
            Text(
                "手势调亮度与音量、外挂字幕自动匹配、断点续播、音轨切换",
                style = MaterialTheme.typography.bodySmall,
                color = NasColors.TextSecondary
            )
        }
    }
}

@Composable
private fun ServerCard(
    server: ServerConfig,
    testing: Boolean,
    onOpen: () -> Unit,
    onEdit: () -> Unit,
    onTest: () -> Unit,
    onDelete: () -> Unit
) {
    var menu by remember { mutableStateOf(false) }
    NasCard(onClick = onOpen) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            ProtocolIcon(server.protocol)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    server.title,
                    style = MaterialTheme.typography.titleMedium,
                    color = NasColors.TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(3.dp))
                Text(
                    buildString {
                        append(server.protocol.label)
                        append(" · ")
                        append(server.hostLabel)
                        if (server.normalizedRoot != "/") {
                            append(" · ")
                            append(server.normalizedRoot)
                        }
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = NasColors.TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (testing) {
                CircularProgressIndicator(
                    modifier = Modifier.size(18.dp),
                    strokeWidth = 2.dp,
                    color = NasColors.Primary
                )
            } else {
                Box {
                    IconButton(onClick = { menu = true }) {
                        Icon(Icons.Rounded.MoreVert, contentDescription = "更多", tint = NasColors.TextSecondary)
                    }
                    DropdownMenu(
                        expanded = menu,
                        onDismissRequest = { menu = false },
                        containerColor = NasColors.SurfaceHigh
                    ) {
                        DropdownMenuItem(
                            text = { Text("打开") },
                            leadingIcon = { Icon(Icons.Rounded.FolderOpen, null) },
                            onClick = { menu = false; onOpen() }
                        )
                        DropdownMenuItem(
                            text = { Text("编辑") },
                            leadingIcon = { Icon(Icons.Rounded.Edit, null) },
                            onClick = { menu = false; onEdit() }
                        )
                        DropdownMenuItem(
                            text = { Text("测试连接") },
                            leadingIcon = { Icon(Icons.Rounded.NetworkCheck, null) },
                            onClick = { menu = false; onTest() }
                        )
                        DropdownMenuItem(
                            text = { Text("删除", color = NasColors.Danger) },
                            leadingIcon = { Icon(Icons.Rounded.Delete, null, tint = NasColors.Danger) },
                            onClick = { menu = false; onDelete() }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun HistoryRow(record: PlaybackRecord, serverName: String, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(NasColors.Surface)
            .border(1.dp, NasColors.Outline.copy(alpha = 0.6f), RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        FileIcon(
            entry = RemoteEntry(name = record.name, path = record.path, isDirectory = false),
            size = 42
        )
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(
                record.name,
                style = MaterialTheme.typography.bodyMedium,
                color = NasColors.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(2.dp))
            Text(
                "$serverName · ${Formatters.duration(record.positionMs)} / ${Formatters.duration(record.durationMs)}",
                style = MaterialTheme.typography.labelSmall,
                color = NasColors.TextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(6.dp))
            LinearProgressIndicator(
                progress = { record.fraction },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(3.dp)
                    .clip(RoundedCornerShape(2.dp)),
                color = NasColors.Primary,
                trackColor = NasColors.Outline
            )
        }
    }
}
