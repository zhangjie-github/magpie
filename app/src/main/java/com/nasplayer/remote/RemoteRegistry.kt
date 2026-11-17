package com.nasplayer.remote

import com.nasplayer.data.ServerConfig
import java.util.concurrent.ConcurrentHashMap

/**
 * 全局客户端缓存：同一个服务器复用一条 SMB/SSH 会话，
 * 播放器数据源与文件浏览共用，避免反复握手。
 */
object RemoteRegistry {

    private val clients = ConcurrentHashMap<String, RemoteClient>()
    private val configs = ConcurrentHashMap<String, ServerConfig>()

    fun sync(servers: List<ServerConfig>) {
        val validIds = servers.map { it.id }.toSet()
        servers.forEach { configs[it.id] = it }

        val removedConfigs = configs.keys.filterNot { it in validIds }
        removedConfigs.forEach { id ->
            configs.remove(id)
            clients.remove(id)?.let { runCatching { it.close() } }
        }
        // 配置变化（例如改密码）时重建连接
        servers.forEach { server ->
            val cached = clients[server.id] ?: return@forEach
            if (cached.config != server) {
                clients.remove(server.id)?.let { runCatching { it.close() } }
            }
        }
    }

    fun config(serverId: String): ServerConfig? = configs[serverId]

    fun client(serverId: String): RemoteClient {
        clients[serverId]?.let { return it }
        val config = configs[serverId] ?: throw RemoteException("服务器配置不存在，请返回重新进入")
        val created = create(config)
        val previous = clients.putIfAbsent(serverId, created)
        if (previous != null) {
            runCatching { created.close() }
            return previous
        }
        return created
    }

    fun invalidate(serverId: String) {
        clients.remove(serverId)?.let { runCatching { it.close() } }
    }

    /** 临时客户端：用于「测试连接」，不进入缓存 */
    fun ephemeral(config: ServerConfig): RemoteClient = create(config)

    fun closeAll() {
        clients.values.forEach { runCatching { it.close() } }
        clients.clear()
    }

    private fun create(config: ServerConfig): RemoteClient {
        return try {
            when (config.protocol) {
                com.nasplayer.data.Protocol.SMB -> SmbRemoteClient(config)
                com.nasplayer.data.Protocol.WEBDAV -> WebDavRemoteClient(config)
                com.nasplayer.data.Protocol.FTP -> FtpRemoteClient(config)
                com.nasplayer.data.Protocol.SFTP -> SftpRemoteClient(config)
            }
        } catch (t: Throwable) {
            android.util.Log.e("Magpie", "初始化 ${config.protocol.label} 客户端失败 host=${config.host}:${config.effectivePort}", t)
            throw RemoteException("初始化 ${config.protocol.label} 客户端失败：${t.describe()}", t)
        }
    }
}
