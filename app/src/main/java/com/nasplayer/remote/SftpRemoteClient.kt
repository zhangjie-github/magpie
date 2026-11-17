package com.nasplayer.remote

import com.nasplayer.data.RemoteEntry
import com.nasplayer.data.ServerConfig
import com.nasplayer.util.Paths
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import net.schmizz.sshj.SSHClient
import net.schmizz.sshj.sftp.SFTPClient
import net.schmizz.sshj.transport.verification.PromiscuousVerifier

/**
 * SFTP 客户端：利用 RemoteFile.read(offset) 实现真正的随机读取，
 * 拖动进度条不会重新传输整个文件。
 */
class SftpRemoteClient(override val config: ServerConfig) : RemoteClient {

    private val ssh = SSHClient()
    private val lock = Any()
    private var sftp: SFTPClient? = null

    private fun client(): SFTPClient = synchronized(lock) {
        sftp?.let { return it }
        try {
            ssh.addHostKeyVerifier(PromiscuousVerifier())
            ssh.connect(config.host, config.effectivePort)
            if (config.username.isBlank()) throw RemoteException("SFTP 需要用户名")
            ssh.authPassword(config.username, config.password)
            val created = ssh.newSFTPClient()
            sftp = created
            created
        } catch (t: Throwable) {
            runCatching { ssh.disconnect() }
            throw t.toRemote("SFTP 连接失败")
        }
    }

    override suspend fun list(path: String): List<RemoteEntry> = withContext(Dispatchers.IO) {
        val target = remotePath(path)
        val items = try {
            client().ls(target)
        } catch (t: Throwable) {
            throw t.toRemote("SFTP 目录读取失败")
        }
        items.mapNotNull { info ->
            val name = info.name ?: return@mapNotNull null
            if (name.isBlank() || name == "." || name == "..") return@mapNotNull null
            RemoteEntry(
                name = name,
                path = Paths.join(path, name),
                isDirectory = info.isDirectory,
                size = if (info.isDirectory) 0L else info.attributes.size,
                modified = info.attributes.mtime * 1000L
            )
        }.sortedBy { it.name.lowercase() }
    }

    override suspend fun test() = withContext(Dispatchers.IO) {
        try {
            client().stat(remotePath("/"))
        } catch (t: Throwable) {
            throw t.toRemote("SFTP 连接失败")
        }
        Unit
    }

    override fun openRandom(path: String): RemoteRandomAccess {
        val remote = remotePath(path)
        val file = try {
            client().open(remote)
        } catch (t: Throwable) {
            throw t.toRemote("无法打开文件")
        }
        val total = runCatching { file.length() }.getOrDefault(-1L)
        return object : RemoteRandomAccess {
            private var position = 0L
            private var closed = false

            override val length: Long get() = total

            override fun seek(position: Long) {
                this.position = position
            }

            override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                if (closed) return -1
                val read = file.read(position, buffer, offset, length)
                if (read > 0) position += read
                return read
            }

            override fun close() {
                closed = true
                runCatching { file.close() }
            }
        }
    }

    override fun close() {
        synchronized(lock) {
            runCatching { sftp?.close() }
            runCatching { ssh.disconnect() }
            sftp = null
        }
    }
}
