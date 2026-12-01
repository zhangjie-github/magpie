package com.nasplayer.ui.browse

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.ExifInterface
import android.util.LruCache
import com.nasplayer.remote.RemoteRegistry
import com.nasplayer.util.MediaTypes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream

/**
 * 网格缩略图加载。
 *
 * 策略：先只读文件前 192KB，用 EXIF 内嵌缩略图（相机/手机照片基本都有，几 KB）；
 * 没有内嵌缩略图且文件不超过 8MB 时，再整图采样解码。
 * 这样浏览几十张图的目录时不会把每张原图都拉一遍。
 */
object ThumbnailLoader {

    private const val HEAD_BYTES = 192 * 1024
    private const val MAX_FULL_BYTES = 8L * 1024 * 1024
    private const val MIN_ACCEPT_PX = 200
    private const val CACHE_KB = 24 * 1024

    private val cache = object : LruCache<String, Bitmap>(CACHE_KB) {
        override fun sizeOf(key: String, value: Bitmap): Int = (value.byteCount / 1024).coerceAtLeast(1)
    }

    /** 同时最多 3 个 SMB 连接在取图，避免拖动列表时把连接数打满 */
    private val gate = Semaphore(3)

    /** 只查缓存、不触发生成：图片查看器用网格里已有的缩略图做秒开预览 */
    fun cached(serverId: String, path: String, targetPx: Int = 320): Bitmap? =
        cache.get("$serverId|$path|$targetPx")

    suspend fun load(serverId: String, path: String, targetPx: Int = 320): Bitmap? {
        val key = "$serverId|$path|$targetPx"
        cache.get(key)?.let { return it }
        return gate.withPermit {
            cache.get(key) ?: withContext(Dispatchers.IO) {
                runCatching { decode(serverId, path, targetPx) }.getOrNull()
            }?.also {
                cache.put(key, it)
                android.util.Log.d("Magpie", "thumb ${path.substringAfterLast('/')} -> ${it.width}x${it.height}")
            }
        }
    }

    private suspend fun decode(serverId: String, path: String, targetPx: Int): Bitmap? {
        if (!MediaTypes.isImage(path)) return null
        val client = RemoteRegistry.client(serverId)

        val (head, length) = client.openRandom(path).use { source ->
            val size = if (source.length in 1..HEAD_BYTES.toLong()) source.length.toInt() else HEAD_BYTES
            val buffer = ByteArray(size)
            var read = 0
            while (read < size) {
                val n = source.read(buffer, read, size - read)
                if (n <= 0) break
                read += n
            }
            buffer.copyOf(read) to source.length
        }
        if (head.isEmpty()) {
            android.util.Log.d("Magpie", "thumb ${path.substringAfterLast('/')} 空文件")
            return null
        }
        // 网盘同步/下载未完成留下的空壳文件，直接放弃
        if (head.all { it == 0.toByte() }) {
            android.util.Log.d("Magpie", "thumb ${path.substringAfterLast('/')} 内容全零")
            return null
        }

        val exif = exifThumbnail(head, targetPx)
        // 内嵌缩略图普遍只有 160px，铺到网格里会糊；文件不大时改用原图采样
        if (exif != null && exif.width >= MIN_ACCEPT_PX) return exif

        if (length in 1..MAX_FULL_BYTES) {
            val bitmap = decodeSampled(client.readAll(path, MAX_FULL_BYTES), targetPx)
            if (bitmap != null) return bitmap
            android.util.Log.d("Magpie", "thumb ${path.substringAfterLast('/')} 原图解码失败")
        }
        if (exif != null) return exif
        android.util.Log.d("Magpie", "thumb ${path.substringAfterLast('/')} 过大(${length})且无EXIF缩略图")
        return null
    }

    private fun exifThumbnail(head: ByteArray, targetPx: Int): Bitmap? = runCatching {
        val bytes = ExifInterface(ByteArrayInputStream(head)).thumbnail
        if (bytes == null || bytes.isEmpty()) null else decodeSampled(bytes, targetPx)
    }.getOrNull()

    private fun decodeSampled(bytes: ByteArray, targetPx: Int): Bitmap? {
        if (bytes.isEmpty()) return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        var sample = 1
        var width = bounds.outWidth
        while (width > 0 && width / (sample * 2) >= targetPx) {
            sample *= 2
        }
        val options = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
    }
}
