package com.nasplayer.data

import kotlinx.serialization.Serializable
import java.util.UUID

@Serializable
enum class Protocol(val label: String, val defaultPort: Int) {
    SMB("SMB", 445),
    WEBDAV("WebDAV", 80),
    FTP("FTP", 21),
    SFTP("SFTP", 22);

    val supportsDomain: Boolean get() = this == SMB
    val supportsSecure: Boolean get() = this == WEBDAV
    val supportsAnonymous: Boolean get() = this == FTP || this == WEBDAV
    val hint: String
        get() = when (this) {
            SMB -> "Windows / NAS 共享（SMB2/3）"
            WEBDAV -> "群晖、坚果云、Nextcloud"
            FTP -> "FTP / FTPS 服务器"
            SFTP -> "SSH 文件传输"
        }
}

@Serializable
data class ServerConfig(
    val id: String = UUID.randomUUID().toString(),
    val name: String = "",
    val protocol: Protocol = Protocol.SMB,
    val host: String = "",
    val port: Int = Protocol.SMB.defaultPort,
    /** 服务器上的根路径，例如 SMB 的共享名 "media"、WebDAV 的 "/dav" */
    val rootPath: String = "/",
    val username: String = "",
    val password: String = "",
    val domain: String = "",
    val secure: Boolean = false,
    val anonymous: Boolean = false,
    val lastConnectedAt: Long = 0L
) {
    val effectivePort: Int
        get() = when {
            port > 0 -> port
            protocol == Protocol.WEBDAV -> if (secure) 443 else 80
            else -> protocol.defaultPort
        }

    val hostLabel: String
        get() {
            val default = protocol == Protocol.WEBDAV && secure
            val hidePort = effectivePort == protocol.defaultPort ||
                (default && effectivePort == 443) ||
                (!default && protocol == Protocol.WEBDAV && effectivePort == 80)
            return if (hidePort) host else "$host:$effectivePort"
        }

    val title: String get() = name.ifBlank { host.ifBlank { protocol.label } }

    val hasCredentials: Boolean get() = !anonymous && username.isNotBlank()

    /** 用户输入的共享目录，空路径视为服务器根 */
    val normalizedRoot: String
        get() {
            val trimmed = rootPath.trim()
            if (trimmed.isEmpty() || trimmed == "/") return "/"
            return if (trimmed.startsWith("/")) trimmed else "/$trimmed"
        }
}

@Serializable
enum class ViewMode { LIST, GRID }

@Serializable
enum class SortField(val label: String) {
    NAME("名称"),
    SIZE("大小"),
    DATE("修改时间")
}

@Serializable
enum class FileFilter(val label: String) {
    ALL("全部"),
    VIDEO("视频"),
    AUDIO("音频"),
    IMAGE("图片"),
    FOLDER("文件夹")
}

/** 远端目录条目 */
data class RemoteEntry(
    val name: String,
    val path: String,
    val isDirectory: Boolean,
    val size: Long = 0L,
    val modified: Long = 0L
) {
    val extension: String get() = name.substringAfterLast('.', "").lowercase()
}

@Serializable
data class PlaybackRecord(
    val serverId: String,
    val path: String,
    val name: String,
    val positionMs: Long,
    val durationMs: Long,
    val updatedAt: Long
) {
    val fraction: Float
        get() = if (durationMs <= 0L) 0f else (positionMs.toFloat() / durationMs).coerceIn(0f, 1f)
}

@Serializable
data class AppData(
    val servers: List<ServerConfig> = emptyList(),
    val history: List<PlaybackRecord> = emptyList(),
    val viewMode: ViewMode = ViewMode.LIST,
    val sortField: SortField = SortField.NAME,
    val sortAscending: Boolean = true,
    val autoResume: Boolean = true
)
