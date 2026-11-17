package com.nasplayer.player

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import com.nasplayer.remote.RemoteClient
import com.nasplayer.remote.RemoteException
import com.nasplayer.remote.RemoteRandomAccess
import com.nasplayer.remote.RemoteRegistry
import com.nasplayer.util.Paths
import kotlinx.coroutines.runBlocking
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction

/**
 * nasfs://<serverId>/path/to/file 形式的媒体地址。
 * 播放器数据源据此定位服务器与文件；文本类资源附加 text=1 触发编码转换。
 */
object MediaUris {

    const val SCHEME = "nasfs"
    const val PARAM_TEXT = "text"

    data class Target(val serverId: String, val path: String)

    fun build(serverId: String, path: String, transcodeText: Boolean = false): Uri {
        val builder = Uri.Builder().scheme(SCHEME).authority(serverId)
        Paths.normalize(path).trim('/').split('/').filter { it.isNotEmpty() }.forEach(builder::appendPath)
        if (transcodeText) builder.appendQueryParameter(PARAM_TEXT, "1")
        return builder.build()
    }

    fun decode(uri: Uri): Target {
        val serverId = uri.authority ?: throw RemoteException("媒体地址无效：$uri")
        val path = "/" + uri.pathSegments.joinToString("/")
        return Target(serverId, path)
    }

    fun isTextResource(uri: Uri): Boolean = uri.getQueryParameter(PARAM_TEXT) == "1"
}

/**
 * 把 NAS 随机读取封装为 ExoPlayer 数据源：
 * 支持 seek、按需读取，不会把整个影片缓存到手机。
 */
class RemoteDataSource : BaseDataSource(false) {

    private var random: RemoteRandomAccess? = null
    private var memory: ByteArray? = null
    private var memoryPosition = 0
    private var bytesRemaining = 0L
    private var currentUri: Uri? = null

    override fun open(dataSpec: DataSpec): Long {
        transferInitializing(dataSpec)
        currentUri = dataSpec.uri
        val target = MediaUris.decode(dataSpec.uri)
        val client = RemoteRegistry.client(target.serverId)

        val length = try {
            if (MediaUris.isTextResource(dataSpec.uri)) {
                openText(client, target.path)
            } else {
                openStream(client, target.path, dataSpec)
            }
        } catch (t: Throwable) {
            closeQuietly()
            throw t
        }
        transferStarted(dataSpec)
        return length
    }

    private fun openText(client: RemoteClient, path: String): Long {
        val bytes = runBlocking { client.readAll(path, TEXT_LIMIT) }
        if (bytes.isEmpty()) throw RemoteException("字幕文件为空或无法读取")
        val utf8 = decodeToUtf8(bytes)
        memory = utf8
        memoryPosition = 0
        bytesRemaining = utf8.size.toLong()
        return bytesRemaining
    }

    private fun openStream(client: RemoteClient, path: String, dataSpec: DataSpec): Long {
        val source = client.openRandom(path)
        random = source
        val total = source.length
        source.seek(dataSpec.position)
        bytesRemaining = when {
            dataSpec.length != C.LENGTH_UNSET.toLong() -> dataSpec.length
            total > 0 -> (total - dataSpec.position).coerceAtLeast(0)
            else -> Long.MAX_VALUE
        }
        return if (total > 0) (total - dataSpec.position).coerceAtLeast(0) else C.LENGTH_UNSET.toLong()
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (bytesRemaining <= 0L) return C.RESULT_END_OF_INPUT

        val memoryBytes = memory
        if (memoryBytes != null) {
            if (memoryPosition >= memoryBytes.size) return C.RESULT_END_OF_INPUT
            val count = minOf(length, memoryBytes.size - memoryPosition)
            System.arraycopy(memoryBytes, memoryPosition, buffer, offset, count)
            memoryPosition += count
            bytesRemaining -= count
            bytesTransferred(count)
            return count
        }

        val source = random ?: return C.RESULT_END_OF_INPUT
        val requested = minOf(length.toLong(), bytesRemaining).toInt()
        val read = source.read(buffer, offset, requested)
        if (read == -1) return C.RESULT_END_OF_INPUT
        if (read > 0) {
            bytesRemaining -= read
            bytesTransferred(read)
        }
        return read
    }

    override fun getUri(): Uri? = currentUri

    override fun close() {
        currentUri = null
        memory = null
        memoryPosition = 0
        bytesRemaining = 0
        val source = random
        random = null
        try {
            source?.close()
        } finally {
            transferEnded()
        }
    }

    private fun closeQuietly() {
        runCatching { random?.close() }
        random = null
        memory = null
        bytesRemaining = 0
    }

    private fun decodeToUtf8(bytes: ByteArray): ByteArray {
        val charset = detectCharset(bytes)
        val text = String(bytes, charset)
        return text.toByteArray(Charsets.UTF_8)
    }

    private fun detectCharset(bytes: ByteArray): Charset {
        if (bytes.size >= 3 && bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte()) {
            return Charsets.UTF_8
        }
        if (bytes.size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte()) {
            return Charsets.UTF_16LE
        }
        if (bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte()) {
            return Charsets.UTF_16BE
        }
        val decoder = Charsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
        return try {
            decoder.decode(ByteBuffer.wrap(bytes))
            Charsets.UTF_8
        } catch (e: CharacterCodingException) {
            runCatching { Charset.forName("GBK") }.getOrDefault(Charsets.ISO_8859_1)
        }
    }

    companion object {
        private const val TEXT_LIMIT = 24L * 1024 * 1024
    }
}

class RemoteDataSourceFactory : DataSource.Factory {
    override fun createDataSource(): DataSource = RemoteDataSource()
}
