package com.example.engine

import java.net.URL
import java.nio.ByteBuffer
import java.util.Locale

/**
 * Pure-Kotlin HLS (.m3u8) and DASH (.mpd) manifest parser.
 * Zero Android framework / org.json dependencies so it runs directly inside JVM unit tests.
 */
object PlaylistParser {

    // ──────────────────────────────────────────────────────────────
    // HLS models
    // ──────────────────────────────────────────────────────────────

    data class HlsAudioTrack(
        val url: String,
        val groupId: String?,
        val name: String?,
        val language: String?,
        val isDefault: Boolean
    )

    data class HlsVariant(
        val url: String,
        val width: Int,
        val height: Int,
        val effectiveHeight: Int,
        val bandwidthBps: Long,
        val codecs: String?,
        val name: String?,
        val label: String,
        val companionAudio: HlsAudioTrack?
    )

    data class HlsMasterPlaylist(
        val baseUrl: String,
        val variants: List<HlsVariant>,
        val audioTracks: List<HlsAudioTrack>
    )

    data class HlsByteRange(
        val start: Long,
        val length: Long
    ) {
        val endInclusive: Long get() = start + length - 1L
        fun toRangeHeader(): String = "bytes=$start-$endInclusive"
    }

    data class HlsSegment(
        val url: String,
        val keyUrl: String?,
        val ivBytes: ByteArray?,
        val sequenceNumber: Long,
        val durationSeconds: Double = 0.0,
        val byteRange: HlsByteRange? = null,
        val isInitMap: Boolean = false
    ) {
        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is HlsSegment) return false
            return url == other.url &&
                keyUrl == other.keyUrl &&
                ((ivBytes == null && other.ivBytes == null) || (ivBytes != null && other.ivBytes != null && ivBytes.contentEquals(other.ivBytes))) &&
                sequenceNumber == other.sequenceNumber &&
                durationSeconds == other.durationSeconds &&
                byteRange == other.byteRange &&
                isInitMap == other.isInitMap
        }

        override fun hashCode(): Int {
            var result = url.hashCode()
            result = 31 * result + (keyUrl?.hashCode() ?: 0)
            result = 31 * result + (ivBytes?.contentHashCode() ?: 0)
            result = 31 * result + sequenceNumber.hashCode()
            result = 31 * result + durationSeconds.hashCode()
            result = 31 * result + (byteRange?.hashCode() ?: 0)
            result = 31 * result + isInitMap.hashCode()
            return result
        }
    }

    data class HlsMediaPlaylist(
        val baseUrl: String,
        val targetDurationSeconds: Double,
        val totalDurationSeconds: Long,
        val segments: List<HlsSegment>,
        val hasUnsupportedDrm: Boolean = false,
        val unsupportedDrmMethod: String? = null
    ) {
        val isEncryptedAes128: Boolean get() = segments.any { !it.keyUrl.isNullOrBlank() }
    }

    // ──────────────────────────────────────────────────────────────
    // DASH models
    // ──────────────────────────────────────────────────────────────

    data class DashSegment(
        val url: String,
        val byteRange: String? = null,
        val isInit: Boolean = false
    )

    data class DashTrack(
        val id: String,
        val mimeType: String,
        val codecs: String?,
        val width: Int,
        val height: Int,
        val effectiveHeight: Int,
        val bandwidthBps: Long,
        val isAudio: Boolean,
        val isSingleFileBaseUrl: Boolean,
        val baseUrl: String?,
        val segments: List<DashSegment>,
        val durationSeconds: Long,
        val estimatedSizeBytes: Long,
        val label: String,
        val companionAudio: DashTrack? = null
    )

    data class DashParsedManifest(
        val durationSeconds: Long,
        val videoTracks: List<DashTrack>,
        val audioTracks: List<DashTrack>
    )

    // ──────────────────────────────────────────────────────────────
    // HLS Parsing
    // ──────────────────────────────────────────────────────────────

    fun stripUtf8Bom(text: String): String =
        if (text.startsWith('\uFEFF')) text.substring(1) else text

    fun isHlsPlaylist(text: String): Boolean =
        stripUtf8Bom(text).trimStart().startsWith("#EXTM3U")

    fun isMasterHlsPlaylist(text: String): Boolean =
        text.contains("#EXT-X-STREAM-INF:", ignoreCase = true)

    fun parseHlsMaster(text: String, baseUrlStr: String): HlsMasterPlaylist {
        val base = URL(baseUrlStr)
        val lines = stripUtf8Bom(text).lines()
        val audioByGroup = LinkedHashMap<String, HlsAudioTrack>()
        val audioTracks = mutableListOf<HlsAudioTrack>()
        var defaultAudio: HlsAudioTrack? = null

        // First pass: collect #EXT-X-MEDIA audio tracks so variant resolution can match any order.
        for (rawLine in lines) {
            val line = rawLine.trim()
            if (!line.startsWith("#EXT-X-MEDIA:", ignoreCase = true)) continue
            val attrs = parseHlsAttributes(line.substringAfter(':'))
            if (!attrs["TYPE"].equals("AUDIO", ignoreCase = true)) continue
            val uri = attrs["URI"]?.takeIf { it.isNotBlank() } ?: continue
            val resolved = resolveUrl(base, uri) ?: continue
            val groupId = attrs["GROUP-ID"]?.takeIf { it.isNotBlank() }
            val name = attrs["NAME"]?.takeIf { it.isNotBlank() }
            val lang = attrs["LANGUAGE"]?.takeIf { it.isNotBlank() }
            val isDefault = attrs["DEFAULT"].equals("YES", ignoreCase = true)
            val track = HlsAudioTrack(
                url = resolved,
                groupId = groupId,
                name = name,
                language = lang,
                isDefault = isDefault
            )
            audioTracks.add(track)
            if (groupId != null && (isDefault || !audioByGroup.containsKey(groupId))) {
                audioByGroup[groupId] = track
            }
            if (isDefault || defaultAudio == null) {
                defaultAudio = track
            }
        }

        // Second pass: collect #EXT-X-STREAM-INF video variants
        val variants = mutableListOf<HlsVariant>()
        var pendingAttrs: Map<String, String>? = null
        for (rawLine in lines) {
            val line = rawLine.trim()
            if (line.startsWith("#EXT-X-STREAM-INF:", ignoreCase = true)) {
                pendingAttrs = parseHlsAttributes(line.substringAfter(':'))
            } else if (line.isNotEmpty() && !line.startsWith("#") && pendingAttrs != null) {
                val variantUrl = resolveUrl(base, line)
                if (variantUrl != null) {
                    val res = pendingAttrs["RESOLUTION"].orEmpty()
                    val resParts = res.split('x', 'X')
                    val w = resParts.getOrNull(0)?.toIntOrNull() ?: 0
                    val h = resParts.getOrNull(1)?.toIntOrNull() ?: 0
                    val effectiveHeight = when {
                        w > 0 && h > 0 -> minOf(w, h)
                        h > 0 -> h
                        else -> guessHeightFromUrl(variantUrl)
                    }
                    val bps = pendingAttrs["BANDWIDTH"]?.toLongOrNull()
                        ?: pendingAttrs["AVERAGE-BANDWIDTH"]?.toLongOrNull()
                        ?: -1L
                    val nameAttr = pendingAttrs["NAME"]?.takeIf { it.isNotBlank() }
                    val codecs = pendingAttrs["CODECS"]?.takeIf { it.isNotBlank() }
                    val audioGroup = pendingAttrs["AUDIO"]?.takeIf { it.isNotBlank() }
                    val matchedAudio = audioGroup?.let { audioByGroup[it] } ?: defaultAudio
                    val kbps = if (bps > 0L) bps / 1000L else 0L
                    val label = formatQualityLabel(nameAttr, effectiveHeight, kbps, "HLS Stream")

                    variants.add(
                        HlsVariant(
                            url = variantUrl,
                            width = w,
                            height = h,
                            effectiveHeight = effectiveHeight,
                            bandwidthBps = bps,
                            codecs = codecs,
                            name = nameAttr,
                            label = label,
                            companionAudio = matchedAudio
                        )
                    )
                }
                pendingAttrs = null
            }
        }

        val dedupedVariants = variants
            .sortedWith(compareByDescending<HlsVariant> { it.effectiveHeight }.thenByDescending { it.bandwidthBps })
            .distinctBy { if (it.effectiveHeight > 0) "h:${it.effectiveHeight}" else "u:${it.url}" }

        return HlsMasterPlaylist(
            baseUrl = baseUrlStr,
            variants = dedupedVariants,
            audioTracks = audioTracks.distinctBy { it.url }
        )
    }

    fun parseHlsMediaPlaylist(text: String, baseUrlStr: String): HlsMediaPlaylist {
        val base = URL(baseUrlStr)
        val lines = stripUtf8Bom(text).lines()
        val segments = mutableListOf<HlsSegment>()

        var targetDuration = 0.0
        var totalDuration = 0.0
        var pendingDuration = 0.0
        var mediaSequence = 0L
        var activeKeyUrl: String? = null
        var activeExplicitIv: ByteArray? = null
        var pendingByteRange: HlsByteRange? = null
        var lastByteRangeEndByUrl = HashMap<String, Long>()
        var unsupportedDrmMethod: String? = null

        for (rawLine in lines) {
            val line = rawLine.trim()
            when {
                line.startsWith("#EXT-X-TARGETDURATION:", ignoreCase = true) -> {
                    targetDuration = line.substringAfter(':').trim().toDoubleOrNull() ?: targetDuration
                }
                line.startsWith("#EXT-X-MEDIA-SEQUENCE:", ignoreCase = true) -> {
                    mediaSequence = line.substringAfter(':').trim().toLongOrNull() ?: 0L
                }
                line.startsWith("#EXTINF:", ignoreCase = true) -> {
                    val durRaw = line.substringAfter(':').substringBefore(',').trim()
                    pendingDuration = durRaw.toDoubleOrNull()?.coerceAtLeast(0.0) ?: 0.0
                    totalDuration += pendingDuration
                }
                line.startsWith("#EXT-X-KEY:", ignoreCase = true) -> {
                    val attrs = parseHlsAttributes(line.substringAfter(':'))
                    val method = attrs["METHOD"].orEmpty().uppercase(Locale.US)
                    when {
                        method == "AES-128" -> {
                            val uri = attrs["URI"]
                            activeKeyUrl = if (!uri.isNullOrBlank()) resolveUrl(base, uri) else null
                            activeExplicitIv = attrs["IV"]?.let { runCatching { parseHexBytes(it) }.getOrNull() }
                        }
                        method == "NONE" || method.isBlank() -> {
                            activeKeyUrl = null
                            activeExplicitIv = null
                        }
                        else -> {
                            unsupportedDrmMethod = method
                        }
                    }
                }
                line.startsWith("#EXT-X-BYTERANGE:", ignoreCase = true) -> {
                    val spec = line.substringAfter(':').trim()
                    val len = spec.substringBefore('@').toLongOrNull()
                    val offset = if (spec.contains('@')) spec.substringAfter('@').toLongOrNull() else null
                    if (len != null && len > 0L) {
                        pendingByteRange = HlsByteRange(start = offset ?: -1L, length = len)
                    }
                }
                line.startsWith("#EXT-X-MAP:", ignoreCase = true) -> {
                    val attrs = parseHlsAttributes(line.substringAfter(':'))
                    val mapUri = attrs["URI"]?.takeIf { it.isNotBlank() } ?: continue
                    val mapUrl = resolveUrl(base, mapUri) ?: continue
                    val mapRangeSpec = attrs["BYTERANGE"]
                    val mapRange = mapRangeSpec?.let { spec ->
                        val len = spec.substringBefore('@').toLongOrNull()
                        val off = if (spec.contains('@')) spec.substringAfter('@').toLongOrNull() else 0L
                        if (len != null && len > 0L && off != null && off >= 0L) HlsByteRange(off, len) else null
                    }
                    segments.add(
                        HlsSegment(
                            url = mapUrl,
                            keyUrl = activeKeyUrl,
                            ivBytes = activeExplicitIv?.copyOf(),
                            sequenceNumber = mediaSequence,
                            durationSeconds = 0.0,
                            byteRange = mapRange,
                            isInitMap = true
                        )
                    )
                }
                line.isNotEmpty() && !line.startsWith("#") -> {
                    val segUrl = resolveUrl(base, line)
                    if (segUrl != null) {
                        val resolvedRange = pendingByteRange?.let { br ->
                            val start = if (br.start >= 0L) br.start else (lastByteRangeEndByUrl[segUrl] ?: 0L)
                            val finalBr = HlsByteRange(start = start, length = br.length)
                            lastByteRangeEndByUrl[segUrl] = finalBr.endInclusive + 1L
                            finalBr
                        }
                        segments.add(
                            HlsSegment(
                                url = segUrl,
                                keyUrl = activeKeyUrl,
                                ivBytes = activeExplicitIv?.copyOf(),
                                sequenceNumber = mediaSequence,
                                durationSeconds = pendingDuration,
                                byteRange = resolvedRange,
                                isInitMap = false
                            )
                        )
                        mediaSequence++
                    }
                    pendingDuration = 0.0
                    pendingByteRange = null
                }
            }
        }

        return HlsMediaPlaylist(
            baseUrl = baseUrlStr,
            targetDurationSeconds = targetDuration,
            totalDurationSeconds = totalDuration.toLong().takeIf { it > 0L } ?: -1L,
            segments = segments,
            hasUnsupportedDrm = unsupportedDrmMethod != null,
            unsupportedDrmMethod = unsupportedDrmMethod
        )
    }

    fun parseHlsDurationSeconds(playlistText: String): Long {
        if (playlistText.isBlank()) return -1L
        var total = 0.0
        val regex = Regex("#EXTINF:([0-9]+(?:\\.[0-9]+)?)")
        regex.findAll(playlistText).forEach { match ->
            total += match.groupValues.getOrNull(1)?.toDoubleOrNull() ?: 0.0
        }
        return total.toLong().takeIf { it > 0L } ?: -1L
    }

    fun buildSequenceIv(sequence: Long): ByteArray {
        val buffer = ByteBuffer.allocate(16)
        buffer.putLong(0L)
        buffer.putLong(sequence)
        return buffer.array()
    }

    fun parseHexBytes(raw: String): ByteArray {
        val hex = raw.removePrefix("0x").removePrefix("0X").padStart(32, '0').takeLast(32)
        val out = ByteArray(16)
        for (i in 0 until 16) {
            out[i] = hex.substring(i * 2, i * 2 + 2).toInt(16).toByte()
        }
        return out
    }

    private fun parseHlsAttributes(attrStr: String): Map<String, String> {
        val map = LinkedHashMap<String, String>()
        var i = 0
        val n = attrStr.length
        while (i < n) {
            while (i < n && (attrStr[i] == ',' || attrStr[i] == ' ')) i++
            val eqIdx = attrStr.indexOf('=', i)
            if (eqIdx == -1) break
            val key = attrStr.substring(i, eqIdx).trim().uppercase(Locale.US)
            i = eqIdx + 1
            if (i >= n) break
            val value = if (attrStr[i] == '"') {
                i++
                val endQuote = attrStr.indexOf('"', i)
                if (endQuote == -1) {
                    val v = attrStr.substring(i)
                    i = n
                    v
                } else {
                    val v = attrStr.substring(i, endQuote)
                    i = endQuote + 1
                    v
                }
            } else {
                val comma = attrStr.indexOf(',', i)
                if (comma == -1) {
                    val v = attrStr.substring(i).trim()
                    i = n
                    v
                } else {
                    val v = attrStr.substring(i, comma).trim()
                    i = comma + 1
                    v
                }
            }
            if (key.isNotEmpty()) map[key] = value
        }
        return map
    }

    // ──────────────────────────────────────────────────────────────
    // DASH MPD Parsing (Pure Kotlin, handles BaseURL, SegmentTemplate,
    // SegmentTimeline, and SegmentList)
    // ──────────────────────────────────────────────────────────────

    fun parseDashMpd(xml: String, baseUrlStr: String, fallbackDurationSeconds: Long = -1L): DashParsedManifest {
        val cleanXml = stripUtf8Bom(xml)
        val mpdBaseUrl = URL(baseUrlStr)
        val mpdAttrs = Regex("<MPD\\b([^>]*)>", RegexOption.IGNORE_CASE).find(cleanXml)?.groupValues?.getOrNull(1).orEmpty()
        val mpdDuration = parseIsoDurationSeconds(attrValue(mpdAttrs, "mediaPresentationDuration"))
            .takeIf { it > 0L } ?: fallbackDurationSeconds

        // Resolve MPD-level BaseURL (outside Period)
        val mpdHeaderSection = cleanXml.substringBefore("<Period", cleanXml)
        val mpdEffectiveBase = resolveBaseUrlTag(mpdBaseUrl, mpdHeaderSection) ?: mpdBaseUrl

        val periodRegex = Regex("<Period\\b([^>]*)>(.*?)</Period>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
        val periodMatches = periodRegex.findAll(cleanXml).toList()
        val periodsToScan = if (periodMatches.isNotEmpty()) {
            periodMatches.map { it.groupValues[1] to it.groupValues[2] }
        } else {
            listOf("" to cleanXml)
        }

        val rawVideoTracks = mutableListOf<DashTrack>()
        val rawAudioTracks = mutableListOf<DashTrack>()

        val adaptationRegex = Regex("<AdaptationSet\\b([^>]*)>(.*?)</AdaptationSet>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
        val repRegex = Regex("<Representation\\b([^>]*)>(.*?)</Representation>|<Representation\\b([^>]*)/\\s*>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))

        // Usually only the first Period contains the main feature; scan all Periods and pick longest/first content
        for ((periodAttrs, periodBody) in periodsToScan) {
            val periodDuration = parseIsoDurationSeconds(attrValue(periodAttrs, "duration"))
                .takeIf { it > 0L } ?: mpdDuration
            val periodBase = resolveDirectChildBaseUrl(mpdEffectiveBase, periodBody, "<AdaptationSet") ?: mpdEffectiveBase

            for (asMatch in adaptationRegex.findAll(periodBody)) {
                val asAttrs = asMatch.groupValues[1]
                val asBody = asMatch.groupValues[2]
                val asMime = attrValue(asAttrs, "mimeType").orEmpty()
                val asContentType = attrValue(asAttrs, "contentType").orEmpty()
                val asCodecs = attrValue(asAttrs, "codecs")
                val asWidth = attrValue(asAttrs, "width")?.toIntOrNull() ?: 0
                val asHeight = attrValue(asAttrs, "height")?.toIntOrNull() ?: 0
                val asBase = resolveDirectChildBaseUrl(periodBase, asBody, "<Representation") ?: periodBase
                val asSegTemplate = extractSegmentTemplateTag(asBody.substringBefore("<Representation", asBody))
                val asSegList = extractSegmentListBlock(asBody.substringBefore("<Representation", asBody))

                for (repMatch in repRegex.findAll(asBody)) {
                    val isSelfClosing = repMatch.groupValues[3].isNotEmpty()
                    val repAttrs = if (isSelfClosing) repMatch.groupValues[3] else repMatch.groupValues[1]
                    val repBody = if (isSelfClosing) "" else repMatch.groupValues[2]

                    val repId = attrValue(repAttrs, "id").orEmpty().ifBlank { "rep" }
                    val mime = attrValue(repAttrs, "mimeType") ?: asMime.ifBlank { "video/mp4" }
                    val codecs = attrValue(repAttrs, "codecs") ?: asCodecs
                    val isAudio = asContentType.equals("audio", true) || mime.startsWith("audio/", true)
                    val isVideo = asContentType.equals("video", true) || mime.startsWith("video/", true)
                    if (!isAudio && !isVideo) continue

                    val w = attrValue(repAttrs, "width")?.toIntOrNull() ?: asWidth
                    val h = attrValue(repAttrs, "height")?.toIntOrNull() ?: asHeight
                    val effectiveHeight = when {
                        isAudio -> 0
                        w > 0 && h > 0 -> minOf(w, h)
                        h > 0 -> h
                        else -> 0
                    }
                    val bw = attrValue(repAttrs, "bandwidth")?.toLongOrNull() ?: -1L
                    val repBase = if (repBody.isNotBlank()) resolveBaseUrlTag(asBase, repBody) ?: asBase else asBase

                    val repSegTemplate = extractSegmentTemplateTag(repBody) ?: asSegTemplate
                    val repSegList = extractSegmentListBlock(repBody) ?: asSegList
                    val hasExplicitRepBaseUrl = repBody.contains("<BaseURL", ignoreCase = true)

                    val (isSingleBase, resolvedBaseUrl, segments) = when {
                        repSegTemplate != null -> {
                            val built = buildSegmentsFromTemplate(
                                templateBlock = repSegTemplate,
                                fallbackBaseUrl = repBase,
                                repId = repId,
                                bandwidth = bw,
                                durationSeconds = periodDuration
                            )
                            Triple(false, null, built)
                        }
                        repSegList != null -> {
                            val built = buildSegmentsFromList(repSegList, repBase)
                            Triple(false, null, built)
                        }
                        hasExplicitRepBaseUrl -> {
                            Triple(true, repBase.toString(), emptyList())
                        }
                        else -> Triple(false, null, emptyList())
                    }

                    if (!isSingleBase && segments.isEmpty()) continue
                    if (isSingleBase && resolvedBaseUrl.isNullOrBlank()) continue

                    val estSize = if (bw > 0L && periodDuration > 0L) (bw * periodDuration) / 8L else -1L
                    val label = if (isAudio) {
                        val kbps = (bw / 1000L).coerceAtLeast(64L)
                        "Audio ${kbps}k"
                    } else {
                        formatQualityLabel(null, effectiveHeight, if (bw > 0L) bw / 1000L else 0L, "Video")
                    }

                    val track = DashTrack(
                        id = repId,
                        mimeType = mime,
                        codecs = codecs,
                        width = w,
                        height = h,
                        effectiveHeight = effectiveHeight,
                        bandwidthBps = bw,
                        isAudio = isAudio,
                        isSingleFileBaseUrl = isSingleBase,
                        baseUrl = resolvedBaseUrl,
                        segments = segments,
                        durationSeconds = periodDuration,
                        estimatedSizeBytes = estSize,
                        label = label
                    )
                    if (isAudio) rawAudioTracks.add(track) else rawVideoTracks.add(track)
                }
            }
            if (rawVideoTracks.isNotEmpty() || rawAudioTracks.isNotEmpty()) break
        }

        val bestAudio = rawAudioTracks.maxByOrNull { it.bandwidthBps }
        val dedupedVideos = rawVideoTracks
            .sortedWith(compareByDescending<DashTrack> { it.effectiveHeight }.thenByDescending { it.bandwidthBps })
            .distinctBy { if (it.effectiveHeight > 0) "h:${it.effectiveHeight}" else "id:${it.id}|${it.bandwidthBps}" }
            .map { v ->
                val totalBps = if (v.bandwidthBps > 0L && (bestAudio?.bandwidthBps ?: 0L) > 0L) {
                    v.bandwidthBps + (bestAudio?.bandwidthBps ?: 0L)
                } else v.bandwidthBps
                val estTotal = if (totalBps > 0L && v.durationSeconds > 0L) (totalBps * v.durationSeconds) / 8L else v.estimatedSizeBytes
                v.copy(
                    bandwidthBps = totalBps,
                    estimatedSizeBytes = estTotal,
                    companionAudio = bestAudio
                )
            }

        return DashParsedManifest(
            durationSeconds = mpdDuration,
            videoTracks = dedupedVideos,
            audioTracks = rawAudioTracks.sortedByDescending { it.bandwidthBps }.distinctBy { it.id + "|" + it.bandwidthBps }
        )
    }

    private data class SegTemplateSpec(val attrs: String, val timelineBody: String?)

    private fun extractSegmentTemplateTag(xmlSection: String): SegTemplateSpec? {
        if (xmlSection.isBlank()) return null
        val full = Regex("<SegmentTemplate\\b([^>]*)>(.*?)</SegmentTemplate>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
            .find(xmlSection)
        if (full != null) {
            return SegTemplateSpec(full.groupValues[1], full.groupValues[2])
        }
        val self = Regex("<SegmentTemplate\\b([^>]*)/\\s*>", RegexOption.IGNORE_CASE).find(xmlSection)
        if (self != null) {
            return SegTemplateSpec(self.groupValues[1], null)
        }
        return null
    }

    private fun extractSegmentListBlock(xmlSection: String): String? {
        if (xmlSection.isBlank()) return null
        return Regex("<SegmentList\\b[^>]*>(.*?)</SegmentList>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
            .find(xmlSection)?.groupValues?.getOrNull(1)
    }

    private fun buildSegmentsFromTemplate(
        templateBlock: SegTemplateSpec,
        fallbackBaseUrl: URL,
        repId: String,
        bandwidth: Long,
        durationSeconds: Long
    ): List<DashSegment> {
        val attrs = templateBlock.attrs
        val mediaPattern = attrValue(attrs, "media") ?: return emptyList()
        val initPattern = attrValue(attrs, "initialization")
        val timescale = attrValue(attrs, "timescale")?.toLongOrNull()?.coerceAtLeast(1L) ?: 1L
        val segDuration = attrValue(attrs, "duration")?.toLongOrNull()?.coerceAtLeast(0L) ?: 0L
        val startNumber = attrValue(attrs, "startNumber")?.toLongOrNull() ?: 1L

        val out = mutableListOf<DashSegment>()
        if (!initPattern.isNullOrBlank()) {
            val initExpanded = expandDashTemplate(initPattern, repId, bandwidth, startNumber, 0L)
            resolveUrl(fallbackBaseUrl, initExpanded)?.let {
                out.add(DashSegment(url = it, isInit = true))
            }
        }

        val timeline = templateBlock.timelineBody
        if (!timeline.isNullOrBlank() && timeline.contains("<SegmentTimeline", ignoreCase = true)) {
            val sRegex = Regex("<S\\b([^>]*)/?\\s*>", RegexOption.IGNORE_CASE)
            var currentTime = 0L
            var currentNum = startNumber
            var maxCount = 0
            for (m in sRegex.findAll(timeline)) {
                val sAttrs = m.groupValues[1]
                val t = attrValue(sAttrs, "t")?.toLongOrNull()
                val d = attrValue(sAttrs, "d")?.toLongOrNull() ?: continue
                val r = attrValue(sAttrs, "r")?.toLongOrNull() ?: 0L
                if (t != null) currentTime = t
                val repeatCount = if (r < 0L && durationSeconds > 0L && d > 0L) {
                    val remainingTicks = (durationSeconds * timescale - currentTime).coerceAtLeast(0L)
                    (remainingTicks / d).coerceAtMost(5000L)
                } else {
                    r.coerceIn(0L, 5000L)
                }
                for (i in 0..repeatCount) {
                    if (maxCount >= 10000) break
                    val expanded = expandDashTemplate(mediaPattern, repId, bandwidth, currentNum, currentTime)
                    resolveUrl(fallbackBaseUrl, expanded)?.let {
                        out.add(DashSegment(url = it, isInit = false))
                    }
                    currentTime += d
                    currentNum++
                    maxCount++
                }
            }
        } else if (segDuration > 0L && durationSeconds > 0L) {
            val segSec = segDuration.toDouble() / timescale.toDouble()
            val totalSegs = kotlin.math.ceil(durationSeconds.toDouble() / segSec).toInt().coerceIn(1, 10000)
            for (i in 0 until totalSegs) {
                val num = startNumber + i
                val time = i.toLong() * segDuration
                val expanded = expandDashTemplate(mediaPattern, repId, bandwidth, num, time)
                resolveUrl(fallbackBaseUrl, expanded)?.let {
                    out.add(DashSegment(url = it, isInit = false))
                }
            }
        }
        return out
    }

    private fun buildSegmentsFromList(segListBody: String, baseUrl: URL): List<DashSegment> {
        val out = mutableListOf<DashSegment>()
        Regex("<Initialization\\b([^>]*)/?\\s*>", RegexOption.IGNORE_CASE).find(segListBody)?.let { m ->
            val attrs = m.groupValues[1]
            val src = attrValue(attrs, "sourceURL")
            val range = attrValue(attrs, "range")
            if (!src.isNullOrBlank()) {
                resolveUrl(baseUrl, src)?.let { out.add(DashSegment(url = it, byteRange = range, isInit = true)) }
            }
        }
        Regex("<SegmentURL\\b([^>]*)/?\\s*>", RegexOption.IGNORE_CASE).findAll(segListBody).forEach { m ->
            val attrs = m.groupValues[1]
            val media = attrValue(attrs, "media")
            val range = attrValue(attrs, "mediaRange")
            if (!media.isNullOrBlank()) {
                resolveUrl(baseUrl, media)?.let { out.add(DashSegment(url = it, byteRange = range, isInit = false)) }
            } else if (!range.isNullOrBlank()) {
                out.add(DashSegment(url = baseUrl.toString(), byteRange = range, isInit = false))
            }
        }
        return out
    }

    internal fun expandDashTemplate(
        pattern: String,
        repId: String,
        bandwidth: Long,
        number: Long,
        time: Long
    ): String {
        var result = pattern
            .replace("$$", "\u0000")
            .replace("\$RepresentationID$", repId)
            .replace("\$Bandwidth$", if (bandwidth > 0L) bandwidth.toString() else "0")

        val numRegex = Regex("\\\$Number(?:%0?(\\d+)d)?\\\$")
        result = numRegex.replace(result) { m ->
            val width = m.groupValues[1].toIntOrNull()
            if (width != null && width > 0) number.toString().padStart(width, '0') else number.toString()
        }
        val timeRegex = Regex("\\\$Time(?:%0?(\\d+)d)?\\\$")
        result = timeRegex.replace(result) { m ->
            val width = m.groupValues[1].toIntOrNull()
            if (width != null && width > 0) time.toString().padStart(width, '0') else time.toString()
        }
        return result.replace("\u0000", "$").replace("&amp;", "&")
    }

    private fun resolveDirectChildBaseUrl(parentBase: URL, xmlBody: String, beforeTag: String): URL? {
        val header = xmlBody.substringBefore(beforeTag, xmlBody)
        return resolveBaseUrlTag(parentBase, header)
    }

    private fun resolveBaseUrlTag(parentBase: URL, xmlSection: String): URL? {
        val raw = Regex("<BaseURL[^>]*>([^<]+)</BaseURL>", RegexOption.IGNORE_CASE)
            .find(xmlSection)?.groupValues?.getOrNull(1)?.trim() ?: return null
        return resolveUrl(parentBase, raw)?.let { runCatching { URL(it) }.getOrNull() }
    }

    private fun attrValue(attrs: String, name: String): String? {
        val regex = Regex("\\b$name\\s*=\\s*\"([^\"]*)\"", RegexOption.IGNORE_CASE)
        return regex.find(attrs)?.groupValues?.getOrNull(1)?.replace("&amp;", "&")
    }

    private fun resolveUrl(base: URL, raw: String): String? {
        val cleaned = raw.trim().replace("&amp;", "&")
        if (cleaned.isEmpty()) return null
        return runCatching { URL(base, cleaned).toString() }.getOrNull()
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

    fun formatQualityLabel(nameAttr: String?, height: Int, kbps: Long, fallback: String): String = when {
        !nameAttr.isNullOrBlank() && Regex("\\d{3,4}p", RegexOption.IGNORE_CASE).containsMatchIn(nameAttr) -> nameAttr
        height >= 2160 -> "2160p 4K"
        height >= 1440 -> "1440p 2K"
        height >= 1080 -> "1080p FHD"
        height >= 720 -> "720p HD"
        height >= 480 -> "480p SD"
        height > 0 -> "${height}p"
        !nameAttr.isNullOrBlank() -> nameAttr
        kbps > 0 -> "${kbps} kbps"
        else -> fallback
    }

    private fun guessHeightFromUrl(url: String): Int {
        val lower = url.lowercase(Locale.US)
        val resPair = Regex("/(\\d{3,4})x(\\d{3,4})/").find(lower)
        if (resPair != null) {
            val w = resPair.groupValues[1].toIntOrNull() ?: 0
            val h = resPair.groupValues[2].toIntOrNull() ?: 0
            val eff = minOf(w, h)
            if (eff in 144..2160) return eff
        }
        return when {
            Regex("(?:^|[_\\-/\\.])(?:2160p?|4k)(?:$|[_\\-/\\.\\?])").containsMatchIn(lower) -> 2160
            Regex("(?:^|[_\\-/\\.])(?:1440p?|2k)(?:$|[_\\-/\\.\\?])").containsMatchIn(lower) -> 1440
            Regex("(?:^|[_\\-/\\.])(?:1080p?|fhd)(?:$|[_\\-/\\.\\?])").containsMatchIn(lower) -> 1080
            Regex("(?:^|[_\\-/\\.])(?:720p?|hd)(?:$|[_\\-/\\.\\?])").containsMatchIn(lower) -> 720
            Regex("(?:^|[_\\-/\\.])540p?(?:$|[_\\-/\\.\\?])").containsMatchIn(lower) -> 540
            Regex("(?:^|[_\\-/\\.])(?:480p?|sd)(?:$|[_\\-/\\.\\?])").containsMatchIn(lower) -> 480
            Regex("(?:^|[_\\-/\\.])360p?(?:$|[_\\-/\\.\\?])").containsMatchIn(lower) -> 360
            Regex("(?:^|[_\\-/\\.])240p?(?:$|[_\\-/\\.\\?])").containsMatchIn(lower) -> 240
            Regex("(?:^|[_\\-/\\.])144p?(?:$|[_\\-/\\.\\?])").containsMatchIn(lower) -> 144
            else -> 0
        }
    }
}
