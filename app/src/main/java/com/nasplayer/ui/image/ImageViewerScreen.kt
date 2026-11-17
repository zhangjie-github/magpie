package com.nasplayer.ui.image

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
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
import com.nasplayer.ui.components.ErrorState
import com.nasplayer.ui.theme.NasColors
import com.nasplayer.util.MediaTypes
import com.nasplayer.util.Paths
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import java.io.IOException

/** 远端图片解码：按屏幕宽度采样，避免大图占满内存 */
object RemoteImageLoader {

    fun load(serverId: String, path: String, targetWidth: Int): Bitmap {
        val client = RemoteRegistry.client(serverId)
        val bytes = runBlocking { client.readAll(path, MAX_BYTES) }
        if (bytes.isEmpty()) throw IOException("图片为空或无法读取")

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
            ?: throw IOException("不支持的图片格式")
    }

    private const val MAX_BYTES = 64L * 1024 * 1024
}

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
        loading = true
        error = null
        bitmap = null
        val target = (context.resources.displayMetrics.widthPixels * 2).coerceAtLeast(1080)
        val result = runCatching {
            withContext(Dispatchers.IO) {
                RemoteImageLoader.load(serverId, currentPath, target)
            }
        }
        result.onSuccess {
            bitmap = it
            loading = false
        }.onFailure {
            error = it.message ?: "图片加载失败"
            loading = false
        }
    }

    val index = siblings.indexOfFirst { it.path == currentPath }

    Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
        val image = bitmap
        when {
            loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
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
