package com.nasplayer.util

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object Formatters {

    fun size(bytes: Long): String {
        if (bytes <= 0L) return "—"
        val units = arrayOf("B", "KB", "MB", "GB", "TB", "PB")
        var value = bytes.toDouble()
        var index = 0
        while (value >= 1024 && index < units.lastIndex) {
            value /= 1024
            index++
        }
        return if (index == 0) "${bytes} ${units[index]}"
        else String.format(Locale.US, "%.1f %s", value, units[index])
    }

    fun date(millis: Long): String {
        if (millis <= 0L) return ""
        val now = System.currentTimeMillis()
        val pattern = when {
            now - millis < 24 * 60 * 60 * 1000L -> "今天 HH:mm"
            now - millis < 48 * 60 * 60 * 1000L -> "昨天 HH:mm"
            else -> "yyyy-MM-dd"
        }
        return SimpleDateFormat(pattern, Locale.getDefault()).format(Date(millis))
    }

    fun duration(millis: Long): String {
        if (millis <= 0L) return "00:00"
        val totalSeconds = millis / 1000
        val hours = totalSeconds / 3600
        val minutes = (totalSeconds % 3600) / 60
        val seconds = totalSeconds % 60
        return if (hours > 0) String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
        else String.format(Locale.US, "%02d:%02d", minutes, seconds)
    }

    fun progress(position: Long, duration: Long): String {
        return "${duration(position)} / ${duration(duration)}"
    }
}
