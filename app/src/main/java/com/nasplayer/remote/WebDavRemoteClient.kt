package com.nasplayer.remote

import android.util.Xml
import com.nasplayer.data.RemoteEntry
import com.nasplayer.data.ServerConfig
import com.nasplayer.util.Paths
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Credentials
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.xmlpull.v1.XmlPullParser
import java.io.InputStream
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * WebDAV 客户端：PROPFIND 列举目录，HTTP Range 实现随机读取。
 * 兼容群晖 / 坚果云 / Nextcloud / Alist 等标准 WebDAV 服务。
 */
class WebDavRemoteClient(override val config: ServerConfig) : RemoteClient {

    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(90, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    private val authHeader: String? =
        if (config.hasCredentials) Credentials.basic(config.username, config.password, Charsets.UTF_8) else null

    private fun urlFor(path: String): HttpUrl {
        val scheme = if (config.secure) "https" else "http"
        val base = "$scheme://${config.host}:${config.effectivePort}"
        val full = remotePath(path)
        val encoded = if (full == "/") "/" else Paths.encode(full)
        return (base + encoded).toHttpUrlOrNull() ?: throw RemoteException("WebDAV 地址无效：$base")
    }

    private fun Request.Builder.auth(): Request.Builder =
        apply { authHeader?.let { header("Authorization", it) } }

    override suspend fun list(path: String): List<RemoteEntry> = withContext(Dispatchers.IO) {
        val url = urlFor(path)
        val body = PROPFIND_BODY.toRequestBody("application/xml; charset=utf-8".toMediaType())
        val request = Request.Builder()
            .url(url)
            .method("PROPFIND", body)
            .header("Depth", "1")
            .auth()
            .build()
        try {
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) throw httpError(response)
                val stream = response.body?.byteStream() ?: throw RemoteException("服务器返回空响应")
                parseMultiStatus(stream, path)
            }
        } catch (t: Throwable) {
            throw t.toRemote("WebDAV 目录读取失败")
        }
    }

    override suspend fun test() = withContext(Dispatchers.IO) {
        val url = urlFor("/")
        val body = PROPFIND_BODY.toRequestBody("application/xml; charset=utf-8".toMediaType())
        val request = Request.Builder()
            .url(url)
            .method("PROPFIND", body)
            .header("Depth", "0")
            .auth()
            .build()
        try {
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) throw httpError(response)
                response.body?.close()
            }
        } catch (t: Throwable) {
            throw t.toRemote("WebDAV 连接失败")
        }
        Unit
    }

    override fun openRandom(path: String): RemoteRandomAccess {
        val url = urlFor(path)
        val total = probeLength(url)
        return WebDavRandomAccess(url, total)
    }

    private fun probeLength(url: HttpUrl): Long {
        val request = Request.Builder()
            .url(url)
            .header("Range", "bytes=0-0")
            .auth()
            .get()
            .build()
        return try {
            client.newCall(request).execute().use { response ->
                val total = response.header("Content-Range")?.substringAfterLast('/')?.trim()?.toLongOrNull()
                    ?: response.header("Content-Length")?.toLongOrNull()
                    ?: -1L
                response.body?.close()
                total
            }
        } catch (t: Throwable) {
            -1L
        }
    }

    private fun parseMultiStatus(input: InputStream, currentPath: String): List<RemoteEntry> {
        val parser = Xml.newPullParser()
        parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, true)
        parser.setInput(input, null)

        val result = mutableListOf<RemoteEntry>()
        var inResponse = false
        var href: String? = null
        var isCollection = false
        var size = -1L
        var modified = 0L
        var currentTag = ""
        var event = parser.next()
        while (event != XmlPullParser.END_DOCUMENT) {
            when (event) {
                XmlPullParser.START_TAG -> {
                    currentTag = parser.name.lowercase()
                    when (currentTag) {
                        "response" -> {
                            inResponse = true
                            href = null
                            isCollection = false
                            size = -1L
                            modified = 0L
                        }
                        "collection" -> if (inResponse) isCollection = true
                    }
                }
                XmlPullParser.TEXT -> {
                    val text = parser.text?.trim().orEmpty()
                    if (inResponse && text.isNotEmpty()) {
                        when (currentTag) {
                            "href" -> href = text
                            "getcontentlength" -> size = text.toLongOrNull() ?: -1L
                            "getlastmodified" -> modified = parseHttpDate(text)
                        }
                    }
                }
                XmlPullParser.END_TAG -> {
                    if (parser.name.equals("response", true) && inResponse) {
                        val entryHref = href
                        if (!entryHref.isNullOrBlank()) {
                            val entryPath = hrefToInternalPath(entryHref)
                            val normalized = Paths.normalize(entryPath)
                            if (normalized != Paths.normalize(currentPath)) {
                                val name = normalized.trimEnd('/').substringAfterLast('/')
                                if (name.isNotBlank()) {
                                    result.add(
                                        RemoteEntry(
                                            name = name,
                                            path = normalized,
                                            isDirectory = isCollection,
                                            size = if (isCollection) 0L else size,
                                            modified = modified
                                        )
                                    )
                                }
                            }
                        }
                        inResponse = false
                    }
                }
            }
            event = parser.next()
        }
        return result.sortedBy { it.name.lowercase() }
    }

    private fun hrefToInternalPath(href: String): String {
        val raw = try {
            java.net.URI(href).path ?: href
        } catch (e: Exception) {
            href
        }
        val root = config.normalizedRoot
        val withoutRoot = when {
            root != "/" && raw.startsWith(root) -> raw.removePrefix(root).ifBlank { "/" }
            else -> raw
        }
        return Paths.normalize(withoutRoot)
    }

    private fun parseHttpDate(text: String): Long {
        val patterns = arrayOf(
            "EEE, dd MMM yyyy HH:mm:ss zzz",
            "EEE, dd MMM yyyy HH:mm:ss Z"
        )
        for (pattern in patterns) {
            runCatching {
                return SimpleDateFormat(pattern, Locale.US).parse(text)?.time ?: 0L
            }
        }
        return 0L
    }

    private fun httpError(response: Response): RemoteException {
        val message = when (response.code) {
            401 -> "认证失败：请检查用户名与密码"
            403 -> "没有访问权限"
            404 -> "路径不存在，请检查根路径设置"
            405 -> "服务器未启用 WebDAV（或路径不正确）"
            502, 503 -> "服务暂时不可用（${response.code}）"
            else -> "服务器返回 ${response.code} ${response.message}"
        }
        return RemoteException(message)
    }

    private inner class WebDavRandomAccess(
        private val url: HttpUrl,
        private val total: Long
    ) : RemoteRandomAccess {

        private var response: Response? = null
        private var stream: InputStream? = null
        private var position = 0L

        override val length: Long get() = total

        override fun seek(position: Long) {
            if (position == this.position && stream != null) return
            this.position = position
            closeStream()
        }

        private fun ensureStream() {
            if (stream != null) return
            val request = Request.Builder()
                .url(url)
                .header("Range", "bytes=$position-")
                .auth()
                .get()
                .build()
            val resp = try {
                client.newCall(request).execute()
            } catch (t: Throwable) {
                throw t.toRemote("WebDAV 读取失败")
            }
            if (!resp.isSuccessful) {
                resp.close()
                throw httpError(resp)
            }
            val body = resp.body ?: run {
                resp.close()
                throw RemoteException("服务器返回空响应")
            }
            val input = body.byteStream()
            if (resp.code != 206 && position > 0) {
                // 服务器忽略了 Range，手动跳过
                var toSkip = position
                val buffer = ByteArray(64 * 1024)
                while (toSkip > 0) {
                    val read = input.read(buffer, 0, minOf(buffer.size.toLong(), toSkip).toInt())
                    if (read <= 0) break
                    toSkip -= read
                }
            }
            response = resp
            stream = input
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            ensureStream()
            val input = stream ?: return -1
            val read = input.read(buffer, offset, length)
            if (read > 0) position += read
            return read
        }

        private fun closeStream() {
            runCatching { stream?.close() }
            runCatching { response?.close() }
            stream = null
            response = null
        }

        override fun close() = closeStream()
    }

    override fun close() {
        runCatching { client.dispatcher.executorService.shutdown() }
        runCatching { client.connectionPool.evictAll() }
    }

    private companion object {
        const val PROPFIND_BODY = """<?xml version="1.0" encoding="utf-8"?>
<d:propfind xmlns:d="DAV:">
  <d:prop>
    <d:displayname/>
    <d:getcontentlength/>
    <d:getlastmodified/>
    <d:resourcetype/>
  </d:prop>
</d:propfind>"""
    }
}
