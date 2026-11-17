package com.nasplayer.remote

import com.nasplayer.data.RemoteEntry
import com.nasplayer.data.ServerConfig
import com.nasplayer.util.Paths
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.apache.commons.net.ftp.FTP
import org.apache.commons.net.ftp.FTPClient
import org.apache.commons.net.ftp.FTPFile
import java.io.InputStream

/**
 * FTP 客户端：目录列举 + 基于 REST 断点偏移的随机读取。
 */
class FtpRemoteClient(override val config: ServerConfig) : RemoteClient {

    private val lock = Any()
    private var connection: FTPClient? = null

    private fun connectClient(): FTPClient {
        val client = FTPClient()
        client.connectTimeout = 15000
        client.defaultTimeout = 30000
        client.setControlEncoding("UTF-8")
        client.setAutodetectUTF8(true)
        try {
            client.connect(config.host, config.effectivePort)
            val ok = if (config.anonymous || config.username.isBlank()) {
                client.login("anonymous", "anonymous@")
            } else {
                client.login(config.username, config.password)
            }
            if (!ok) throw RemoteException("FTP 登录失败：账号或密码错误")
            client.enterLocalPassiveMode()
            client.setFileType(FTP.BINARY_FILE_TYPE)
        } catch (t: Throwable) {
            runCatching { client.disconnect() }
            throw t.toRemote("FTP 连接失败")
        }
        return client
    }

    private fun shared(): FTPClient = synchronized(lock) {
        val existing = connection
        if (existing != null && existing.isConnected) return existing
        val created = connectClient()
        connection = created
        created
    }

    private fun listBlocking(path: String): List<RemoteEntry> {
        val client = shared()
        val target = remotePath(path)
        val files: Array<FTPFile> = try {
            client.listFiles(target) ?: throw RemoteException("目录不存在：$target")
        } catch (t: Throwable) {
            throw t.toRemote("FTP 目录读取失败")
        }
        return files.mapNotNull { file ->
            val name = file.name?.trimEnd('/')?.substringAfterLast('/') ?: return@mapNotNull null
            if (name.isBlank() || name == "." || name == "..") return@mapNotNull null
            RemoteEntry(
                name = name,
                path = Paths.join(path, name),
                isDirectory = file.isDirectory,
                size = if (file.isDirectory) 0L else file.size,
                modified = runCatching { file.timestamp?.timeInMillis ?: 0L }.getOrDefault(0L)
            )
        }.sortedBy { it.name.lowercase() }
    }

    override suspend fun list(path: String): List<RemoteEntry> = withContext(Dispatchers.IO) {
        listBlocking(path)
    }

    override suspend fun test() = withContext(Dispatchers.IO) {
        try {
            val client = shared()
            val ok = client.changeWorkingDirectory(remotePath("/"))
            if (!ok) throw RemoteException("无法进入目录：${config.normalizedRoot}")
        } catch (t: Throwable) {
            throw t.toRemote("FTP 连接失败")
        }
        Unit
    }

    override fun openRandom(path: String): RemoteRandomAccess {
        val parent = Paths.parent(path) ?: "/"
        val size = runCatching {
            listBlocking(parent).firstOrNull { it.name == Paths.name(path) }?.size ?: -1L
        }.getOrDefault(-1L)
        return FtpRandomAccess(remotePath(path), size)
    }

    private inner class FtpRandomAccess(
        private val target: String,
        override val length: Long
    ) : RemoteRandomAccess {

        private var client: FTPClient? = null
        private var stream: InputStream? = null
        private var position = 0L

        override fun seek(position: Long) {
            if (position != this.position) {
                this.position = position
                release()
            }
        }

        private fun ensureStream() {
            if (stream != null) return
            val ftp = connectClient()
            try {
                ftp.setRestartOffset(position)
                val input = ftp.retrieveFileStream(target)
                    ?: throw RemoteException("无法读取文件，请检查路径与权限")
                client = ftp
                stream = input
            } catch (t: Throwable) {
                runCatching { ftp.disconnect() }
                throw t.toRemote("FTP 读取失败")
            }
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            ensureStream()
            val input = stream ?: return -1
            val read = input.read(buffer, offset, length)
            if (read > 0) position += read
            return read
        }

        private fun release() {
            val ftp = client
            runCatching { stream?.close() }
            if (ftp != null) {
                runCatching { ftp.completePendingCommand() }
                runCatching { ftp.logout() }
                runCatching { ftp.disconnect() }
            }
            stream = null
            client = null
        }

        override fun close() = release()
    }

    override fun close() {
        synchronized(lock) {
            connection?.let { ftp ->
                runCatching { ftp.logout() }
                runCatching { ftp.disconnect() }
            }
            connection = null
        }
    }
}
