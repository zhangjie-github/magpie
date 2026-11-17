package com.nasplayer.ui.browse

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.os.Environment
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.PlayCircle
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Sort
import androidx.compose.material.icons.rounded.ViewList
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nasplayer.data.AppData
import com.nasplayer.data.AppStore
import com.nasplayer.data.FileFilter
import com.nasplayer.data.RemoteEntry
import com.nasplayer.data.SortField
import com.nasplayer.data.ViewMode
import com.nasplayer.remote.RemoteRegistry
import com.nasplayer.remote.describe
import com.nasplayer.ui.components.EmptyState
import com.nasplayer.ui.components.ErrorState
import com.nasplayer.ui.components.FileIcon
import com.nasplayer.ui.theme.NasColors
import com.nasplayer.util.Formatters
import com.nasplayer.util.MediaTypes
import com.nasplayer.util.Paths
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

private data class DownloadState(
    val name: String,
    val progress: Float = 0f,
    val done: Boolean = false,
    val savedPath: String? = null,
    val error: String? = null
)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun BrowseScreen(
    serverId: String,
    path: String,
    data: AppData,
    store: AppStore,
    onBack: () -> Unit,
    onOpenFolder: (String) -> Unit,
    onOpenImage: (String) -> Unit,
    onPlayVideo: (folder: String, path: String) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val server = data.servers.firstOrNull { it.id == serverId }

    var loading by remember(path) { mutableStateOf(true) }
    var error by remember(path) { mutableStateOf<String?>(null) }
    var entries by remember(path) { mutableStateOf<List<RemoteEntry>>(emptyList()) }
    var query by remember { mutableStateOf("") }
    var searching by remember { mutableStateOf(false) }
    var filter by remember { mutableStateOf(FileFilter.ALL) }
    var sortField by remember(path) { mutableStateOf(data.sortField) }
    var sortAscending by remember(path) { mutableStateOf(data.sortAscending) }
    var viewMode by remember(path) { mutableStateOf(data.viewMode) }
    var menuOpen by remember { mutableStateOf(false) }
    var sortSheet by remember { mutableStateOf(false) }
    var actionEntry by remember { mutableStateOf<RemoteEntry?>(null) }
    var downloadState by remember { mutableStateOf<DownloadState?>(null) }

    suspend fun load() {
        loading = true
        error = null
        try {
            val client = RemoteRegistry.client(serverId)
            entries = withContext(Dispatchers.IO) { client.list(path) }
        } catch (t: Throwable) {
            android.util.Log.e("Magpie", "读取目录失败 server=$serverId path=$path", t)
            error = t.message?.takeIf { it.isNotBlank() } ?: t.describe()
        } finally {
            loading = false
        }
    }

    LaunchedEffect(serverId, path) { load() }

    fun openEntry(entry: RemoteEntry) {
        when {
            entry.isDirectory -> onOpenFolder(entry.path)
            MediaTypes.isImage(entry.name) -> onOpenImage(entry.path)
            MediaTypes.isPlayable(entry.name) -> onPlayVideo(path, entry.path)
            else -> actionEntry = entry
        }
    }

    fun copyPath(entry: RemoteEntry) {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val prefix = "${server?.protocol?.label ?: "NAS"}://${server?.hostLabel.orEmpty()}"
        clipboard.setPrimaryClip(ClipData.newPlainText("path", prefix + entry.path))
        scope.launch { snackbar.showSnackbar("路径已复制") }
    }

    fun startDownload(entry: RemoteEntry) {
        actionEntry = null
        downloadState = DownloadState(entry.name)
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val client = RemoteRegistry.client(serverId)
                    val total = runCatching { client.openRandom(entry.path).use { it.length } }.getOrDefault(0L)
                    val directory = File(
                        context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: context.filesDir,
                        "NasPlayer"
                    ).apply { mkdirs() }
                    val target = File(directory, entry.name)
                    client.openRandom(entry.path).use { source ->
                        FileOutputStream(target).use { output ->
                            val buffer = ByteArray(256 * 1024)
                            var copied = 0L
                            while (true) {
                                val read = source.read(buffer, 0, buffer.size)
                                if (read <= 0) break
                                output.write(buffer, 0, read)
                                copied += read
                                val progress = if (total > 0) copied.toFloat() / total else 0f
                                withContext(Dispatchers.Main) {
                                    downloadState = downloadState?.copy(progress = progress)
                                }
                            }
                        }
                    }
                    withContext(Dispatchers.Main) {
                        downloadState = downloadState?.copy(progress = 1f, done = true, savedPath = target.absolutePath)
                    }
                }
            } catch (t: Throwable) {
                downloadState = downloadState?.copy(done = true, error = t.message ?: "下载失败")
            }
        }
    }

    val visibleEntries = remember(entries, query, filter, sortField, sortAscending) {
        val matched = entries.filter { entry ->
            val matchesFilter = when (filter) {
                FileFilter.ALL -> true
                FileFilter.VIDEO -> MediaTypes.isVideo(entry.name)
                FileFilter.AUDIO -> MediaTypes.isAudio(entry.name)
                FileFilter.IMAGE -> MediaTypes.isImage(entry.name)
                FileFilter.FOLDER -> entry.isDirectory
            }
            matchesFilter && (query.isBlank() || entry.name.contains(query.trim(), ignoreCase = true))
        }
        val base = when (sortField) {
            SortField.NAME -> compareBy<RemoteEntry> { it.name.lowercase() }
            SortField.SIZE -> compareBy { it.size }
            SortField.DATE -> compareBy { it.modified }
        }
        val ordered = if (sortAscending) matched.sortedWith(base) else matched.sortedWith(base.reversed())
        ordered.sortedWith(compareByDescending { it.isDirectory })
    }

    Box(modifier = Modifier.fillMaxSize().background(NasColors.Bg)) {
        Column(modifier = Modifier.fillMaxSize().statusBarsPadding()) {

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onBack) {
                    Icon(Icons.Rounded.ArrowBack, contentDescription = "返回", tint = NasColors.TextPrimary)
                }
                if (searching) {
                    OutlinedTextField(
                        value = query,
                        onValueChange = { query = it },
                        placeholder = { Text("搜索当前目录", color = NasColors.TextSecondary) },
                        singleLine = true,
                        modifier = Modifier.weight(1f).padding(end = 4.dp),
                        shape = RoundedCornerShape(12.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedContainerColor = NasColors.Surface,
                            unfocusedContainerColor = NasColors.Surface,
                            focusedBorderColor = NasColors.Primary,
                            unfocusedBorderColor = NasColors.Outline,
                            focusedTextColor = NasColors.TextPrimary,
                            unfocusedTextColor = NasColors.TextPrimary,
                            cursorColor = NasColors.Primary
                        )
                    )
                    IconButton(onClick = { searching = false; query = "" }) {
                        Icon(Icons.Rounded.Close, contentDescription = "关闭搜索", tint = NasColors.TextSecondary)
                    }
                } else {
                    Column(modifier = Modifier.weight(1f).padding(horizontal = 4.dp)) {
                        Text(
                            text = if (path == "/") (server?.title ?: "根目录") else Paths.name(path),
                            style = MaterialTheme.typography.titleLarge,
                            color = NasColors.TextPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "${server?.protocol?.label ?: ""} · ${server?.hostLabel ?: ""}${if (path == "/") "" else path}",
                            style = MaterialTheme.typography.labelSmall,
                            color = NasColors.TextSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    IconButton(onClick = { searching = true }) {
                        Icon(Icons.Rounded.Search, contentDescription = "搜索", tint = NasColors.TextPrimary)
                    }
                    Box {
                        IconButton(onClick = { menuOpen = true }) {
                            Icon(Icons.Rounded.MoreVert, contentDescription = "更多", tint = NasColors.TextPrimary)
                        }
                        DropdownMenu(
                            expanded = menuOpen,
                            onDismissRequest = { menuOpen = false },
                            containerColor = NasColors.SurfaceHigh
                        ) {
                            DropdownMenuItem(
                                text = { Text("排序方式") },
                                leadingIcon = { Icon(Icons.Rounded.Sort, null) },
                                onClick = { menuOpen = false; sortSheet = true }
                            )
                            DropdownMenuItem(
                                text = { Text(if (viewMode == ViewMode.LIST) "切换为网格" else "切换为列表") },
                                leadingIcon = {
                                    Icon(
                                        if (viewMode == ViewMode.LIST) Icons.Rounded.GridView else Icons.Rounded.ViewList,
                                        null
                                    )
                                },
                                onClick = {
                                    menuOpen = false
                                    viewMode = if (viewMode == ViewMode.LIST) ViewMode.GRID else ViewMode.LIST
                                    store.setViewMode(viewMode)
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("刷新") },
                                leadingIcon = { Icon(Icons.Rounded.Refresh, null) },
                                onClick = { menuOpen = false; scope.launch { load() } }
                            )
                        }
                    }
                }
            }

            // 面包屑
            val segments = Paths.segments(path)
            LazyRow(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                item {
                    Crumb("根目录", segments.isEmpty()) { onOpenFolder("/") }
                }
                items(segments.size) { index ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            Icons.Rounded.ChevronRight,
                            contentDescription = null,
                            tint = NasColors.Outline,
                            modifier = Modifier.size(14.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        Crumb(
                            text = segments[index],
                            selected = index == segments.lastIndex
                        ) { onOpenFolder("/" + segments.take(index + 1).joinToString("/")) }
                    }
                }
            }

            // 类型筛选
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 8.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                FileFilter.entries.forEach { item ->
                    FilterChip(text = item.label, selected = filter == item) { filter = item }
                }
            }

            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                when {
                    loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(color = NasColors.Primary, strokeWidth = 2.5.dp)
                    }

                    error != null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
                        ErrorState(message = error!!, onRetry = { scope.launch { load() } })
                    }

                    visibleEntries.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
                        EmptyState(
                            icon = Icons.Rounded.FolderOpen,
                            title = if (query.isNotBlank()) "没有匹配的文件" else "这个目录是空的",
                            message = if (query.isNotBlank()) "换个关键词试试" else "换个目录，或检查 NAS 上的共享权限。"
                        )
                    }

                    viewMode == ViewMode.LIST -> LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(bottom = 24.dp)
                    ) {
                        items(visibleEntries, key = { it.path }) { entry ->
                            FileRow(
                                entry = entry,
                                onClick = { openEntry(entry) },
                                onLongClick = { actionEntry = entry }
                            )
                        }
                    }

                    else -> LazyVerticalGrid(
                        columns = GridCells.Fixed(3),
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(start = 12.dp, end = 12.dp, bottom = 24.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(visibleEntries, key = { it.path }) { entry ->
                            FileGridItem(
                                serverId = serverId,
                                entry = entry,
                                onClick = { openEntry(entry) },
                                onLongClick = { actionEntry = entry }
                            )
                        }
                    }
                }
            }

            if (!loading && error == null) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .padding(horizontal = 16.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        "${visibleEntries.size} 项",
                        style = MaterialTheme.typography.labelSmall,
                        color = NasColors.TextSecondary
                    )
                    Text(
                        when (sortField) {
                            SortField.NAME -> "按名称${if (sortAscending) "↑" else "↓"}"
                            SortField.SIZE -> "按大小${if (sortAscending) "↑" else "↓"}"
                            SortField.DATE -> "按时间${if (sortAscending) "↑" else "↓"}"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = NasColors.TextSecondary
                    )
                }
            }
        }

        SnackbarHost(
            hostState = snackbar,
            modifier = Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(16.dp)
        )
    }

    if (sortSheet) {
        ModalBottomSheet(
            onDismissRequest = { sortSheet = false },
            containerColor = NasColors.SurfaceHigh,
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ) {
            Column(Modifier.fillMaxHeight(0.5f)) {
                Text(
                    "排序方式",
                    style = MaterialTheme.typography.titleMedium,
                    color = NasColors.TextPrimary,
                    modifier = Modifier.padding(horizontal = 22.dp, vertical = 10.dp)
                )
                SortField.entries.forEach { field ->
                    ActionRow(
                        text = field.label + if (sortField == field) (if (sortAscending) "（升序）" else "（降序）") else "",
                        selected = sortField == field
                    ) {
                        if (sortField == field) {
                            sortAscending = !sortAscending
                        } else {
                            sortField = field
                            sortAscending = true
                        }
                        store.setSort(sortField, sortAscending)
                        sortSheet = false
                    }
                }
                Spacer(Modifier.height(20.dp))
            }
        }
    }

    actionEntry?.let { entry ->
        ModalBottomSheet(
            onDismissRequest = { actionEntry = null },
            containerColor = NasColors.SurfaceHigh,
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ) {
            Column(Modifier.fillMaxWidth().padding(bottom = 24.dp)) {
                Column(Modifier.fillMaxWidth().padding(horizontal = 22.dp, vertical = 10.dp)) {
                    Text(
                        entry.name,
                        style = MaterialTheme.typography.titleMedium,
                        color = NasColors.TextPrimary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        if (entry.isDirectory) "文件夹" else "${Formatters.size(entry.size)} · ${Formatters.date(entry.modified)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = NasColors.TextSecondary
                    )
                    Spacer(Modifier.height(3.dp))
                    Text(
                        entry.path,
                        style = MaterialTheme.typography.labelSmall,
                        color = NasColors.TextSecondary.copy(alpha = 0.7f),
                        fontFamily = FontFamily.Monospace,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(Modifier.height(8.dp))
                if (entry.isDirectory) {
                    ActionRow(text = "打开文件夹") { actionEntry = null; onOpenFolder(entry.path) }
                }
                if (MediaTypes.isPlayable(entry.name)) {
                    ActionRow(text = "播放") { actionEntry = null; onPlayVideo(path, entry.path) }
                }
                if (MediaTypes.isImage(entry.name)) {
                    ActionRow(text = "查看图片") { actionEntry = null; onOpenImage(entry.path) }
                }
                ActionRow(text = "下载到本地") { startDownload(entry) }
                ActionRow(text = "复制路径") { actionEntry = null; copyPath(entry) }
            }
        }
    }

    downloadState?.let { state ->
        AlertDialog(
            onDismissRequest = { if (state.done) downloadState = null },
            containerColor = NasColors.SurfaceHigh,
            title = {
                Text(
                    when {
                        state.error != null -> "下载失败"
                        state.done -> "下载完成"
                        else -> "正在下载"
                    },
                    color = NasColors.TextPrimary
                )
            },
            text = {
                Column {
                    Text(
                        state.name,
                        style = MaterialTheme.typography.bodyMedium,
                        color = NasColors.TextPrimary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(Modifier.height(12.dp))
                    if (state.error != null) {
                        Text(state.error, color = NasColors.Danger, style = MaterialTheme.typography.bodySmall)
                    } else {
                        LinearProgressIndicator(
                            progress = { state.progress },
                            modifier = Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(3.dp)),
                            color = NasColors.Primary,
                            trackColor = NasColors.Outline
                        )
                        Spacer(Modifier.height(8.dp))
                        Text(
                            if (state.done) "已保存到：${state.savedPath.orEmpty()}"
                            else "${(state.progress * 100).toInt()}%",
                            style = MaterialTheme.typography.labelSmall,
                            color = NasColors.TextSecondary
                        )
                    }
                }
            },
            confirmButton = {
                if (state.done || state.error != null) {
                    TextButton(onClick = { downloadState = null }) { Text("关闭") }
                }
            }
        )
    }
}

@Composable
private fun Crumb(text: String, selected: Boolean, onClick: () -> Unit) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelMedium,
        color = if (selected) NasColors.Primary else NasColors.TextSecondary,
        maxLines = 1,
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 5.dp)
    )
}

@Composable
private fun FilterChip(text: String, selected: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(9.dp)
    Box(
        modifier = Modifier
            .clip(shape)
            .background(if (selected) NasColors.Primary.copy(alpha = 0.16f) else NasColors.Surface)
            .border(1.dp, if (selected) NasColors.Primary.copy(alpha = 0.6f) else NasColors.Outline, shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp)
    ) {
        Text(
            text,
            style = MaterialTheme.typography.labelMedium,
            color = if (selected) NasColors.Primary else NasColors.TextSecondary
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FileRow(entry: RemoteEntry, onClick: () -> Unit, onLongClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(horizontal = 16.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        FileIcon(entry)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                entry.name,
                style = MaterialTheme.typography.bodyLarge,
                color = NasColors.TextPrimary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(3.dp))
            Text(
                if (entry.isDirectory) "文件夹" else "${Formatters.size(entry.size)} · ${Formatters.date(entry.modified)}",
                style = MaterialTheme.typography.labelSmall,
                color = NasColors.TextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        when {
            entry.isDirectory -> Icon(
                Icons.Rounded.ChevronRight,
                contentDescription = null,
                tint = NasColors.Outline,
                modifier = Modifier.size(18.dp)
            )
            MediaTypes.isPlayable(entry.name) -> Icon(
                Icons.Rounded.PlayCircle,
                contentDescription = null,
                tint = NasColors.Primary.copy(alpha = 0.9f),
                modifier = Modifier.size(20.dp)
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FileGridItem(
    serverId: String,
    entry: RemoteEntry,
    onClick: () -> Unit,
    onLongClick: () -> Unit
) {
    val showThumb = !entry.isDirectory && MediaTypes.isImage(entry.name)
    var thumbnail by remember(entry.path) { mutableStateOf<Bitmap?>(null) }

    LaunchedEffect(serverId, entry.path, showThumb) {
        if (showThumb) {
            thumbnail = ThumbnailLoader.load(serverId, entry.path, 320)
        }
    }

    Column(
        modifier = Modifier
            .clip(RoundedCornerShape(14.dp))
            .background(NasColors.Surface)
            .border(1.dp, NasColors.Outline.copy(alpha = 0.6f), RoundedCornerShape(14.dp))
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(horizontal = 6.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(1f)
                .clip(RoundedCornerShape(10.dp))
                .background(NasColors.SurfaceHigh),
            contentAlignment = Alignment.Center
        ) {
            val bitmap = thumbnail
            if (bitmap != null) {
                Image(
                    bitmap = bitmap.asImageBitmap(),
                    contentDescription = entry.name,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                FileIcon(entry, size = 44)
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            entry.name,
            style = MaterialTheme.typography.labelSmall,
            color = NasColors.TextPrimary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            minLines = 2
        )
        Spacer(Modifier.height(3.dp))
        Text(
            if (entry.isDirectory) "文件夹" else Formatters.size(entry.size),
            style = MaterialTheme.typography.labelSmall,
            color = NasColors.TextSecondary
        )
    }
}

@Composable
private fun ActionRow(text: String, selected: Boolean = false, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 22.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text,
            style = MaterialTheme.typography.bodyLarge,
            color = if (selected) NasColors.Primary else NasColors.TextPrimary,
            modifier = Modifier.weight(1f)
        )
        if (selected) {
            Icon(Icons.Rounded.Check, contentDescription = null, tint = NasColors.Primary, modifier = Modifier.size(16.dp))
        }
    }
}
