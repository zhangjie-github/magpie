package com.nasplayer.util

import java.net.URI

/** 统一路径工具：内部路径始终以 "/" 开头，代表服务器根目录 */
object Paths {

    fun normalize(raw: String): String {
        var path = raw.trim().replace('\\', '/')
        if (path.isEmpty()) return "/"
        if (!path.startsWith("/")) path = "/$path"
        while (path.contains("//")) path = path.replace("//", "/")
        if (path.length > 1 && path.endsWith("/")) path = path.dropLast(1)
        return path
    }

    fun join(parent: String, name: String): String {
        if (name.isBlank()) return normalize(parent)
        return normalize(normalize(parent) + "/" + name.trim('/'))
    }

    fun parent(path: String): String? {
        val p = normalize(path)
        if (p == "/") return null
        val idx = p.lastIndexOf('/')
        return if (idx <= 0) "/" else p.substring(0, idx)
    }

    fun name(path: String): String {
        val p = normalize(path)
        if (p == "/") return "/"
        return p.substringAfterLast('/')
    }

    fun segments(path: String): List<String> =
        normalize(path).trim('/').takeIf { it.isNotEmpty() }?.split('/') ?: emptyList()

    /** 百分号编码，保留 "/" 分隔符；用于拼装 URL */
    fun encode(path: String): String {
        return try {
            URI(null, null, normalize(path), null).rawPath
        } catch (e: Exception) {
            normalize(path).split('/').joinToString("/") { segment ->
                URI(null, null, segment, null).rawPath
            }
        }
    }
}
