package com.nasplayer.util

/** 文件类型识别与 ExoPlayer 可播放性判断 */
object MediaTypes {

    val VIDEO = setOf(
        "mp4", "m4v", "mkv", "webm", "mov", "ts", "m2ts", "mts", "flv", "mpg", "mpeg",
        "avi", "wmv", "rmvb", "rm", "3gp", "ogv", "vob", "asf", "divx", "f4v"
    )

    val AUDIO = setOf(
        "mp3", "flac", "wav", "aac", "m4a", "ogg", "oga", "opus", "wma", "ape", "alac", "dsf", "dff", "mka"
    )

    val IMAGE = setOf("jpg", "jpeg", "png", "gif", "webp", "bmp", "heic", "heif", "avif", "tiff", "tif")

    val SUBTITLE = setOf("srt", "ass", "ssa", "vtt", "sub", "smi")

    private val PLAYABLE_VIDEO = setOf(
        "mp4", "m4v", "mkv", "webm", "mov", "ts", "m2ts", "mts", "flv", "mpg", "mpeg", "3gp", "ogv", "mka", "m4a"
    )

    private val MIME = mapOf(
        "mp4" to "video/mp4", "m4v" to "video/mp4", "mkv" to "video/x-matroska",
        "webm" to "video/webm", "mov" to "video/quicktime", "ts" to "video/mp2t",
        "m2ts" to "video/mp2t", "mts" to "video/mp2t", "flv" to "video/x-flv",
        "mpg" to "video/mpeg", "mpeg" to "video/mpeg", "3gp" to "video/3gpp",
        "ogv" to "video/ogg", "avi" to "video/avi", "wmv" to "video/x-ms-wmv",
        "rmvb" to "video/vnd.rn-realvideo", "mp3" to "audio/mpeg", "flac" to "audio/flac",
        "wav" to "audio/wav", "aac" to "audio/aac", "m4a" to "audio/mp4",
        "ogg" to "audio/ogg", "oga" to "audio/ogg", "opus" to "audio/opus"
    )

    fun extensionOf(name: String): String = name.substringAfterLast('.', "").lowercase()

    fun isVideo(name: String) = extensionOf(name) in VIDEO
    fun isAudio(name: String) = extensionOf(name) in AUDIO
    fun isImage(name: String) = extensionOf(name) in IMAGE
    fun isSubtitle(name: String) = extensionOf(name) in SUBTITLE
    fun isPlayable(name: String) = isVideo(name) || isAudio(name)

    /** ExoPlayer 原生可解码的容器 */
    fun isLikelySupported(name: String) = extensionOf(name) in PLAYABLE_VIDEO

    fun mimeTypeOf(name: String): String? = MIME[extensionOf(name)]

    fun subtitleMime(name: String): String? = when (extensionOf(name)) {
        "srt", "sub", "smi" -> "application/x-subrip"
        "ass", "ssa" -> "text/x-ssa"
        "vtt" -> "text/vtt"
        else -> null
    }

    /** 同名外挂字幕的匹配键（去掉语言后缀，如 movie.chs.srt -> movie） */
    fun subtitleBaseKey(name: String): String {
        val withoutExt = name.substringBeforeLast('.', name)
        val segments = withoutExt.split('.')
        if (segments.size <= 1) return withoutExt.lowercase()
        val last = segments.last().lowercase()
        val langLike = last.length <= 4 && last.all { it.isLetterOrDigit() } &&
            last !in setOf("1080p", "720p", "4k", "hdr")
        return (if (langLike) segments.dropLast(1) else segments).joinToString(".").lowercase()
    }
}
