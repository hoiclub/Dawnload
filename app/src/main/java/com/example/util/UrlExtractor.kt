package com.example.util

import android.content.Intent
import java.util.Locale

data class SniffedLink(
    val url: String,
    val fileName: String,
    val mimeType: String,
    val contentLength: Long = -1L,
    val detectedAt: Long = System.currentTimeMillis()
)

object UrlExtractor {

    private val urlPattern = Regex("(https?://[\\w\\-._~:/?#\\[\\]@!$&'()*+,;=%]+)", RegexOption.IGNORE_CASE)

    val downloadableExtensions = setOf(
        "zip", "rar", "7z", "tar", "gz", "bz2", "xz", "iso", "img", "dmg", "bin",
        "apk", "xapk", "apks", "exe", "msi",
        "pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "epub",
        "mp4", "mkv", "avi", "mov", "webm", "flv", "3gp", "m4v",
        "mp3", "aac", "flac", "wav", "ogg", "m4a", "opus"
    )

    private val downloadableMimePrefixes = listOf(
        "video/",
        "audio/",
        "application/zip",
        "application/x-zip",
        "application/x-rar",
        "application/vnd.rar",
        "application/x-7z",
        "application/pdf",
        "application/octet-stream",
        "application/vnd.android.package-archive",
        "application/x-iso9660",
        "application/gzip",
        "application/x-tar",
        "application/x-msdownload",
        "application/epub+zip"
    )

    fun extractFirstHttpUrl(rawText: String?): String? {
        if (rawText.isNullOrBlank()) return null
        val match = urlPattern.find(rawText.trim()) ?: return null
        return match.value.trimEnd('.', ',', ')', ']', '"', '\'')
    }

    fun extractUrlFromIntent(intent: Intent?): String? {
        if (intent == null) return null
        return when (intent.action) {
            Intent.ACTION_VIEW -> {
                intent.dataString?.takeIf { it.startsWith("http://", true) || it.startsWith("https://", true) }
            }
            Intent.ACTION_SEND -> {
                val shared = intent.getStringExtra(Intent.EXTRA_TEXT)
                    ?: intent.getStringExtra(Intent.EXTRA_SUBJECT)
                extractFirstHttpUrl(shared)
            }
            else -> null
        }
    }

    fun isValidHttpUrl(url: String): Boolean {
        val trimmed = url.trim()
        return (trimmed.startsWith("http://", true) || trimmed.startsWith("https://", true)) &&
            trimmed.length > 10 && !trimmed.contains(' ')
    }

    fun looksLikeDownloadableUrl(url: String, mimeType: String? = null): Boolean {
        val lowerUrl = url.lowercase(Locale.US).substringBefore('?').substringBefore('#')
        val ext = lowerUrl.substringAfterLast('.', "")
        if (ext in downloadableExtensions) return true

        val mime = mimeType?.lowercase(Locale.US).orEmpty()
        if (mime.isNotBlank() && downloadableMimePrefixes.any { mime.startsWith(it) }) {
            return true
        }
        return false
    }

    fun normalizeBrowserInput(input: String): String {
        val trimmed = input.trim()
        if (trimmed.isEmpty()) return "https://www.google.com"
        if (trimmed.startsWith("http://", true) || trimmed.startsWith("https://", true)) {
            return trimmed
        }
        if (trimmed.contains('.') && !trimmed.contains(' ')) {
            return "https://$trimmed"
        }
        val encoded = java.net.URLEncoder.encode(trimmed, "UTF-8")
        return "https://www.google.com/search?q=$encoded"
    }
}
