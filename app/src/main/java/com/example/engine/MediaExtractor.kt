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

enum class MediaVerificationStatus {
    PENDING,
    VERIFIED,
    REJECTED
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
    val customHeaders: Map<String, String> = emptyMap(),
    val companionAudioUrl: String? = null,
    val companionAudioMime: String? = null,
    val companionAudioSize: Long = -1L,
    val companionAudioUserAgent: String? = null,
    val sourcePageUrl: String? = null,
    val isVerifiedStream: Boolean = false,
    val verificationStatus: MediaVerificationStatus = if (isVerifiedStream) MediaVerificationStatus.VERIFIED else MediaVerificationStatus.PENDING,
    val detectionSource: String = "network",
    val isEncryptedAes128: Boolean = false,
    val hasUnsupportedDrm: Boolean = false,
    val isShortClip: Boolean = false,
    val detectedAt: Long = System.currentTimeMillis()
) {
    val uniqueKey: String
        get() = "${MediaExtractor.normalizeKeyUrl(url)}|audio=$extractAudioFromVideo"

    val customHeadersJson: String?
        get() = RequestHeadersUtil.toJson(customHeaders)

    val contextBadges: List<String>
        get() = RequestHeadersUtil.summarizeContextBadges(cookie, referer, customHeaders)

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
                !isAudioOnly && format.uppercase(Locale.US) in setOf("MP4", "M4V", "MKV", "MOV", "AVI", "FLV", "WEBM") -> "mp4"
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

sealed class MediaProbeOutcome {
    data class Verified(
        val item: DetectedMediaItem,
        val expandedVariants: List<DetectedMediaItem> = emptyList()
    ) : MediaProbeOutcome()

    data class Rejected(val reason: String) : MediaProbeOutcome()
}

object MediaExtractor {

    private val RANGE_NOISE_PARAMS = setOf("range", "rn", "rbuf", "bytestart", "byteend")

    private val IGNORED_EXTENSIONS = setOf(
        "js", "mjs", "css", "png", "jpg", "jpeg", "webp", "svg", "gif", "bmp",
        "woff", "woff2", "ttf", "otf", "ico", "json", "xml", "html", "htm", "php",
        "ts", "m4s", "vtt", "srt", "ass", "bif", "txt", "map"
    )

    private val BLOCKED_SEC_FETCH_DESTS = setOf(
        "image", "style", "script", "font", "document", "iframe", "frame",
        "manifest", "worker", "sharedworker", "serviceworker", "object",
        "embed", "track", "xslt"
    )

    private val NON_MEDIA_PATH_REGEX = Regex(
        "/(?:ads?|adserv\\w*|preroll|pre-roll|midroll|postroll|tvc|vast|vpaid|popunder|banner|banners|sponsor\\w*|watermark|bumper|pixel|sprite|sprites|thumb|thumbs|thumbnail|thumbnails|poster|posters|cover|covers|avatar|avatars|logo|logos|icon|icons|teaser|trailer|storyboards?)(?:[/_\\.\\-]|$)",
        RegexOption.IGNORE_CASE
    )

    private val JUNK_MEDIA_MARKERS = listOf(
        "/blank.mp4",
        "/empty.mp4",
        "/silent.mp4",
        "/pixel.mp4",
        "/dummy.mp4",
        "/sprite",
        "preview_thumb",
        "thumbnail_preview",
        "thumb_preview",
        "storyboards",
        "/vast/",
        "/preroll",
        "/pre-roll",
        "/midroll",
        "/postroll"
    )

    private val DOC_OR_ARCHIVE_EXTS = setOf(
        "zip", "rar", "7z", "apk", "xapk", "pdf", "doc", "docx",
        "xls", "xlsx", "ppt", "pptx", "epub", "iso", "exe", "dmg", "bin", "tar", "gz"
    )

    private val DASH_MPD_TAG_REGEX = Regex("<MPD[\\s>/]", RegexOption.IGNORE_CASE)
    private val HTML_MARKER_REGEX = Regex(
        "^(?:<!doctype\\s+html|<html\\b|<head\\b|<title\\b|<body\\b|<script\\b|<!--)",
        RegexOption.IGNORE_CASE
    )

    fun normalizeKeyUrl(url: String): String = stripQueryParams(url, RANGE_NOISE_PARAMS)

    fun isBlockedSecFetchDest(requestHeaders: Map<String, String>): Boolean {
        val dest = requestHeaders.entries
            .firstOrNull { it.key.equals("Sec-Fetch-Dest", ignoreCase = true) }
            ?.value
            ?.trim()
            ?.lowercase(Locale.US)
            ?: return false
        return dest in BLOCKED_SEC_FETCH_DESTS
    }

    fun isLikelyAdOrPreviewUrl(url: String): Boolean {
        val lower = url.lowercase(Locale.US)
        val cleanPath = lower.substringBefore('?').substringBefore('#')
        val pathOnly = runCatching { URI(cleanPath).path.orEmpty() }.getOrDefault(cleanPath)
        if (NON_MEDIA_PATH_REGEX.containsMatchIn(pathOnly)) return true
        return JUNK_MEDIA_MARKERS.any { cleanPath.contains(it) }
    }

    fun isLikelyJunkMediaUrl(url: String): Boolean {
        val lower = url.lowercase(Locale.US)
        val cleanPath = lower.substringBefore('?').substringBefore('#')
        if (cleanPath.endsWith("/init.mp4") || cleanPath.contains("_init.mp4") || cleanPath.contains("-init.mp4")) {
            return true
        }
        if (isLikelyAdOrPreviewUrl(url)) return true
        return JUNK_MEDIA_MARKERS.any { lower.contains(it) }
    }

    private fun skipUtf8BomAndWhitespaceIndex(bytes: ByteArray): Int {
        var idx = 0
        if (bytes.size >= 3 &&
            bytes[0] == 0xEF.toByte() &&
            bytes[1] == 0xBB.toByte() &&
            bytes[2] == 0xBF.toByte()
        ) {
            idx = 3
        }
        while (idx < bytes.size) {
            val b = bytes[idx]
            if (b == ' '.code.toByte() || b == '\t'.code.toByte() || b == '\r'.code.toByte() || b == '\n'.code.toByte()) {
                idx++
            } else {
                break
            }
        }
        return idx
    }

    /**
     * Checks if raw bytes start with an HLS playlist header (#EXTM3U), ignoring optional UTF-8 BOM/whitespace.
     */
    fun isHlsPlaylistBytes(bytes: ByteArray): Boolean {
        if (bytes.size < 7) return false
        val idx = skipUtf8BomAndWhitespaceIndex(bytes)
        if (idx >= bytes.size) return false
        val sampleLen = minOf(bytes.size - idx, 64)
        val head = String(bytes, idx, sampleLen, Charsets.UTF_8)
        return head.startsWith("#EXTM3U")
    }

    fun isHtmlBytes(bytes: ByteArray): Boolean {
        if (bytes.size < 5) return false
        val idx = skipUtf8BomAndWhitespaceIndex(bytes)
        if (idx >= bytes.size) return false
        val sampleLen = minOf(bytes.size - idx, 512)
        val head = String(bytes, idx, sampleLen, Charsets.UTF_8)
        if (HTML_MARKER_REGEX.containsMatchIn(head)) return true
        val lower = head.lowercase(Locale.US)
        return lower.contains("<!doctype html") ||
            lower.contains("<html") ||
            lower.contains("<title>just a moment") ||
            lower.contains("attention required! | cloudflare") ||
            lower.contains("cf-browser-verification")
    }

    fun isDashManifestBytes(bytes: ByteArray): Boolean {
        if (bytes.size < 5) return false
        if (isHtmlBytes(bytes)) return false
        val idx = skipUtf8BomAndWhitespaceIndex(bytes)
        if (idx >= bytes.size) return false
        val sampleLen = minOf(bytes.size - idx, 1024)
        val head = String(bytes, idx, sampleLen, Charsets.UTF_8)
        return DASH_MPD_TAG_REGEX.containsMatchIn(head)
    }

    fun isJsonBytes(bytes: ByteArray): Boolean {
        if (bytes.size < 2) return false
        if (isVideoOrAudioContainerMagic(bytes) || isHlsPlaylistBytes(bytes) || isDashManifestBytes(bytes)) return false
        val idx = skipUtf8BomAndWhitespaceIndex(bytes)
        if (idx >= bytes.size) return false
        val first = bytes[idx].toInt().toChar()
        if (first != '{' && first != '[') return false
        val sampleLen = minOf(bytes.size - idx, 512)
        val head = String(bytes, idx, sampleLen, Charsets.UTF_8)
        return head.contains('"') || head.contains(':')
    }

    fun isMp4OrWebmMagic(bytes: ByteArray): Boolean {
        if (bytes.size >= 8) {
            val box = String(bytes, 4, 4, Charsets.US_ASCII)
            if (box == "ftyp" || box == "moov" || box == "styp" || box == "mdat" || box == "free" || box == "wide") {
                return true
            }
        }
        if (bytes.size >= 4 &&
            bytes[0] == 0x1A.toByte() && bytes[1] == 0x45.toByte() &&
            bytes[2] == 0xDF.toByte() && bytes[3] == 0xA3.toByte()
        ) {
            return true
        }
        return false
    }

    fun isVideoOrAudioContainerMagic(bytes: ByteArray): Boolean {
        if (isMp4OrWebmMagic(bytes)) return true
        if (findMpegTsSyncOffset(bytes) >= 0) return true
        // AVI: RIFF....AVI 
        if (bytes.size >= 12 &&
            bytes[0] == 'R'.code.toByte() && bytes[1] == 'I'.code.toByte() &&
            bytes[2] == 'F'.code.toByte() && bytes[3] == 'F'.code.toByte() &&
            bytes[8] == 'A'.code.toByte() && bytes[9] == 'V'.code.toByte() &&
            bytes[10] == 'I'.code.toByte() && bytes[11] == ' '.code.toByte()
        ) return true
        // WAV: RIFF....WAVE
        if (bytes.size >= 12 &&
            bytes[0] == 'R'.code.toByte() && bytes[1] == 'I'.code.toByte() &&
            bytes[2] == 'F'.code.toByte() && bytes[3] == 'F'.code.toByte() &&
            bytes[8] == 'W'.code.toByte() && bytes[9] == 'A'.code.toByte() &&
            bytes[10] == 'V'.code.toByte() && bytes[11] == 'E'.code.toByte()
        ) return true
        // FLV
        if (bytes.size >= 4 &&
            bytes[0] == 'F'.code.toByte() && bytes[1] == 'L'.code.toByte() &&
            bytes[2] == 'V'.code.toByte() && bytes[3] == 0x01.toByte()
        ) return true
        // MP3 (ID3 tag or MPEG audio frame sync)
        if (bytes.size >= 3 &&
            bytes[0] == 'I'.code.toByte() && bytes[1] == 'D'.code.toByte() && bytes[2] == '3'.code.toByte()
        ) return true
        if (bytes.size >= 2 &&
            bytes[0] == 0xFF.toByte() && ((bytes[1].toInt() and 0xE0) == 0xE0)
        ) return true
        // OGG
        if (bytes.size >= 4 &&
            bytes[0] == 'O'.code.toByte() && bytes[1] == 'g'.code.toByte() &&
            bytes[2] == 'g'.code.toByte() && bytes[3] == 'S'.code.toByte()
        ) return true
        // FLAC
        if (bytes.size >= 4 &&
            bytes[0] == 'f'.code.toByte() && bytes[1] == 'L'.code.toByte() &&
            bytes[2] == 'a'.code.toByte() && bytes[3] == 'C'.code.toByte()
        ) return true
        return false
    }

    /**
     * Returns true ONLY when bytes match a real image signature AND are NOT a disguised HLS/DASH/video stream
     * (e.g., fake PNG header prepended before MPEG-TS packets).
     */
    fun isRealImageBytes(bytes: ByteArray): Boolean {
        if (bytes.size < 4) return false
        if (isDisguisedMediaBytes(bytes)) return false
        // PNG: 89 50 4E 47
        val isPng = bytes[0] == 0x89.toByte() && bytes[1] == 0x50.toByte() &&
            bytes[2] == 0x4E.toByte() && bytes[3] == 0x47.toByte()
        // JPEG: FF D8 FF
        val isJpeg = bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte() && bytes[2] == 0xFF.toByte()
        // GIF: GIF8
        val isGif = bytes[0] == 'G'.code.toByte() && bytes[1] == 'I'.code.toByte() &&
            bytes[2] == 'F'.code.toByte() && bytes[3] == '8'.code.toByte()
        // WebP: RIFF....WEBP
        val isWebp = bytes.size >= 12 &&
            bytes[0] == 'R'.code.toByte() && bytes[1] == 'I'.code.toByte() &&
            bytes[2] == 'F'.code.toByte() && bytes[3] == 'F'.code.toByte() &&
            bytes[8] == 'W'.code.toByte() && bytes[9] == 'E'.code.toByte() &&
            bytes[10] == 'B'.code.toByte() && bytes[11] == 'P'.code.toByte()
        // BMP: BM
        val isBmp = bytes[0] == 'B'.code.toByte() && bytes[1] == 'M'.code.toByte()
        // ICO: 00 00 01 00
        val isIco = bytes[0] == 0x00.toByte() && bytes[1] == 0x00.toByte() &&
            bytes[2] == 0x01.toByte() && bytes[3] == 0x00.toByte()
        if (isPng || isJpeg || isGif || isWebp || isBmp || isIco) return true
        // SVG
        val idx = skipUtf8BomAndWhitespaceIndex(bytes)
        if (idx < bytes.size) {
            val head = String(bytes, idx, minOf(bytes.size - idx, 160), Charsets.UTF_8).lowercase(Locale.US)
            if (head.startsWith("<svg") || (head.startsWith("<?xml") && head.contains("<svg"))) {
                return true
            }
        }
        return false
    }

    fun isArchiveOrDocMagic(ext: String, bytes: ByteArray): Boolean {
        if (bytes.size < 4) return false
        val lowerExt = ext.lowercase(Locale.US)
        val isPdf = bytes.size >= 5 && String(bytes, 0, 5, Charsets.US_ASCII) == "%PDF-"
        val isZip = bytes[0] == 'P'.code.toByte() && bytes[1] == 'K'.code.toByte() &&
            ((bytes[2] == 0x03.toByte() && bytes[3] == 0x04.toByte()) ||
                (bytes[2] == 0x05.toByte() && bytes[3] == 0x06.toByte()))
        val isRar = bytes[0] == 'R'.code.toByte() && bytes[1] == 'a'.code.toByte() &&
            bytes[2] == 'r'.code.toByte() && bytes[3] == '!'.code.toByte()
        val is7z = bytes.size >= 6 &&
            bytes[0] == 0x37.toByte() && bytes[1] == 0x7A.toByte() &&
            bytes[2] == 0xBC.toByte() && bytes[3] == 0xAF.toByte() &&
            bytes[4] == 0x27.toByte() && bytes[5] == 0x1C.toByte()
        val isGz = bytes[0] == 0x1F.toByte() && bytes[1] == 0x8B.toByte()
        return when (lowerExt) {
            "pdf" -> isPdf
            "zip", "apk", "xapk", "docx", "xlsx", "pptx", "epub" -> isZip
            "rar" -> isRar
            "7z" -> is7z
            "gz" -> isGz
            else -> isPdf || isZip || isRar || is7z || isGz
        }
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
            isVideoOrAudioContainerMagic(bytes)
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
        retryOnNonMediaBlock: Boolean = false,
        customHeaders: Map<String, String> = emptyMap()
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
                .apply {
                    RequestHeadersUtil.applyHeaders(
                        builder = this,
                        userAgent = ua,
                        referer = ref,
                        cookie = cookie,
                        customHeaders = customHeaders,
                        originOverride = org,
                        includeReferer = ref != null,
                        includeOrigin = org != null
                    )
                    extraHeaders.forEach { (k, v) ->
                        if (k.isNotBlank() && v.isNotBlank()) header(k, v)
                    }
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
        if (isBlockedSecFetchDest(requestHeaders)) return null
        val acceptHeader = requestHeaders.entries
            .firstOrNull { it.key.equals("Accept", true) }
            ?.value.orEmpty()
            .lowercase(Locale.US)
        if ((acceptHeader.startsWith("image/") || acceptHeader.startsWith("text/html") || acceptHeader.startsWith("text/css")) &&
            ext != "m3u8" && ext != "mpd"
        ) {
            return null
        }
        if (isLikelyJunkMediaUrl(requestUrl)) return null
        if (AdBlocker.isAdRequest(requestUrl, pageUrl)) return null
        val queryParams = parseQueryParams(requestUrl)
        val queryFormat = queryParams["format"]?.lowercase(Locale.US).orEmpty()
        val queryType = queryParams["type"]?.lowercase(Locale.US).orEmpty()
        val queryMime = queryParams["mime"]?.lowercase(Locale.US).orEmpty()
        val queryMimeType = queryParams["mime_type"]?.lowercase(Locale.US).orEmpty()

        val headerReferer = requestHeaders.entries.firstOrNull { it.key.equals("Referer", true) }?.value
        val headerUa = requestHeaders.entries.firstOrNull { it.key.equals("User-Agent", true) }?.value
        val effectiveReferer = headerReferer?.takeIf { it.startsWith("http") } ?: pageUrl
        val effectiveUa = headerUa?.takeIf { it.isNotBlank() } ?: userAgent
        val capturedHeaders = RequestHeadersUtil.filterCapturableHeaders(requestHeaders)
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
                customHeaders = capturedHeaders,
                sourcePageUrl = pageUrl
            )
        }

        // 2. HLS m3u8 playlists (path-only or explicit format/type/mime query keys — never random redirect values!)
        val isHlsUrl = ext == "m3u8" ||
            queryFormat == "m3u8" || queryFormat == "hls" ||
            queryType == "hls" || queryType == "m3u8" ||
            queryMime.contains("mpegurl") ||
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
                customHeaders = capturedHeaders,
                sourcePageUrl = pageUrl,
                detectionSource = "network"
            )
        }

        // 3. MPEG-DASH .mpd manifests (path-only or explicit query keys)
        val isDashUrl = ext == "mpd" ||
            queryFormat == "dash" || queryFormat == "mpd" ||
            queryType == "dash" ||
            queryMime.contains("dash+xml") ||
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
                customHeaders = capturedHeaders,
                sourcePageUrl = pageUrl,
                detectionSource = "network"
            )
        }

        // 4. Direct media extensions & strict social/streaming CDNs (never thumbnails/images/JS!)
        val isMediaExt = ext in setOf("mp4", "webm", "m4v", "m4a", "mp3", "mov", "mkv", "avi", "flv", "aac", "flac", "wav", "ogg")
        val pathLooksImageOrAsset = cleanPath.contains("/thumb") || cleanPath.contains("/poster") ||
            cleanPath.contains("/cover") || cleanPath.contains("/avatar") ||
            cleanPath.contains("/img/") || cleanPath.contains("/image/") ||
            cleanPath.contains("/sprite") || cleanPath.contains("/preview")
        val isKnownVideoCdn = !pathLooksImageOrAsset && (
            lower.contains("tiktokcdn") || lower.contains("byteoversea") ||
                lower.contains("fbcdn.net") || lower.contains("cdninstagram.com") ||
                lower.contains("video.twimg.com") || lower.contains("v.redd.it") ||
                lower.contains("vimeocdn.com") || lower.contains("vod-progressive.akamaized.net") ||
                lower.contains("dmcdn.net") || lower.contains("cloudflarestream.com") ||
                lower.contains("videodelivery.net") || lower.contains("bilivideo.com") ||
                lower.contains("bilivideo.cn") || lower.contains("okcdn.ru")
            ) && (
            isMediaExt ||
                queryMime.startsWith("video/") || queryMime.startsWith("audio/") ||
                queryMimeType.startsWith("video/") || queryMimeType.startsWith("audio/") ||
                cleanPath.contains("/video/") || cleanPath.contains("/dash_") ||
                cleanPath.contains("/ext_tw_video/") || cleanPath.contains("videoplayback")
            )
        val isVideoAccept = acceptHeader.startsWith("video/") || acceptHeader.startsWith("audio/")

        if (isMediaExt || isKnownVideoCdn || isVideoAccept) {
            if (cleanPath.endsWith("/init.mp4") || cleanPath.contains("_init.mp4")) return null
            val cleanUrl = stripQueryParams(requestUrl, RANGE_NOISE_PARAMS)
            val isAudio = ext in setOf("mp3", "m4a", "aac", "flac", "wav", "ogg") ||
                cleanPath.contains("audio_") || queryMime.startsWith("audio/") || queryMimeType.startsWith("audio/") ||
                acceptHeader.startsWith("audio/")
            val format = when {
                ext == "webm" -> "WEBM"
                ext == "m4a" || (isAudio && cleanPath.contains("mp4")) -> "M4A"
                ext == "mp3" -> "MP3"
                ext == "mkv" -> "MKV"
                ext == "avi" -> "AVI"
                ext == "flv" -> "FLV"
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
                format == "MKV" -> "video/x-matroska"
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
                customHeaders = capturedHeaders,
                sourcePageUrl = pageUrl,
                detectionSource = "network"
            )
        }

        // 5. Direct downloadable archives/docs/APKs
        if (ext in DOC_OR_ARCHIVE_EXTS) {
            val fileName = requestUrl.substringAfterLast('/').substringBefore('?').ifBlank { "file.$ext" }
            val docMime = if (ext == "pdf") "application/pdf" else "application/octet-stream"
            return DetectedMediaItem(
                url = requestUrl,
                title = fileName,
                qualityLabel = ext.uppercase(Locale.US),
                format = ext.uppercase(Locale.US),
                mimeType = docMime,
                platform = platform,
                referer = effectiveReferer,
                userAgent = effectiveUa,
                cookie = cookie,
                customHeaders = capturedHeaders,
                sourcePageUrl = pageUrl,
                detectionSource = "network"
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
                val rawHeadersObj = obj.optJSONObject("requestHeaders")
                val capturedCustomHeaders = if (rawHeadersObj != null) {
                    val rawMap = LinkedHashMap<String, String>()
                    val keys = rawHeadersObj.keys()
                    while (keys.hasNext()) {
                        val k = keys.next()
                        val v = rawHeadersObj.optString(k, "")
                        if (k.isNotBlank() && v.isNotBlank()) rawMap[k] = v
                    }
                    RequestHeadersUtil.filterCapturableHeaders(rawMap)
                } else {
                    emptyMap()
                }
                val sourceTag = obj.optString("source").trim().lowercase(Locale.US).ifBlank { "js_scan" }
                val isHighConfidenceHook = sourceTag == "hook_ct" || sourceTag == "hook_manifest"
                val format = when {
                    (isHls || isDash) && isAudio -> "M4A"
                    isHls || isDash -> "MP4"
                    isAudio && mime.contains("webm", true) -> "WEBM"
                    isAudio && mime.contains("mpeg", true) -> "MP3"
                    isAudio -> "M4A"
                    mime.contains("pdf", true) || lowerUrl.substringBefore('?').endsWith(".pdf") -> "PDF"
                    lowerUrl.substringBefore('?').endsWith(".zip") -> "ZIP"
                    lowerUrl.substringBefore('?').endsWith(".apk") -> "APK"
                    lowerUrl.substringBefore('?').endsWith(".mkv") -> "MKV"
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
                        customHeaders = capturedCustomHeaders,
                        companionAudioUrl = companionAudioUrl,
                        companionAudioMime = companionAudioMime,
                        companionAudioSize = companionAudioSize,
                        companionAudioUserAgent = if (companionAudioUrl != null) userAgent else null,
                        sourcePageUrl = pageUrl,
                        isVerifiedStream = isHighConfidenceHook,
                        verificationStatus = if (isHighConfidenceHook) MediaVerificationStatus.VERIFIED else MediaVerificationStatus.PENDING,
                        detectionSource = sourceTag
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
                cookie = hlsItem.cookie,
                customHeaders = hlsItem.customHeaders
            ).use { resp ->
                if (!resp.isSuccessful) return@use null
                val body = resp.body?.string().orEmpty()
                if (!PlaylistParser.isHlsPlaylist(body)) return@use null
                resp.request.url.toString() to body
            } ?: return@runCatching emptyList()

            val baseUrl = URL(fetchedUrl)
            if (!PlaylistParser.isMasterHlsPlaylist(text)) {
                for (candidateMaster in inferCandidateMasterHlsUrls(fetchedUrl)) {
                    val masterResult = runCatching {
                        executeWithHeaderFallback(
                            client = client,
                            url = candidateMaster,
                            userAgent = hlsItem.userAgent,
                            referer = hlsItem.referer,
                            cookie = hlsItem.cookie,
                            customHeaders = hlsItem.customHeaders
                        ).use { resp ->
                            if (!resp.isSuccessful) return@use null
                            val body = resp.body?.string().orEmpty()
                            if (PlaylistParser.isHlsPlaylist(body) && PlaylistParser.isMasterHlsPlaylist(body)) {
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

                val parsedMedia = PlaylistParser.parseHlsMediaPlaylist(text, fetchedUrl)
                val dur = parsedMedia.totalDurationSeconds.takeIf { it > 0L } ?: hlsItem.durationSeconds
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
                        cookie = sampleVariant.cookie,
                        customHeaders = sampleVariant.customHeaders
                    ).use { resp ->
                        if (!resp.isSuccessful) -1L
                        else PlaylistParser.parseHlsDurationSeconds(resp.body?.string().orEmpty())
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
        val parsed = PlaylistParser.parseHlsMediaPlaylist(playlistText, baseUrl.toString())
        val realSegs = parsed.segments.filter { !it.isInitMap }
        if (realSegs.isEmpty()) return -1L
        val sampleIndex = if (realSegs.size >= 3) 1 else 0
        val sampleSeg = realSegs[sampleIndex]
        if (sampleSeg.byteRange != null) {
            return realSegs.sumOf { it.byteRange?.length ?: sampleSeg.byteRange.length }
        }
        val sampleBytes = runCatching {
            executeWithHeaderFallback(
                client = client,
                url = sampleSeg.url,
                userAgent = hlsItem.userAgent,
                referer = hlsItem.referer,
                cookie = hlsItem.cookie,
                extraHeaders = mapOf("Range" to "bytes=0-0"),
                customHeaders = hlsItem.customHeaders
            ).use { resp ->
                if (!resp.isSuccessful && resp.code != 206) return@use -1L
                val fromRange = resp.header("Content-Range")?.substringAfterLast('/')?.toLongOrNull() ?: -1L
                if (fromRange > 0L) fromRange
                else resp.header("Content-Length")?.toLongOrNull()?.takeIf { it > 1L } ?: -1L
            }
        }.getOrDefault(-1L)
        return if (sampleBytes > 0L) sampleBytes * realSegs.size else -1L
    }

    internal fun parseHlsMasterVariants(
        text: String,
        baseUrl: URL,
        hlsItem: DetectedMediaItem
    ): List<DetectedMediaItem> {
        val master = PlaylistParser.parseHlsMaster(text, baseUrl.toString())
        val videoVariants = master.variants.map { v ->
            val estSize = if (v.bandwidthBps > 0L && hlsItem.durationSeconds > 0L) {
                (v.bandwidthBps * hlsItem.durationSeconds) / 8L
            } else -1L
            hlsItem.copy(
                url = v.url,
                qualityLabel = v.label,
                resolutionHeight = v.effectiveHeight,
                format = "MP4",
                bitrateBps = v.bandwidthBps,
                contentLength = estSize,
                isEstimatedSize = estSize > 0L,
                isHls = true,
                isDash = false,
                companionAudioUrl = v.companionAudio?.url,
                companionAudioMime = if (v.companionAudio != null) "application/vnd.apple.mpegurl" else null,
                companionAudioUserAgent = if (v.companionAudio != null) hlsItem.userAgent else null
            )
        }
        val audioVariants = master.audioTracks.map { a ->
            hlsItem.copy(
                url = a.url,
                qualityLabel = if (!a.name.isNullOrBlank()) "Audio (${a.name})" else "Audio (HLS)",
                resolutionHeight = 0,
                format = "M4A",
                mimeType = "application/vnd.apple.mpegurl",
                contentLength = -1L,
                isEstimatedSize = false,
                isAudioOnly = true,
                isHls = true,
                isDash = false
            )
        }
        return videoVariants + audioVariants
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
                cookie = dashItem.cookie,
                retryOnNonMediaBlock = true,
                customHeaders = dashItem.customHeaders
            ).use { resp ->
                if (!resp.isSuccessful) return@use emptyList()
                val xmlBytes = readBoundedBytes(resp, 1024 * 1024)
                if (isHtmlBytes(xmlBytes) || isRealImageBytes(xmlBytes) || !isDashManifestBytes(xmlBytes)) {
                    return@use emptyList()
                }
                val xml = String(xmlBytes, Charsets.UTF_8)
                val hasDrm = xml.contains("ContentProtection", ignoreCase = true) &&
                    !xml.contains("clearkey", ignoreCase = true)
                parseDashMpdXml(
                    xml = xml,
                    baseUrl = URL(resp.request.url.toString()),
                    dashItem = dashItem.copy(
                        contentLength = -1L,
                        isEstimatedSize = false,
                        hasUnsupportedDrm = hasDrm,
                        isVerifiedStream = true,
                        verificationStatus = MediaVerificationStatus.VERIFIED
                    )
                )
            }
        }.getOrDefault(emptyList())
    }

    /**
     * Pure-Kotlin MPD parser delegating to [PlaylistParser.parseDashMpd].
     * Preserves SegmentTemplate/SegmentTimeline variants by referencing the MPD URL with quality height.
     */
    fun parseDashMpdXml(
        xml: String,
        baseUrl: URL,
        dashItem: DetectedMediaItem
    ): List<DetectedMediaItem> {
        val parsed = PlaylistParser.parseDashMpd(xml, baseUrl.toString(), dashItem.durationSeconds)
        val results = mutableListOf<DetectedMediaItem>()
        for (v in parsed.videoTracks) {
            val isSingle = v.isSingleFileBaseUrl && !v.baseUrl.isNullOrBlank()
            val targetUrl = if (isSingle) v.baseUrl!! else "${baseUrl}#dash_rep=${v.id}"
            val companionUrl = if (isSingle) v.companionAudio?.baseUrl else null
            results.add(
                dashItem.copy(
                    url = targetUrl,
                    qualityLabel = v.label,
                    resolutionHeight = v.effectiveHeight,
                    format = "MP4",
                    mimeType = if (isSingle) v.mimeType else "application/dash+xml",
                    durationSeconds = v.durationSeconds,
                    bitrateBps = v.bandwidthBps,
                    contentLength = v.estimatedSizeBytes,
                    isEstimatedSize = v.estimatedSizeBytes > 0L,
                    isHls = false,
                    isDash = !isSingle,
                    companionAudioUrl = companionUrl,
                    companionAudioMime = if (companionUrl != null) v.companionAudio?.mimeType else null,
                    companionAudioUserAgent = if (companionUrl != null) dashItem.userAgent else null
                )
            )
        }
        val bestAudio = parsed.audioTracks.firstOrNull()
        if (bestAudio != null) {
            val isSingle = bestAudio.isSingleFileBaseUrl && !bestAudio.baseUrl.isNullOrBlank()
            val targetUrl = if (isSingle) bestAudio.baseUrl!! else "${baseUrl}#dash_rep=${bestAudio.id}"
            results.add(
                dashItem.copy(
                    url = targetUrl,
                    qualityLabel = bestAudio.label,
                    resolutionHeight = 0,
                    format = if (bestAudio.mimeType.contains("webm", true)) "WEBM" else "M4A",
                    mimeType = if (isSingle) bestAudio.mimeType else "application/dash+xml",
                    durationSeconds = bestAudio.durationSeconds,
                    bitrateBps = bestAudio.bandwidthBps,
                    contentLength = bestAudio.estimatedSizeBytes,
                    isEstimatedSize = bestAudio.estimatedSizeBytes > 0L,
                    isAudioOnly = true,
                    isHls = false,
                    isDash = !isSingle
                )
            )
        }
        return results
    }

    fun parseIsoDurationSeconds(iso: String?): Long = PlaylistParser.parseIsoDurationSeconds(iso)

    private fun readBoundedBytes(resp: okhttp3.Response, maxBytes: Int): ByteArray {
        val stream = resp.body?.byteStream() ?: return ByteArray(0)
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(minOf(8192, maxBytes))
        var total = 0
        while (total < maxBytes) {
            val toRead = minOf(buf.size, maxBytes - total)
            val r = stream.read(buf, 0, toRead)
            if (r == -1) break
            out.write(buf, 0, r)
            total += r
        }
        return out.toByteArray()
    }

    /**
     * Strict HTTP + magic-byte verification gate executed before displaying sniffed media links.
     * Rejects HTML error pages, JSON payloads, real images, tiny tracking pixels, and empty/broken playlists,
     * while accurately rescuing disguised HLS (#EXTM3U), DASH (<MPD), and fake-PNG-wrapped MPEG-TS streams.
     */
    suspend fun verifyAndProbeMedia(
        client: OkHttpClient,
        item: DetectedMediaItem,
        allowReclassify: Boolean = true
    ): MediaProbeOutcome = withContext(Dispatchers.IO) {
        if (item.extractAudioFromVideo) {
            return@withContext MediaProbeOutcome.Verified(
                item.copy(verificationStatus = MediaVerificationStatus.VERIFIED)
            )
        }
        if (isLikelyJunkMediaUrl(item.url)) {
            return@withContext MediaProbeOutcome.Rejected("Junk/ad/preview URL")
        }

        // googlevideo.com fallback links
        if (isGoogleVideoPlaybackUrl(item.url)) {
            val clen = extractGoogleVideoContentLength(item.url).takeIf { it > 0L } ?: item.contentLength
            if (clen in 1L..50_000L) {
                return@withContext MediaProbeOutcome.Rejected("Tiny googlevideo chunk")
            }
            return@withContext MediaProbeOutcome.Verified(
                item.copy(
                    contentLength = clen,
                    isVerifiedStream = true,
                    verificationStatus = MediaVerificationStatus.VERIFIED
                )
            )
        }

        // 1. Verify HLS playlist (master or media) + sample 1 segment to block fake HTML/PNG segments
        if (item.isHls) {
            return@withContext runCatching {
                executeWithHeaderFallback(
                    client = client,
                    url = item.url,
                    userAgent = item.userAgent,
                    referer = item.referer,
                    cookie = item.cookie,
                    retryOnNonMediaBlock = true,
                    customHeaders = item.customHeaders
                ).use { resp ->
                    if (!resp.isSuccessful) {
                        return@use MediaProbeOutcome.Rejected("HLS HTTP ${resp.code}")
                    }
                    val fetchedUrl = resp.request.url.toString()
                    val payload = readBoundedBytes(resp, 1024 * 1024)
                    if (payload.isEmpty()) {
                        return@use MediaProbeOutcome.Rejected("Empty HLS response")
                    }
                    if (allowReclassify && isVideoOrAudioContainerMagic(payload) && !isHlsPlaylistBytes(payload)) {
                        val contentLen = resp.header("Content-Length")?.toLongOrNull() ?: -1L
                        if (contentLen in 1L..50_000L) {
                            return@use MediaProbeOutcome.Rejected("Tiny fake media")
                        }
                        return@use MediaProbeOutcome.Verified(
                            item.copy(
                                url = fetchedUrl,
                                isHls = false,
                                isDash = false,
                                mimeType = "video/mp4",
                                contentLength = contentLen.takeIf { it > 0L } ?: item.contentLength,
                                isEstimatedSize = false,
                                isVerifiedStream = true,
                                verificationStatus = MediaVerificationStatus.VERIFIED
                            )
                        )
                    }
                    if (isHtmlBytes(payload) || isJsonBytes(payload) || isRealImageBytes(payload)) {
                        return@use MediaProbeOutcome.Rejected("HLS returned HTML/image/JSON")
                    }
                    if (!isHlsPlaylistBytes(payload)) {
                        return@use MediaProbeOutcome.Rejected("Not a valid #EXTM3U playlist")
                    }
                    val text = String(payload, Charsets.UTF_8)
                    val baseUrl = URL(fetchedUrl)

                    if (PlaylistParser.isMasterHlsPlaylist(text)) {
                        val rawVariants = parseHlsMasterVariants(
                            text = text,
                            baseUrl = baseUrl,
                            hlsItem = item.copy(
                                url = fetchedUrl,
                                contentLength = -1L,
                                isEstimatedSize = false,
                                isVerifiedStream = true,
                                verificationStatus = MediaVerificationStatus.VERIFIED
                            )
                        )
                        if (rawVariants.isEmpty()) {
                            return@use MediaProbeOutcome.Rejected("Empty HLS master variants")
                        }
                        val enriched = enrichHlsVariantsWithDuration(client, rawVariants, item)
                            .map { it.copy(isVerifiedStream = true, verificationStatus = MediaVerificationStatus.VERIFIED) }
                        val firstDur = enriched.firstOrNull { it.durationSeconds > 0L }?.durationSeconds ?: -1L
                        return@use MediaProbeOutcome.Verified(
                            item = item.copy(
                                url = fetchedUrl,
                                durationSeconds = firstDur.takeIf { it > 0L } ?: item.durationSeconds,
                                isVerifiedStream = true,
                                verificationStatus = MediaVerificationStatus.VERIFIED
                            ),
                            expandedVariants = enriched
                        )
                    }

                    // Media playlist: first try discovering a parent master playlist for multi-quality options
                    for (candidateMaster in inferCandidateMasterHlsUrls(fetchedUrl)) {
                        val masterOutcome = runCatching {
                            executeWithHeaderFallback(
                                client = client,
                                url = candidateMaster,
                                userAgent = item.userAgent,
                                referer = item.referer,
                                cookie = item.cookie,
                                retryOnNonMediaBlock = true,
                                customHeaders = item.customHeaders
                            ).use { mResp ->
                                if (!mResp.isSuccessful) return@use null
                                val mBytes = readBoundedBytes(mResp, 512 * 1024)
                                if (!isHlsPlaylistBytes(mBytes)) return@use null
                                val mText = String(mBytes, Charsets.UTF_8)
                                if (!PlaylistParser.isMasterHlsPlaylist(mText)) return@use null
                                URL(mResp.request.url.toString()) to mText
                            }
                        }.getOrNull()
                        if (masterOutcome != null) {
                            val variants = parseHlsMasterVariants(
                                text = masterOutcome.second,
                                baseUrl = masterOutcome.first,
                                hlsItem = item.copy(
                                    url = masterOutcome.first.toString(),
                                    contentLength = -1L,
                                    isEstimatedSize = false,
                                    isVerifiedStream = true,
                                    verificationStatus = MediaVerificationStatus.VERIFIED
                                )
                            )
                            if (variants.isNotEmpty()) {
                                val enriched = enrichHlsVariantsWithDuration(client, variants, item)
                                    .map { it.copy(isVerifiedStream = true, verificationStatus = MediaVerificationStatus.VERIFIED) }
                                return@use MediaProbeOutcome.Verified(
                                    item = item.copy(
                                        url = masterOutcome.first.toString(),
                                        isVerifiedStream = true,
                                        verificationStatus = MediaVerificationStatus.VERIFIED
                                    ),
                                    expandedVariants = enriched
                                )
                            }
                        }
                    }

                    val parsedMedia = PlaylistParser.parseHlsMediaPlaylist(text, fetchedUrl)
                    val realSegs = parsedMedia.segments.filter { !it.isInitMap }
                    if (realSegs.isEmpty()) {
                        return@use MediaProbeOutcome.Rejected("HLS playlist has no segments")
                    }

                    // Sample 1 segment to verify server does not return HTML/real PNG error payloads
                    val sampleSeg = realSegs[if (realSegs.size >= 3) 1 else 0]
                    val rangeHeader = if (sampleSeg.byteRange != null) {
                        val end = minOf(sampleSeg.byteRange.start + 4095L, sampleSeg.byteRange.endInclusive)
                        "bytes=${sampleSeg.byteRange.start}-$end"
                    } else {
                        "bytes=0-4095"
                    }
                    var segTotalBytes = -1L
                    val segCheck = runCatching {
                        executeWithHeaderFallback(
                            client = client,
                            url = sampleSeg.url,
                            userAgent = item.userAgent,
                            referer = item.referer,
                            cookie = item.cookie,
                            extraHeaders = mapOf("Range" to rangeHeader),
                            retryOnNonMediaBlock = sampleSeg.keyUrl == null,
                            customHeaders = item.customHeaders
                        ).use { sResp ->
                            if (!sResp.isSuccessful && sResp.code != 206) {
                                return@use if (sResp.code in setOf(404, 410)) {
                                    MediaProbeOutcome.Rejected("HLS segment HTTP ${sResp.code}")
                                } else null
                            }
                            val sCt = sResp.header("Content-Type").orEmpty().lowercase(Locale.US)
                            val fromRange = sResp.header("Content-Range")?.substringAfterLast('/')?.toLongOrNull() ?: -1L
                            segTotalBytes = if (fromRange > 0L) fromRange
                            else sResp.header("Content-Length")?.toLongOrNull()?.takeIf { it > 1L } ?: -1L
                            val sBytes = readBoundedBytes(sResp, 4096)
                            if (sBytes.isNotEmpty()) {
                                if (isHtmlBytes(sBytes) || sCt.contains("text/html")) {
                                    return@use MediaProbeOutcome.Rejected("HLS segment returned HTML")
                                }
                                if (sampleSeg.keyUrl == null) {
                                    if (isRealImageBytes(sBytes) || isJsonBytes(sBytes)) {
                                        return@use MediaProbeOutcome.Rejected("HLS segment returned real image/JSON")
                                    }
                                }
                            }
                            null
                        }
                    }.getOrNull()
                    if (segCheck is MediaProbeOutcome.Rejected) {
                        return@use segCheck
                    }

                    val dur = parsedMedia.totalDurationSeconds.takeIf { it > 0L } ?: item.durationSeconds
                    val estBytes = when {
                        sampleSeg.byteRange != null -> realSegs.sumOf { it.byteRange?.length ?: sampleSeg.byteRange.length }
                        segTotalBytes > 0L -> segTotalBytes * realSegs.size
                        item.bitrateBps > 0L && dur > 0L -> (item.bitrateBps * dur) / 8L
                        else -> -1L
                    }
                    val isShort = parsedMedia.totalDurationSeconds in 1L..25L && realSegs.size <= 4
                    val qualityGuess = guessQualityFromUrl(fetchedUrl, item.isAudioOnly)
                    MediaProbeOutcome.Verified(
                        item.copy(
                            url = fetchedUrl,
                            durationSeconds = dur,
                            qualityLabel = if (qualityGuess.second > 0) qualityGuess.first else item.qualityLabel,
                            resolutionHeight = if (qualityGuess.second > 0) qualityGuess.second else item.resolutionHeight,
                            contentLength = if (estBytes > 0L) estBytes else -1L,
                            isEstimatedSize = estBytes > 0L,
                            isEncryptedAes128 = parsedMedia.isEncryptedAes128,
                            hasUnsupportedDrm = parsedMedia.hasUnsupportedDrm,
                            isShortClip = isShort,
                            isVerifiedStream = true,
                            verificationStatus = MediaVerificationStatus.VERIFIED
                        )
                    )
                }
            }.getOrElse { MediaProbeOutcome.Rejected(it.message ?: "HLS probe error") }
        }

        // 2. Verify DASH manifest (.mpd)
        if (item.isDash) {
            if (item.url.contains("#dash_rep=")) {
                return@withContext MediaProbeOutcome.Verified(
                    item.copy(isVerifiedStream = true, verificationStatus = MediaVerificationStatus.VERIFIED)
                )
            }
            val variants = expandDashManifest(client, item)
            return@withContext if (variants.isNotEmpty()) {
                val firstDur = variants.firstOrNull { it.durationSeconds > 0L }?.durationSeconds ?: item.durationSeconds
                MediaProbeOutcome.Verified(
                    item = item.copy(
                        durationSeconds = firstDur,
                        isVerifiedStream = true,
                        verificationStatus = MediaVerificationStatus.VERIFIED
                    ),
                    expandedVariants = variants
                )
            } else {
                MediaProbeOutcome.Rejected("Invalid or empty DASH manifest")
            }
        }

        // 3. Verify Direct Video / Audio / Archive / Document via Range GET 0-4095
        val cleanPath = item.url.lowercase(Locale.US).substringBefore('?').substringBefore('#')
        val ext = cleanPath.substringAfterLast('.', "")
        val isDocOrArchive = ext in DOC_OR_ARCHIVE_EXTS ||
            item.format.uppercase(Locale.US) in DOC_OR_ARCHIVE_EXTS.map { it.uppercase(Locale.US) }.toSet() ||
            item.mimeType.equals("application/pdf", true)
        val expectsMedia = !isDocOrArchive && (
            item.mimeType.startsWith("video/", true) ||
                item.mimeType.startsWith("audio/", true) ||
                item.format.uppercase(Locale.US) in setOf("MP4", "M4V", "MKV", "MOV", "AVI", "FLV", "WEBM", "MP3", "M4A", "AAC", "FLAC", "WAV", "OGG")
            )

        return@withContext runCatching {
            var resp = executeWithHeaderFallback(
                client = client,
                url = item.url,
                userAgent = item.userAgent,
                referer = item.referer,
                cookie = item.cookie,
                extraHeaders = mapOf("Range" to "bytes=0-4095"),
                retryOnNonMediaBlock = expectsMedia,
                customHeaders = item.customHeaders
            )
            if (resp.code == 405) {
                resp.close()
                val headReq = Request.Builder()
                    .url(item.url)
                    .head()
                    .apply {
                        RequestHeadersUtil.applyHeaders(
                            builder = this,
                            userAgent = item.userAgent?.takeIf { it.isNotBlank() } ?: LinkProbe.DEFAULT_USER_AGENT,
                            referer = item.referer,
                            cookie = item.cookie,
                            customHeaders = item.customHeaders
                        )
                    }
                    .build()
                resp = client.newCall(headReq).execute()
            }
            resp.use { r ->
                if (!r.isSuccessful && r.code != 206) {
                    return@use MediaProbeOutcome.Rejected("HTTP ${r.code}")
                }
                val resolvedUrl = r.request.url.toString()
                val respMime = r.header("Content-Type")?.substringBefore(';')?.trim()?.lowercase(Locale.US).orEmpty()
                val disposition = r.header("Content-Disposition").orEmpty()
                val isAttachment = disposition.contains("attachment", ignoreCase = true)
                val fromRange = r.header("Content-Range")?.substringAfterLast('/')?.toLongOrNull() ?: -1L
                val headerLen = r.header("Content-Length")?.toLongOrNull() ?: -1L
                val totalBytes = if (fromRange > 0L) fromRange else headerLen
                val sample = if (r.request.method.equals("HEAD", true)) ByteArray(0) else readBoundedBytes(r, 4096)

                if (allowReclassify && (respMime.contains("mpegurl") || isHlsPlaylistBytes(sample))) {
                    return@use verifyAndProbeMedia(
                        client = client,
                        item = item.copy(
                            url = resolvedUrl,
                            contentLength = -1L,
                            isEstimatedSize = false,
                            mimeType = "application/vnd.apple.mpegurl",
                            isHls = true,
                            isDash = false,
                            qualityLabel = "HLS Stream"
                        ),
                        allowReclassify = false
                    )
                }
                if (allowReclassify && (respMime.contains("dash+xml") || isDashManifestBytes(sample))) {
                    return@use verifyAndProbeMedia(
                        client = client,
                        item = item.copy(
                            url = resolvedUrl,
                            contentLength = -1L,
                            isEstimatedSize = false,
                            mimeType = "application/dash+xml",
                            isHls = false,
                            isDash = true,
                            qualityLabel = "DASH Stream"
                        ),
                        allowReclassify = false
                    )
                }

                if (isDocOrArchive || isAttachment) {
                    if (isHtmlBytes(sample) || respMime.contains("text/html") || respMime.contains("text/css")) {
                        return@use MediaProbeOutcome.Rejected("File link returned HTML ($respMime)")
                    }
                    if (isRealImageBytes(sample) && !isAttachment) {
                        return@use MediaProbeOutcome.Rejected("File link returned image ($respMime)")
                    }
                    val validDoc = isAttachment ||
                        isArchiveOrDocMagic(ext, sample) ||
                        (!respMime.startsWith("text/") && !respMime.startsWith("image/") && totalBytes != 0L)
                    if (!validDoc) {
                        return@use MediaProbeOutcome.Rejected("Not a valid downloadable file ($respMime)")
                    }
                    return@use MediaProbeOutcome.Verified(
                        item.copy(
                            url = resolvedUrl,
                            contentLength = if (totalBytes > 0L) totalBytes else item.contentLength,
                            isEstimatedSize = if (totalBytes > 0L) false else item.isEstimatedSize,
                            mimeType = respMime.ifBlank { item.mimeType },
                            isVerifiedStream = true,
                            verificationStatus = MediaVerificationStatus.VERIFIED
                        )
                    )
                }

                // Video / Audio strict validation (even when Content-Type lies!)
                if (isHtmlBytes(sample) || isJsonBytes(sample) || isRealImageBytes(sample) ||
                    respMime.contains("text/html") || respMime.contains("text/css") ||
                    respMime.contains("javascript") || respMime.contains("json")
                ) {
                    return@use MediaProbeOutcome.Rejected("Returned HTML/image/JSON ($respMime)")
                }
                val minBytes = if (item.isAudioOnly) 20_000L else 50_000L
                if (totalBytes in 0L until minBytes) {
                    return@use MediaProbeOutcome.Rejected("Tiny media payload ($totalBytes bytes)")
                }
                val isSuspiciousMime = respMime.startsWith("image/") || respMime.startsWith("text/")
                val hasMediaMagic = isVideoOrAudioContainerMagic(sample)
                val accepted = hasMediaMagic ||
                    (!isSuspiciousMime && (respMime.startsWith("video/") || respMime.startsWith("audio/")) &&
                        (totalBytes < 0L || totalBytes >= minBytes))
                if (!accepted) {
                    return@use MediaProbeOutcome.Rejected("Unrecognized media payload ($respMime)")
                }
                val normalizedMime = if (isSuspiciousMime) {
                    if (item.isAudioOnly) "audio/mp4" else "video/mp4"
                } else {
                    respMime.ifBlank { item.mimeType }
                }
                val isShort = !item.isAudioOnly && item.durationSeconds in 1L..25L
                MediaProbeOutcome.Verified(
                    item.copy(
                        url = resolvedUrl,
                        contentLength = if (totalBytes > 0L) totalBytes else item.contentLength,
                        isEstimatedSize = if (totalBytes > 0L) false else item.isEstimatedSize,
                        mimeType = normalizedMime,
                        isShortClip = isShort,
                        isVerifiedStream = true,
                        verificationStatus = MediaVerificationStatus.VERIFIED
                    )
                )
            }
        }.getOrElse { MediaProbeOutcome.Rejected(it.message ?: "Probe failed") }
    }

    /**
     * Probes an individual DetectedMediaItem for accurate Content-Length,
     * hidden HLS/DASH Content-Type, or HLS total duration (#EXTINF sum).
     */
    suspend fun probeMediaMetadata(
        client: OkHttpClient,
        item: DetectedMediaItem
    ): DetectedMediaItem = withContext(Dispatchers.IO) {
        when (val outcome = verifyAndProbeMedia(client, item)) {
            is MediaProbeOutcome.Verified -> outcome.item
            is MediaProbeOutcome.Rejected -> item.copy(verificationStatus = MediaVerificationStatus.REJECTED)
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
