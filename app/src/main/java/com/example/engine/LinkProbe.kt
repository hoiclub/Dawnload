package com.example.engine

import com.example.util.Formatters
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

data class ProbeResult(
    val resolvedUrl: String,
    val fileName: String,
    val contentLength: Long,
    val supportsRanges: Boolean,
    val mimeType: String,
    val etag: String?,
    val isSuccess: Boolean,
    val errorMessage: String? = null
)

class LinkProbe(private val client: OkHttpClient = defaultClient()) {

    companion object {
        const val DEFAULT_USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"

        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .followRedirects(true)
            .followSslRedirects(true)
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .build()
    }

    suspend fun probe(
        url: String,
        userAgent: String? = null,
        referer: String? = null,
        cookie: String? = null,
        suggestedFileName: String? = null,
        suggestedMimeType: String? = null
    ): ProbeResult = withContext(Dispatchers.IO) {
        val ua = userAgent?.takeIf { it.isNotBlank() } ?: DEFAULT_USER_AGENT

        // HLS playlists cannot be probed by single Range size; return clean metadata immediately
        val lower = url.lowercase().substringBefore('?')
        if (lower.endsWith(".m3u8") || suggestedMimeType?.contains("mpegurl", ignoreCase = true) == true) {
            val baseName = suggestedFileName?.takeIf { it.isNotBlank() }
                ?: "video_${System.currentTimeMillis()}.mp4"
            return@withContext ProbeResult(
                resolvedUrl = url,
                fileName = Formatters.sanitizeFileName(baseName, "video/mp4"),
                contentLength = -1L,
                supportsRanges = true,
                mimeType = "application/vnd.apple.mpegurl",
                etag = null,
                isSuccess = true
            )
        }

        // googlevideo.com rejects HEAD and often returns HTTP 403 on HTTP Range headers;
        // probe via its native &range=0-1023 query parameter and read clen from the URL.
        if (MediaExtractor.isGoogleVideoPlaybackUrl(url)) {
            val probeUrl = MediaExtractor.withGoogleVideoRange(url, 0L, 1023L)
            val gvResult = runCatching {
                val req = Request.Builder()
                    .url(probeUrl)
                    .get()
                    .apply {
                        MediaExtractor.applyGoogleVideoHeaders(this, url, ua, referer, cookie)
                    }
                    .build()
                client.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful && resp.code != 206) {
                        return@use ProbeResult(
                            resolvedUrl = url,
                            fileName = Formatters.sanitizeFileName(
                                suggestedFileName ?: "youtube_video.mp4",
                                suggestedMimeType
                            ),
                            contentLength = -1L,
                            supportsRanges = false,
                            mimeType = suggestedMimeType ?: "video/mp4",
                            etag = null,
                            isSuccess = false,
                            errorMessage = "HTTP ${resp.code}: ${resp.message}"
                        )
                    }
                    val contentType = resp.header("Content-Type")?.substringBefore(';')?.trim()
                        ?: suggestedMimeType ?: "video/mp4"
                    val clen = MediaExtractor.extractGoogleVideoContentLength(url)
                    val baseName = suggestedFileName?.takeIf { it.isNotBlank() } ?: "youtube_video.mp4"
                    ProbeResult(
                        resolvedUrl = url,
                        fileName = Formatters.sanitizeFileName(baseName, contentType),
                        contentLength = clen,
                        supportsRanges = clen > 0L,
                        mimeType = contentType,
                        etag = null,
                        isSuccess = true
                    )
                }
            }.getOrElse { ex ->
                ProbeResult(
                    resolvedUrl = url,
                    fileName = Formatters.sanitizeFileName(
                        suggestedFileName ?: "youtube_video.mp4",
                        suggestedMimeType
                    ),
                    contentLength = -1L,
                    supportsRanges = false,
                    mimeType = suggestedMimeType ?: "video/mp4",
                    etag = null,
                    isSuccess = false,
                    errorMessage = ex.localizedMessage ?: "Không thể kết nối máy chủ"
                )
            }
            return@withContext gvResult
        }

        val headAttempt = runCatching {
            val req = Request.Builder()
                .url(url)
                .head()
                .header("User-Agent", ua)
                .apply {
                    if (!referer.isNullOrBlank()) header("Referer", referer)
                    if (!cookie.isNullOrBlank()) header("Cookie", cookie)
                }
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val resolved = resp.request.url.toString()
                val disposition = resp.header("Content-Disposition")
                val contentType = resp.header("Content-Type")?.substringBefore(';')?.trim()
                    ?: suggestedMimeType ?: "application/octet-stream"
                val contentLen = resp.header("Content-Length")?.toLongOrNull() ?: -1L
                val acceptRanges = resp.header("Accept-Ranges")?.contains("bytes", ignoreCase = true) == true
                val etag = resp.header("ETag")
                val name = Formatters.parseContentDispositionFileName(disposition)
                    ?: suggestedFileName?.takeIf { it.isNotBlank() }
                    ?: resolved.substringAfterLast('/').substringBefore('?').substringBefore('#')
                ProbeResult(
                    resolvedUrl = resolved,
                    fileName = Formatters.sanitizeFileName(name, contentType),
                    contentLength = contentLen,
                    supportsRanges = acceptRanges && contentLen > 0,
                    mimeType = contentType,
                    etag = etag,
                    isSuccess = true
                )
            }
        }.getOrNull()

        if (headAttempt != null && headAttempt.contentLength > 0) {
            return@withContext headAttempt
        }

        val rangeAttempt = runCatching {
            val req = Request.Builder()
                .url(url)
                .get()
                .header("User-Agent", ua)
                .header("Range", "bytes=0-0")
                .apply {
                    if (!referer.isNullOrBlank()) header("Referer", referer)
                    if (!cookie.isNullOrBlank()) header("Cookie", cookie)
                }
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful && resp.code != 206) {
                    return@use ProbeResult(
                        resolvedUrl = url,
                        fileName = Formatters.sanitizeFileName(
                            suggestedFileName ?: url.substringAfterLast('/'),
                            suggestedMimeType
                        ),
                        contentLength = -1L,
                        supportsRanges = false,
                        mimeType = suggestedMimeType ?: "application/octet-stream",
                        etag = null,
                        isSuccess = false,
                        errorMessage = "HTTP ${resp.code}: ${resp.message}"
                    )
                }
                val resolved = resp.request.url.toString()
                val disposition = resp.header("Content-Disposition")
                val contentType = resp.header("Content-Type")?.substringBefore(';')?.trim()
                    ?: suggestedMimeType ?: "application/octet-stream"
                val isPartial = resp.code == 206
                val contentRange = resp.header("Content-Range")
                val totalFromRange = contentRange?.substringAfterLast('/')?.toLongOrNull() ?: -1L
                val contentLen = if (totalFromRange > 0) totalFromRange else (resp.header("Content-Length")?.toLongOrNull() ?: -1L)
                val acceptRanges = isPartial || resp.header("Accept-Ranges")?.contains("bytes", ignoreCase = true) == true
                val etag = resp.header("ETag")
                val name = Formatters.parseContentDispositionFileName(disposition)
                    ?: suggestedFileName?.takeIf { it.isNotBlank() }
                    ?: resolved.substringAfterLast('/').substringBefore('?').substringBefore('#')
                ProbeResult(
                    resolvedUrl = resolved,
                    fileName = Formatters.sanitizeFileName(name, contentType),
                    contentLength = contentLen,
                    supportsRanges = acceptRanges && contentLen > 0,
                    mimeType = contentType,
                    etag = etag,
                    isSuccess = true
                )
            }
        }.getOrElse { ex ->
            ProbeResult(
                resolvedUrl = url,
                fileName = Formatters.sanitizeFileName(
                    suggestedFileName ?: url.substringAfterLast('/'),
                    suggestedMimeType
                ),
                contentLength = -1L,
                supportsRanges = false,
                mimeType = suggestedMimeType ?: "application/octet-stream",
                etag = null,
                isSuccess = false,
                errorMessage = ex.localizedMessage ?: "Không thể kết nối máy chủ"
            )
        }

        headAttempt ?: rangeAttempt
    }
}
