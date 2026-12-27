package com.example.util

import android.webkit.MimeTypeMap
import java.io.File
import java.net.URLDecoder
import java.util.Locale
import kotlin.math.ln
import kotlin.math.pow

object Formatters {

    fun formatBytes(bytes: Long): String {
        if (bytes < 0L) return "Không rõ"
        if (bytes < 1024L) return "$bytes B"
        val exp = (ln(bytes.toDouble()) / ln(1024.0)).toInt().coerceAtMost(4)
        val unit = "KMGT"[exp - 1]
        val value = bytes / 1024.0.pow(exp.toDouble())
        return String.format(Locale.US, "%.2f %sB", value, unit)
    }

    fun formatSpeed(bytesPerSec: Long): String {
        if (bytesPerSec <= 0L) return "0 B/s"
        if (bytesPerSec < 1024L) return "$bytesPerSec B/s"
        val exp = (ln(bytesPerSec.toDouble()) / ln(1024.0)).toInt().coerceAtMost(4)
        val unit = "KMGT"[exp - 1]
        val value = bytesPerSec / 1024.0.pow(exp.toDouble())
        return String.format(Locale.US, "%.2f %sB/s", value, unit)
    }

    fun formatEta(remainingBytes: Long, speedBytesPerSec: Long): String {
        if (remainingBytes <= 0L || speedBytesPerSec <= 0L) return "--:--"
        val seconds = remainingBytes / speedBytesPerSec
        val h = seconds / 3600
        val m = (seconds % 3600) / 60
        val s = seconds % 60
        return when {
            h > 99 -> ">99h"
            h > 0 -> String.format(Locale.US, "%d:%02d:%02d", h, m, s)
            else -> String.format(Locale.US, "%02d:%02d", m, s)
        }
    }

    fun formatDuration(seconds: Long): String {
        if (seconds <= 0L) return "--:--"
        val h = seconds / 3600
        val m = (seconds % 3600) / 60
        val s = seconds % 60
        return if (h > 0) {
            String.format(Locale.US, "%d:%02d:%02d", h, m, s)
        } else {
            String.format(Locale.US, "%02d:%02d", m, s)
        }
    }

    fun sanitizeFileName(rawName: String, fallbackMime: String? = null): String {
        val decoded = runCatching { URLDecoder.decode(rawName, "UTF-8") }.getOrDefault(rawName)
        var cleaned = decoded
            .substringAfterLast('/')
            .substringBefore('?')
            .substringBefore('#')
            .replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "_")
            .trim()

        if (cleaned.isBlank() || cleaned == "." || cleaned == "..") {
            val ext = fallbackMime?.let { MimeTypeMap.getSingleton().getExtensionFromMimeType(it) }
            cleaned = if (!ext.isNullOrBlank()) {
                "download_${System.currentTimeMillis()}.$ext"
            } else {
                "download_${System.currentTimeMillis()}.bin"
            }
        } else if (!cleaned.contains('.') && !fallbackMime.isNullOrBlank()) {
            val ext = MimeTypeMap.getSingleton().getExtensionFromMimeType(fallbackMime)
            if (!ext.isNullOrBlank()) {
                cleaned = "$cleaned.$ext"
            }
        }
        return cleaned.take(180)
    }

    fun parseContentDispositionFileName(header: String?): String? {
        if (header.isNullOrBlank()) return null
        // Try RFC 5987 filename*=UTF-8''...
        val extRegex = Regex("filename\\*\\s*=\\s*(?:UTF-8''|utf-8'')?\"?([^\";]+)\"?", RegexOption.IGNORE_CASE)
        extRegex.find(header)?.groupValues?.getOrNull(1)?.let { match ->
            val decoded = runCatching { URLDecoder.decode(match.trim(), "UTF-8") }.getOrDefault(match.trim())
            if (decoded.isNotBlank()) return decoded
        }
        // Fallback filename="..."
        val stdRegex = Regex("filename\\s*=\\s*\"?([^\";]+)\"?", RegexOption.IGNORE_CASE)
        stdRegex.find(header)?.groupValues?.getOrNull(1)?.let { match ->
            val trimmed = match.trim()
            if (trimmed.isNotBlank()) return trimmed
        }
        return null
    }

    fun ensureUniqueFile(directory: File, desiredName: String): File {
        if (!directory.exists()) directory.mkdirs()
        val sanitized = sanitizeFileName(desiredName)
        var candidate = File(directory, sanitized)
        if (!candidate.exists()) return candidate

        val dotIdx = sanitized.lastIndexOf('.')
        val base = if (dotIdx > 0) sanitized.substring(0, dotIdx) else sanitized
        val ext = if (dotIdx > 0) sanitized.substring(dotIdx) else ""
        var index = 1
        while (candidate.exists()) {
            candidate = File(directory, "$base ($index)$ext")
            index++
        }
        return candidate
    }
}
