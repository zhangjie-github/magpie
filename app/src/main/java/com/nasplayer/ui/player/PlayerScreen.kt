package com.nasplayer.ui.player

import android.content.Context
import android.content.ContextWrapper
import android.util.TypedValue
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Forward10
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.PlaylistPlay
import androidx.compose.material.icons.rounded.Replay
import androidx.compose.material.icons.rounded.Replay10
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.C
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.nasplayer.ui.theme.NasColors
import com.nasplayer.util.Formatters
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.roundToInt

private enum class PlayerSheet { SPEED, TEXT, AUDIO, ASPECT, PLAYLIST }

private sealed interface GestureIndicator {
    data class Seek(val position: Long, val duration: Long) : GestureIndicator
    data class Brightness(val value: Float) : GestureIndicator
    data class Volume(val value: Int, val max: Int) : GestureIndicator
}

private val SPEEDS = listOf(0.25f, 0.5f, 0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f, 2.5f, 3f)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlayerScreen(
    vm: PlayerViewModel,
    onBack: () -> Unit,
    onBrightnessChange: (Float) -> Unit
) {
    val state by vm.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var controlsVisible by remember { mutableStateOf(true) }
    var sheet by remember { mutableStateOf<PlayerSheet?>(null) }
    var playerView by remember { mutableStateOf<PlayerView?>(null) }
    var indicator by remember { mutableStateOf<GestureIndicator?>(null) }

    DisposableEffect(Unit) {
        onDispose { playerView?.player = null }
    }

    LaunchedEffect(controlsVisible, state.isPlaying, sheet) {
        if (controlsVisible && state.isPlaying && sheet == null) {
            delay(4200)
            controlsVisible = false
        }
    }

    LaunchedEffect(state.resumeHint) {
        if (state.resumeHint != null) {
            delay(7000)
            vm.dismissResumeHint()
        }
    }

    Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {

        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { ctx ->
                PlayerView(ctx).apply {
                    useController = false
                    setShowBuffering(PlayerView.SHOW_BUFFERING_NEVER)
                    setShutterBackgroundColor(android.graphics.Color.BLACK)
                    keepScreenOn = true
                    resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                    subtitleView?.setFixedTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
                    subtitleView?.setStyle(
                        androidx.media3.ui.CaptionStyleCompat(
                            android.graphics.Color.WHITE,
                            android.graphics.Color.TRANSPARENT,
                            android.graphics.Color.TRANSPARENT,
                            androidx.media3.ui.CaptionStyleCompat.EDGE_TYPE_OUTLINE,
                            android.graphics.Color.BLACK,
                            null
                        )
                    )
                    subtitleView?.setApplyEmbeddedStyles(false)
                    subtitleView?.setApplyEmbeddedFontSizes(false)
                    player = vm.player
                    playerView = this
                }
            },
            update = { view ->
                view.resizeMode = when (state.aspectMode) {
                    PlayerUiState.ASPECT_ZOOM -> AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                    PlayerUiState.ASPECT_FILL -> AspectRatioFrameLayout.RESIZE_MODE_FILL
                    else -> AspectRatioFrameLayout.RESIZE_MODE_FIT
                }
                if (view.player == null) view.player = vm.player
            }
        )

        // 手势层：左右滑动快进、左半屏调亮度、右半屏调音量
        Box(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(Unit) {
                    detectTapGestures(
                        onTap = { controlsVisible = !controlsVisible },
                        onDoubleTap = { offset ->
                            val width = size.width.toFloat()
                            when {
                                offset.x < width * 0.35f -> vm.seekBy(-10_000L)
                                offset.x > width * 0.65f -> vm.seekBy(10_000L)
                                else -> vm.togglePlayPause()
                            }
                            controlsVisible = true
                        }
                    )
                }
                .pointerInput(Unit) {
                    val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as android.media.AudioManager
                    val maxVolume = audioManager.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC)
                    var mode = 0
                    var accumulated = Offset.Zero
                    var startX = 0f
                    var startPosition = 0L
                    var targetPosition = 0L
                    var startBrightness = 0.5f
                    var startVolume = 0
                    var duration = 0L

                    detectDragGestures(
                        onDragStart = { offset ->
                            mode = 0
                            accumulated = Offset.Zero
                            startX = offset.x
                            startPosition = vm.player.currentPosition
                            duration = vm.player.duration.takeIf { it > 0L } ?: 0L
                            startBrightness = (context.findActivity()?.window?.attributes?.screenBrightness ?: -1f)
                                .takeIf { it >= 0f } ?: 0.5f
                            startVolume = audioManager.getStreamVolume(android.media.AudioManager.STREAM_MUSIC)
                        },
                        onDrag = { change, delta ->
                            accumulated += delta
                            if (mode == 0 && (abs(accumulated.x) > 14f || abs(accumulated.y) > 14f)) {
                                mode = when {
                                    abs(accumulated.x) > abs(accumulated.y) -> 1
                                    startX < size.width / 2f -> 2
                                    else -> 3
                                }
                            }
                            when (mode) {
                                1 -> {
                                    if (duration > 0) {
                                        val deltaMs = (accumulated.x / size.width * 120_000f).toLong()
                                        targetPosition = (startPosition + deltaMs).coerceIn(0L, duration)
                                        indicator = GestureIndicator.Seek(targetPosition, duration)
                                    }
                                }
                                2 -> {
                                    val value = (startBrightness - accumulated.y / size.height).coerceIn(0.02f, 1f)
                                    onBrightnessChange(value)
                                    indicator = GestureIndicator.Brightness(value)
                                }
                                3 -> {
                                    val deltaVolume = (-accumulated.y / size.height * maxVolume)
                                    val value = (startVolume + deltaVolume).roundToInt().coerceIn(0, maxVolume)
                                    audioManager.setStreamVolume(android.media.AudioManager.STREAM_MUSIC, value, 0)
                                    indicator = GestureIndicator.Volume(value, maxVolume)
                                }
                            }
                            if (mode != 0) change.consume()
                        },
                        onDragEnd = {
                            if (mode == 1 && duration > 0) vm.seekTo(targetPosition)
                            mode = 0
                            indicator = null
                            controlsVisible = true
                        },
                        onDragCancel = {
                            mode = 0
                            indicator = null
                        }
                    )
                }
        )

        AnimatedVisibility(
            visible = controlsVisible,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.fillMaxSize()
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            0f to Color(0xB8000000),
                            0.28f to Color(0x38000000),
                            0.62f to Color(0x28000000),
                            1f to Color(0xD9000000)
                        )
                    )
            ) {
                // 顶部栏
                Row(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .fillMaxWidth()
                        .statusBarsPadding()
                        .padding(horizontal = 6.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = onBack) {
                        Icon(Icons.Rounded.ArrowBack, contentDescription = "返回", tint = Color.White)
                    }
                    Column(modifier = Modifier.weight(1f).padding(horizontal = 4.dp)) {
                        Text(
                            text = state.title.ifBlank { "正在播放" },
                            style = androidx.compose.material3.MaterialTheme.typography.titleMedium,
                            color = Color.White,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        val subtitle = buildString {
                            append(state.folderLabel)
                            if (state.total > 1) append("  ·  ${state.index + 1}/${state.total}")
                        }
                        if (subtitle.isNotBlank()) {
                            Text(
                                text = subtitle,
                                style = androidx.compose.material3.MaterialTheme.typography.labelSmall,
                                color = Color.White.copy(alpha = 0.62f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    IconButton(onClick = { sheet = PlayerSheet.PLAYLIST }) {
                        Icon(Icons.Rounded.PlaylistPlay, contentDescription = "播放列表", tint = Color.White)
                    }
                    IconButton(onClick = { sheet = PlayerSheet.SPEED }) {
                        Icon(Icons.Rounded.Tune, contentDescription = "播放设置", tint = Color.White)
                    }
                }

                // 底部控制区
                Column(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .padding(horizontal = 18.dp, vertical = 10.dp)
                ) {
                    val displayPosition = state.positionMs
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            Formatters.duration(displayPosition),
                            style = androidx.compose.material3.MaterialTheme.typography.labelMedium,
                            color = Color.White
                        )
                        Text(
                            Formatters.duration(state.durationMs),
                            style = androidx.compose.material3.MaterialTheme.typography.labelMedium,
                            color = Color.White.copy(alpha = 0.75f)
                        )
                    }
                    Slider(
                        value = if (state.durationMs > 0L) (displayPosition.toFloat() / state.durationMs).coerceIn(0f, 1f) else 0f,
                        onValueChange = { fraction ->
                            if (state.durationMs > 0) vm.seekTo((fraction * state.durationMs).toLong())
                        },
                        colors = SliderDefaults.colors(
                            thumbColor = NasColors.Primary,
                            activeTrackColor = NasColors.Primary,
                            inactiveTrackColor = Color.White.copy(alpha = 0.22f)
                        )
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(onClick = { vm.previous() }, enabled = state.index > 0) {
                            Icon(
                                Icons.Rounded.SkipPrevious,
                                contentDescription = "上一个",
                                tint = Color.White.copy(alpha = if (state.index > 0) 0.95f else 0.3f),
                                modifier = Modifier.size(30.dp)
                            )
                        }
                        IconButton(onClick = { vm.seekBy(-10_000L) }) {
                            Icon(Icons.Rounded.Replay10, contentDescription = "快退10秒", tint = Color.White, modifier = Modifier.size(30.dp))
                        }
                        FilledIconButton(
                            onClick = {
                                if (state.ended) {
                                    vm.seekTo(0L)
                                    vm.play()
                                } else {
                                    vm.togglePlayPause()
                                }
                            },
                            modifier = Modifier.size(62.dp),
                            shape = CircleShape,
                            colors = IconButtonDefaults.filledIconButtonColors(
                                containerColor = Color.White,
                                contentColor = Color(0xFF08111C)
                            )
                        ) {
                            Icon(
                                when {
                                    state.ended -> Icons.Rounded.Replay
                                    state.isPlaying -> Icons.Rounded.Pause
                                    else -> Icons.Rounded.PlayArrow
                                },
                                contentDescription = when {
                                    state.ended -> "重新播放"
                                    state.isPlaying -> "暂停"
                                    else -> "播放"
                                },
                                modifier = Modifier.size(34.dp)
                            )
                        }
                        IconButton(onClick = { vm.seekBy(10_000L) }) {
                            Icon(Icons.Rounded.Forward10, contentDescription = "快进10秒", tint = Color.White, modifier = Modifier.size(30.dp))
                        }
                        IconButton(onClick = { vm.next() }, enabled = state.index < state.total - 1) {
                            Icon(
                                Icons.Rounded.SkipNext,
                                contentDescription = "下一个",
                                tint = Color.White.copy(alpha = if (state.index < state.total - 1) 0.95f else 0.3f),
                                modifier = Modifier.size(30.dp)
                            )
                        }
                    }
                    state.loopA?.let { a ->
                        val b = state.loopB
                        Text(
                            text = if (b != null) {
                                "A-B ${Formatters.duration(a)} → ${Formatters.duration(b)} · 再点一次取消"
                            } else {
                                "A ${Formatters.duration(a)} · 播到结束位置再点一次"
                            },
                            style = androidx.compose.material3.MaterialTheme.typography.labelSmall,
                            color = Color.White.copy(alpha = 0.78f),
                            modifier = Modifier.padding(top = 2.dp)
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        QuickChip(
                            text = if (state.speed == 1f) "倍速" else "${trimSpeed(state.speed)}x",
                            modifier = Modifier.weight(1f),
                            onClick = { sheet = PlayerSheet.SPEED }
                        )
                        val subtitleLabel = when {
                            state.textTracks.isEmpty() -> "无字幕"
                            state.textDisabled -> "字幕关"
                            else -> "字幕开"
                        }
                        QuickChip(
                            text = subtitleLabel,
                            modifier = Modifier.weight(1f),
                            onClick = { sheet = PlayerSheet.TEXT }
                        )
                        QuickChip(
                            text = if (state.audioTracks.size > 1) "音轨${state.audioTracks.size}" else "音轨",
                            modifier = Modifier.weight(1f),
                            onClick = { sheet = PlayerSheet.AUDIO }
                        )
                        QuickChip(
                            text = when (state.aspectMode) {
                                PlayerUiState.ASPECT_ZOOM -> "裁剪"
                                PlayerUiState.ASPECT_FILL -> "拉伸"
                                else -> "适应"
                            },
                            modifier = Modifier.weight(1f),
                            onClick = { vm.cycleAspect() }
                        )
                        QuickChip(
                            text = when {
                                state.loopActive -> "循环中"
                                state.loopA != null -> "标B"
                                else -> "A-B"
                            },
                            modifier = Modifier.weight(1f),
                            onClick = { vm.toggleAbLoop() }
                        )
                    }
                }
            }
        }

        indicator?.let { GestureBadge(it) }

        if (state.isLoading) {
            CircularProgressIndicator(
                modifier = Modifier.align(Alignment.Center).size(38.dp),
                color = Color.White.copy(alpha = 0.85f),
                strokeWidth = 2.5.dp
            )
        }

        state.resumeHint?.let { hint ->
            Row(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .statusBarsPadding()
                    .padding(top = 64.dp, start = 16.dp, end = 16.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(Color(0xE6111822))
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "已从 ${Formatters.duration(hint)} 继续",
                    color = Color.White,
                    style = androidx.compose.material3.MaterialTheme.typography.bodySmall
                )
                Spacer(Modifier.size(10.dp))
                TextButton(onClick = { vm.startOver() }) {
                    Text("从头播放", color = NasColors.Primary, style = androidx.compose.material3.MaterialTheme.typography.labelMedium)
                }
            }
        }

        state.error?.let { message ->
            AlertDialog(
                onDismissRequest = { vm.dismissError() },
                containerColor = NasColors.SurfaceHigh,
                title = { Text("播放失败", color = NasColors.TextPrimary) },
                text = { Text(message, color = NasColors.TextSecondary) },
                confirmButton = {
                    TextButton(onClick = { vm.dismissError(); onBack() }) { Text("返回") }
                },
                dismissButton = {
                    TextButton(onClick = { vm.retry() }) { Text("重试") }
                }
            )
        }
    }

    val currentSheet = sheet
    if (currentSheet != null) {
        ModalBottomSheet(
            onDismissRequest = { sheet = null },
            containerColor = NasColors.SurfaceHigh,
            scrimColor = Color(0x99000000),
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ) {
            when (currentSheet) {
                PlayerSheet.SPEED -> SpeedSheet(state.speed) { speed ->
                    vm.setSpeed(speed)
                    sheet = null
                }
                PlayerSheet.TEXT -> TrackSheet(
                    title = "字幕",
                    options = state.textTracks,
                    emptyText = "该文件没有字幕轨道，可将同名 .srt/.ass 字幕放在同一目录",
                    exclusiveNoneLabel = "关闭字幕",
                    noneSelected = state.textDisabled,
                    onNone = { vm.disableTextTrack(); sheet = null },
                    onSelect = { option -> vm.selectTrack(C.TRACK_TYPE_TEXT, option); sheet = null }
                )
                PlayerSheet.AUDIO -> TrackSheet(
                    title = "音轨",
                    options = state.audioTracks,
                    emptyText = "没有可切换的音轨",
                    exclusiveNoneLabel = null,
                    noneSelected = false,
                    onNone = null,
                    onSelect = { option -> vm.selectTrack(C.TRACK_TYPE_AUDIO, option); sheet = null }
                )
                PlayerSheet.ASPECT -> AspectSheet(state.aspectMode) { mode ->
                    vm.setAspect(mode)
                    sheet = null
                }
                PlayerSheet.PLAYLIST -> PlaylistSheet(state) { index ->
                    vm.playIndex(index)
                    sheet = null
                }
            }
        }
    }
}

@Composable
private fun QuickChip(text: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(Color.White.copy(alpha = 0.12f))
            .clickable(onClick = onClick)
            .padding(vertical = 8.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text,
            color = Color.White,
            style = androidx.compose.material3.MaterialTheme.typography.labelMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun GestureBadge(indicator: GestureIndicator) {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(
            modifier = Modifier
                .clip(RoundedCornerShape(16.dp))
                .background(Color(0xD9101822))
                .padding(horizontal = 22.dp, vertical = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            when (indicator) {
                is GestureIndicator.Seek -> {
                    Text(
                        text = "${Formatters.duration(indicator.position)} / ${Formatters.duration(indicator.duration)}",
                        color = Color.White,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Spacer(Modifier.height(10.dp))
                    LinearProgressIndicator(
                        progress = {
                            if (indicator.duration <= 0) 0f else (indicator.position.toFloat() / indicator.duration)
                        },
                        modifier = Modifier.fillMaxWidth(0.5f).height(3.dp).clip(RoundedCornerShape(2.dp)),
                        color = NasColors.Primary,
                        trackColor = Color.White.copy(alpha = 0.18f)
                    )
                }
                is GestureIndicator.Brightness -> {
                    Text("亮度", color = Color.White.copy(alpha = 0.7f), fontSize = 12.sp)
                    Spacer(Modifier.height(6.dp))
                    Text("${(indicator.value * 100).roundToInt()}%", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(10.dp))
                    LinearProgressIndicator(
                        progress = { indicator.value },
                        modifier = Modifier.fillMaxWidth(0.5f).height(3.dp).clip(RoundedCornerShape(2.dp)),
                        color = NasColors.Amber,
                        trackColor = Color.White.copy(alpha = 0.18f)
                    )
                }
                is GestureIndicator.Volume -> {
                    Text("音量", color = Color.White.copy(alpha = 0.7f), fontSize = 12.sp)
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "${if (indicator.max > 0) indicator.value * 100 / indicator.max else 0}%",
                        color = Color.White,
                        fontSize = 20.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Spacer(Modifier.height(10.dp))
                    LinearProgressIndicator(
                        progress = { if (indicator.max > 0) indicator.value.toFloat() / indicator.max else 0f },
                        modifier = Modifier.fillMaxWidth(0.5f).height(3.dp).clip(RoundedCornerShape(2.dp)),
                        color = NasColors.Teal,
                        trackColor = Color.White.copy(alpha = 0.18f)
                    )
                }
            }
        }
    }
}

@Composable
private fun SheetTitle(text: String, subtitle: String? = null) {
    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 22.dp, vertical = 6.dp)) {
        Text(text, color = NasColors.TextPrimary, style = androidx.compose.material3.MaterialTheme.typography.titleMedium)
        if (subtitle != null) {
            Text(subtitle, color = NasColors.TextSecondary, style = androidx.compose.material3.MaterialTheme.typography.bodySmall)
        }
        Spacer(Modifier.height(8.dp))
    }
}

@Composable
private fun SheetRow(
    title: String,
    subtitle: String?,
    selected: Boolean,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 22.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                title,
                color = if (selected) NasColors.Primary else NasColors.TextPrimary,
                style = androidx.compose.material3.MaterialTheme.typography.bodyLarge
            )
            if (!subtitle.isNullOrBlank()) {
                Text(subtitle, color = NasColors.TextSecondary, style = androidx.compose.material3.MaterialTheme.typography.labelSmall)
            }
        }
        if (selected) {
            Icon(Icons.Rounded.Check, contentDescription = null, tint = NasColors.Primary, modifier = Modifier.size(20.dp))
        }
    }
}

@Composable
private fun SpeedSheet(current: Float, onSelect: (Float) -> Unit) {
    Column {
        SheetTitle("播放速度", "当前 ${trimSpeed(current)}x")
        LazyColumn(modifier = Modifier.fillMaxHeight(0.6f)) {
            itemsIndexed(SPEEDS) { _, speed ->
                SheetRow(
                    title = "${trimSpeed(speed)}x",
                    subtitle = when (speed) {
                        1f -> "正常速度"
                        0.25f, 0.5f -> "慢速"
                        2f, 2.5f, 3f -> "快速"
                        else -> null
                    },
                    selected = speed == current,
                    onClick = { onSelect(speed) }
                )
            }
        }
    }
}

@Composable
private fun TrackSheet(
    title: String,
    options: List<TrackOption>,
    emptyText: String,
    exclusiveNoneLabel: String?,
    noneSelected: Boolean,
    onNone: (() -> Unit)?,
    onSelect: (TrackOption) -> Unit
) {
    Column {
        SheetTitle(title, if (options.isEmpty()) null else "共 ${options.size} 条轨道")
        LazyColumn(modifier = Modifier.fillMaxHeight(0.65f)) {
            if (exclusiveNoneLabel != null) {
                item {
                    SheetRow(
                        title = exclusiveNoneLabel,
                        subtitle = null,
                        selected = noneSelected,
                        onClick = { onNone?.invoke() }
                    )
                }
            }
            if (options.isEmpty()) {
                item {
                    Text(
                        emptyText,
                        color = NasColors.TextSecondary,
                        style = androidx.compose.material3.MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(horizontal = 22.dp, vertical = 18.dp)
                    )
                }
            }
            itemsIndexed(options) { _, option ->
                SheetRow(
                    title = option.label,
                    subtitle = option.detail.ifBlank { null },
                    selected = option.selected,
                    onClick = { onSelect(option) }
                )
            }
        }
    }
}

@Composable
private fun AspectSheet(current: Int, onSelect: (Int) -> Unit) {
    val options = listOf(
        Triple(PlayerUiState.ASPECT_FIT, "适应屏幕", "保持比例，完整显示画面"),
        Triple(PlayerUiState.ASPECT_ZOOM, "裁剪填满", "保持比例，裁掉黑边"),
        Triple(PlayerUiState.ASPECT_FILL, "拉伸填满", "铺满屏幕，可能变形")
    )
    Column {
        SheetTitle("画面比例")
        options.forEach { (mode, label, desc) ->
            SheetRow(
                title = label,
                subtitle = desc,
                selected = mode == current,
                onClick = { onSelect(mode) }
            )
        }
        Spacer(Modifier.height(16.dp))
    }
}

@Composable
private fun PlaylistSheet(state: PlayerUiState, onSelect: (Int) -> Unit) {
    Column {
        SheetTitle("播放列表", "共 ${state.playbackList.size} 个文件")
        LazyColumn(modifier = Modifier.fillMaxHeight(0.7f)) {
            itemsIndexed(state.playbackList) { index, name ->
                SheetRow(
                    title = name,
                    subtitle = if (index == state.index) "正在播放" else null,
                    selected = index == state.index,
                    onClick = { onSelect(index) }
                )
            }
        }
    }
}

private fun trimSpeed(speed: Float): String =
    if (speed == speed.toInt().toFloat()) speed.toInt().toString() else speed.toString()

private fun Context.findActivity(): android.app.Activity? {
    var ctx = this
    while (ctx is ContextWrapper) {
        if (ctx is android.app.Activity) return ctx
        ctx = ctx.baseContext
    }
    return null
}
