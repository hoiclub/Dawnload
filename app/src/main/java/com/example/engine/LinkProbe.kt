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
        suggestedMimeType: String? = null,
        customHeaders: Map<String, String> = emptyMap()
    ): ProbeResult = withContext(Dispatchers.IO) {
        val ua = userAgent?.takeIf { it.isNotBlank() } ?: DEFAULT_USER_AGENT

        // HLS / DASH manifests cannot be probed by single Range size; return clean metadata immediately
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
        if (lower.endsWith(".mpd") || suggestedMimeType?.contains("dash+xml", ignoreCase = true) == true) {
            val baseName = suggestedFileName?.takeIf { it.isNotBlank() }
                ?: "video_${System.currentTimeMillis()}.mp4"
            return@withContext ProbeResult(
                resolvedUrl = url,
                fileName = Formatters.sanitizeFileName(baseName, "video/mp4"),
                contentLength = -1L,
                supportsRanges = true,
                mimeType = "application/dash+xml",
                etag = null,
                isSuccess = true
            )
        }

        // googlevideo.com rejects HEAD and varies by client between plain GET, &range= query param, and HTTP Range header.
        if (MediaExtractor.isGoogleVideoPlaybackUrl(url)) {
            val cleanUrl = MediaExtractor.cleanGoogleVideoUrl(url)
            val probeAttempts = listOf(
                { Request.Builder().url(cleanUrl).get() },
                { Request.Builder().url(MediaExtractor.withGoogleVideoRange(url, 0L, 1023L)).get() },
                { Request.Builder().url(cleanUrl).get().header("Range", "bytes=0-1023") }
            )
            var lastError = "HTTP 403: Forbidden"
            for (buildBase in probeAttempts) {
                val attempt = runCatching {
                    val req = buildBase()
                        .apply {
                            MediaExtractor.applyGoogleVideoHeaders(this, url, ua, referer, cookie)
                        }
                        .build()
                    client.newCall(req).execute().use { resp ->
                        if (!resp.isSuccessful && resp.code != 206) {
                            lastError = "HTTP ${resp.code}: ${resp.message}"
                            return@use null
                        }
                        val contentType = resp.header("Content-Type")?.substringBefore(';')?.trim()
                            ?: suggestedMimeType ?: "video/mp4"
                        if (contentType.startsWith("text/", true) || contentType.contains("html", true)) {
                            lastError = "HTTP 403: Invalid media response"
                            return@use null
                        }
                        val headerLen = resp.header("Content-Range")?.substringAfterLast('/')?.toLongOrNull()
                            ?: resp.header("Content-Length")?.toLongOrNull()
                            ?: -1L
                        val urlClen = MediaExtractor.extractGoogleVideoContentLength(url)
                        val clen = if (urlClen > 0L) urlClen else headerLen
                        val baseName = suggestedFileName?.takeIf { it.isNotBlank() } ?: "youtube_video.mp4"
                        ProbeResult(
                            resolvedUrl = cleanUrl,
                            fileName = Formatters.sanitizeFileName(baseName, contentType),
                            contentLength = clen,
                            supportsRanges = false,
                            mimeType = contentType,
                            etag = null,
                            isSuccess = true
                        )
                    }
                }.onFailure { ex ->
                    lastError = ex.localizedMessage ?: lastError
                }.getOrNull()
                if (attempt != null) {
                    return@withContext attempt
                }
            }
            return@withContext ProbeResult(
                resolvedUrl = cleanUrl,
                fileName = Formatters.sanitizeFileName(
                    suggestedFileName ?: "youtube_video.mp4",
                    suggestedMimeType
                ),
                contentLength = -1L,
                supportsRanges = false,
                mimeType = suggestedMimeType ?: "video/mp4",
                etag = null,
                isSuccess = false,
                errorMessage = lastError
            )
        }

        val expectsMedia = suggestedMimeType?.let {
            it.startsWith("video/", true) || it.startsWith("audio/", true)
        } == true
        val origin = MediaExtractor.deriveOrigin(referer)
        val headerModes = buildList<Pair<String?, String?>> {
            if (!referer.isNullOrBlank()) {
                add(referer to null)
                if (origin != null) add(referer to origin)
                add(null to null)
            } else {
                add(null to null)
            }
        }

        fun isSuspiciousMediaMime(respMime: String): Boolean {
            if (!expectsMedia) return false
            val m = respMime.lowercase()
            return m.startsWith("text/") || m.contains("html") || m.contains("json") || m.startsWith("image/")
        }

        var headAttempt: ProbeResult? = null
        for ((ref, org) in headerModes) {
            val res = runCatching {
                val req = Request.Builder()
                    .url(url)
                    .head()
                    .apply {
                        RequestHeadersUtil.applyHeaders(
                            builder = this,
                            userAgent = ua,
                            referer = ref,
                            cookie = cookie,
                            customHeaders = customHeaders,
                            originOverride = org,
                            includeReferer = !ref.isNullOrBlank(),
                            includeOrigin = !org.isNullOrBlank()
                        )
                    }
                    .build()
                client.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return@use null
                    val resolved = resp.request.url.toString()
                    val disposition = resp.header("Content-Disposition")
                    val contentType = resp.header("Content-Type")?.substringBefore(';')?.trim()
                        ?: suggestedMimeType ?: "application/octet-stream"
                    if (isSuspiciousMediaMime(contentType)) return@use null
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
            if (res != null) {
                headAttempt = res
                break
            }
        }

        if (headAttempt != null && headAttempt.contentLength > 0) {
            return@withContext headAttempt
        }

        var lastRangeResult: ProbeResult? = null
        for ((ref, org) in headerModes) {
            val res = runCatching {
                val req = Request.Builder()
                    .url(url)
                    .get()
                    .apply {
                        RequestHeadersUtil.applyHeaders(
                            builder = this,
                            userAgent = ua,
                            referer = ref,
                            cookie = cookie,
                            customHeaders = customHeaders,
                            originOverride = org,
                            includeReferer = !ref.isNullOrBlank(),
                            includeOrigin = !org.isNullOrBlank()
                        )
                        header("Range", "bytes=0-4095")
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

                    // Sniff first 4 KB to detect disguised HLS (#EXTM3U), DASH (<MPD), or PNG-wrapped MPEG-TS/MP4
                    if (isSuspiciousMediaMime(contentType) || contentType.equals("application/octet-stream", true)) {
                        val sample = runCatching { resp.peekBody(4096L).bytes() }.getOrDefault(ByteArray(0))
                        if (MediaExtractor.isHlsPlaylistBytes(sample)) {
                            return@use ProbeResult(
                                resolvedUrl = resolved,
                                fileName = Formatters.sanitizeFileName(name, "video/mp4"),
                                contentLength = -1L,
                                supportsRanges = true,
                                mimeType = "application/vnd.apple.mpegurl",
                                etag = null,
                                isSuccess = true
                            )
                        }
                        if (MediaExtractor.isDashManifestBytes(sample)) {
                            return@use ProbeResult(
                                resolvedUrl = resolved,
                                fileName = Formatters.sanitizeFileName(name, "video/mp4"),
                                contentLength = -1L,
                                supportsRanges = true,
                                mimeType = "application/dash+xml",
                                etag = null,
                                isSuccess = true
                            )
                        }
                        if (isSuspiciousMediaMime(contentType)) {
                            val isRealDisguisedVideo = MediaExtractor.isMp4OrWebmMagic(sample) ||
                                MediaExtractor.findMpegTsSyncOffset(sample) >= 0
                            if (!isRealDisguisedVideo) {
                                return@use ProbeResult(
                                    resolvedUrl = resolved,
                                    fileName = Formatters.sanitizeFileName(
                                        suggestedFileName ?: resolved.substringAfterLast('/'),
                                        suggestedMimeType
                                    ),
                                    contentLength = -1L,
                                    supportsRanges = false,
                                    mimeType = suggestedMimeType ?: "application/octet-stream",
                                    etag = null,
                                    isSuccess = false,
                                    errorMessage = "Máy chủ trả về tệp ảnh/trang web thay vì video ($contentType)"
                                )
                            }
                        }
                    }

                    ProbeResult(
                        resolvedUrl = resolved,
                        fileName = Formatters.sanitizeFileName(name, contentType),
                        contentLength = contentLen,
                        supportsRanges = acceptRanges && contentLen > 0,
                        mimeType = if (isSuspiciousMediaMime(contentType)) (suggestedMimeType ?: "video/mp4") else contentType,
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
            lastRangeResult = res
            if (res.isSuccess) break
            val err = res.errorMessage.orEmpty()
            val retryable = err.contains("403") || err.contains("401") || err.contains("image/", true) || err.contains("html", true) || err.contains("text/", true)
            if (!retryable) break
        }

        val rangeAttempt = lastRangeResult ?: ProbeResult(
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
            errorMessage = "Không thể kết nối máy chủ"
        )

        headAttempt ?: rangeAttempt
    }
}
