package com.nasplayer.remote

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import com.nasplayer.data.Protocol
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume

/** 局域网中发现的一个文件服务 */
data class DiscoveredServer(
    val name: String,
    val host: String,
    val port: Int,
    val protocol: Protocol,
    val secure: Boolean = false
) {
    val key: String get() = "${protocol.name}|$host|$port"
}

/**
 * 局域网文件服务器扫描：
 * 1. mDNS（Bonjour）监听 SMB / WebDAV / FTP / SFTP 广播；
 * 2. 对当前 IPv4 网段并发探测 445 / 21 / 22，并识别 80 端口上的 WebDAV。
 *
 * 结果通过 Flow 增量返回，mDNS 通常先于端口扫描出结果。
 */
class LanScanner(context: Context) {

    private val appContext = context.applicationContext

    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(PROBE_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        .readTimeout(PROBE_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        .callTimeout(PROBE_TIMEOUT_MS + 600, TimeUnit.MILLISECONDS)
        .retryOnConnectionFailure(false)
        .build()

    sealed interface Event {
        data class Status(val text: String, val done: Boolean = false) : Event
        data class Found(val server: DiscoveredServer) : Event
    }

    fun scan(): Flow<Event> = channelFlow {
        val seen = ConcurrentHashMap.newKeySet<String>()
        fun publish(server: DiscoveredServer) {
            if (seen.add(server.key)) trySend(Event.Found(server))
        }

        val mdnsJob = launch { discoverMdns(::publish) }
        try {
            delay(500)
            val subnet = localSubnet()
            if (subnet == null) {
                trySend(Event.Status("未获取到局域网网段，请确认手机已连接 Wi-Fi 或网线", done = true))
            } else {
                trySend(Event.Status("正在扫描 ${subnet.label}，同时监听 mDNS 广播…"))
                scanSubnet(subnet, ::publish)
                trySend(
                    Event.Status(
                        if (seen.isEmpty()) "扫描完成，未发现文件服务器" else "扫描完成，发现 ${seen.size} 个服务",
                        done = true
                    )
                )
            }
        } finally {
            mdnsJob.cancelAndJoin()
        }
    }.flowOn(Dispatchers.IO)

    fun close() {
        runCatching { httpClient.dispatcher.executorService.shutdown() }
        runCatching { httpClient.connectionPool.evictAll() }
    }

    // ---------------------------------------------------------------- mDNS

    private suspend fun discoverMdns(onFound: (DiscoveredServer) -> Unit) = coroutineScope {
        val nsd = appContext.getSystemService(Context.NSD_SERVICE) as? NsdManager ?: return@coroutineScope
        val scope = this
        val resolveMutex = Mutex()
        withMulticastLock {
            val listeners = mutableListOf<NsdManager.DiscoveryListener>()
            try {
                MDNS_SERVICES.forEach { (type, protocol) ->
                    val listener = object : NsdManager.DiscoveryListener {
                        override fun onDiscoveryStarted(serviceType: String) = Unit
                        override fun onDiscoveryStopped(serviceType: String) = Unit

                        override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                            runCatching { nsd.stopServiceDiscovery(this) }
                        }

                        override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) = Unit

                        override fun onServiceLost(service: NsdServiceInfo) = Unit

                        override fun onServiceFound(service: NsdServiceInfo) {
                            scope.launch {
                                resolveMutex.withLock { resolve(nsd, service, protocol, onFound) }
                            }
                        }
                    }
                    listeners += listener
                    runCatching { nsd.discoverServices(type, NsdManager.PROTOCOL_DNS_SD, listener) }
                }
                awaitCancellation()
            } finally {
                listeners.forEach { listener -> runCatching { nsd.stopServiceDiscovery(listener) } }
            }
        }
    }

    private suspend fun resolve(
        nsd: NsdManager,
        service: NsdServiceInfo,
        protocol: Protocol,
        onFound: (DiscoveredServer) -> Unit
    ) {
        suspendCancellableCoroutine { continuation ->
            val listener = object : NsdManager.ResolveListener {
                override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                    if (continuation.isActive) continuation.resume(Unit)
                }

                override fun onServiceResolved(serviceInfo: NsdServiceInfo) {
                    // 应用内各协议只按 IPv4 地址建连，IPv6 link-local 地址直接忽略
                    val host = (serviceInfo.host as? Inet4Address)?.hostAddress
                    val port = serviceInfo.port
                    if (!host.isNullOrBlank() && port in 1..65535) {
                        onFound(
                            DiscoveredServer(
                                name = serviceInfo.serviceName?.takeIf { it.isNotBlank() } ?: host,
                                host = host,
                                port = port,
                                protocol = protocol,
                                secure = protocol == Protocol.WEBDAV && (port == 443 || port == 5006)
                            )
                        )
                    }
                    if (continuation.isActive) continuation.resume(Unit)
                }
            }
            runCatching { nsd.resolveService(service, listener) }
                .onFailure { if (continuation.isActive) continuation.resume(Unit) }
        }
    }

    private suspend fun <T> withMulticastLock(block: suspend () -> T): T {
        val wifi = appContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        val lock = runCatching {
            wifi?.createMulticastLock("magpie-lan-scan")?.apply {
                setReferenceCounted(false)
                acquire()
            }
        }.getOrNull()
        return try {
            block()
        } finally {
            runCatching { lock?.release() }
        }
    }

    // ------------------------------------------------------------ 网段扫描

    private fun localSubnet(): Subnet? {
        val manager = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return null
        val network = manager.activeNetwork ?: return null
        // 只在 Wi-Fi / 有线局域网上扫描，避免把蜂窝网段当作局域网遍历
        val capabilities = manager.getNetworkCapabilities(network) ?: return null
        val onLan = capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
            capabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
        if (!onLan) return null
        val link = manager.getLinkProperties(network) ?: return null
        val linkAddress = link.linkAddresses.firstOrNull { item ->
            val address = item.address
            address is Inet4Address && !address.isLoopbackAddress && !address.isLinkLocalAddress
        } ?: return null

        val address = linkAddress.address as Inet4Address
        val ip = address.address.fold(0) { acc, byte -> (acc shl 8) or (byte.toInt() and 0xFF) }
        // 前缀小于 /24 时只扫本机所在的 /24，避免一次扫描上万个地址
        val prefix = linkAddress.prefixLength.coerceIn(24, 30)
        val mask = -1 shl (32 - prefix)
        val networkInt = ip and mask
        val broadcast = networkInt or mask.inv()
        val self = intToIp(ip)
        val hosts = (1 until (broadcast - networkInt))
            .map { offset -> intToIp(networkInt + offset) }
            .filter { it != self }
        if (hosts.isEmpty()) return null
        return Subnet(hosts, "${intToIp(networkInt)}/$prefix")
    }

    private suspend fun scanSubnet(subnet: Subnet, onFound: (DiscoveredServer) -> Unit) = coroutineScope {
        val gate = Semaphore(SCAN_CONCURRENCY)
        subnet.hosts.forEach { host ->
            PORT_PROBES.forEach { probe ->
                launch {
                    gate.withPermit {
                        val found = if (probe.webDav) {
                            probeWebDav(host)
                        } else {
                            canConnect(host, probe.port)
                        }
                        if (found) {
                            onFound(DiscoveredServer(host, host, probe.port, probe.protocol))
                        }
                    }
                }
            }
        }
    }

    private fun canConnect(host: String, port: Int): Boolean = runCatching {
        Socket().use { socket ->
            socket.connect(InetSocketAddress(host, port), PROBE_TIMEOUT_MS.toInt())
        }
        true
    }.getOrDefault(false)

    /** 用 OPTIONS 探测 WebDAV，避免把路由器/打印机等普通 HTTP 服务误报为 WebDAV */
    private fun probeWebDav(host: String): Boolean = runCatching {
        val request = Request.Builder()
            .url("http://$host/")
            .method("OPTIONS", null)
            .build()
        httpClient.newCall(request).execute().use { response ->
            response.header("DAV") != null ||
                response.header("Allow")?.contains("PROPFIND", ignoreCase = true) == true
        }
    }.getOrDefault(false)

    private fun intToIp(value: Int): String =
        (24 downTo 0 step 8).joinToString(".") { shift -> ((value shr shift) and 0xFF).toString() }

    private data class Subnet(val hosts: List<String>, val label: String)

    private data class PortProbe(val protocol: Protocol, val port: Int, val webDav: Boolean = false)

    private companion object {
        const val PROBE_TIMEOUT_MS = 700L
        const val SCAN_CONCURRENCY = 96

        val MDNS_SERVICES = listOf(
            "_smb._tcp" to Protocol.SMB,
            "_webdav._tcp" to Protocol.WEBDAV,
            "_ftp._tcp" to Protocol.FTP,
            "_sftp-ssh._tcp" to Protocol.SFTP,
            "_ssh._tcp" to Protocol.SFTP
        )

        val PORT_PROBES = listOf(
            PortProbe(Protocol.SMB, 445),
            PortProbe(Protocol.FTP, 21),
            PortProbe(Protocol.SFTP, 22),
            PortProbe(Protocol.WEBDAV, 80, webDav = true)
        )
    }
}
