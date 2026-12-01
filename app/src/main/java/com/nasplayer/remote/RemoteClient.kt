package com.nasplayer.remote

import com.nasplayer.data.RemoteEntry
import com.nasplayer.data.ServerConfig
import com.nasplayer.util.Paths
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.Closeable

/** 远端文件的随机读取句柄，播放器 seek 依赖它 */
interface RemoteRandomAccess : Closeable {
    val length: Long
    fun seek(position: Long)
    fun read(buffer: ByteArray, offset: Int, length: Int): Int
}

/** 统一的 NAS 客户端抽象 */
interface RemoteClient : Closeable {

    val config: ServerConfig

    /** 列举目录，path 为内部路径（以 / 开头，相对于服务器根路径） */
    suspend fun list(path: String): List<RemoteEntry>

    /** 连通性与鉴权校验，失败抛出 RemoteException */
    suspend fun test()

    /** 打开随机读取句柄（阻塞调用，请在 IO 线程使用） */
    fun openRandom(path: String): RemoteRandomAccess

    suspend fun readAll(path: String, limit: Long = 32L * 1024 * 1024): ByteArray =
        withContext(Dispatchers.IO) {
            openRandom(path).use { source ->
                val knownLength = source.length
                val cap = when {
                    knownLength in 1..limit -> knownLength
                    else -> limit
                }
                val output = ByteArrayOutputStream(cap.coerceAtMost(8L * 1024 * 1024).toInt())
                // 一次多取一些：SMB/FTP/SFTP 每次 read 都是一次网络往返，
                // 8KB 的小块读一张 10MB 照片要上千次，改成 256KB 后降到几十次
                val buffer = ByteArray(256 * 1024)
                var remaining = cap
                while (remaining > 0) {
                    val read = source.read(buffer, 0, minOf(buffer.size.toLong(), remaining).toInt())
                    if (read <= 0) break
                    output.write(buffer, 0, read)
                    remaining -= read
                }
                output.toByteArray()
            }
        }

    /** 内部路径 -> 服务器上的真实路径（拼接根路径） */
    fun remotePath(path: String): String {
        val root = config.normalizedRoot
        return if (root == "/") Paths.normalize(path) else Paths.join(root, path)
    }
}

class RemoteException(message: String, cause: Throwable? = null) : java.io.IOException(message, cause)

internal fun Throwable.toRemote(fallback: String): RemoteException {
    if (this is RemoteException) return this
    val text = when (this) {
        is java.net.UnknownHostException -> "无法解析主机地址，请检查地址是否正确"
        is java.net.ConnectException -> "无法连接到服务器，请检查地址、端口与网络"
        is java.net.SocketTimeoutException -> "连接超时，请检查网络或服务端口"
        is java.net.NoRouteToHostException -> "网络不可达，请检查是否在同一局域网"
        is java.net.SocketException -> "连接被中断：${message ?: "网络异常"}"
        is javax.net.ssl.SSLException -> "HTTPS 证书或加密握手失败"
        else -> message ?: fallback
    }
    return RemoteException(text, this)
}

/**
 * 生成带异常类型的可读描述。
 * 某些异常（如 ExceptionInInitializerError / NoClassDefFoundError）message 为空，
 * 只显示兜底文案会丢失排查线索。
 */
fun Throwable.describe(): String {
    val own = message?.takeIf { it.isNotBlank() }
    val root = cause
    val rootText = root?.let { c ->
        "${c.javaClass.simpleName}${c.message?.takeIf { it.isNotBlank() }?.let { m -> ": $m" } ?: ""}"
    }
    return when {
        own != null && rootText != null -> "${javaClass.simpleName}: $own ← $rootText"
        own != null -> "${javaClass.simpleName}: $own"
        rootText != null -> "${javaClass.simpleName} ← $rootText"
        else -> javaClass.simpleName
    }
}
