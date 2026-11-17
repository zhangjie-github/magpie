package com.nasplayer.remote

import com.nasplayer.data.Protocol
import com.nasplayer.data.RemoteEntry
import com.nasplayer.data.ServerConfig
import com.nasplayer.util.Paths
import jcifs.CIFSContext
import jcifs.config.PropertyConfiguration
import jcifs.context.BaseContext
import jcifs.smb.NtlmPasswordAuthenticator
import jcifs.smb.SmbAuthException
import jcifs.smb.SmbException
import jcifs.smb.SmbFile
import jcifs.smb.SmbRandomAccessFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Properties

/**
 * SMB2 / SMB3 客户端（基于 jcifs-ng）。
 * 直接使用随机访问句柄，因此大文件拖动进度条无需重新下载。
 */
class SmbRemoteClient(override val config: ServerConfig) : RemoteClient {

    private val context: CIFSContext = createContext()

    private fun createContext(): CIFSContext {
        val props = Properties().apply {
            setProperty("jcifs.smb.client.enableSMB2", "true")
            setProperty("jcifs.smb.client.minVersion", "SMB202")
            setProperty("jcifs.smb.client.maxVersion", "SMB311")
            setProperty("jcifs.smb.client.connTimeout", "15000")
            setProperty("jcifs.smb.client.responseTimeout", "60000")
            setProperty("jcifs.smb.client.soTimeout", "180000")
            setProperty("jcifs.smb.client.sessionTimeout", "1800000")
            setProperty("jcifs.smb.client.dfs.disabled", "true")
            setProperty("jcifs.resolveOrder", "DNS")
            setProperty("jcifs.netbios.cachePolicy", "120")
        }
        val base = BaseContext(PropertyConfiguration(props))
        return if (config.anonymous || config.username.isBlank()) {
            base.withAnonymousCredentials()
        } else {
            val domain = config.domain.trim().ifBlank { null }
            base.withCredentials(NtlmPasswordAuthenticator(domain, config.username, config.password))
        }
    }

    private fun smbFile(path: String): SmbFile {
        val full = remotePath(path)
        val safe = if (full == "/") "/" else full
        return SmbFile("smb://${config.host}$safe", context)
    }

    override suspend fun list(path: String): List<RemoteEntry> = withContext(Dispatchers.IO) {
        val dir = try {
            smbFile(path)
        } catch (t: Throwable) {
            throw t.toRemote("无法打开目录")
        }
        val children: Array<SmbFile> = try {
            dir.listFiles()
        } catch (t: Throwable) {
            throw mapError(t)
        }
        children.mapNotNull { child ->
            val rawName = child.name ?: return@mapNotNull null
            val name = rawName.trimEnd('/').substringAfterLast('/')
            if (name.isBlank() || name == "." || name == "..") return@mapNotNull null
            val isDir = runCatching { child.isDirectory }.getOrDefault(false)
            val size = if (isDir) 0L else runCatching { child.length() }.getOrDefault(0L)
            val modified = runCatching { child.lastModified() * 1000L }.getOrDefault(0L)
            RemoteEntry(
                name = name,
                path = Paths.join(path, name),
                isDirectory = isDir,
                size = size,
                modified = modified
            )
        }.sortedBy { it.name.lowercase() }
    }

    override suspend fun test() = withContext(Dispatchers.IO) {
        try {
            val target = smbFile("/")
            if (!target.exists()) throw RemoteException("目录不存在：${config.normalizedRoot}")
            // 触发一次真实 IO，确保鉴权与共享访问都正常
            target.listFiles()
        } catch (t: Throwable) {
            throw mapError(t)
        }
        Unit
    }

    override fun openRandom(path: String): RemoteRandomAccess {
        val file = try {
            smbFile(path)
        } catch (t: Throwable) {
            throw t.toRemote("无法打开文件")
        }
        val raf = try {
            SmbRandomAccessFile(file, "r")
        } catch (t: Throwable) {
            throw t.toRemote("无法读取文件")
        }
        return object : RemoteRandomAccess {
            override val length: Long
                get() = runCatching { raf.length() }.getOrDefault(0L)

            override fun seek(position: Long) = raf.seek(position)

            override fun read(buffer: ByteArray, offset: Int, length: Int): Int =
                raf.read(buffer, offset, length)

            override fun close() {
                runCatching { raf.close() }
            }
        }
    }

    private fun mapError(t: Throwable): RemoteException {
        if (t is SmbAuthException) {
            return RemoteException("认证失败：请检查用户名、密码与域（SMB 共享也需开启相应权限）", t)
        }
        if (t is SmbException) {
            val text = t.message ?: ""
            return when {
                text.contains("logon", true) || text.contains("password", true) ->
                    RemoteException("认证失败：用户名或密码错误", t)
                text.contains("network name", true) || text.contains("not found", true) ->
                    RemoteException("共享目录不存在，请检查共享名（如 media、video）", t)
                text.contains("access is denied", true) || text.contains("Access denied", true) ->
                    RemoteException("没有访问权限，请检查共享目录权限设置", t)
                else -> RemoteException(text.ifBlank { "SMB 操作失败" }, t)
            }
        }
        return t.toRemote("SMB 操作失败")
    }

    override fun close() {
        runCatching { context.close() }
    }

    companion object {
        fun defaultPort() = Protocol.SMB.defaultPort
    }
}
