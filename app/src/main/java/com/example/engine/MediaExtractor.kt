package com.example.engine

import com.example.util.Formatters
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import java.net.URI
import java.net.URL
import java.net.URLDecoder
import java.util.Locale

enum class MediaPlatform(val labelVi: String) {
    YOUTUBE("YouTube"),
    TIKTOK("TikTok"),
    FACEBOOK("Facebook"),
    INSTAGRAM("Instagram"),
    TWITTER("X / Twitter"),
    REDDIT("Reddit"),
    VIMEO("Vimeo"),
    DAILYMOTION("Dailymotion"),
    HLS("HLS Stream"),
    DASH("DASH Stream"),
    WEB("Trang web")
}

data class DetectedMediaItem(
    val url: String,
    val title: String,
    val qualityLabel: String,
    val resolutionHeight: Int = 0,
    val format: String = "MP4",
    val mimeType: String = "video/mp4",
    val contentLength: Long = -1L,
    val durationSeconds: Long = -1L,
    val bitrateBps: Long = -1L,
    val isEstimatedSize: Boolean = false,
    val platform: MediaPlatform = MediaPlatform.WEB,
    val isAudioOnly: Boolean = false,
    val extractAudioFromVideo: Boolean = false,
    val isHls: Boolean = false,
    val isDash: Boolean = false,
    val referer: String? = null,
    val userAgent: String? = null,
    val cookie: String? = null,
    val companionAudioUrl: String? = null,
    val companionAudioMime: String? = null,
    val companionAudioSize: Long = -1L,
    val companionAudioUserAgent: String? = null,
    val sourcePageUrl: String? = null,
    val isVerifiedStream: Boolean = false,
    val detectedAt: Long = System.currentTimeMillis()
) {
    val uniqueKey: String
        get() = "${MediaExtractor.normalizeKeyUrl(url)}|audio=$extractAudioFromVideo"

    val suggestedFileName: String
        get() {
            val cleanBase = title
                .replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "_")
                .trim()
                .take(80)
                .ifBlank { "media_${platform.name.lowercase()}" }
            val qualityTag = when {
                extractAudioFromVideo -> "audio"
                else -> {
                    val ascii = java.text.Normalizer.normalize(
                        qualityLabel.replace('đ', 'd').replace('Đ', 'D'),
                        java.text.Normalizer.Form.NFD
                    ).replace(Regex("\\p{InCombiningDiacriticalMarks}+"), "")
                    ascii
                        .replace(Regex("[/\\s]+"), "_")
                        .replace(Regex("[^a-zA-Z0-9_\\-]"), "")
                        .replace(Regex("_+"), "_")
                        .trim('_')
                        .take(20)
                }
            }
            val ext = when {
                extractAudioFromVideo -> "m4a"
                isAudioOnly && mimeType.contains("webm", true) -> "webm"
                isAudioOnly && (mimeType.contains("mp4", true) || format.equals("M4A", true)) -> "m4a"
                isAudioOnly && format.equals("MP3", true) -> "mp3"
                isHls || isDash -> "mp4"
                format.equals("WEBM", true) -> "webm"
                format.equals("MKV", true) -> "mkv"
                format.equals("ZIP", true) -> "zip"
                format.equals("APK", true) -> "apk"
                format.equals("PDF", true) -> "pdf"
                else -> format.lowercase(Locale.US).ifBlank { "mp4" }
            }
            val suffix = if (qualityTag.isNotBlank() && !cleanBase.contains(qualityTag, true)) {
                "_$qualityTag"
            } else {
                ""
            }
            return Formatters.sanitizeFileName("$cleanBase$suffix.$ext", mimeType)
        }
}

object MediaExtractor {

    private val RANGE_NOISE_PARAMS = setOf("range", "rn", "rbuf", "bytestart", "byteend")

    private val IGNORED_EXTENSIONS = setOf(
        "js", "mjs", "css", "png", "jpg", "jpeg", "webp", "svg", "gif",
        "woff", "woff2", "ttf", "otf", "ico", "json", "xml",
        "ts", "m4s", "vtt", "srt", "ass", "bif"
    )

    private val JUNK_MEDIA_MARKERS = listOf(
        "/blank.mp4",
        "/empty.mp4",
        "/silent.mp4",
        "/pixel.mp4",
        "/sprite",
        "preview_thumb",
        "thumbnail_preview",
        "thumb_preview",
        "storyboards",
        "/vast/",
        "/preroll",
        "/pre-roll"
    )

    fun normalizeKeyUrl(url: String): String = stripQueryParams(url, RANGE_NOISE_PARAMS)

    fun isLikelyJunkMediaUrl(url: String): Boolean {
        val lower = url.lowercase(Locale.US)
        val cleanPath = lower.substringBefore('?').substringBefore('#')
        if (cleanPath.endsWith("/init.mp4") || lower.contains("_init.mp4") || lower.contains("-init.mp4")) {
            return true
        }
        return JUNK_MEDIA_MARKERS.any { lower.contains(it) }
    }

    /**
     * Checks if raw bytes start with an HLS playlist header (#EXTM3U), ignoring optional UTF-8 BOM/whitespace.
     */
    fun isHlsPlaylistBytes(bytes: ByteArray): Boolean {
        if (bytes.size < 7) return false
        var idx = 0
        if (bytes.size >= 3 && bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte()) {
            idx = 3
        }
        val sampleLen = minOf(bytes.size - idx, 64)
        val head = String(bytes, idx, sampleLen, Charsets.UTF_8).trimStart()
        return head.startsWith("#EXTM3U")
    }

    fun isDashManifestBytes(bytes: ByteArray): Boolean {
        if (bytes.size < 4) return false
        val sampleLen = minOf(bytes.size, 512)
        val head = String(bytes, 0, sampleLen, Charsets.UTF_8)
        return head.contains("<MPD", ignoreCase = true)
    }

    fun isMp4OrWebmMagic(bytes: ByteArray): Boolean {
        if (bytes.size >= 8) {
            val box = String(bytes, 4, 4, Charsets.US_ASCII)
            if (box == "ftyp" || box == "moov" || box == "styp" || box == "mdat") return true
        }
        if (bytes.size >= 4 &&
            bytes[0] == 0x1A.toByte() && bytes[1] == 0x45.toByte() &&
            bytes[2] == 0xDF.toByte() && bytes[3] == 0xA3.toByte()
        ) {
            return true
        }
        return false
    }

    /**
     * Detects valid MPEG-TS packet sync bytes (0x47 spaced 188 bytes apart, 3 consecutive packets).
     * Returns 0 for normal TS, >0 when a fake image header (e.g. PNG/GIF/BMP used by anime CDNs)
     * is prepended before the TS stream, or -1 if no valid TS sequence is found.
     */
    fun findMpegTsSyncOffset(bytes: ByteArray, maxScan: Int = 8192): Int {
        val packetSize = 188
        val requiredSyncs = 3
        val minRemaining = packetSize * (requiredSyncs - 1) + 1
        if (bytes.size < minRemaining) return -1
        val limit = minOf(maxScan, bytes.size - minRemaining)
        var i = 0
        while (i <= limit) {
            if (bytes[i] == 0x47.toByte() &&
                bytes[i + packetSize] == 0x47.toByte() &&
                bytes[i + packetSize * 2] == 0x47.toByte()
            ) {
                return i
            }
            i++
        }
        return -1
    }

    /**
     * Strips a fake prepended image header from disguised MPEG-TS segments while leaving normal segments untouched.
     */
    fun stripDisguisedImageHeaderIfTs(bytes: ByteArray): ByteArray {
        val offset = findMpegTsSyncOffset(bytes)
        return if (offset > 0 && offset < bytes.size) {
            bytes.copyOfRange(offset, bytes.size)
        } else {
            bytes
        }
    }

    fun isDisguisedMediaBytes(bytes: ByteArray): Boolean {
        return isHlsPlaylistBytes(bytes) ||
            isDashManifestBytes(bytes) ||
            isMp4OrWebmMagic(bytes) ||
            findMpegTsSyncOffset(bytes) >= 0
    }

    fun deriveOrigin(referer: String?): String? {
        if (referer.isNullOrBlank()) return null
        return runCatching {
            val uri = URI(referer)
            val scheme = uri.scheme?.lowercase(Locale.US) ?: return@runCatching null
            val host = uri.host ?: return@runCatching null
            if (scheme != "http" && scheme != "https") return@runCatching null
            val portPart = if (uri.port != -1 && uri.port != 80 && uri.port != 443) ":${uri.port}" else ""
            "$scheme://$host$portPart"
        }.getOrNull()
    }

    /**
     * Executes a GET request for regular websites using progressive header fallback:
     * 1) User-Agent + Referer + Cookie (without Origin — avoids 403 on CDNs rejecting unexpected Origin)
     * 2) User-Agent + Referer + Origin + Cookie (for CORS-strict CDNs)
     * 3) User-Agent + Cookie (without Referer/Origin — for CDNs blocking cross-site iframe referers)
     */
    fun executeWithHeaderFallback(
        client: OkHttpClient,
        url: String,
        userAgent: String?,
        referer: String?,
        cookie: String?,
        extraHeaders: Map<String, String> = emptyMap(),
        retryOnNonMediaBlock: Boolean = false
    ): okhttp3.Response {
        val ua = userAgent?.takeIf { it.isNotBlank() } ?: LinkProbe.DEFAULT_USER_AGENT
        val cleanRef = referer?.takeIf { it.startsWith("http://", true) || it.startsWith("https://", true) }
        val origin = deriveOrigin(cleanRef)

        val modes = buildList {
            add(Pair(cleanRef, null))
            if (cleanRef != null && origin != null) add(Pair(cleanRef, origin))
            if (cleanRef != null) add(Pair(null, null))
        }

        var lastResp: okhttp3.Response? = null
        for ((idx, mode) in modes.withIndex()) {
            val (ref, org) = mode
            val req = Request.Builder()
                .url(url)
                .get()
                .header("User-Agent", ua)
                .header("Accept", "*/*")
                .apply {
                    if (ref != null) header("Referer", ref)
                    if (org != null) header("Origin", org)
                    cookie?.takeIf { it.isNotBlank() }?.let { header("Cookie", it) }
                    extraHeaders.forEach { (k, v) -> header(k, v) }
                }
                .build()
            val resp = client.newCall(req).execute()
            if (resp.isSuccessful || resp.code == 206) {
                val hasMoreModes = idx < modes.lastIndex
                if (retryOnNonMediaBlock && hasMoreModes) {
                    val ct = resp.header("Content-Type").orEmpty().lowercase(Locale.US)
                    if (ct.startsWith("image/") || ct.contains("text/html")) {
                        val sample = runCatching { resp.peekBody(4096L).bytes() }.getOrNull() ?: ByteArray(0)
                        if (!isDisguisedMediaBytes(sample)) {
                            lastResp?.close()
                            lastResp = resp
                            continue
                        }
                    }
                }
                lastResp?.close()
                return resp
            }
            if (resp.code != 401 && resp.code != 403) {
                lastResp?.close()
                return resp
            }
            lastResp?.close()
            lastResp = resp
        }
        return lastResp ?: error("Request failed")
    }

    /**
     * When a player directly loads a quality-specific HLS media playlist (e.g. .../720p/index.m3u8
     * or .../360/playlist.m3u8), suggests likely parent master playlist URLs to discover all qualities.
     */
    fun inferCandidateMasterHlsUrls(variantUrl: String): List<String> {
        val qIdx = variantUrl.indexOf('?')
        val query = if (qIdx != -1) variantUrl.substring(qIdx) else ""
        val noQuery = if (qIdx != -1) variantUrl.substring(0, qIdx) else variantUrl
        val qualitySegRegex = Regex("/(?:144|240|360|480|540|720|1080|1440|2160)p?/[^/]+\\.m3u8$", RegexOption.IGNORE_CASE)
        if (!qualitySegRegex.containsMatchIn(noQuery)) return emptyList()
        val parentDir = noQuery.replace(qualitySegRegex, "")
        if (parentDir == noQuery || parentDir.length < 10) return emptyList()
        return listOf(
            "$parentDir/master.m3u8$query",
            "$parentDir/playlist.m3u8$query",
            "$parentDir/index.m3u8$query"
        ).distinct().filter { it != variantUrl }
    }

    fun detectPlatform(url: String): MediaPlatform {
        val host = runCatching { URI(url).host?.lowercase(Locale.US).orEmpty() }.getOrDefault("")
        val lower = url.lowercase(Locale.US)
        return when {
            host.contains("youtube.com") || host.contains("youtu.be") || host.contains("googlevideo.com") -> MediaPlatform.YOUTUBE
            host.contains("tiktok.com") || host.contains("tiktokcdn") || host.contains("musical.ly") || host.contains("byteoversea") -> MediaPlatform.TIKTOK
            host.contains("facebook.com") || host.contains("fb.watch") || host.contains("fbcdn.net") -> MediaPlatform.FACEBOOK
            host.contains("instagram.com") || host.contains("cdninstagram.com") || host.contains("threads.net") -> MediaPlatform.INSTAGRAM
            host.contains("twitter.com") || host.contains("x.com") || host.contains("twimg.com") -> MediaPlatform.TWITTER
            host.contains("reddit.com") || host.contains("redd.it") || host.contains("redditmedia.com") -> MediaPlatform.REDDIT
            host.contains("vimeo.com") || host.contains("vimeocdn.com") -> MediaPlatform.VIMEO
            host.contains("dailymotion.com") || host.contains("dmcdn.net") || host.contains("dai.ly") -> MediaPlatform.DAILYMOTION
            lower.contains(".m3u8") || lower.contains("mpegurl") -> MediaPlatform.HLS
            lower.contains(".mpd") || lower.contains("dash+xml") -> MediaPlatform.DASH
            else -> MediaPlatform.WEB
        }
    }

    fun isLikelyWebPageUrl(url: String): Boolean {
        val lower = url.lowercase(Locale.US)
        val path = lower.substringBefore('?').substringBefore('#')
        val ext = path.substringAfterLast('.', "")
        val directFileExts = setOf(
            "zip", "rar", "7z", "tar", "gz", "bz2", "xz", "iso", "img", "dmg", "bin",
            "apk", "xapk", "exe", "msi", "pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx",
            "mp4", "mkv", "avi", "mov", "webm", "m4v", "mp3", "flac", "wav", "m4a", "epub"
        )
        return ext !in directFileExts
    }

    /**
     * Parses network request URLs intercepted by WebViewClient (from both top-level pages
     * AND cross-origin iframes), including HLS (.m3u8), DASH (.mpd), YouTube googlevideo,
     * TikTok, Facebook, Instagram, X/Twitter, Reddit, Vimeo, Dailymotion, BunnyCDN, Cloudflare Stream,
     * and direct MP4/WebM/M4A/MP3/ZIP/APK files.
     */
    fun classifyInterceptedUrl(
        requestUrl: String,
        pageUrl: String,
        pageTitle: String,
        userAgent: String?,
        cookie: String?,
        requestHeaders: Map<String, String> = emptyMap()
    ): DetectedMediaItem? {
        if (!requestUrl.startsWith("http://", true) && !requestUrl.startsWith("https://", true)) {
            return null
        }
        val lower = requestUrl.lowercase(Locale.US)
        val cleanPath = lower.substringBefore('?').substringBefore('#')
        val ext = cleanPath.substringAfterLast('.', "")
        if (ext in IGNORED_EXTENSIONS) return null
        if (isLikelyJunkMediaUrl(requestUrl)) return null
        if (AdBlocker.isAdRequest(requestUrl, pageUrl)) return null

        val headerReferer = requestHeaders.entries.firstOrNull { it.key.equals("Referer", true) }?.value
        val headerUa = requestHeaders.entries.firstOrNull { it.key.equals("User-Agent", true) }?.value
        val effectiveReferer = headerReferer?.takeIf { it.startsWith("http") } ?: pageUrl
        val effectiveUa = headerUa?.takeIf { it.isNotBlank() } ?: userAgent
        val platform = detectPlatform(pageUrl).let {
            if (it == MediaPlatform.WEB) detectPlatform(requestUrl) else it
        }

        // 1. YouTube googlevideo videoplayback
        if (lower.contains("googlevideo.com/videoplayback")) {
            if (lower.contains("ump=1") || lower.contains("sabr=1") || lower.contains("source=yt_otf")) {
                return null
            }
            val params = parseQueryParams(requestUrl)
            val itag = params["itag"]?.toIntOrNull()
            val mimeParam = params["mime"].orEmpty()
            if (mimeParam.startsWith("text/", true) || mimeParam.startsWith("image/", true)) {
                return null
            }
            val clen = params["clen"]?.toLongOrNull() ?: -1L
            if (clen in 0L..50_000L) return null
            val dur = params["dur"]?.toDoubleOrNull()?.toLong()?.takeIf { it > 0L } ?: -1L
            val info = mapYouTubeItag(itag, mimeParam)
            val cleanUrl = stripQueryParams(requestUrl, RANGE_NOISE_PARAMS)
            return DetectedMediaItem(
                url = cleanUrl,
                title = pageTitle.ifBlank { "YouTube Video" },
                qualityLabel = info.label,
                resolutionHeight = info.height,
                format = info.format,
                mimeType = mimeParam.ifBlank { if (info.isAudio) "audio/mp4" else "video/mp4" },
                contentLength = clen,
                durationSeconds = dur,
                platform = MediaPlatform.YOUTUBE,
                isAudioOnly = info.isAudio,
                referer = effectiveReferer,
                userAgent = effectiveUa,
                cookie = cookie,
                sourcePageUrl = pageUrl
            )
        }

        // 2. HLS m3u8 playlists (including extensionless / query-param routes)
        val isHlsUrl = ext == "m3u8" ||
            lower.contains(".m3u8?") ||
            lower.contains("format=m3u8") ||
            lower.contains("type=hls") ||
            lower.contains("mpegurl") ||
            cleanPath.endsWith("/playlist.m3u") ||
            cleanPath.endsWith("/master.m3u") ||
            cleanPath.contains("/hlsplaylist") ||
            (cleanPath.contains("chunklist") && !cleanPath.endsWith(".ts"))
        if (isHlsUrl) {
            val qualityGuess = guessQualityFromUrl(requestUrl, false)
            return DetectedMediaItem(
                url = requestUrl,
                title = pageTitle.ifBlank { "${platform.labelVi} Video" },
                qualityLabel = if (qualityGuess.second > 0) "${qualityGuess.first} (HLS)" else "HLS Stream",
                resolutionHeight = qualityGuess.second,
                format = "MP4",
                mimeType = "application/vnd.apple.mpegurl",
                platform = if (platform == MediaPlatform.WEB) MediaPlatform.HLS else platform,
                isHls = true,
                referer = effectiveReferer,
                userAgent = effectiveUa,
                cookie = cookie,
                sourcePageUrl = pageUrl
            )
        }

        // 3. MPEG-DASH .mpd manifests (Reddit, Facebook, Vimeo, YouTube, generic DASH players)
        val isDashUrl = ext == "mpd" ||
            lower.contains(".mpd?") ||
            lower.contains("format=dash") ||
            lower.contains("dash+xml") ||
            cleanPath.contains("/dashplaylist")
        if (isDashUrl) {
            return DetectedMediaItem(
                url = requestUrl,
                title = pageTitle.ifBlank { "${platform.labelVi} Video" },
                qualityLabel = "DASH Stream",
                resolutionHeight = 0,
                format = "MP4",
                mimeType = "application/dash+xml",
                platform = if (platform == MediaPlatform.WEB) MediaPlatform.DASH else platform,
                isDash = true,
                referer = effectiveReferer,
                userAgent = effectiveUa,
                cookie = cookie,
                sourcePageUrl = pageUrl
            )
        }

        // 4. Direct media extensions & known social/streaming CDNs (even without .mp4 extension!)
        val isMediaExt = ext in setOf("mp4", "webm", "m4v", "m4a", "mp3", "mov", "mkv", "aac", "flac", "wav", "ogg")
        val isKnownVideoCdn = (lower.contains("tiktokcdn") || lower.contains("byteoversea") ||
            lower.contains("fbcdn.net") || lower.contains("cdninstagram.com") ||
            lower.contains("video.twimg.com") || lower.contains("v.redd.it") ||
            lower.contains("vimeocdn.com") || lower.contains("vod-progressive.akamaized.net") ||
            lower.contains("dmcdn.net") || lower.contains("cloudflarestream.com") ||
            lower.contains("videodelivery.net") || lower.contains("bilivideo.com") ||
            lower.contains("bilivideo.cn") || lower.contains("okcdn.ru")) &&
            (lower.contains(".mp4") || lower.contains("mime_type=video") || lower.contains("video") ||
                lower.contains("dash_") || lower.contains("audio") || lower.contains("play"))
        val acceptHeader = requestHeaders.entries.firstOrNull { it.key.equals("Accept", true) }?.value.orEmpty().lowercase(Locale.US)
        val isVideoAccept = acceptHeader.startsWith("video/") || acceptHeader.startsWith("audio/")

        if (isMediaExt || isKnownVideoCdn || isVideoAccept) {
            // Skip tiny DASH init segments
            if (cleanPath.endsWith("/init.mp4") || lower.contains("_init.mp4")) return null
            val cleanUrl = stripQueryParams(requestUrl, RANGE_NOISE_PARAMS)
            val isAudio = ext in setOf("mp3", "m4a", "aac", "flac", "wav", "ogg") ||
                lower.contains("audio_") || lower.contains("mime=audio") || lower.contains("mime_type=audio") ||
                acceptHeader.startsWith("audio/")
            val format = when {
                ext == "webm" -> "WEBM"
                ext == "m4a" || (isAudio && lower.contains("mp4")) -> "M4A"
                ext == "mp3" -> "MP3"
                ext == "mkv" -> "MKV"
                ext == "mov" -> "MOV"
                ext == "aac" -> "AAC"
                ext == "ogg" -> "OGG"
                isAudio -> "M4A"
                else -> "MP4"
            }
            val qualityGuess = guessQualityFromUrl(cleanUrl, isAudio)
            val mime = when {
                isAudio && format == "MP3" -> "audio/mpeg"
                isAudio && format == "OGG" -> "audio/ogg"
                isAudio -> "audio/mp4"
                format == "WEBM" -> "video/webm"
                else -> "video/mp4"
            }
            return DetectedMediaItem(
                url = cleanUrl,
                title = pageTitle.ifBlank { "${platform.labelVi} Media" },
                qualityLabel = qualityGuess.first,
                resolutionHeight = qualityGuess.second,
                format = format,
                mimeType = mime,
                platform = platform,
                isAudioOnly = isAudio,
                referer = effectiveReferer,
                userAgent = effectiveUa,
                cookie = cookie,
                sourcePageUrl = pageUrl
            )
        }

        // 5. Direct downloadable archives/docs/APKs
        if (ext in setOf("zip", "rar", "7z", "apk", "pdf", "iso", "exe", "bin", "tar", "gz")) {
            val fileName = requestUrl.substringAfterLast('/').substringBefore('?').ifBlank { "file.$ext" }
            return DetectedMediaItem(
                url = requestUrl,
                title = fileName,
                qualityLabel = ext.uppercase(Locale.US),
                format = ext.uppercase(Locale.US),
                mimeType = "application/octet-stream",
                platform = platform,
                referer = effectiveReferer,
                userAgent = effectiveUa,
                cookie = cookie,
                sourcePageUrl = pageUrl
            )
        }

        return null
    }

    /**
     * Parses JSON returned by WebMediaSnifferJs injected into the active WebView.
     */
    fun parseJsExtractedJson(
        jsonString: String,
        pageUrl: String,
        pageTitle: String,
        userAgent: String?,
        cookie: String?
    ): List<DetectedMediaItem> {
        val result = mutableListOf<DetectedMediaItem>()
        val pagePlatform = detectPlatform(pageUrl)
        runCatching {
            val arr = JSONArray(jsonString)
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val rawUrl = obj.optString("url").trim()
                if (!rawUrl.startsWith("http://", true) && !rawUrl.startsWith("https://", true)) continue
                val url = stripQueryParams(rawUrl, RANGE_NOISE_PARAMS)
                val label = obj.optString("quality").ifBlank { "Auto" }
                val height = obj.optInt("height", parseHeightFromLabel(label))
                val mime = obj.optString("mime").ifBlank { "video/mp4" }
                val rawSize = obj.optLong("size", -1L)
                val duration = obj.optLong("duration", -1L).takeIf { it > 0L } ?: -1L
                val bitrate = obj.optLong("bitrate", -1L).takeIf { it > 0L } ?: -1L
                val isEstimated = rawSize <= 0L && bitrate > 0L && duration > 0L
                val effectiveSize = if (rawSize > 0L) rawSize else if (isEstimated) (bitrate * duration) / 8L else -1L
                val isAudio = obj.optBoolean("isAudio", mime.startsWith("audio/"))
                val itemPlatform = if (pagePlatform != MediaPlatform.WEB) pagePlatform else detectPlatform(url)
                val itemTitle = obj.optString("title").ifBlank { pageTitle }.ifBlank { "${itemPlatform.labelVi} Media" }
                val lowerUrl = url.lowercase(Locale.US)
                val isHls = lowerUrl.contains(".m3u8") || mime.contains("mpegurl", true)
                val isDash = !isHls && (lowerUrl.contains(".mpd") || mime.contains("dash+xml", true))
                val companionAudioUrl = obj.optString("companionAudioUrl").trim().takeIf {
                    it.startsWith("http://", true) || it.startsWith("https://", true)
                }?.let { stripQueryParams(it, RANGE_NOISE_PARAMS) }
                val companionAudioMime = obj.optString("companionAudioMime").trim().takeIf { it.isNotBlank() }
                val companionAudioSize = obj.optLong("companionAudioSize", -1L)
                val format = when {
                    (isHls || isDash) && isAudio -> "M4A"
                    isHls || isDash -> "MP4"
                    isAudio && mime.contains("webm", true) -> "WEBM"
                    isAudio && mime.contains("mpeg", true) -> "MP3"
                    isAudio -> "M4A"
                    mime.contains("webm", true) -> "WEBM"
                    else -> "MP4"
                }
                result.add(
                    DetectedMediaItem(
                        url = url,
                        title = itemTitle,
                        qualityLabel = label,
                        resolutionHeight = height,
                        format = format,
                        mimeType = mime,
                        contentLength = effectiveSize,
                        durationSeconds = duration,
                        bitrateBps = bitrate,
                        isEstimatedSize = isEstimated,
                        platform = itemPlatform,
                        isAudioOnly = isAudio,
                        isHls = isHls,
                        isDash = isDash,
                        referer = pageUrl,
                        userAgent = userAgent,
                        cookie = cookie,
                        companionAudioUrl = companionAudioUrl,
                        companionAudioMime = companionAudioMime,
                        companionAudioSize = companionAudioSize,
                        companionAudioUserAgent = if (companionAudioUrl != null) userAgent else null,
                        sourcePageUrl = pageUrl
                    )
                )
            }
        }
        return result
    }

    /**
     * Fetches and expands an HLS Master Playlist (.m3u8) into all resolution variants
     * (2160p, 1440p, 1080p, 720p, 480p, 360p, 240p...) plus any dedicated audio tracks.
     * Also estimates duration & total byte size so options never show unknown/tiny manifest sizes.
     */
    suspend fun expandHlsMasterPlaylist(
        client: OkHttpClient,
        hlsItem: DetectedMediaItem
    ): List<DetectedMediaItem> = withContext(Dispatchers.IO) {
        runCatching {
            val (fetchedUrl, text) = executeWithHeaderFallback(
                client = client,
                url = hlsItem.url,
                userAgent = hlsItem.userAgent,
                referer = hlsItem.referer,
                cookie = hlsItem.cookie
            ).use { resp ->
                if (!resp.isSuccessful) return@use null
                val body = resp.body?.string().orEmpty()
                if (!body.contains("#EXTM3U")) return@use null
                resp.request.url.toString() to body
            } ?: return@runCatching emptyList()

            val baseUrl = URL(fetchedUrl)
            if (!text.contains("#EXT-X-STREAM-INF")) {
                // Player loaded a single quality media playlist; check if a parent master playlist exists first.
                for (candidateMaster in inferCandidateMasterHlsUrls(fetchedUrl)) {
                    val masterResult = runCatching {
                        executeWithHeaderFallback(
                            client = client,
                            url = candidateMaster,
                            userAgent = hlsItem.userAgent,
                            referer = hlsItem.referer,
                            cookie = hlsItem.cookie
                        ).use { resp ->
                            if (!resp.isSuccessful) return@use null
                            val body = resp.body?.string().orEmpty()
                            if (body.contains("#EXTM3U") && body.contains("#EXT-X-STREAM-INF")) {
                                URL(resp.request.url.toString()) to body
                            } else null
                        }
                    }.getOrNull()
                    if (masterResult != null) {
                        val variants = parseHlsMasterVariants(
                            text = masterResult.second,
                            baseUrl = masterResult.first,
                            hlsItem = hlsItem.copy(url = masterResult.first.toString(), contentLength = -1L, isEstimatedSize = false)
                        )
                        if (variants.isNotEmpty()) {
                            return@runCatching enrichHlsVariantsWithDuration(client, variants, hlsItem)
                        }
                    }
                }

                val dur = parseHlsDurationSeconds(text).takeIf { it > 0L } ?: hlsItem.durationSeconds
                val estBytes = estimateHlsMediaPlaylistSizeBytes(client, text, baseUrl, hlsItem)
                val qualityGuess = guessQualityFromUrl(fetchedUrl, hlsItem.isAudioOnly)
                return@runCatching listOf(
                    hlsItem.copy(
                        url = fetchedUrl,
                        durationSeconds = dur,
                        qualityLabel = if (qualityGuess.second > 0) qualityGuess.first else hlsItem.qualityLabel,
                        resolutionHeight = if (qualityGuess.second > 0) qualityGuess.second else hlsItem.resolutionHeight,
                        contentLength = if (estBytes > 0L) estBytes else -1L,
                        isEstimatedSize = estBytes > 0L
                    )
                )
            }

            val rawVariants = parseHlsMasterVariants(
                text = text,
                baseUrl = baseUrl,
                hlsItem = hlsItem.copy(contentLength = -1L, isEstimatedSize = false)
            )
            enrichHlsVariantsWithDuration(client, rawVariants, hlsItem)
        }.getOrDefault(emptyList())
    }

    private fun enrichHlsVariantsWithDuration(
        client: OkHttpClient,
        variants: List<DetectedMediaItem>,
        parentItem: DetectedMediaItem
    ): List<DetectedMediaItem> {
        if (variants.isEmpty()) return variants
        var knownDur = parentItem.durationSeconds.takeIf { it > 0L } ?: -1L
        if (knownDur <= 0L) {
            val sampleVariant = variants.firstOrNull { !it.isAudioOnly } ?: variants.firstOrNull()
            if (sampleVariant != null) {
                knownDur = runCatching {
                    executeWithHeaderFallback(
                        client = client,
                        url = sampleVariant.url,
                        userAgent = sampleVariant.userAgent,
                        referer = sampleVariant.referer,
                        cookie = sampleVariant.cookie
                    ).use { resp ->
                        if (!resp.isSuccessful) -1L
                        else parseHlsDurationSeconds(resp.body?.string().orEmpty())
                    }
                }.getOrDefault(-1L)
            }
        }
        if (knownDur <= 0L) return variants
        return variants.map { v ->
            val estSize = if (v.bitrateBps > 0L) (v.bitrateBps * knownDur) / 8L else v.contentLength
            v.copy(
                durationSeconds = knownDur,
                contentLength = if (estSize > 0L) estSize else -1L,
                isEstimatedSize = estSize > 0L
            )
        }
    }

    private fun estimateHlsMediaPlaylistSizeBytes(
        client: OkHttpClient,
        playlistText: String,
        baseUrl: URL,
        hlsItem: DetectedMediaItem
    ): Long {
        val segUrls = playlistText.lines()
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("#") }
        if (segUrls.isEmpty()) return -1L
        val sampleIndex = if (segUrls.size >= 3) 1 else 0
        val sampleUrl = runCatching { URL(baseUrl, segUrls[sampleIndex]).toString() }.getOrNull() ?: return -1L
        val sampleBytes = runCatching {
            executeWithHeaderFallback(
                client = client,
                url = sampleUrl,
                userAgent = hlsItem.userAgent,
                referer = hlsItem.referer,
                cookie = hlsItem.cookie,
                extraHeaders = mapOf("Range" to "bytes=0-0")
            ).use { resp ->
                if (!resp.isSuccessful && resp.code != 206) return@use -1L
                val fromRange = resp.header("Content-Range")?.substringAfterLast('/')?.toLongOrNull() ?: -1L
                if (fromRange > 0L) fromRange
                else resp.header("Content-Length")?.toLongOrNull()?.takeIf { it > 1L } ?: -1L
            }
        }.getOrDefault(-1L)
        return if (sampleBytes > 0L) sampleBytes * segUrls.size else -1L
    }

    internal fun parseHlsMasterVariants(
        text: String,
        baseUrl: URL,
        hlsItem: DetectedMediaItem
    ): List<DetectedMediaItem> {
        val lines = text.lines()
        val videoVariants = mutableListOf<DetectedMediaItem>()
        val audioByGroup = LinkedHashMap<String, DetectedMediaItem>()
        val audioVariants = mutableListOf<DetectedMediaItem>()
        var pendingInfo: String? = null
        var defaultAudioTrack: DetectedMediaItem? = null

        for (line in lines) {
            val trimmed = line.trim()
            if (trimmed.startsWith("#EXT-X-MEDIA:") && trimmed.contains("TYPE=AUDIO", true)) {
                val uriMatch = Regex("URI=\"([^\"]+)\"").find(trimmed)?.groupValues?.getOrNull(1)
                val nameMatch = Regex("NAME=[\"']?([^\"',]+)[\"']?").find(trimmed)?.groupValues?.getOrNull(1)
                val groupId = Regex("GROUP-ID=[\"']?([^\"',]+)[\"']?").find(trimmed)?.groupValues?.getOrNull(1)
                val isDefault = trimmed.contains("DEFAULT=YES", true)
                if (!uriMatch.isNullOrBlank()) {
                    val audioUrl = runCatching { URL(baseUrl, uriMatch).toString() }.getOrNull() ?: continue
                    val audioItem = hlsItem.copy(
                        url = audioUrl,
                        qualityLabel = if (!nameMatch.isNullOrBlank()) "Audio ($nameMatch)" else "Audio (HLS)",
                        resolutionHeight = 0,
                        format = "M4A",
                        mimeType = "application/vnd.apple.mpegurl",
                        contentLength = -1L,
                        isEstimatedSize = false,
                        isAudioOnly = true,
                        isHls = true,
                        isDash = false
                    )
                    audioVariants.add(audioItem)
                    if (!groupId.isNullOrBlank() && (isDefault || !audioByGroup.containsKey(groupId))) {
                        audioByGroup[groupId] = audioItem
                    }
                    if (isDefault || defaultAudioTrack == null) {
                        defaultAudioTrack = audioItem
                    }
                }
            } else if (trimmed.startsWith("#EXT-X-STREAM-INF:")) {
                pendingInfo = trimmed
            } else if (trimmed.isNotEmpty() && !trimmed.startsWith("#") && pendingInfo != null) {
                val variantUrl = runCatching { URL(baseUrl, trimmed).toString() }.getOrNull()
                if (variantUrl != null) {
                    val resMatch = Regex("RESOLUTION=(\\d+)x(\\d+)").find(pendingInfo)
                    val w = resMatch?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 0
                    val h = resMatch?.groupValues?.getOrNull(2)?.toIntOrNull() ?: 0
                    // For portrait streams (e.g. 720x1280) use the smaller dimension as the standard quality label (720p)
                    val height = when {
                        w > 0 && h > 0 -> minOf(w, h)
                        h > 0 -> h
                        else -> guessQualityFromUrl(variantUrl, false).second
                    }
                    val bwMatch = Regex("(?:AVERAGE-)?BANDWIDTH=(\\d+)").find(pendingInfo)
                    val bps = bwMatch?.groupValues?.getOrNull(1)?.toLongOrNull() ?: -1L
                    val nameAttr = Regex("NAME=[\"']?([^\"',]+)[\"']?").find(pendingInfo)?.groupValues?.getOrNull(1)
                    val audioGroupRef = Regex("AUDIO=[\"']?([^\"',]+)[\"']?").find(pendingInfo)?.groupValues?.getOrNull(1)
                    val matchedAudio = audioGroupRef?.let { audioByGroup[it] } ?: defaultAudioTrack
                    val kbps = if (bps > 0L) bps / 1000L else 0L
                    val label = when {
                        !nameAttr.isNullOrBlank() && Regex("\\d{3,4}p", RegexOption.IGNORE_CASE).containsMatchIn(nameAttr) -> nameAttr
                        height >= 2160 -> "2160p 4K"
                        height >= 1440 -> "1440p 2K"
                        height >= 1080 -> "1080p FHD"
                        height >= 720 -> "720p HD"
                        height >= 480 -> "480p SD"
                        height > 0 -> "${height}p"
                        !nameAttr.isNullOrBlank() -> nameAttr
                        kbps > 0 -> "${kbps} kbps"
                        else -> "HLS Stream"
                    }
                    val estSize = if (bps > 0L && hlsItem.durationSeconds > 0L) (bps * hlsItem.durationSeconds) / 8L else -1L
                    videoVariants.add(
                        hlsItem.copy(
                            url = variantUrl,
                            qualityLabel = label,
                            resolutionHeight = height,
                            bitrateBps = bps,
                            contentLength = estSize,
                            isEstimatedSize = estSize > 0L,
                            isHls = true,
                            isDash = false,
                            companionAudioUrl = matchedAudio?.url,
                            companionAudioMime = matchedAudio?.mimeType,
                            companionAudioUserAgent = if (matchedAudio != null) hlsItem.userAgent else null
                        )
                    )
                }
                pendingInfo = null
            }
        }

        // Deduplicate identical heights cleanly (keep highest bandwidth per resolution height)
        val dedupedVideos = videoVariants
            .sortedWith(compareByDescending<DetectedMediaItem> { it.resolutionHeight }.thenByDescending { it.bitrateBps })
            .distinctBy { if (it.resolutionHeight > 0) "h:${it.resolutionHeight}" else "u:${it.url}" }

        return dedupedVideos + audioVariants.distinctBy { it.url }
    }

    /**
     * Fetches and expands an MPEG-DASH (.mpd) manifest into multi-quality video streams
     * (paired with the best companion audio track when present) plus standalone audio options.
     */
    suspend fun expandDashManifest(
        client: OkHttpClient,
        dashItem: DetectedMediaItem
    ): List<DetectedMediaItem> = withContext(Dispatchers.IO) {
        runCatching {
            executeWithHeaderFallback(
                client = client,
                url = dashItem.url,
                userAgent = dashItem.userAgent,
                referer = dashItem.referer,
                cookie = dashItem.cookie
            ).use { resp ->
                if (!resp.isSuccessful) return@use emptyList()
                val xml = resp.body?.string().orEmpty()
                if (!xml.contains("<MPD", ignoreCase = true)) return@use emptyList()
                parseDashMpdXml(
                    xml = xml,
                    baseUrl = URL(resp.request.url.toString()),
                    dashItem = dashItem.copy(contentLength = -1L, isEstimatedSize = false)
                )
            }
        }.getOrDefault(emptyList())
    }

    /**
     * Pure-Kotlin MPD parser (works cleanly in JVM unit tests without android.util.Xml or org.json).
     */
    fun parseDashMpdXml(
        xml: String,
        baseUrl: URL,
        dashItem: DetectedMediaItem
    ): List<DetectedMediaItem> {
        val duration = parseIsoDurationSeconds(
            Regex("mediaPresentationDuration=\"([^\"]+)\"").find(xml)?.groupValues?.getOrNull(1)
        ).takeIf { it > 0L } ?: dashItem.durationSeconds

        data class DashRep(
            val url: String,
            val mimeType: String,
            val height: Int,
            val bandwidth: Long,
            val isAudio: Boolean
        )

        val videoReps = mutableListOf<DashRep>()
        val audioReps = mutableListOf<DashRep>()

        val adaptationRegex = Regex("<AdaptationSet\\b([^>]*)>(.*?)</AdaptationSet>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
        val repRegex = Regex("<Representation\\b([^>]*)>(.*?)</Representation>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
        val baseUrlTagRegex = Regex("<BaseURL[^>]*>([^<]+)</BaseURL>", RegexOption.IGNORE_CASE)

        for (asMatch in adaptationRegex.findAll(xml)) {
            val asAttrs = asMatch.groupValues[1]
            val asBody = asMatch.groupValues[2]
            val asMime = Regex("mimeType=\"([^\"]+)\"").find(asAttrs)?.groupValues?.getOrNull(1).orEmpty()
            val asContentType = Regex("contentType=\"([^\"]+)\"").find(asAttrs)?.groupValues?.getOrNull(1).orEmpty()

            for (repMatch in repRegex.findAll(asBody)) {
                val repAttrs = repMatch.groupValues[1]
                val repBody = repMatch.groupValues[2]
                val repBaseRaw = baseUrlTagRegex.find(repBody)?.groupValues?.getOrNull(1)?.trim()
                    ?.replace("&amp;", "&") ?: continue
                val fullUrl = runCatching { URL(baseUrl, repBaseRaw).toString() }.getOrNull() ?: continue
                val mime = Regex("mimeType=\"([^\"]+)\"").find(repAttrs)?.groupValues?.getOrNull(1)
                    ?: asMime.ifBlank { "video/mp4" }
                val isAudio = asContentType.equals("audio", true) || mime.startsWith("audio/", true)
                val height = Regex("height=\"(\\d+)\"").find(repAttrs)?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 0
                val bw = Regex("bandwidth=\"(\\d+)\"").find(repAttrs)?.groupValues?.getOrNull(1)?.toLongOrNull() ?: -1L
                val rep = DashRep(fullUrl, mime, height, bw, isAudio)
                if (isAudio) audioReps.add(rep) else videoReps.add(rep)
            }
        }

        val bestAudio = audioReps.maxByOrNull { it.bandwidth }
        val results = mutableListOf<DetectedMediaItem>()
        val seenHeights = HashSet<Int>()

        for (v in videoReps.sortedWith(compareByDescending<DashRep> { it.height }.thenByDescending { it.bandwidth })) {
            if (v.height > 0 && !seenHeights.add(v.height)) continue
            val totalBps = if (v.bandwidth > 0L && (bestAudio?.bandwidth ?: 0L) > 0L) {
                v.bandwidth + (bestAudio?.bandwidth ?: 0L)
            } else v.bandwidth
            val estSize = if (totalBps > 0L && duration > 0L) (totalBps * duration) / 8L else -1L
            val label = when {
                v.height >= 2160 -> "2160p 4K"
                v.height >= 1440 -> "1440p 2K"
                v.height >= 1080 -> "1080p FHD"
                v.height >= 720 -> "720p HD"
                v.height >= 480 -> "480p SD"
                v.height > 0 -> "${v.height}p"
                v.bandwidth > 0 -> "${v.bandwidth / 1000L} kbps"
                else -> "Video"
            }
            val isWebm = v.mimeType.contains("webm", true)
            results.add(
                dashItem.copy(
                    url = v.url,
                    qualityLabel = label,
                    resolutionHeight = v.height,
                    format = if (isWebm) "WEBM" else "MP4",
                    mimeType = if (isWebm) "video/webm" else "video/mp4",
                    durationSeconds = duration,
                    bitrateBps = totalBps,
                    contentLength = estSize,
                    isEstimatedSize = estSize > 0L,
                    isHls = false,
                    isDash = false,
                    companionAudioUrl = bestAudio?.url,
                    companionAudioMime = bestAudio?.mimeType,
                    companionAudioUserAgent = if (bestAudio != null) dashItem.userAgent else null
                )
            )
        }

        if (bestAudio != null) {
            val estAudSize = if (bestAudio.bandwidth > 0L && duration > 0L) (bestAudio.bandwidth * duration) / 8L else -1L
            val kbps = (bestAudio.bandwidth / 1000L).coerceAtLeast(64L)
            results.add(
                dashItem.copy(
                    url = bestAudio.url,
                    qualityLabel = "Audio ${kbps}k",
                    resolutionHeight = 0,
                    format = if (bestAudio.mimeType.contains("webm", true)) "WEBM" else "M4A",
                    mimeType = bestAudio.mimeType,
                    durationSeconds = duration,
                    bitrateBps = bestAudio.bandwidth,
                    contentLength = estAudSize,
                    isEstimatedSize = estAudSize > 0L,
                    isAudioOnly = true,
                    isHls = false,
                    isDash = false
                )
            )
        }

        return results
    }

    fun parseIsoDurationSeconds(iso: String?): Long {
        if (iso.isNullOrBlank()) return -1L
        val match = Regex("PT(?:(\\d+)H)?(?:(\\d+)M)?(?:([0-9.]+)S)?", RegexOption.IGNORE_CASE).find(iso) ?: return -1L
        val h = match.groupValues[1].toLongOrNull() ?: 0L
        val m = match.groupValues[2].toLongOrNull() ?: 0L
        val s = match.groupValues[3].toDoubleOrNull()?.toLong() ?: 0L
        val total = h * 3600L + m * 60L + s
        return if (total > 0L) total else -1L
    }

    /**
     * Probes an individual DetectedMediaItem for accurate Content-Length,
     * hidden HLS/DASH Content-Type, or HLS total duration (#EXTINF sum).
     */
    suspend fun probeMediaMetadata(
        client: OkHttpClient,
        item: DetectedMediaItem
    ): DetectedMediaItem = withContext(Dispatchers.IO) {
        if (item.isHls) {
            return@withContext runCatching {
                executeWithHeaderFallback(
                    client = client,
                    url = item.url,
                    userAgent = item.userAgent,
                    referer = item.referer,
                    cookie = item.cookie
                ).use { resp ->
                    if (!resp.isSuccessful) return@use item
                    val text = resp.body?.string().orEmpty()
                    if (!text.contains("#EXTM3U")) return@use item
                    val dur = parseHlsDurationSeconds(text).takeIf { it > 0L } ?: item.durationSeconds
                    val estSize = when {
                        item.contentLength > 0L && !item.isEstimatedSize && item.contentLength > 100_000L -> item.contentLength
                        item.bitrateBps > 0L && dur > 0L -> (item.bitrateBps * dur) / 8L
                        !text.contains("#EXT-X-STREAM-INF") -> estimateHlsMediaPlaylistSizeBytes(
                            client, text, URL(resp.request.url.toString()), item
                        )
                        else -> -1L
                    }
                    item.copy(
                        durationSeconds = dur,
                        contentLength = estSize,
                        isEstimatedSize = estSize > 0L
                    )
                }
            }.getOrDefault(item)
        }

        if (item.isDash) return@withContext item
        if (item.contentLength > 0L) return@withContext item

        val probeResult = LinkProbe(client).probe(
            url = item.url,
            userAgent = item.userAgent,
            referer = item.referer,
            cookie = item.cookie,
            suggestedFileName = item.suggestedFileName,
            suggestedMimeType = item.mimeType
        )
        if (probeResult.isSuccess) {
            val probedMime = probeResult.mimeType.lowercase(Locale.US)
            val discoveredHls = probedMime.contains("mpegurl")
            val discoveredDash = !discoveredHls && probedMime.contains("dash+xml")
            if (discoveredHls || discoveredDash) {
                // Never keep the tiny text manifest size (e.g. 500 bytes) as the video file size
                return@withContext item.copy(
                    contentLength = -1L,
                    isEstimatedSize = false,
                    mimeType = probeResult.mimeType.ifBlank { item.mimeType },
                    isHls = discoveredHls,
                    isDash = discoveredDash,
                    qualityLabel = if (discoveredHls) "HLS Stream" else "DASH Stream"
                )
            }
            if (probedMime.startsWith("text/") || probedMime.contains("html") ||
                probedMime.contains("json") || probedMime.startsWith("image/")
            ) {
                return@withContext item
            }
            item.copy(
                contentLength = if (probeResult.contentLength > 0L) probeResult.contentLength else item.contentLength,
                isEstimatedSize = if (probeResult.contentLength > 0L) false else item.isEstimatedSize,
                mimeType = probeResult.mimeType.ifBlank { item.mimeType }
            )
        } else {
            // Also check disguised streams directly when LinkProbe got image/* or text/*
            val err = probeResult.errorMessage.orEmpty()
            if (err.contains("image/", true) || err.contains("text/", true) || err.contains("octet-stream", true)) {
                val sniffed = runCatching {
                    executeWithHeaderFallback(
                        client = client,
                        url = item.url,
                        userAgent = item.userAgent,
                        referer = item.referer,
                        cookie = item.cookie,
                        extraHeaders = mapOf("Range" to "bytes=0-4095")
                    ).use { resp ->
                        if (!resp.isSuccessful && resp.code != 206) return@use null
                        val sample = resp.peekBody(4096L).bytes()
                        when {
                            isHlsPlaylistBytes(sample) -> item.copy(
                                contentLength = -1L,
                                isEstimatedSize = false,
                                mimeType = "application/vnd.apple.mpegurl",
                                isHls = true,
                                isDash = false,
                                qualityLabel = "HLS Stream"
                            )
                            isDashManifestBytes(sample) -> item.copy(
                                contentLength = -1L,
                                isEstimatedSize = false,
                                mimeType = "application/dash+xml",
                                isHls = false,
                                isDash = true,
                                qualityLabel = "DASH Stream"
                            )
                            else -> null
                        }
                    }
                }.getOrNull()
                if (sniffed != null) return@withContext sniffed
            }
            item
        }
    }

    fun parseHlsDurationSeconds(playlistText: String): Long {
        if (playlistText.isBlank()) return -1L
        var total = 0.0
        val regex = Regex("#EXTINF:([0-9]+(?:\\.[0-9]+)?)")
        regex.findAll(playlistText).forEach { match ->
            val sec = match.groupValues.getOrNull(1)?.toDoubleOrNull() ?: 0.0
            total += sec
        }
        return total.toLong().takeIf { it > 0L } ?: -1L
    }

    /**
     * When a page only exposes muxed video+audio streams, synthesizes an "Audio Only" option
     * backed by on-device AudioTrackExtractor.
     */
    fun synthesizeAudioOption(items: List<DetectedMediaItem>, audioLabel: String): DetectedMediaItem? {
        if (items.any { it.isAudioOnly && !it.extractAudioFromVideo }) return null
        val bestVideo = items
            .filter { !it.isAudioOnly }
            .sortedWith(
                compareBy<DetectedMediaItem> { it.isHls || it.isDash }
                    .thenByDescending { it.resolutionHeight }
                    .thenByDescending { it.contentLength }
            )
            .firstOrNull() ?: return null

        val duration = bestVideo.durationSeconds.takeIf { it > 0L }
            ?: items.maxOfOrNull { it.durationSeconds }?.takeIf { it > 0L }
            ?: -1L
        val estAudioBytes = if (duration > 0L) (128_000L * duration) / 8L else -1L

        return bestVideo.copy(
            qualityLabel = audioLabel,
            resolutionHeight = 0,
            format = "M4A",
            mimeType = "audio/mp4",
            contentLength = estAudioBytes,
            durationSeconds = duration,
            bitrateBps = 128_000L,
            isEstimatedSize = estAudioBytes > 0L,
            isAudioOnly = true,
            extractAudioFromVideo = true
        )
    }

    private data class ItagInfo(val label: String, val height: Int, val format: String, val isAudio: Boolean)

    private fun mapYouTubeItag(itag: Int?, mime: String): ItagInfo {
        return when (itag) {
            18 -> ItagInfo("360p MP4", 360, "MP4", false)
            22 -> ItagInfo("720p HD", 720, "MP4", false)
            37 -> ItagInfo("1080p FHD", 1080, "MP4", false)
            137, 299 -> ItagInfo("1080p Video", 1080, "MP4", false)
            136, 298 -> ItagInfo("720p Video", 720, "MP4", false)
            135 -> ItagInfo("480p Video", 480, "MP4", false)
            134 -> ItagInfo("360p Video", 360, "MP4", false)
            133 -> ItagInfo("240p Video", 240, "MP4", false)
            160 -> ItagInfo("144p Video", 144, "MP4", false)
            248, 303 -> ItagInfo("1080p WebM", 1080, "WEBM", false)
            247, 302 -> ItagInfo("720p WebM", 720, "WEBM", false)
            140 -> ItagInfo("Audio 128k", 0, "M4A", true)
            141 -> ItagInfo("Audio 256k", 0, "M4A", true)
            251 -> ItagInfo("Audio Opus", 0, "WEBM", true)
            else -> {
                val isAudio = mime.startsWith("audio/", ignoreCase = true)
                if (isAudio) ItagInfo("Audio", 0, "M4A", true)
                else ItagInfo("Video Stream", 480, "MP4", false)
            }
        }
    }

    private fun guessQualityFromUrl(url: String, isAudio: Boolean): Pair<String, Int> {
        if (isAudio) return "Audio" to 0
        val lower = url.lowercase(Locale.US)
        val resPair = Regex("/(\\d{3,4})x(\\d{3,4})/").find(lower)?.let {
            val w = it.groupValues[1].toIntOrNull() ?: 0
            val h = it.groupValues[2].toIntOrNull() ?: 0
            val effective = minOf(w, h).takeIf { v -> v in 144..2160 } ?: h
            if (effective in 144..2160) return "${effective}p" to effective else null
        }
        if (resPair != null) return resPair
        return when {
            Regex("(?:^|[_\\-/\\.])(?:2160p?|4k)(?:$|[_\\-/\\.\\?])").containsMatchIn(lower) -> "2160p 4K" to 2160
            Regex("(?:^|[_\\-/\\.])(?:1440p?|2k)(?:$|[_\\-/\\.\\?])").containsMatchIn(lower) -> "1440p 2K" to 1440
            Regex("(?:^|[_\\-/\\.])(?:1080p?|fhd)(?:$|[_\\-/\\.\\?])").containsMatchIn(lower) -> "1080p FHD" to 1080
            Regex("(?:^|[_\\-/\\.])(?:720p?|hd)(?:$|[_\\-/\\.\\?])").containsMatchIn(lower) -> "720p HD" to 720
            Regex("(?:^|[_\\-/\\.])540p?(?:$|[_\\-/\\.\\?])").containsMatchIn(lower) -> "540p" to 540
            Regex("(?:^|[_\\-/\\.])(?:480p?|sd)(?:$|[_\\-/\\.\\?])").containsMatchIn(lower) -> "480p SD" to 480
            Regex("(?:^|[_\\-/\\.])360p?(?:$|[_\\-/\\.\\?])").containsMatchIn(lower) -> "360p" to 360
            Regex("(?:^|[_\\-/\\.])240p?(?:$|[_\\-/\\.\\?])").containsMatchIn(lower) -> "240p" to 240
            Regex("(?:^|[_\\-/\\.])144p?(?:$|[_\\-/\\.\\?])").containsMatchIn(lower) -> "144p" to 144
            else -> "Gốc / Auto" to 0
        }
    }

    private fun parseHeightFromLabel(label: String): Int {
        val m = Regex("(\\d{3,4})p").find(label)
        return m?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 0
    }

    private fun parseQueryParams(url: String): Map<String, String> {
        val query = url.substringAfter('?', "").substringBefore('#')
        if (query.isBlank()) return emptyMap()
        val map = LinkedHashMap<String, String>()
        query.split('&').forEach { pair ->
            val idx = pair.indexOf('=')
            if (idx > 0) {
                val key = runCatching { URLDecoder.decode(pair.substring(0, idx), "UTF-8") }.getOrDefault(pair.substring(0, idx))
                val value = runCatching { URLDecoder.decode(pair.substring(idx + 1), "UTF-8") }.getOrDefault(pair.substring(idx + 1))
                map[key] = value
            }
        }
        return map
    }

    fun isGoogleVideoPlaybackUrl(url: String): Boolean =
        url.contains("googlevideo.com/videoplayback", ignoreCase = true)

    fun extractGoogleVideoContentLength(url: String): Long =
        parseQueryParams(url)["clen"]?.toLongOrNull()?.takeIf { it > 0L } ?: -1L

    fun extractGoogleVideoClient(url: String): String? =
        parseQueryParams(url)["c"]?.uppercase(Locale.US)?.takeIf { it.isNotBlank() }

    fun cleanGoogleVideoUrl(url: String): String =
        stripQueryParams(url, RANGE_NOISE_PARAMS)

    fun withGoogleVideoRange(url: String, startByte: Long, endByte: Long): String {
        val clean = stripQueryParams(url, RANGE_NOISE_PARAMS)
        val sep = if (clean.contains('?')) '&' else '?'
        return "$clean${sep}range=$startByte-$endByte"
    }

    fun applyGoogleVideoHeaders(
        builder: Request.Builder,
        url: String,
        userAgent: String,
        referer: String?,
        cookie: String?
    ): Request.Builder {
        builder.header("User-Agent", userAgent)
        if (!isGoogleVideoPlaybackUrl(url)) {
            if (!referer.isNullOrBlank()) {
                builder.header("Referer", referer)
                deriveOrigin(referer)?.let { builder.header("Origin", it) }
            }
            if (!cookie.isNullOrBlank()) builder.header("Cookie", cookie)
            return builder
        }
        val clientParam = extractGoogleVideoClient(url).orEmpty()
        val isBrowserClient = clientParam in setOf("WEB", "MWEB", "TVHTML5", "TVHTML5_SIMPLY_EMBEDDED_PLAYER", "WEB_EMBEDDED_PLAYER")
        if (isBrowserClient) {
            val origin = if (clientParam == "MWEB") "https://m.youtube.com" else "https://www.youtube.com"
            builder.header("Origin", origin)
            builder.header("Referer", referer?.takeIf { it.startsWith("http") } ?: "$origin/")
            if (!cookie.isNullOrBlank()) builder.header("Cookie", cookie)
        }
        return builder
    }

    private fun stripQueryParams(url: String, keysToStrip: Set<String>): String {
        val qIdx = url.indexOf('?')
        if (qIdx == -1) return url
        val base = url.substring(0, qIdx)
        val fragment = url.substringAfter('#', "")
        val query = url.substring(qIdx + 1).substringBefore('#')
        val kept = query.split('&').filter { pair ->
            val key = pair.substringBefore('=').lowercase(Locale.US)
            key !in keysToStrip
        }
        val rebuilt = if (kept.isEmpty()) base else "$base?${kept.joinToString("&")}"
        return if (fragment.isNotEmpty()) "$rebuilt#$fragment" else rebuilt
    }

    val BROWSER_MEDIA_SCAN_JS: String
        get() = WebMediaSnifferJs.BROWSER_MEDIA_SCAN_JS

    val BROWSER_SPA_AND_PLAYER_HOOK_JS: String
        get() = WebMediaSnifferJs.BROWSER_SPA_AND_PLAYER_HOOK_JS
}
