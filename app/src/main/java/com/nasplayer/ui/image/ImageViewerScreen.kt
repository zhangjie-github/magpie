package com.nasplayer.ui.image

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nasplayer.data.RemoteEntry
import com.nasplayer.remote.RemoteRegistry
import com.nasplayer.ui.browse.ThumbnailLoader
import com.nasplayer.ui.components.ErrorState
import com.nasplayer.ui.theme.NasColors
import com.nasplayer.util.MediaTypes
import com.nasplayer.util.Paths
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import java.io.IOException
import kotlin.math.abs

/** 远端图片解码：按屏幕宽度采样，避免大图占满内存 */
object RemoteImageLoader {

    private val cacheBytes = (Runtime.getRuntime().maxMemory() / 8)
        .coerceIn(16L * 1024 * 1024, 96L * 1024 * 1024)

    /** 解码结果缓存：翻页、退出重进同一张图都不再重新下载 */
    private val cache = object : LruCache<String, Bitmap>(cacheBytes.toInt()) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    private fun key(serverId: String, path: String, targetWidth: Int) = "$serverId|$path|$targetWidth"

    fun cached(serverId: String, path: String, targetWidth: Int): Bitmap? =
        cache.get(key(serverId, path, targetWidth))

    fun load(serverId: String, path: String, targetWidth: Int): Bitmap {
        cache.get(key(serverId, path, targetWidth))?.let { return it }
        val client = RemoteRegistry.client(serverId)
        val bytes = runBlocking { client.readAll(path, MAX_BYTES) }
        if (bytes.isEmpty()) throw IOException("文件是空的（0 字节）")

        // 网盘同步/离线下载常留下「有大小但内容全 0」的占位文件，这种不是格式问题
        if (isBlankContent(bytes)) {
            throw IOException("文件内容为空（可能是网盘同步或下载未完成的占位文件）")
        }

        val format = sniffFormat(bytes)
        val bitmap = decodeSampled(bytes, targetWidth) ?: decodeWithImageDecoder(bytes, targetWidth)
        if (bitmap == null) {
            throw IOException(
                when (format) {
                    "HEIF/HEIC", "AVIF" -> "手机不支持 $format 解码"
                    null -> "无法识别的图片格式（文件头 ${headHex(bytes)}）"
                    else -> "$format 解码失败"
                }
            )
        }
        cache.put(key(serverId, path, targetWidth), bitmap)
        return bitmap
    }

    private fun decodeSampled(bytes: ByteArray, targetWidth: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        var sample = 1
        var width = bounds.outWidth
        while (width > 0 && width / (sample * 2) >= targetWidth) {
            sample *= 2
        }
        val options = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
    }

    /** BitmapFactory 解不了时兜底：ImageDecoder 支持 HEIF/AVIF（Android 9+） */
    @androidx.annotation.RequiresApi(android.os.Build.VERSION_CODES.P)
    private fun decodeWithImageDecoder(bytes: ByteArray, targetWidth: Int): Bitmap? {
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.P) return null
        return runCatching {
            val source = android.graphics.ImageDecoder.createSource(java.nio.ByteBuffer.wrap(bytes))
            android.graphics.ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                decoder.allocator = android.graphics.ImageDecoder.ALLOCATOR_SOFTWARE
                var sample = 1
                var width = info.size.width
                while (width > 0 && width / (sample * 2) >= targetWidth) {
                    sample *= 2
                }
                if (sample > 1) decoder.setTargetSampleSize(sample)
            }
        }.getOrNull()
    }

    private fun isBlankContent(bytes: ByteArray): Boolean {
        val limit = minOf(bytes.size, 4096)
        for (i in 0 until limit) {
            if (bytes[i] != 0.toByte()) return false
        }
        return true
    }

    private fun headHex(bytes: ByteArray): String =
        (0 until minOf(8, bytes.size)).joinToString(" ") { String.format("%02X", bytes[it]) }

    private fun sniffFormat(bytes: ByteArray): String? {
        if (bytes.size < 12) return null
        val b = bytes
        if (b[0] == 0xFF.toByte() && b[1] == 0xD8.toByte()) return "JPEG"
        if (b[0] == 0x89.toByte() && b[1] == 'P'.code.toByte() && b[2] == 'N'.code.toByte()) return "PNG"
        if (b[0] == 'G'.code.toByte() && b[1] == 'I'.code.toByte() && b[2] == 'F'.code.toByte()) return "GIF"
        if (b[0] == 'R'.code.toByte() && b[1] == 'I'.code.toByte() &&
            b[8] == 'W'.code.toByte() && b[9] == 'E'.code.toByte()
        ) return "WebP"
        if (b[4] == 'f'.code.toByte() && b[5] == 't'.code.toByte() &&
            b[6] == 'y'.code.toByte() && b[7] == 'p'.code.toByte()
        ) {
            val brand = String(b, 8, 4, Charsets.US_ASCII)
            return when {
                brand.startsWith("heic") || brand.startsWith("heix") ||
                    brand.startsWith("mif1") || brand.startsWith("msf1") -> "HEIF/HEIC"
                brand.startsWith("avif") || brand.startsWith("avis") -> "AVIF"
                else -> brand
            }
        }
        return null
    }

    private const val MAX_BYTES = 64L * 1024 * 1024
}

/** 解码目标宽度：1.5 倍屏宽足够放大查看，2 倍会让 4000px 照片完全不降采样 */
private fun targetWidth(context: Context): Int =
    (context.resources.displayMetrics.widthPixels * 1.5f).toInt().coerceAtLeast(1080)

@Composable
fun ImageViewerScreen(
    serverId: String,
    path: String,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    var currentPath by remember(path) { mutableStateOf(path) }
    var bitmap by remember { mutableStateOf<Bitmap?>(null) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var siblings by remember { mutableStateOf<List<RemoteEntry>>(emptyList()) }
    var reloadKey by remember { mutableStateOf(0) }
    var preview by remember { mutableStateOf<Bitmap?>(null) }
    var scale by remember(currentPath) { mutableFloatStateOf(1f) }
    var offset by remember(currentPath) { mutableStateOf(Offset.Zero) }

    LaunchedEffect(serverId, path) {
        runCatching {
            withContext(Dispatchers.IO) {
                val client = RemoteRegistry.client(serverId)
                val parent = Paths.parent(path) ?: "/"
                client.list(parent)
                    .filter { !it.isDirectory && MediaTypes.isImage(it.name) }
                    .sortedBy { it.name.lowercase() }
            }
        }.onSuccess { list ->
            if (list.isNotEmpty()) siblings = list
        }
    }

    LaunchedEffect(currentPath, reloadKey) {
        val target = targetWidth(context)
        val cached = RemoteImageLoader.cached(serverId, currentPath, target)
        if (cached != null) {
            bitmap = cached
            preview = null
            error = null
            loading = false
            return@LaunchedEffect
        }
        loading = true
        error = null
        bitmap = null
        // 网格里刚看过的缩略图先顶上，别让整个下载期间只剩一个转圈
        preview = ThumbnailLoader.cached(serverId, currentPath)
        val result = runCatching {
            withContext(Dispatchers.IO) {
                RemoteImageLoader.load(serverId, currentPath, target)
            }
        }
        result.onSuccess {
            bitmap = it
            preview = null
            loading = false
        }.onFailure {
            error = it.message ?: "图片加载失败"
            loading = false
        }
    }

    // 当前图就绪后再预热相邻两张，避免和正在加载的图抢带宽
    LaunchedEffect(currentPath, siblings, bitmap) {
        if (bitmap == null) return@LaunchedEffect
        val position = siblings.indexOfFirst { it.path == currentPath }
        if (position < 0) return@LaunchedEffect
        val target = targetWidth(context)
        withContext(Dispatchers.IO) {
            listOfNotNull(siblings.getOrNull(position + 1), siblings.getOrNull(position - 1)).forEach { entry ->
                if (RemoteImageLoader.cached(serverId, entry.path, target) == null) {
                    runCatching { RemoteImageLoader.load(serverId, entry.path, target) }
                }
            }
        }
    }

    val index = siblings.indexOfFirst { it.path == currentPath }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .pointerInput(currentPath) {
                // 单指左右滑动切换上/下一张；放大状态下交给图片自身拖拽平移
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    if (scale > 1f) return@awaitEachGesture
                    var dx = 0f
                    var dy = 0f
                    var multiTouch = false
                    while (true) {
                        val event = awaitPointerEvent()
                        if (event.changes.count { it.pressed } > 1) multiTouch = true
                        event.changes.firstOrNull { it.id == down.id }?.let { change ->
                            // 用原始坐标差，避免被缩放手势的 consume 清零
                            dx += change.position.x - change.previousPosition.x
                            dy += change.position.y - change.previousPosition.y
                        }
                        if (event.changes.none { it.pressed }) break
                    }
                    if (multiTouch || scale > 1f) return@awaitEachGesture
                    val threshold = size.width * 0.18f
                    if (abs(dx) < threshold || abs(dx) <= abs(dy)) return@awaitEachGesture
                    if (dx < 0) {
                        if (index in 0 until siblings.size - 1) currentPath = siblings[index + 1].path
                    } else {
                        if (index > 0) currentPath = siblings[index - 1].path
                    }
                }
            }
    ) {
        val image = bitmap
        when {
            loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                preview?.let { previewBitmap ->
                    Image(
                        bitmap = previewBitmap.asImageBitmap(),
                        contentDescription = null,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxSize()
                    )
                }
                CircularProgressIndicator(color = NasColors.Primary, strokeWidth = 2.5.dp)
            }

            error != null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                ErrorState(message = error!!, onRetry = { reloadKey++ })
            }

            image != null -> Image(
                bitmap = image.asImageBitmap(),
                contentDescription = Paths.name(currentPath),
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(currentPath) {
                        detectTransformGestures { _, pan, zoom, _ ->
                            scale = (scale * zoom).coerceIn(1f, 6f)
                            offset = if (scale <= 1f) Offset.Zero else offset + pan
                        }
                    }
                    .pointerInput(currentPath) {
                        detectTapGestures(
                            onDoubleTap = {
                                if (scale > 1f) {
                                    scale = 1f
                                    offset = Offset.Zero
                                } else {
                                    scale = 2.5f
                                }
                            }
                        )
                    }
                    .graphicsLayer(
                        scaleX = scale,
                        scaleY = scale,
                        translationX = offset.x,
                        translationY = offset.y
                    )
            )
        }

        Row(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .statusBarsPadding()
                .background(Color(0x99000000))
                .padding(horizontal = 4.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.Rounded.ArrowBack, contentDescription = "返回", tint = Color.White)
            }
            Column(Modifier.weight(1f).padding(horizontal = 4.dp)) {
                Text(
                    Paths.name(currentPath),
                    style = MaterialTheme.typography.titleSmall,
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (siblings.size > 1 && index >= 0) {
                    Text(
                        "${index + 1} / ${siblings.size}",
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White.copy(alpha = 0.65f)
                    )
                }
            }
        }

        if (siblings.size > 1) {
            Row(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 24.dp, vertical = 18.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(
                    onClick = {
                        if (index > 0) currentPath = siblings[index - 1].path
                    },
                    enabled = index > 0
                ) {
                    Icon(
                        Icons.Rounded.SkipPrevious,
                        contentDescription = "上一张",
                        tint = Color.White.copy(alpha = if (index > 0) 0.95f else 0.3f),
                        modifier = Modifier.size(30.dp)
                    )
                }
                Spacer(Modifier.height(1.dp))
                IconButton(
                    onClick = {
                        if (index >= 0 && index < siblings.size - 1) currentPath = siblings[index + 1].path
                    },
                    enabled = index >= 0 && index < siblings.size - 1
                ) {
                    Icon(
                        Icons.Rounded.SkipNext,
                        contentDescription = "下一张",
                        tint = Color.White.copy(alpha = if (index < siblings.size - 1) 0.95f else 0.3f),
                        modifier = Modifier.size(30.dp)
                    )
                }
            }
        }
    }
}
