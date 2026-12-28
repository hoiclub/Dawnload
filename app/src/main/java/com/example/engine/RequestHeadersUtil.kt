package com.example.engine

import okhttp3.Request
import org.json.JSONObject
import java.net.URI
import java.util.Locale

/**
 * Safely filters, serializes, deserializes, and applies HTTP request headers captured from
 * WebView (shouldInterceptRequest / fetch / XHR hooks) so downloads preserve full browser context
 * (Cookie, User-Agent, Referer, Origin, Authorization, and custom X-* tokens).
 */
object RequestHeadersUtil {

    private val HOP_BY_HOP_OR_MANAGED = setOf(
        "host",
        "content-length",
        "content-type",
        "range",
        "if-range",
        "if-modified-since",
        "if-none-match",
        "accept-encoding",
        "connection",
        "keep-alive",
        "proxy-connection",
        "transfer-encoding",
        "te",
        "trailer",
        "upgrade",
        // These are applied explicitly via dedicated fields on DownloadEntity / DetectedMediaItem
        "user-agent",
        "referer",
        "cookie"
    )

    private val ALLOWED_CONTEXT_HEADERS = setOf(
        "authorization",
        "origin",
        "accept",
        "accept-language",
        "cache-control",
        "pragma",
        "sec-fetch-dest",
        "sec-fetch-mode",
        "sec-fetch-site",
        "sec-ch-ua",
        "sec-ch-ua-mobile",
        "sec-ch-ua-platform",
        "dnt",
        "upgrade-insecure-requests"
    )

    /**
     * Retains headers that matter for authenticating or bypassing anti-leech checks while
     * stripping hop-by-hop, Range, and duplicate dedicated headers.
     */
    fun filterCapturableHeaders(rawHeaders: Map<String, String>): Map<String, String> {
        if (rawHeaders.isEmpty()) return emptyMap()
        val result = LinkedHashMap<String, String>()
        for ((rawKey, rawValue) in rawHeaders) {
            val key = rawKey.trim()
            val value = rawValue.trim()
            if (key.isEmpty() || value.isEmpty()) continue
            if (key.contains('\r') || key.contains('\n') || value.contains('\r') || value.contains('\n')) continue
            val lower = key.lowercase(Locale.US)
            if (lower in HOP_BY_HOP_OR_MANAGED) continue
            if (lower in ALLOWED_CONTEXT_HEADERS || lower.startsWith("x-") || lower.contains("token") || lower.contains("auth")) {
                result[key] = value
            }
        }
        return result
    }

    /**
     * Merges two header maps case-insensitively (entries in [override] take precedence).
     */
    fun mergeHeaders(base: Map<String, String>, override: Map<String, String>): Map<String, String> {
        val merged = LinkedHashMap<String, String>()
        val lowerToKey = HashMap<String, String>()
        for ((k, v) in base) {
            if (k.isBlank() || v.isBlank()) continue
            val lk = k.lowercase(Locale.US)
            merged[k] = v
            lowerToKey[lk] = k
        }
        for ((k, v) in override) {
            if (k.isBlank() || v.isBlank()) continue
            val lk = k.lowercase(Locale.US)
            val prevKey = lowerToKey[lk]
            if (prevKey != null && prevKey != k) {
                merged.remove(prevKey)
            }
            merged[k] = v
            lowerToKey[lk] = k
        }
        return merged
    }

    fun toJson(headers: Map<String, String>): String? {
        val filtered = filterCapturableHeaders(headers)
        if (filtered.isEmpty()) return null
        return runCatching {
            val obj = JSONObject()
            for ((k, v) in filtered) {
                obj.put(k, v)
            }
            obj.toString()
        }.getOrNull()
    }

    fun fromJson(json: String?): Map<String, String> {
        if (json.isNullOrBlank()) return emptyMap()
        return runCatching {
            val obj = JSONObject(json)
            val out = LinkedHashMap<String, String>()
            val keys = obj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val v = obj.optString(k, "")
                if (k.isNotBlank() && v.isNotBlank()) {
                    out[k] = v
                }
            }
            out
        }.getOrDefault(emptyMap())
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
     * Applies captured browser context (UA, Cookie, Referer, Origin, custom headers) safely to an OkHttp Request.Builder.
     */
    fun applyHeaders(
        builder: Request.Builder,
        userAgent: String?,
        referer: String?,
        cookie: String?,
        customHeaders: Map<String, String> = emptyMap(),
        originOverride: String? = null,
        includeReferer: Boolean = true,
        includeOrigin: Boolean = true
    ) {
        val ua = userAgent?.takeIf { it.isNotBlank() } ?: LinkProbe.DEFAULT_USER_AGENT
        builder.header("User-Agent", ua)
        builder.header("Accept", "*/*")

        if (includeReferer && !referer.isNullOrBlank() &&
            (referer.startsWith("http://", true) || referer.startsWith("https://", true))
        ) {
            builder.header("Referer", referer)
        }

        val effectiveCookie = cookie?.takeIf { it.isNotBlank() }
        if (effectiveCookie != null) {
            builder.header("Cookie", effectiveCookie)
        }

        var originApplied = false
        for ((k, v) in customHeaders) {
            if (k.isBlank() || v.isBlank()) continue
            if (k.contains('\r') || k.contains('\n') || v.contains('\r') || v.contains('\n')) continue
            val lk = k.lowercase(Locale.US)
            if (lk == "user-agent" || lk == "referer" || lk == "cookie" || lk == "range") continue
            if (lk == "origin") {
                if (includeOrigin) {
                    val ov = originOverride?.takeIf { it.isNotBlank() } ?: v
                    builder.header("Origin", ov)
                    originApplied = true
                }
                continue
            }
            if (lk == "accept") {
                builder.header("Accept", v)
                continue
            }
            builder.header(k, v)
        }

        if (includeOrigin && !originApplied && !originOverride.isNullOrBlank()) {
            builder.header("Origin", originOverride)
        }
    }

    fun hasAuthHeader(headers: Map<String, String>): Boolean =
        headers.keys.any { k ->
            val l = k.lowercase(Locale.US)
            l == "authorization" || l.contains("token") || l.contains("auth")
        }

    fun summarizeContextBadges(
        cookie: String?,
        referer: String?,
        customHeaders: Map<String, String>
    ): List<String> {
        val badges = mutableListOf<String>()
        if (!cookie.isNullOrBlank()) badges.add("Cookie")
        if (hasAuthHeader(customHeaders)) badges.add("Auth")
        if (!referer.isNullOrBlank()) badges.add("Referer")
        val extraCount = customHeaders.keys.count { k ->
            val l = k.lowercase(Locale.US)
            l != "origin" && l != "accept" && l != "accept-language" && l != "authorization"
        }
        if (extraCount > 0) badges.add("+$extraCount hdr")
        return badges
    }
}
