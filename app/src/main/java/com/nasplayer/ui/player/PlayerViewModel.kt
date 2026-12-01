package com.nasplayer.ui.player

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import com.nasplayer.NasApp
import com.nasplayer.data.PlaybackRecord
import com.nasplayer.data.RemoteEntry
import com.nasplayer.player.MediaUris
import com.nasplayer.player.RemoteDataSourceFactory
import com.nasplayer.remote.RemoteRegistry
import com.nasplayer.util.MediaTypes
import com.nasplayer.util.Paths
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class TrackOption(
    val groupIndex: Int,
    val trackIndex: Int,
    val label: String,
    val detail: String,
    val selected: Boolean
)

data class PlayerUiState(
    val title: String = "",
    val folderLabel: String = "",
    val isPlaying: Boolean = false,
    val isLoading: Boolean = true,
    val ended: Boolean = false,
    val durationMs: Long = 0L,
    val positionMs: Long = 0L,
    val bufferedMs: Long = 0L,
    val speed: Float = 1f,
    val index: Int = 0,
    val total: Int = 0,
    val playbackList: List<String> = emptyList(),
    val audioTracks: List<TrackOption> = emptyList(),
    val textTracks: List<TrackOption> = emptyList(),
    val textDisabled: Boolean = true,
    val aspectMode: Int = ASPECT_FIT,
    val error: String? = null,
    val resumeHint: Long? = null,
    val hasVideo: Boolean = true,
    /** A-B 循环的起点，null 表示未标记 */
    val loopA: Long? = null,
    /** A-B 循环的终点，null 表示尚未标记 */
    val loopB: Long? = null
) {
    val loopActive: Boolean
        get() = loopA != null && loopB != null

    companion object {
        const val ASPECT_FIT = 0
        const val ASPECT_ZOOM = 1
        const val ASPECT_FILL = 2
    }
}

/**
 * 播放控制中心：负责播放列表构建、外挂字幕挂载、断点续播与状态同步。
 */
class PlayerViewModel(application: Application) : AndroidViewModel(application) {

    private val store = (application as NasApp).store

    val player: ExoPlayer = ExoPlayer.Builder(application)
        .setMediaSourceFactory(DefaultMediaSourceFactory(RemoteDataSourceFactory()))
        .setSeekBackIncrementMs(10_000)
        .setSeekForwardIncrementMs(10_000)
        .setHandleAudioBecomingNoisy(true)
        .build()

    private val _state = MutableStateFlow(PlayerUiState())
    val state: StateFlow<PlayerUiState> = _state.asStateFlow()

    private var serverId: String = ""
    private var folder: String = "/"
    private var startPath: String = ""
    private var tickerJob: Job? = null
    private var loopJob: Job? = null
    private var lastSavedAt = 0L

    init {
        player.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                refresh()
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                refresh()
            }

            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                // 换集后上一集的 A-B 标记不再适用
                resetAbLoop()
                refresh()
            }

            override fun onTracksChanged(tracks: Tracks) {
                refreshTracks(tracks)
                refresh()
            }

            override fun onPlayerError(error: PlaybackException) {
                _state.update { it.copy(error = friendlyError(error), isLoading = false) }
            }
        })
    }

    fun prepare(serverId: String, folder: String, startPath: String) {
        if (serverId.isBlank() || startPath.isBlank()) {
            _state.update { it.copy(error = "缺少媒体地址", isLoading = false) }
            return
        }
        this.serverId = serverId
        this.folder = folder
        this.startPath = startPath
        resetAbLoop()
        _state.update { it.copy(isLoading = true, title = Paths.name(startPath), folderLabel = prettyFolder(folder)) }

        viewModelScope.launch {
            try {
                val client = RemoteRegistry.client(serverId)
                val entries = withContext(Dispatchers.IO) { client.list(folder) }
                val playable = entries
                    .filter { !it.isDirectory && MediaTypes.isPlayable(it.name) }
                    .sortedWith(
                        compareBy<RemoteEntry> { naturalKey(it.name) }
                    )
                val list = if (playable.any { it.path == startPath }) {
                    playable
                } else {
                    playable + RemoteEntry(
                        name = Paths.name(startPath),
                        path = startPath,
                        isDirectory = false
                    )
                }
                val startIndex = list.indexOfFirst { it.path == startPath }.coerceAtLeast(0)
                val subtitleMap = entries
                    .filter { !it.isDirectory && MediaTypes.isSubtitle(it.name) }
                    .groupBy { MediaTypes.subtitleBaseKey(it.name) }

                val items = list.map { entry ->
                    buildMediaItem(serverId, entry, subtitleMap)
                }

                val resumePosition = if (store.current.autoResume) {
                    store.progressOf(serverId, startPath)?.positionMs ?: 0L
                } else 0L
                val resumeValid = resumePosition > 5_000

                player.setMediaItems(items, startIndex, if (resumeValid) resumePosition else 0L)
                player.prepare()
                player.playWhenReady = true
                _state.update {
                    it.copy(
                        isLoading = false,
                        index = startIndex,
                        total = items.size,
                        playbackList = list.map { e -> e.name },
                        resumeHint = if (resumeValid) resumePosition else null,
                        folderLabel = folderLabel(folder, list.size)
                    )
                }
                startTicker()
            } catch (t: Throwable) {
                _state.update { it.copy(isLoading = false, error = t.message ?: "无法加载媒体") }
            }
        }
    }

    private fun buildMediaItem(
        serverId: String,
        entry: RemoteEntry,
        subtitles: Map<String, List<RemoteEntry>>
    ): MediaItem {
        val subtitleConfigs = subtitles[MediaTypes.subtitleBaseKey(entry.name)].orEmpty().mapNotNull { sub ->
            val mime = MediaTypes.subtitleMime(sub.name) ?: return@mapNotNull null
            MediaItem.SubtitleConfiguration.Builder(MediaUris.build(serverId, sub.path, transcodeText = true))
                .setMimeType(mime)
                .setLanguage(languageOf(sub.name))
                .setLabel(sub.name)
                .setSelectionFlags(C.SELECTION_FLAG_DEFAULT)
                .build()
        }
        val metadata = MediaMetadata.Builder()
            .setTitle(entry.name.substringBeforeLast('.').ifBlank { entry.name })
            .setSubtitle(Paths.name(Paths.parent(entry.path) ?: "/"))
            .build()
        val builder = MediaItem.Builder()
            .setUri(MediaUris.build(serverId, entry.path))
            .setMediaMetadata(metadata)
        MediaTypes.mimeTypeOf(entry.name)?.let(builder::setMimeType)
        if (subtitleConfigs.isNotEmpty()) builder.setSubtitleConfigurations(subtitleConfigs)
        return builder.build()
    }

    fun togglePlayPause() {
        if (player.isPlaying) player.pause() else player.play()
    }

    fun play() = player.play()

    fun seekTo(positionMs: Long) {
        player.seekTo(positionMs.coerceIn(0L, player.duration.coerceAtLeast(0L)))
        refresh()
    }

    fun seekBy(deltaMs: Long) {
        val target = (player.currentPosition + deltaMs).coerceAtLeast(0L)
        player.seekTo(target)
        refresh()
    }

    fun playIndex(index: Int) {
        if (index in 0 until player.mediaItemCount) {
            player.seekToDefaultPosition(index)
            player.play()
        }
    }

    fun next() {
        if (player.hasNextMediaItem()) player.seekToNextMediaItem()
    }

    fun previous() {
        if (player.hasPreviousMediaItem()) player.seekToPreviousMediaItem()
    }

    fun setSpeed(speed: Float) {
        player.playbackParameters = PlaybackParameters(speed)
        refresh()
    }

    fun cycleAspect() {
        _state.update {
            it.copy(aspectMode = (it.aspectMode + 1) % 3)
        }
    }

    fun selectTrack(type: Int, option: TrackOption) {
        val group = player.currentTracks.groups.getOrNull(option.groupIndex) ?: return
        if (group.type != type) return
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(type, false)
            .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, option.trackIndex))
            .build()
        refreshTracks(player.currentTracks)
        refresh()
    }

    fun disableTextTrack() {
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
            .build()
        refreshTracks(player.currentTracks)
        refresh()
    }

    fun dismissResumeHint() {
        _state.update { it.copy(resumeHint = null) }
    }

    fun startOver() {
        seekTo(0L)
        dismissResumeHint()
    }

    /**
     * A-B 循环按钮：
     * 未标记 -> 记录起点；已记起点 -> 记录终点并开始循环；已循环 -> 取消。
     * 终点标记在起点之前时会自动交换。
     */
    fun toggleAbLoop() {
        val position = player.currentPosition.coerceAtLeast(0L)
        val a = _state.value.loopA
        val b = _state.value.loopB
        when {
            a == null -> _state.update { it.copy(loopA = position, loopB = null) }

            b == null -> {
                val start = minOf(a, position)
                val end = maxOf(a, position)
                if (end - start < MIN_AB_SPAN_MS) {
                    // 两次标记几乎在同一位置，视为重新标 A
                    _state.update { it.copy(loopA = position) }
                    return
                }
                _state.update { it.copy(loopA = start, loopB = end) }
                startLoopGuard()
            }

            else -> resetAbLoop()
        }
    }

    private fun resetAbLoop() {
        loopJob?.cancel()
        loopJob = null
        _state.update { if (it.loopA == null && it.loopB == null) it else it.copy(loopA = null, loopB = null) }
    }

    /** 100ms 检查一次，播放过 B 点立即跳回 A 点 */
    private fun startLoopGuard() {
        loopJob?.cancel()
        loopJob = viewModelScope.launch {
            while (isActive) {
                val a = _state.value.loopA
                val b = _state.value.loopB
                val looping = player.isPlaying || player.playbackState == Player.STATE_ENDED
                if (a != null && b != null && looping && player.currentPosition >= b) {
                    player.seekTo(a)
                    refresh()
                }
                delay(100)
            }
        }
    }

    fun dismissError() {
        _state.update { it.copy(error = null) }
    }

    fun retry() {
        _state.update { it.copy(error = null, isLoading = true) }
        runCatching { player.prepare() }
        player.play()
    }

    fun setAspect(mode: Int) {
        _state.update { it.copy(aspectMode = mode) }
    }

    fun saveProgress() {
        val item = player.currentMediaItem ?: return
        val uri = item.localConfiguration?.uri ?: return
        val target = runCatching { MediaUris.decode(uri) }.getOrNull() ?: return
        val duration = player.duration
        val position = player.currentPosition
        if (duration <= 0L || position <= 3_000L) return
        if (position >= duration - 5_000L) {
            store.clearProgress(target.serverId, target.path)
        } else {
            store.saveProgress(
                PlaybackRecord(
                    serverId = target.serverId,
                    path = target.path,
                    // 保存完整文件名（含扩展名），历史列表据此显示正确的图标类型
                    name = Paths.name(target.path),
                    positionMs = position,
                    durationMs = duration,
                    updatedAt = System.currentTimeMillis()
                )
            )
        }
        lastSavedAt = System.currentTimeMillis()
    }

    private fun startTicker() {
        tickerJob?.cancel()
        tickerJob = viewModelScope.launch {
            while (isActive) {
                delay(500)
                refresh()
                if (player.isPlaying && System.currentTimeMillis() - lastSavedAt > 10_000) {
                    saveProgress()
                }
            }
        }
    }

    private fun refresh() {
        val duration = player.duration.takeIf { it > 0L } ?: 0L
        _state.update {
            it.copy(
                isPlaying = player.isPlaying,
                isLoading = player.playbackState == Player.STATE_BUFFERING,
                ended = player.playbackState == Player.STATE_ENDED,
                durationMs = duration,
                positionMs = player.currentPosition.coerceAtLeast(0L),
                bufferedMs = player.bufferedPosition.coerceAtLeast(0L),
                speed = player.playbackParameters.speed,
                index = player.currentMediaItemIndex,
                total = player.mediaItemCount,
                title = player.currentMediaItem?.mediaMetadata?.title?.toString() ?: it.title
            )
        }
    }

    /** 仅在轨道变化时重建音轨/字幕列表，避免播放中反复分配 */
    private fun refreshTracks(tracks: Tracks) {
        val audio = mutableListOf<TrackOption>()
        val text = mutableListOf<TrackOption>()
        var textSelected = false
        var hasVideo = false
        tracks.groups.forEachIndexed { groupIndex, group ->
            if (group.type == C.TRACK_TYPE_VIDEO) hasVideo = true
            for (index in 0 until group.length) {
                if (!group.isTrackSupported(index)) continue
                val format = group.getTrackFormat(index)
                val label = format.label?.takeIf { it.isNotBlank() }
                    ?: format.language?.takeIf { it.isNotBlank() && it != "und" }
                    ?: when (group.type) {
                        C.TRACK_TYPE_AUDIO -> "音轨 ${audio.size + 1}"
                        C.TRACK_TYPE_TEXT -> "字幕 ${text.size + 1}"
                        else -> "轨道 ${index + 1}"
                    }
                val detail = listOfNotNull(
                    format.codecs?.substringBefore('.')?.uppercase(),
                    format.channelCount.takeIf { it > 0 }?.let { "${it}ch" },
                    typeLabelOf(format.sampleMimeType)
                ).distinct().joinToString(" · ")
                val option = TrackOption(groupIndex, index, label, detail, group.isTrackSelected(index))
                when (group.type) {
                    C.TRACK_TYPE_AUDIO -> audio.add(option)
                    C.TRACK_TYPE_TEXT -> {
                        text.add(option)
                        if (option.selected) textSelected = true
                    }
                }
            }
        }
        _state.update {
            it.copy(
                audioTracks = audio,
                textTracks = text,
                textDisabled = !textSelected,
                hasVideo = hasVideo
            )
        }
    }

    private fun friendlyError(error: PlaybackException): String = when (error.errorCode) {
        PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND -> "文件不存在或已被移动"
        PlaybackException.ERROR_CODE_IO_NO_PERMISSION -> "没有读取权限，请检查共享目录设置"
        PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED -> "网络连接失败，请检查 NAS 是否在线"
        PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT -> "连接超时，请检查网络"
        PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS -> "服务器返回异常状态"
        PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED,
        PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED ->
            "不支持的封装格式（如 AVI/RMVB），建议使用 MKV/MP4 或先转码"
        PlaybackException.ERROR_CODE_DECODER_INIT_FAILED -> "解码器初始化失败，可能是编码不被支持"
        PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED,
        PlaybackException.ERROR_CODE_DECODING_FAILED -> "音视频编码不受支持（如 DTS 音频），可尝试切换音轨"
        else -> error.message ?: "播放失败"
    }

    private fun typeLabelOf(mime: String?): String? = when {
        mime == null -> null
        mime.contains("subrip", true) -> "SRT 外挂字幕"
        mime.contains("ssa", true) -> "ASS/SSA 字幕"
        mime.contains("vtt", true) -> "VTT 字幕"
        mime.contains("cea", true) -> "内嵌字幕"
        mime.contains("pgs", true) -> "PGS 图形字幕"
        mime.contains("media3-cues", true) -> null
        mime.startsWith("audio/") -> mime.removePrefix("audio/").uppercase()
        mime.startsWith("video/") -> mime.removePrefix("video/").uppercase()
        else -> null
    }

    private fun languageOf(name: String): String {
        val lower = name.lowercase()
        return when {
            lower.contains("chs") || lower.contains("sc") || lower.contains("chi") || lower.contains("zh-cn") -> "zh-CN"
            lower.contains("cht") || lower.contains("tc") || lower.contains("zh-tw") -> "zh-TW"
            lower.contains("eng") || lower.contains("en.") -> "en"
            lower.contains("jpn") || lower.contains("jp") -> "ja"
            lower.contains("kor") || lower.contains("kr") -> "ko"
            else -> "und"
        }
    }

    private fun prettyFolder(folder: String): String = Paths.name(folder).let { if (it == "/") "根目录" else it }

    private fun folderLabel(folder: String, count: Int): String = "${prettyFolder(folder)} · $count 个媒体"

    /** 自然排序：第2集排在第10集前面 */
    private fun naturalKey(name: String): String {
        val builder = StringBuilder()
        var i = 0
        while (i < name.length) {
            val ch = name[i]
            if (ch.isDigit()) {
                var j = i
                while (j < name.length && name[j].isDigit()) j++
                builder.append(name.substring(i, j).padStart(6, '0'))
                i = j
            } else {
                builder.append(ch.lowercaseChar())
                i++
            }
        }
        return builder.toString()
    }

    override fun onCleared() {
        tickerJob?.cancel()
        loopJob?.cancel()
        runCatching { saveProgress() }
        runCatching { player.release() }
        super.onCleared()
    }

    private companion object {
        /** A、B 两点至少间隔 1 秒才认为是一次有效标记 */
        const val MIN_AB_SPAN_MS = 1_000L
    }
}
