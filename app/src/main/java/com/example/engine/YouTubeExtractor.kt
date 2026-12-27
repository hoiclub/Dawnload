package com.example.engine

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.TimeUnit

object YouTubeExtractor {

    private const val BROWSER_UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

    @Volatile
    private var cachedVisitorData: String? = null
    @Volatile
    private var cachedVisitorFetchedAt: Long = 0L
    @Volatile
    private var cachedPlayerJsUrl: String? = null
    @Volatile
    private var cachedPlayerJsFetchedAt: Long = 0L

    private data class InnerTubeProfile(
        val name: String,
        val clientId: String,
        val clientVersion: String,
        val userAgent: String,
        val contextJson: (videoId: String, visitorData: String?) -> JSONObject
    )

    private val profiles = listOf(
        InnerTubeProfile(
            name = "ANDROID_VR",
            clientId = "28",
            clientVersion = "1.61.48",
            userAgent = "com.google.android.apps.youtube.vr.oculus/1.61.48 (Linux; U; Android 13; en_US; Quest 3; Build/SQ3A.220605.009.A1; Cronet/132.0.6808.3)",
            contextJson = { videoId, visitorData ->
                JSONObject().apply {
                    put("context", JSONObject().apply {
                        put("client", JSONObject().apply {
                            put("clientName", "ANDROID_VR")
                            put("clientVersion", "1.61.48")
                            put("deviceMake", "Oculus")
                            put("deviceModel", "Quest 3")
                            put("androidSdkVersion", 33)
                            put("osName", "Android")
                            put("osVersion", "13")
                            put("hl", "en")
                            put("gl", "US")
                            if (!visitorData.isNullOrBlank()) put("visitorData", visitorData)
                        })
                    })
                    put("videoId", videoId)
                    put("contentCheckOk", true)
                    put("racyCheckOk", true)
                }
            }
        ),
        InnerTubeProfile(
            name = "IOS",
            clientId = "5",
            clientVersion = "20.10.4",
            userAgent = "com.google.ios.youtube/20.10.4 (iPhone16,2; U; CPU iOS 18_3_2 like Mac OS X)",
            contextJson = { videoId, visitorData ->
                JSONObject().apply {
                    put("context", JSONObject().apply {
                        put("client", JSONObject().apply {
                            put("clientName", "IOS")
                            put("clientVersion", "20.10.4")
                            put("deviceMake", "Apple")
                            put("deviceModel", "iPhone16,2")
                            put("osName", "iPhone")
                            put("osVersion", "18.3.2.22D82")
                            put("hl", "en")
                            put("gl", "US")
                            if (!visitorData.isNullOrBlank()) put("visitorData", visitorData)
                        })
                    })
                    put("videoId", videoId)
                    put("contentCheckOk", true)
                    put("racyCheckOk", true)
                }
            }
        ),
        InnerTubeProfile(
            name = "TVHTML5_SIMPLY_EMBEDDED_PLAYER",
            clientId = "85",
            clientVersion = "2.0",
            userAgent = "Mozilla/5.0 (SMART-TV; Linux; Tizen 6.0) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 TV Safari/537.36",
            contextJson = { videoId, visitorData ->
                JSONObject().apply {
                    put("context", JSONObject().apply {
                        put("client", JSONObject().apply {
                            put("clientName", "TVHTML5_SIMPLY_EMBEDDED_PLAYER")
                            put("clientVersion", "2.0")
                            put("hl", "en")
                            put("gl", "US")
                            if (!visitorData.isNullOrBlank()) put("visitorData", visitorData)
                        })
                        put("thirdParty", JSONObject().apply {
                            put("embedUrl", "https://www.youtube.com/")
                        })
                    })
                    put("videoId", videoId)
                    put("contentCheckOk", true)
                    put("racyCheckOk", true)
                }
            }
        ),
        InnerTubeProfile(
            name = "TVHTML5",
            clientId = "7",
            clientVersion = "7.20250212.16.00",
            userAgent = "Mozilla/5.0 (ChromiumStylePlatform) Cobalt/Version",
            contextJson = { videoId, visitorData ->
                JSONObject().apply {
                    put("context", JSONObject().apply {
                        put("client", JSONObject().apply {
                            put("clientName", "TVHTML5")
                            put("clientVersion", "7.20250212.16.00")
                            put("hl", "en")
                            put("gl", "US")
                            if (!visitorData.isNullOrBlank()) put("visitorData", visitorData)
                        })
                    })
                    put("videoId", videoId)
                    put("contentCheckOk", true)
                    put("racyCheckOk", true)
                }
            }
        ),
        InnerTubeProfile(
            name = "WEB_EMBEDDED_PLAYER",
            clientId = "56",
            clientVersion = "1.20250212.01.00",
            userAgent = BROWSER_UA,
            contextJson = { videoId, visitorData ->
                JSONObject().apply {
                    put("context", JSONObject().apply {
                        put("client", JSONObject().apply {
                            put("clientName", "WEB_EMBEDDED_PLAYER")
                            put("clientVersion", "1.20250212.01.00")
                            put("hl", "en")
                            put("gl", "US")
                            if (!visitorData.isNullOrBlank()) put("visitorData", visitorData)
                        })
                        put("thirdParty", JSONObject().apply {
                            put("embedUrl", "https://www.youtube.com/")
                        })
                    })
                    put("videoId", videoId)
                    put("contentCheckOk", true)
                    put("racyCheckOk", true)
                }
            }
        ),
        InnerTubeProfile(
            name = "ANDROID",
            clientId = "3",
            clientVersion = "20.10.38",
            userAgent = "com.google.android.youtube/20.10.38 (Linux; U; Android 14; en_US) gzip",
            contextJson = { videoId, visitorData ->
                JSONObject().apply {
                    put("context", JSONObject().apply {
                        put("client", JSONObject().apply {
                            put("clientName", "ANDROID")
                            put("clientVersion", "20.10.38")
                            put("androidSdkVersion", 34)
                            put("osName", "Android")
                            put("osVersion", "14")
                            put("hl", "en")
                            put("gl", "US")
                            if (!visitorData.isNullOrBlank()) put("visitorData", visitorData)
                        })
                    })
                    put("videoId", videoId)
                    put("contentCheckOk", true)
                    put("racyCheckOk", true)
                }
            }
        )
    )

    private val pipedInstances = listOf(
        "https://pipedapi.kavin.rocks",
        "https://pipedapi.adminforge.de",
        "https://pipedapi.drgns.space",
        "https://api.piped.private.coffee",
        "https://pipedapi.leptons.xyz"
    )

    private val invidiousInstances = listOf(
        "https://inv.nadeko.net",
        "https://invidious.nerdvpn.de",
        "https://yewtu.be",
        "https://iv.datura.network",
        "https://invidious.jing.rocks"
    )

    private val cobaltInstances = listOf(
        "https://api.cobalt.tools",
        "https://cobalt-api.kwiatekmiki.com"
    )

    private data class RawFormat(
        val itag: Int,
        val url: String,
        val mimeType: String,
        val codecs: String,
        val qualityLabel: String,
        val height: Int,
        val bitrate: Long,
        val contentLength: Long,
        val durationSeconds: Long,
        val isAudio: Boolean,
        val hasAudioTrack: Boolean
    )

    fun extractVideoId(url: String): String? {
        val trimmed = url.trim()
        if (trimmed.isBlank()) return null

        val uri = runCatching { URI(trimmed) }.getOrNull()
        if (uri != null) {
            val host = uri.host?.lowercase(Locale.US).orEmpty()
            val path = uri.path.orEmpty()
            if (host == "youtu.be" || host.endsWith(".youtu.be")) {
                val id = path.trimStart('/').substringBefore('/')
                if (isValidVideoId(id)) return id
            }
            if (host.contains("youtube.com") || host.contains("youtube-nocookie.com")) {
                val query = uri.rawQuery.orEmpty()
                query.split('&').forEach { param ->
                    val idx = param.indexOf('=')
                    if (idx > 0 && param.substring(0, idx) == "v") {
                        val v = param.substring(idx + 1).substringBefore('#')
                        if (isValidVideoId(v)) return v
                    }
                }
                val segments = path.trim('/').split('/')
                if (segments.size >= 2 && segments[0] in setOf("shorts", "live", "embed", "v")) {
                    val id = segments[1]
                    if (isValidVideoId(id)) return id
                }
            }
        }

        // Fallback regexes for non-standard query strings or messy share text
        val lower = trimmed.lowercase(Locale.US)
        if (!lower.contains("youtube.com") && !lower.contains("youtu.be") && !lower.contains("youtube-nocookie.com")) {
            return null
        }
        val patterns = listOf(
            Regex("[?&]v=([A-Za-z0-9_-]{11})"),
            Regex("youtu\\.be/([A-Za-z0-9_-]{11})"),
            Regex("youtube(?:-nocookie)?\\.com/(?:shorts|live|embed|v)/([A-Za-z0-9_-]{11})")
        )
        for (p in patterns) {
            val id = p.find(trimmed)?.groupValues?.getOrNull(1)
            if (id != null && isValidVideoId(id)) return id
        }
        return null
    }

    private fun isValidVideoId(id: String): Boolean =
        Regex("^[A-Za-z0-9_-]{11}$").matches(id)

    /**
     * Multi-layer YouTube stream extraction:
     * 1) Direct YouTube InnerTube API with fresh visitorData (ANDROID_VR, IOS, ANDROID, TVHTML5)
     * 2) Watch HTML ytInitialPlayerResponse + base.js signatureCipher decryption
     * 3) Public YouTube web-extractor backends (Piped, Invidious, Cobalt) in parallel
     */
    fun shouldSkipClient(clientName: String, excludedClients: Set<String>): Boolean {
        if (excludedClients.isEmpty()) return false
        val normalized = clientName.uppercase(Locale.US)
        return excludedClients.any { it.equals(normalized, ignoreCase = true) }
    }

    suspend fun extractStreams(
        client: OkHttpClient,
        pageUrl: String,
        fallbackTitle: String = "",
        excludedClients: Set<String> = emptySet()
    ): List<DetectedMediaItem> = withContext(Dispatchers.IO) {
        val videoId = extractVideoId(pageUrl) ?: return@withContext emptyList()
        val fastClient = client.newBuilder()
            .connectTimeout(6, TimeUnit.SECONDS)
            .readTimeout(8, TimeUnit.SECONDS)
            .build()

        var bestStartOnlyFallback: List<DetectedMediaItem> = emptyList()

        // Tier 1: Direct InnerTube API with real visitorData (skipping clients that returned 403)
        // Prefer a client whose stream passes both start + mid-stream verification;
        // if none passes the strict mid-stream probe, return the first start-verified client
        // so the downloader can still stream it sequentially with multi-mode fallback.
        val visitorData = getOrFetchVisitorData(fastClient)
        for (profile in profiles) {
            if (shouldSkipClient(profile.name, excludedClients)) continue
            val parsed = runCatching {
                fetchPlayerResponse(fastClient, videoId, profile, visitorData)
            }.getOrNull() ?: continue

            val (strictItems, fallbackItems) = buildDetectedItemsWithFallback(
                client = fastClient,
                playerJson = parsed,
                pageUrl = pageUrl,
                fallbackTitle = fallbackTitle,
                userAgent = profile.userAgent,
                baseJsUrl = null,
                excludedClients = excludedClients
            )
            if (strictItems.isNotEmpty()) {
                return@withContext strictItems
            }
            if (bestStartOnlyFallback.isEmpty() && fallbackItems.isNotEmpty()) {
                bestStartOnlyFallback = fallbackItems
            }
        }

        // Tier 2: Watch HTML ytInitialPlayerResponse (+ base.js signatureCipher decryption)
        if (!shouldSkipClient("WEB", excludedClients)) {
            val (htmlStrict, htmlFallback) = runCatching {
                extractFromWatchHtmlWithFallback(fastClient, videoId, pageUrl, fallbackTitle, excludedClients)
            }.getOrDefault(emptyList<DetectedMediaItem>() to emptyList())
            if (htmlStrict.isNotEmpty()) {
                return@withContext htmlStrict
            }
            if (bestStartOnlyFallback.isEmpty() && htmlFallback.isNotEmpty()) {
                bestStartOnlyFallback = htmlFallback
            }
        }

        if (bestStartOnlyFallback.isNotEmpty()) {
            return@withContext bestStartOnlyFallback
        }

        // Tier 3: Web extractor mirrors (Piped, Invidious, Cobalt) queried in parallel
        val webItems = runCatching {
            extractFromWebDownloadApis(fastClient, videoId, pageUrl, fallbackTitle)
        }.getOrDefault(emptyList())
        if (webItems.isNotEmpty()) {
            return@withContext webItems
        }

        emptyList()
    }

    private fun getOrFetchVisitorData(client: OkHttpClient): String? {
        val now = System.currentTimeMillis()
        val existing = cachedVisitorData
        if (!existing.isNullOrBlank() && (now - cachedVisitorFetchedAt) < 25 * 60 * 1000L) {
            return existing
        }
        val fetched = runCatching {
            val req = Request.Builder()
                .url("https://www.youtube.com/sw.js_data")
                .get()
                .header("User-Agent", BROWSER_UA)
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val body = resp.body?.string().orEmpty()
                Regex("\"(Cg[A-Za-z0-9_%-]{10,})\"").find(body)?.groupValues?.getOrNull(1)
            }
        }.getOrNull()
        if (!fetched.isNullOrBlank()) {
            cachedVisitorData = fetched
            cachedVisitorFetchedAt = now
        }
        return fetched
    }

    private fun fetchPlayerResponse(
        client: OkHttpClient,
        videoId: String,
        profile: InnerTubeProfile,
        visitorData: String?
    ): JSONObject? {
        val bodyStr = profile.contextJson(videoId, visitorData).toString()
        val req = Request.Builder()
            .url("https://www.youtube.com/youtubei/v1/player?prettyPrint=false")
            .post(bodyStr.toRequestBody("application/json; charset=utf-8".toMediaType()))
            .header("User-Agent", profile.userAgent)
            .header("Content-Type", "application/json")
            .header("Origin", "https://www.youtube.com")
            .header("X-YouTube-Client-Name", profile.clientId)
            .header("X-YouTube-Client-Version", profile.clientVersion)
            .apply {
                if (!visitorData.isNullOrBlank()) header("X-Goog-Visitor-Id", visitorData)
            }
            .build()

        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return null
            val text = resp.body?.string().orEmpty()
            if (text.isBlank()) return null
            return JSONObject(text)
        }
    }

    private suspend fun extractFromWatchHtmlWithFallback(
        client: OkHttpClient,
        videoId: String,
        pageUrl: String,
        fallbackTitle: String,
        excludedClients: Set<String> = emptySet()
    ): Pair<List<DetectedMediaItem>, List<DetectedMediaItem>> {
        val watchUrl = "https://www.youtube.com/watch?v=$videoId&bpctr=9999999999&has_verified=1"
        val html = runCatching {
            val req = Request.Builder()
                .url(watchUrl)
                .get()
                .header("User-Agent", BROWSER_UA)
                .header("Accept-Language", "en-US,en;q=0.9")
                .header("Cookie", "CONSENT=YES+cb.20210328-17-p0.en+FX+417; SOCS=CAI")
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use ""
                resp.body?.string().orEmpty()
            }
        }.getOrDefault("")
        if (html.isBlank()) return emptyList<DetectedMediaItem>() to emptyList()

        // Capture visitorData from watch page too if sw.js_data failed
        if (cachedVisitorData.isNullOrBlank()) {
            Regex("\"visitorData\"\\s*:\\s*\"([^\"]+)\"").find(html)?.groupValues?.getOrNull(1)?.let {
                cachedVisitorData = it
                cachedVisitorFetchedAt = System.currentTimeMillis()
            }
        }

        val playerJsonStr = extractBalancedJsonObject(html, "ytInitialPlayerResponse =")
            ?: extractBalancedJsonObject(html, "var ytInitialPlayerResponse =")
            ?: return emptyList<DetectedMediaItem>() to emptyList()
        val playerJson = runCatching { JSONObject(playerJsonStr) }.getOrNull()
            ?: return emptyList<DetectedMediaItem>() to emptyList()

        val jsPath = Regex("\"jsUrl\"\\s*:\\s*\"(/s/player/[^\"]+\\.js)\"").find(html)?.groupValues?.getOrNull(1)
        val fullJsUrl = jsPath?.let { "https://www.youtube.com$it" }

        return buildDetectedItemsWithFallback(
            client = client,
            playerJson = playerJson,
            pageUrl = pageUrl,
            fallbackTitle = fallbackTitle,
            userAgent = BROWSER_UA,
            baseJsUrl = fullJsUrl,
            excludedClients = excludedClients
        )
    }

    private suspend fun buildDetectedItemsWithFallback(
        client: OkHttpClient,
        playerJson: JSONObject,
        pageUrl: String,
        fallbackTitle: String,
        userAgent: String,
        baseJsUrl: String?,
        excludedClients: Set<String> = emptySet()
    ): Pair<List<DetectedMediaItem>, List<DetectedMediaItem>> {
        val streamingData = playerJson.optJSONObject("streamingData")
            ?: return emptyList<DetectedMediaItem>() to emptyList()
        val videoDetails = playerJson.optJSONObject("videoDetails")
        val title = videoDetails?.optString("title")?.takeIf { it.isNotBlank() }
            ?: fallbackTitle.ifBlank { "YouTube Video" }
        val detailsDuration = videoDetails?.optString("lengthSeconds")?.toLongOrNull() ?: -1L

        var sigOps: List<SigOp>? = null
        val resolveCipher: (String) -> String? = { cipherStr ->
            if (sigOps == null) {
                val resolvedJsUrl = baseJsUrl ?: getOrFetchPlayerJsUrl(client)
                if (!resolvedJsUrl.isNullOrBlank()) {
                    sigOps = fetchSignatureOperations(client, resolvedJsUrl)
                }
            }
            decipherSignatureCipher(cipherStr, sigOps.orEmpty())
        }

        val muxedFormats = parseFormatArray(
            streamingData.optJSONArray("formats"),
            detailsDuration = detailsDuration,
            isMuxed = true,
            resolveCipher = resolveCipher
        ).filter { f ->
            val c = MediaExtractor.extractGoogleVideoClient(f.url)
            c == null || !shouldSkipClient(c, excludedClients)
        }
        val adaptiveFormats = parseFormatArray(
            streamingData.optJSONArray("adaptiveFormats"),
            detailsDuration = detailsDuration,
            isMuxed = false,
            resolveCipher = resolveCipher
        ).filter { f ->
            val c = MediaExtractor.extractGoogleVideoClient(f.url)
            c == null || !shouldSkipClient(c, excludedClients)
        }

        val muxedProbe = muxedFormats.firstOrNull()?.let {
            probeStreamReachability(client, it.url, userAgent)
        } ?: StreamProbeResult(startOk = false, midOk = false)
        val adaptiveVideoCandidate = adaptiveFormats
            .filter { !it.isAudio && it.height > 0 }
            .maxByOrNull { it.height }
        val adaptiveAudioCandidates = adaptiveFormats
            .filter { it.isAudio }
            .sortedWith(
                compareByDescending<RawFormat> { it.mimeType.contains("mp4", ignoreCase = true) }
                    .thenByDescending { it.bitrate }
            )
        val bestAacAudio = adaptiveAudioCandidates.firstOrNull { it.mimeType.contains("mp4", true) }
        val bestWebmAudio = adaptiveAudioCandidates.firstOrNull { it.mimeType.contains("webm", true) }
        val adaptiveVideoProbe = adaptiveVideoCandidate?.let {
            probeStreamReachability(client, it.url, userAgent)
        } ?: StreamProbeResult(startOk = false, midOk = false)
        val aacProbe = bestAacAudio?.let {
            probeStreamReachability(client, it.url, userAgent)
        } ?: StreamProbeResult(startOk = false, midOk = false)
        val webmProbe = bestWebmAudio?.let {
            probeStreamReachability(client, it.url, userAgent)
        } ?: StreamProbeResult(startOk = false, midOk = false)

        fun buildForMode(requireMid: Boolean): List<DetectedMediaItem> {
            val muxedOk = if (requireMid) muxedProbe.strictOk else muxedProbe.startOk
            val videoOk = if (requireMid) adaptiveVideoProbe.strictOk else adaptiveVideoProbe.startOk
            val aacOk = if (requireMid) aacProbe.strictOk else aacProbe.startOk
            val webmOk = if (requireMid) webmProbe.strictOk else webmProbe.startOk

            val validMuxed = if (muxedOk) muxedFormats else emptyList()
            val validAudioOnly = adaptiveAudioCandidates.filter {
                (it.mimeType.contains("mp4", true) && aacOk) ||
                    (it.mimeType.contains("webm", true) && webmOk)
            }
            val validAdaptive = when {
                videoOk && validAudioOnly.isNotEmpty() -> {
                    adaptiveFormats.filter { !it.isAudio } + validAudioOnly
                }
                validAudioOnly.isNotEmpty() -> validAudioOnly
                else -> emptyList()
            }

            return if (validMuxed.isNotEmpty() || validAdaptive.isNotEmpty()) {
                assembleYouTubeMediaList(
                    title = title,
                    pageUrl = pageUrl,
                    muxedFormats = validMuxed,
                    adaptiveFormats = validAdaptive,
                    userAgent = userAgent
                )
            } else {
                emptyList()
            }
        }

        val strictDirect = buildForMode(requireMid = true)
        val fallbackDirect = if (strictDirect.isEmpty()) buildForMode(requireMid = false) else strictDirect

        val hlsUrl = streamingData.optString("hlsManifestUrl").trim()
        val hlsItems: List<DetectedMediaItem> = if (
            hlsUrl.startsWith("http") &&
            strictDirect.isEmpty() &&
            verifyHlsReachable(client, hlsUrl, userAgent)
        ) {
            val baseHls = DetectedMediaItem(
                url = hlsUrl,
                title = title,
                qualityLabel = "HLS Stream",
                resolutionHeight = 720,
                format = "MP4",
                mimeType = "application/vnd.apple.mpegurl",
                durationSeconds = detailsDuration,
                platform = MediaPlatform.YOUTUBE,
                isHls = true,
                userAgent = userAgent,
                sourcePageUrl = pageUrl,
                isVerifiedStream = true
            )
            val expanded = MediaExtractor.expandHlsMasterPlaylist(client, baseHls).map {
                it.copy(sourcePageUrl = pageUrl, isVerifiedStream = true)
            }
            if (expanded.isNotEmpty()) expanded else listOf(baseHls)
        } else {
            emptyList()
        }

        val combinedStrict = (hlsItems + strictDirect).distinctBy { it.uniqueKey }
        val combinedFallback = (hlsItems + fallbackDirect).distinctBy { it.uniqueKey }
        return combinedStrict to combinedFallback
    }

    private fun getOrFetchPlayerJsUrl(client: OkHttpClient): String? {
        val now = System.currentTimeMillis()
        val cached = cachedPlayerJsUrl
        if (!cached.isNullOrBlank() && (now - cachedPlayerJsFetchedAt) < 6 * 3600 * 1000L) {
            return cached
        }
        val fetched = runCatching {
            val req = Request.Builder()
                .url("https://www.youtube.com/iframe_api")
                .get()
                .header("User-Agent", BROWSER_UA)
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val text = resp.body?.string().orEmpty()
                val playerId = Regex("\\\\/s\\\\/player\\\\/([a-zA-Z0-9_-]+)\\\\/").find(text)?.groupValues?.getOrNull(1)
                    ?: Regex("/s/player/([a-zA-Z0-9_-]+)/").find(text)?.groupValues?.getOrNull(1)
                    ?: return@use null
                "https://www.youtube.com/s/player/$playerId/player_ias.vflset/en_US/base.js"
            }
        }.getOrNull()
        if (!fetched.isNullOrBlank()) {
            cachedPlayerJsUrl = fetched
            cachedPlayerJsFetchedAt = now
        }
        return fetched
    }

    private fun assembleYouTubeMediaList(
        title: String,
        pageUrl: String,
        muxedFormats: List<RawFormat>,
        adaptiveFormats: List<RawFormat>,
        userAgent: String
    ): List<DetectedMediaItem> {
        val audioStreams = adaptiveFormats
            .filter { it.isAudio }
            .sortedWith(
                compareByDescending<RawFormat> { it.mimeType.contains("mp4", ignoreCase = true) }
                    .thenByDescending { it.bitrate }
            )

        val bestAacAudio = audioStreams.firstOrNull {
            it.mimeType.contains("mp4", ignoreCase = true)
        }
        val bestWebmAudio = audioStreams.firstOrNull {
            it.mimeType.contains("webm", ignoreCase = true)
        }

        val results = mutableListOf<DetectedMediaItem>()
        val seenHeights = HashSet<Int>()

        muxedFormats
            .sortedByDescending { it.height }
            .forEach { f ->
                seenHeights.add(f.height)
                val qLabel = formatQualityLabel(f.height, f.qualityLabel)
                results.add(
                    DetectedMediaItem(
                        url = f.url,
                        title = title,
                        qualityLabel = qLabel,
                        resolutionHeight = f.height,
                        format = "MP4",
                        mimeType = "video/mp4",
                        contentLength = f.contentLength,
                        durationSeconds = f.durationSeconds,
                        bitrateBps = f.bitrate,
                        isEstimatedSize = false,
                        platform = MediaPlatform.YOUTUBE,
                        isAudioOnly = false,
                        userAgent = userAgent,
                        sourcePageUrl = pageUrl,
                        isVerifiedStream = true
                    )
                )
            }

        val adaptiveVideos = adaptiveFormats
            .filter { !it.isAudio && it.height > 0 }
            .sortedWith(
                compareByDescending<RawFormat> { it.height }
                    .thenByDescending { it.mimeType.contains("mp4", ignoreCase = true) && it.codecs.contains("avc1", ignoreCase = true) }
                    .thenByDescending { it.mimeType.contains("mp4", ignoreCase = true) }
                    .thenByDescending { it.bitrate }
            )

        for (v in adaptiveVideos) {
            if (!seenHeights.add(v.height)) continue
            val isMp4Video = v.mimeType.contains("mp4", ignoreCase = true)
            val companionAudio = when {
                isMp4Video -> bestAacAudio
                else -> bestWebmAudio
            } ?: continue

            if (v.codecs.startsWith("av01", ignoreCase = true) && adaptiveVideos.any {
                    it.height == v.height && !it.codecs.startsWith("av01", ignoreCase = true)
                }
            ) {
                continue
            }

            val totalSize = if (v.contentLength > 0L && companionAudio.contentLength > 0L) {
                v.contentLength + companionAudio.contentLength
            } else {
                v.contentLength
            }

            val qLabel = formatQualityLabel(v.height, v.qualityLabel)
            val formatName = if (isMp4Video) "MP4" else "WEBM"
            val mime = if (isMp4Video) "video/mp4" else "video/webm"

            results.add(
                DetectedMediaItem(
                    url = v.url,
                    title = title,
                    qualityLabel = qLabel,
                    resolutionHeight = v.height,
                    format = formatName,
                    mimeType = mime,
                    contentLength = totalSize,
                    durationSeconds = v.durationSeconds,
                    bitrateBps = v.bitrate + companionAudio.bitrate,
                    isEstimatedSize = false,
                    platform = MediaPlatform.YOUTUBE,
                    isAudioOnly = false,
                    userAgent = userAgent,
                    companionAudioUrl = companionAudio.url,
                    companionAudioMime = companionAudio.mimeType,
                    companionAudioSize = companionAudio.contentLength,
                    companionAudioUserAgent = userAgent,
                    sourcePageUrl = pageUrl,
                    isVerifiedStream = true
                )
            )
        }

        val addedAudioLabels = HashSet<String>()
        audioStreams.forEach { a ->
            val kbps = (a.bitrate / 1000L).coerceAtLeast(64L)
            val isWebm = a.mimeType.contains("webm", ignoreCase = true)
            val formatName = if (isWebm) "WEBM" else "M4A"
            val qLabel = "Audio ${kbps}k"
            if (addedAudioLabels.add("$formatName-$kbps")) {
                results.add(
                    DetectedMediaItem(
                        url = a.url,
                        title = title,
                        qualityLabel = qLabel,
                        resolutionHeight = 0,
                        format = formatName,
                        mimeType = if (isWebm) "audio/webm" else "audio/mp4",
                        contentLength = a.contentLength,
                        durationSeconds = a.durationSeconds,
                        bitrateBps = a.bitrate,
                        isEstimatedSize = false,
                        platform = MediaPlatform.YOUTUBE,
                        isAudioOnly = true,
                        userAgent = userAgent,
                        sourcePageUrl = pageUrl,
                        isVerifiedStream = true
                    )
                )
            }
        }

        return results
    }

    /**
     * Tier 3: Query real open-source YouTube web extractor mirrors (Piped, Invidious, Cobalt)
     * concurrently, returning immediately as soon as the fastest working mirror responds.
     */
    private suspend fun extractFromWebDownloadApis(
        client: OkHttpClient,
        videoId: String,
        pageUrl: String,
        fallbackTitle: String
    ): List<DetectedMediaItem> = withTimeoutOrNull(10_000L) {
        coroutineScope {
            val channel = Channel<List<DetectedMediaItem>>(Channel.UNLIMITED)
            val totalJobs = pipedInstances.size + invidiousInstances.size + cobaltInstances.size
            val jobs = buildList {
                pipedInstances.forEach { base ->
                    add(launch(Dispatchers.IO) {
                        val res = runCatching { queryPipedInstance(client, base, videoId, pageUrl, fallbackTitle) }.getOrDefault(emptyList())
                        channel.trySend(res)
                    })
                }
                invidiousInstances.forEach { base ->
                    add(launch(Dispatchers.IO) {
                        val res = runCatching { queryInvidiousInstance(client, base, videoId, pageUrl, fallbackTitle) }.getOrDefault(emptyList())
                        channel.trySend(res)
                    })
                }
                cobaltInstances.forEach { base ->
                    add(launch(Dispatchers.IO) {
                        val res = runCatching { queryCobaltInstance(client, base, pageUrl, fallbackTitle) }.getOrDefault(emptyList())
                        channel.trySend(res)
                    })
                }
            }
            var winner: List<DetectedMediaItem> = emptyList()
            repeat(totalJobs) {
                val candidate = channel.receive()
                if (candidate.isNotEmpty()) {
                    winner = candidate
                    jobs.forEach { it.cancel() }
                    return@coroutineScope winner
                }
            }
            winner
        }
    } ?: emptyList()

    private fun queryPipedInstance(
        client: OkHttpClient,
        baseUrl: String,
        videoId: String,
        pageUrl: String,
        fallbackTitle: String
    ): List<DetectedMediaItem> {
        val req = Request.Builder()
            .url("$baseUrl/streams/$videoId")
            .get()
            .header("User-Agent", BROWSER_UA)
            .header("Accept", "application/json")
            .build()

        val json = client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return emptyList()
            val body = resp.body?.string().orEmpty()
            if (body.isBlank() || body.startsWith("<")) return emptyList()
            JSONObject(body)
        }

        val title = json.optString("title").takeIf { it.isNotBlank() } ?: fallbackTitle.ifBlank { "YouTube Video" }
        val duration = json.optLong("duration", -1L).takeIf { it > 0L } ?: -1L
        val audioArr = json.optJSONArray("audioStreams") ?: JSONArray()
        val videoArr = json.optJSONArray("videoStreams") ?: JSONArray()

        val audioFormats = mutableListOf<RawFormat>()
        for (i in 0 until audioArr.length()) {
            val obj = audioArr.optJSONObject(i) ?: continue
            val url = obj.optString("url").trim()
            if (!url.startsWith("http")) continue
            val mime = obj.optString("mimeType", "audio/mp4").substringBefore(';').trim()
            val bitrate = obj.optLong("bitrate", 128_000L)
            val clen = obj.optLong("contentLength", -1L).let {
                if (it > 0L) it else if (duration > 0L && bitrate > 0L) (bitrate * duration) / 8L else -1L
            }
            audioFormats.add(
                RawFormat(
                    itag = obj.optInt("itag", 0),
                    url = url,
                    mimeType = mime,
                    codecs = obj.optString("codec"),
                    qualityLabel = obj.optString("quality"),
                    height = 0,
                    bitrate = bitrate,
                    contentLength = clen,
                    durationSeconds = duration,
                    isAudio = true,
                    hasAudioTrack = true
                )
            )
        }

        val muxed = mutableListOf<RawFormat>()
        val adaptive = mutableListOf<RawFormat>()
        adaptive.addAll(audioFormats)

        for (i in 0 until videoArr.length()) {
            val obj = videoArr.optJSONObject(i) ?: continue
            val url = obj.optString("url").trim()
            if (!url.startsWith("http")) continue
            val mime = obj.optString("mimeType", "video/mp4").substringBefore(';').trim()
            val height = obj.optInt("height", 0)
            val bitrate = obj.optLong("bitrate", -1L)
            val videoOnly = obj.optBoolean("videoOnly", true)
            val clen = obj.optLong("contentLength", -1L).let {
                if (it > 0L) it else if (duration > 0L && bitrate > 0L) (bitrate * duration) / 8L else -1L
            }
            val raw = RawFormat(
                itag = obj.optInt("itag", 0),
                url = url,
                mimeType = mime,
                codecs = obj.optString("codec"),
                qualityLabel = obj.optString("quality"),
                height = height,
                bitrate = bitrate,
                contentLength = clen,
                durationSeconds = duration,
                isAudio = false,
                hasAudioTrack = !videoOnly
            )
            if (videoOnly) adaptive.add(raw) else muxed.add(raw)
        }

        val muxedOk = muxed.firstOrNull()?.let { verifyStreamReachable(client, it.url, BROWSER_UA) } ?: false
        val adaptiveVideoOk = adaptive.firstOrNull { !it.isAudio }?.let { verifyStreamReachable(client, it.url, BROWSER_UA) } ?: false
        val audioOk = audioFormats.firstOrNull()?.let { verifyStreamReachable(client, it.url, BROWSER_UA) } ?: false
        if (!muxedOk && !(adaptiveVideoOk && audioOk) && !audioOk) return emptyList()

        val validMuxed = if (muxedOk) muxed else emptyList()
        val validAdaptive = when {
            adaptiveVideoOk && audioOk -> adaptive
            audioOk -> audioFormats
            else -> emptyList()
        }
        return assembleYouTubeMediaList(title, pageUrl, validMuxed, validAdaptive, BROWSER_UA)
    }

    private fun queryInvidiousInstance(
        client: OkHttpClient,
        baseUrl: String,
        videoId: String,
        pageUrl: String,
        fallbackTitle: String
    ): List<DetectedMediaItem> {
        val req = Request.Builder()
            .url("$baseUrl/api/v1/videos/$videoId?fields=title,lengthSeconds,formatStreams,adaptiveFormats")
            .get()
            .header("User-Agent", BROWSER_UA)
            .header("Accept", "application/json")
            .build()

        val json = client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return emptyList()
            val body = resp.body?.string().orEmpty()
            if (body.isBlank() || body.startsWith("<")) return emptyList()
            JSONObject(body)
        }

        val title = json.optString("title").takeIf { it.isNotBlank() } ?: fallbackTitle.ifBlank { "YouTube Video" }
        val duration = json.optLong("lengthSeconds", -1L).takeIf { it > 0L } ?: -1L

        val muxed = mutableListOf<RawFormat>()
        val formatStreams = json.optJSONArray("formatStreams") ?: JSONArray()
        for (i in 0 until formatStreams.length()) {
            val obj = formatStreams.optJSONObject(i) ?: continue
            val rawUrl = obj.optString("url").trim()
            if (rawUrl.isBlank()) continue
            val fullUrl = if (rawUrl.startsWith("http")) rawUrl else "$baseUrl$rawUrl"
            val typeStr = obj.optString("type", "video/mp4")
            val mime = typeStr.substringBefore(';').trim()
            val qLabel = obj.optString("qualityLabel")
            val height = Regex("(\\d{3,4})p").find(qLabel)?.groupValues?.getOrNull(1)?.toIntOrNull()
                ?: obj.optString("resolution").substringBefore('p').toIntOrNull() ?: 360
            val itag = obj.optString("itag").toIntOrNull() ?: 18
            muxed.add(
                RawFormat(
                    itag = itag,
                    url = fullUrl,
                    mimeType = mime,
                    codecs = "",
                    qualityLabel = qLabel,
                    height = height,
                    bitrate = obj.optString("bitrate").toLongOrNull() ?: -1L,
                    contentLength = obj.optString("size").toLongOrNull() ?: -1L,
                    durationSeconds = duration,
                    isAudio = false,
                    hasAudioTrack = true
                )
            )
        }

        val adaptive = mutableListOf<RawFormat>()
        val adaptiveArr = json.optJSONArray("adaptiveFormats") ?: JSONArray()
        for (i in 0 until adaptiveArr.length()) {
            val obj = adaptiveArr.optJSONObject(i) ?: continue
            val rawUrl = obj.optString("url").trim()
            if (rawUrl.isBlank()) continue
            val fullUrl = if (rawUrl.startsWith("http")) rawUrl else "$baseUrl$rawUrl"
            val typeStr = obj.optString("type")
            val mime = typeStr.substringBefore(';').trim()
            if (!mime.startsWith("video/") && !mime.startsWith("audio/")) continue
            val codecs = Regex("codecs=\"([^\"]+)\"").find(typeStr)?.groupValues?.getOrNull(1).orEmpty()
            val qLabel = obj.optString("qualityLabel")
            val height = Regex("(\\d{3,4})p").find(qLabel)?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 0
            val bitrate = obj.optString("bitrate").toLongOrNull() ?: -1L
            val clen = obj.optString("clen").toLongOrNull() ?: -1L
            val resolvedLen = if (clen > 0L) clen else if (bitrate > 0L && duration > 0L) (bitrate * duration) / 8L else -1L
            val itag = obj.optString("itag").toIntOrNull() ?: 0
            adaptive.add(
                RawFormat(
                    itag = itag,
                    url = fullUrl,
                    mimeType = mime,
                    codecs = codecs,
                    qualityLabel = qLabel,
                    height = height,
                    bitrate = bitrate,
                    contentLength = resolvedLen,
                    durationSeconds = duration,
                    isAudio = mime.startsWith("audio/"),
                    hasAudioTrack = mime.startsWith("audio/")
                )
            )
        }

        var items = assembleYouTubeMediaList(title, pageUrl, muxed, adaptive, BROWSER_UA)
        if (items.isEmpty()) return emptyList()

        // If direct URL in Invidious fails reachability, rewrite to Invidious local=true proxy
        val firstItem = items.first()
        val directVideoOk = verifyStreamReachable(client, firstItem.url, BROWSER_UA)
        val directAudioOk = firstItem.companionAudioUrl?.let { verifyStreamReachable(client, it, BROWSER_UA) } ?: true
        if (!directVideoOk || !directAudioOk) {
            val proxiedMuxed = muxed.filter { it.itag > 0 }.map {
                it.copy(url = "$baseUrl/latest_version?id=$videoId&itag=${it.itag}&local=true")
            }
            val proxiedAdaptive = adaptive.filter { it.itag > 0 }.map {
                it.copy(url = "$baseUrl/latest_version?id=$videoId&itag=${it.itag}&local=true")
            }
            val proxiedItems = assembleYouTubeMediaList(title, pageUrl, proxiedMuxed, proxiedAdaptive, BROWSER_UA)
            val proxiedFirst = proxiedItems.firstOrNull()
            if (proxiedFirst != null && verifyStreamReachable(client, proxiedFirst.url, BROWSER_UA)) {
                items = proxiedItems
            } else {
                return emptyList()
            }
        }
        return items
    }

    private fun queryCobaltInstance(
        client: OkHttpClient,
        baseUrl: String,
        videoUrl: String,
        fallbackTitle: String
    ): List<DetectedMediaItem> {
        val items = mutableListOf<DetectedMediaItem>()
        val title = fallbackTitle.ifBlank { "YouTube Video" }

        val qualities = listOf("1080" to 1080, "720" to 720, "360" to 360)
        for ((qStr, height) in qualities) {
            val payload = JSONObject().apply {
                put("url", videoUrl)
                put("videoQuality", qStr)
                put("filenameStyle", "basic")
            }.toString()
            val req = Request.Builder()
                .url(baseUrl)
                .post(payload.toRequestBody("application/json; charset=utf-8".toMediaType()))
                .header("Accept", "application/json")
                .header("Content-Type", "application/json")
                .header("User-Agent", BROWSER_UA)
                .build()
            runCatching {
                client.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return@use
                    val obj = JSONObject(resp.body?.string().orEmpty())
                    val status = obj.optString("status")
                    val streamUrl = obj.optString("url").trim()
                    if (status in setOf("tunnel", "redirect", "stream") && streamUrl.startsWith("http")) {
                        if (items.none { it.url == streamUrl } && verifyStreamReachable(client, streamUrl, BROWSER_UA)) {
                            items.add(
                                DetectedMediaItem(
                                    url = streamUrl,
                                    title = obj.optString("filename").substringBeforeLast('.').ifBlank { title },
                                    qualityLabel = formatQualityLabel(height, "${qStr}p"),
                                    resolutionHeight = height,
                                    format = "MP4",
                                    mimeType = "video/mp4",
                                    platform = MediaPlatform.YOUTUBE,
                                    isAudioOnly = false,
                                    userAgent = BROWSER_UA,
                                    sourcePageUrl = videoUrl,
                                    isVerifiedStream = true
                                )
                            )
                        }
                    }
                }
            }
        }

        // Also request Audio-only MP3/M4A via Cobalt
        val audioPayload = JSONObject().apply {
            put("url", videoUrl)
            put("downloadMode", "audio")
            put("audioFormat", "mp3")
        }.toString()
        val audioReq = Request.Builder()
            .url(baseUrl)
            .post(audioPayload.toRequestBody("application/json; charset=utf-8".toMediaType()))
            .header("Accept", "application/json")
            .header("Content-Type", "application/json")
            .header("User-Agent", BROWSER_UA)
            .build()
        runCatching {
            client.newCall(audioReq).execute().use { resp ->
                if (!resp.isSuccessful) return@use
                val obj = JSONObject(resp.body?.string().orEmpty())
                val status = obj.optString("status")
                val streamUrl = obj.optString("url").trim()
                if (status in setOf("tunnel", "redirect", "stream") && streamUrl.startsWith("http")) {
                    if (verifyStreamReachable(client, streamUrl, BROWSER_UA)) {
                        items.add(
                            DetectedMediaItem(
                                url = streamUrl,
                                title = obj.optString("filename").substringBeforeLast('.').ifBlank { title },
                                qualityLabel = "Audio MP3",
                                resolutionHeight = 0,
                                format = "MP3",
                                mimeType = "audio/mpeg",
                                platform = MediaPlatform.YOUTUBE,
                                isAudioOnly = true,
                                userAgent = BROWSER_UA,
                                sourcePageUrl = videoUrl,
                                isVerifiedStream = true
                            )
                        )
                    }
                }
            }
        }
        return items
    }

    private fun parseFormatArray(
        array: JSONArray?,
        detailsDuration: Long,
        isMuxed: Boolean,
        resolveCipher: (String) -> String?
    ): List<RawFormat> {
        if (array == null) return emptyList()
        val list = mutableListOf<RawFormat>()
        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i) ?: continue
            var url = obj.optString("url").trim()
            if (url.isBlank()) {
                val cipher = obj.optString("signatureCipher").ifBlank { obj.optString("cipher") }
                if (cipher.isNotBlank()) {
                    url = resolveCipher(cipher).orEmpty()
                }
            }
            if (!url.startsWith("http://") && !url.startsWith("https://")) continue
            val lower = url.lowercase(Locale.US)
            if (lower.contains("ump=1") || lower.contains("sabr=1") || lower.contains("source=yt_otf")) continue

            val rawMime = obj.optString("mimeType")
            val mime = rawMime.substringBefore(';').trim()
            if (!mime.startsWith("video/") && !mime.startsWith("audio/")) continue

            val codecs = Regex("codecs=\"([^\"]+)\"").find(rawMime)?.groupValues?.getOrNull(1).orEmpty()
            val itag = obj.optInt("itag", 0)
            val height = obj.optInt("height", 0)
            val qualityLabel = obj.optString("qualityLabel")
            val bitrate = obj.optLong("bitrate", -1L)
            val clen = obj.optString("contentLength").toLongOrNull() ?: obj.optLong("contentLength", -1L)
            val durMs = obj.optString("approxDurationMs").toLongOrNull() ?: obj.optLong("approxDurationMs", -1L)
            val durationSec = if (durMs > 0L) durMs / 1000L else detailsDuration
            val isAudio = mime.startsWith("audio/")

            val resolvedLen = if (clen > 0L) clen else if (bitrate > 0L && durationSec > 0L) (bitrate * durationSec) / 8L else -1L

            list.add(
                RawFormat(
                    itag = itag,
                    url = url,
                    mimeType = mime,
                    codecs = codecs,
                    qualityLabel = qualityLabel,
                    height = height,
                    bitrate = bitrate,
                    contentLength = resolvedLen,
                    durationSeconds = durationSec,
                    isAudio = isAudio,
                    hasAudioTrack = isMuxed || isAudio
                )
            )
        }
        return list
    }

    private data class StreamProbeResult(
        val startOk: Boolean,
        val midOk: Boolean
    ) {
        val strictOk: Boolean get() = startOk && midOk
    }

    private fun probeStreamReachability(
        client: OkHttpClient,
        streamUrl: String,
        userAgent: String
    ): StreamProbeResult {
        return runCatching {
            val isGoogleVideo = MediaExtractor.isGoogleVideoPlaybackUrl(streamUrl)
            if (!isGoogleVideo) {
                val req = Request.Builder()
                    .url(streamUrl)
                    .get()
                    .header("User-Agent", userAgent)
                    .build()
                val ok = client.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful && resp.code != 206) return@use false
                    val ct = resp.header("Content-Type").orEmpty().lowercase(Locale.US)
                    if (ct.startsWith("text/") || ct.contains("html") || ct.contains("json")) return@use false
                    val buf = ByteArray(64)
                    (resp.body?.byteStream()?.read(buf) ?: -1) > 0
                }
                return@runCatching StreamProbeResult(startOk = ok, midOk = ok)
            }

            // Verify byte 0 using plain GET, &range= query param, or HTTP Range header.
            val cleanUrl = MediaExtractor.cleanGoogleVideoUrl(streamUrl)
            val startOk =
                probeGoogleVideoByteRange(client, cleanUrl, streamUrl, userAgent, null, null, useQueryRange = false) ||
                    probeGoogleVideoByteRange(client, cleanUrl, streamUrl, userAgent, 0L, 65_535L, useQueryRange = true) ||
                    probeGoogleVideoByteRange(client, cleanUrl, streamUrl, userAgent, 0L, 65_535L, useQueryRange = false)
            if (!startOk) return@runCatching StreamProbeResult(startOk = false, midOk = false)

            val clen = MediaExtractor.extractGoogleVideoContentLength(streamUrl)
            if (clen <= 1_048_576L) {
                return@runCatching StreamProbeResult(startOk = true, midOk = true)
            }
            val midStart = (clen / 2L).coerceAtLeast(65_536L)
            val midEnd = minOf(midStart + 32_767L, clen - 1L)
            val midOk =
                probeGoogleVideoByteRange(client, cleanUrl, streamUrl, userAgent, midStart, midEnd, useQueryRange = true) ||
                    probeGoogleVideoByteRange(client, cleanUrl, streamUrl, userAgent, midStart, midEnd, useQueryRange = false)
            StreamProbeResult(startOk = true, midOk = midOk)
        }.getOrDefault(StreamProbeResult(startOk = false, midOk = false))
    }

    private fun verifyStreamReachable(
        client: OkHttpClient,
        streamUrl: String,
        userAgent: String
    ): Boolean = probeStreamReachability(client, streamUrl, userAgent).startOk

    private fun probeGoogleVideoByteRange(
        client: OkHttpClient,
        cleanUrl: String,
        originalUrl: String,
        userAgent: String,
        startByte: Long?,
        endByte: Long?,
        useQueryRange: Boolean
    ): Boolean {
        val targetUrl = if (startByte != null && endByte != null && useQueryRange) {
            MediaExtractor.withGoogleVideoRange(originalUrl, startByte, endByte)
        } else {
            cleanUrl
        }
        val req = Request.Builder()
            .url(targetUrl)
            .get()
            .apply {
                if (startByte != null && endByte != null && !useQueryRange) {
                    header("Range", "bytes=$startByte-$endByte")
                }
                MediaExtractor.applyGoogleVideoHeaders(this, originalUrl, userAgent, null, null)
            }
            .build()
        return runCatching {
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful && resp.code != 206) return@use false
                val contentType = resp.header("Content-Type").orEmpty().lowercase(Locale.US)
                if (contentType.startsWith("text/") || contentType.contains("html") || contentType.contains("json")) {
                    return@use false
                }
                val stream = resp.body?.byteStream() ?: return@use false
                val buf = ByteArray(1024)
                val read = stream.read(buf)
                read > 0
            }
        }.getOrDefault(false)
    }

    private fun verifyHlsReachable(
        client: OkHttpClient,
        hlsUrl: String,
        userAgent: String
    ): Boolean {
        return runCatching {
            val req = Request.Builder()
                .url(hlsUrl)
                .get()
                .header("User-Agent", userAgent)
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use false
                val text = resp.body?.string().orEmpty()
                text.contains("#EXTM3U")
            }
        }.getOrDefault(false)
    }

    private fun extractBalancedJsonObject(text: String, marker: String): String? {
        val markerIdx = text.indexOf(marker)
        if (markerIdx == -1) return null
        val start = text.indexOf('{', markerIdx + marker.length)
        if (start == -1) return null
        var depth = 0
        var inString = false
        var escape = false
        for (i in start until text.length) {
            val ch = text[i]
            if (escape) {
                escape = false
                continue
            }
            if (ch == '\\' && inString) {
                escape = true
                continue
            }
            if (ch == '"') {
                inString = !inString
                continue
            }
            if (!inString) {
                if (ch == '{') depth++
                else if (ch == '}') {
                    depth--
                    if (depth == 0) {
                        return text.substring(start, i + 1)
                    }
                }
            }
        }
        return null
    }

    private enum class SigOpType { REVERSE, SPLICE, SWAP }
    private data class SigOp(val type: SigOpType, val arg: Int)

    private fun fetchSignatureOperations(client: OkHttpClient, baseJsUrl: String): List<SigOp> {
        val js = runCatching {
            val req = Request.Builder().url(baseJsUrl).get().header("User-Agent", BROWSER_UA).build()
            client.newCall(req).execute().use { if (it.isSuccessful) it.body?.string().orEmpty() else "" }
        }.getOrDefault("")
        if (js.isBlank()) return emptyList()

        val funcName = listOf(
            Regex("\\b[cs]\\s*&&\\s*[adf]\\.set\\([^,]+\\s*,\\s*encodeURIComponent\\(([a-zA-Z0-9$]+)\\("),
            Regex("\\b([a-zA-Z0-9$]{2,})\\s*=\\s*function\\(\\s*a\\s*\\)\\s*\\{\\s*a\\s*=\\s*a\\.split\\(\\s*\"\"\\s*\\)")
        ).firstNotNullOfOrNull { it.find(js)?.groupValues?.getOrNull(1) } ?: return emptyList()

        val escapedFunc = Regex.escape(funcName)
        val bodyMatch = Regex("(?:function\\s+$escapedFunc|var\\s+$escapedFunc\\s*=\\s*function|$escapedFunc\\s*=\\s*function)\\(a\\)\\{([^}]+)\\}")
            .find(js)?.groupValues?.getOrNull(1) ?: return emptyList()

        val helperName = Regex(";([a-zA-Z0-9$]{2,})\\.[a-zA-Z0-9$]{2,}\\(a,").find(bodyMatch)?.groupValues?.getOrNull(1)
            ?: return emptyList()
        val escapedHelper = Regex.escape(helperName)
        val helperBlock = Regex("var\\s+$escapedHelper\\s*=\\s*\\{([\\s\\S]*?)\\};")
            .find(js)?.groupValues?.getOrNull(1) ?: return emptyList()

        val reverseKey = Regex("([a-zA-Z0-9$]+)\\s*:\\s*function\\(a\\)\\s*\\{\\s*a\\.reverse\\(\\)").find(helperBlock)?.groupValues?.getOrNull(1)
        val spliceKey = Regex("([a-zA-Z0-9$]+)\\s*:\\s*function\\(a,b\\)\\s*\\{\\s*a\\.splice\\(0,b\\)").find(helperBlock)?.groupValues?.getOrNull(1)
        val swapKey = Regex("([a-zA-Z0-9$]+)\\s*:\\s*function\\(a,b\\)\\s*\\{\\s*var\\s+c=a\\[0\\]").find(helperBlock)?.groupValues?.getOrNull(1)

        val ops = mutableListOf<SigOp>()
        val callRegex = Regex("$escapedHelper\\.([a-zA-Z0-9$]+)\\(a,(\\d+)\\)")
        callRegex.findAll(bodyMatch).forEach { m ->
            val method = m.groupValues[1]
            val arg = m.groupValues[2].toIntOrNull() ?: 0
            when (method) {
                reverseKey -> ops.add(SigOp(SigOpType.REVERSE, arg))
                spliceKey -> ops.add(SigOp(SigOpType.SPLICE, arg))
                swapKey -> ops.add(SigOp(SigOpType.SWAP, arg))
            }
        }
        return ops
    }

    private fun decipherSignatureCipher(cipher: String, ops: List<SigOp>): String? {
        val params = LinkedHashMap<String, String>()
        cipher.split('&').forEach { pair ->
            val idx = pair.indexOf('=')
            if (idx > 0) {
                val k = runCatching { URLDecoder.decode(pair.substring(0, idx), "UTF-8") }.getOrDefault(pair.substring(0, idx))
                val v = runCatching { URLDecoder.decode(pair.substring(idx + 1), "UTF-8") }.getOrDefault(pair.substring(idx + 1))
                params[k] = v
            }
        }
        val rawUrl = params["url"] ?: return null
        val s = params["s"] ?: return rawUrl
        if (ops.isEmpty()) return null

        val chars = s.toMutableList()
        for (op in ops) {
            when (op.type) {
                SigOpType.REVERSE -> chars.reverse()
                SigOpType.SPLICE -> if (op.arg in 1 until chars.size) {
                    repeat(op.arg) { chars.removeAt(0) }
                }
                SigOpType.SWAP -> if (chars.isNotEmpty()) {
                    val idx = op.arg % chars.size
                    val tmp = chars[0]
                    chars[0] = chars[idx]
                    chars[idx] = tmp
                }
            }
        }
        val sig = chars.joinToString("")
        val sp = params["sp"] ?: "sig"
        val sep = if (rawUrl.contains('?')) '&' else '?'
        return "$rawUrl$sep$sp=${URLEncoder.encode(sig, "UTF-8")}"
    }

    private fun formatQualityLabel(height: Int, rawLabel: String): String {
        return when {
            height >= 2160 -> "2160p 4K"
            height >= 1440 -> "1440p 2K"
            height >= 1080 -> "1080p FHD"
            height >= 720 -> "720p HD"
            height >= 480 -> "480p SD"
            height > 0 -> "${height}p"
            rawLabel.isNotBlank() -> rawLabel
            else -> "Video"
        }
    }
}
