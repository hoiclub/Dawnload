package com.example.engine

import android.webkit.WebResourceResponse
import java.io.ByteArrayInputStream
import java.net.URI
import java.util.Locale

object AdBlocker {

    private val WHITELIST_HOST_SUFFIXES = listOf(
        "googlevideo.com",
        "ytimg.com",
        "ggpht.com",
        "googleusercontent.com",
        "tiktokcdn.com",
        "tiktokcdn-us.com",
        "tiktokv.com",
        "byteoversea.com",
        "fbcdn.net",
        "cdninstagram.com",
        "akamaihd.net",
        "akamaized.net",
        "cloudfront.net",
        "fastly.net",
        "vimeocdn.com",
        "vimeo.com",
        "twimg.com",
        "redd.it",
        "dmcdn.net",
        "dailymotion.com",
        "b-cdn.net",
        "bunnycdn.com",
        "jwpcdn.com",
        "jwplayer.com",
        "cloudflarestream.com",
        "videodelivery.net",
        "bitmovin.com",
        "kaltura.com",
        "brightcove.com",
        "okcdn.ru",
        "mycdn.me",
        "bilivideo.com",
        "bilivideo.cn",
        "mux.com",
        "streamable.com",
        "wistia.com",
        "wistia.net",
        "vidyard.com",
        "rumble.com",
        "ttvnw.net"
    )

    private val AD_HOST_SUFFIXES = setOf(
        "doubleclick.net",
        "googlesyndication.com",
        "googleadservices.com",
        "adservice.google.com",
        "google-analytics.com",
        "googletagmanager.com",
        "googletagservices.com",
        "imasdk.googleapis.com",
        "adnxs.com",
        "taboola.com",
        "outbrain.com",
        "criteo.com",
        "criteo.net",
        "pubmatic.com",
        "rubiconproject.com",
        "openx.net",
        "casalemedia.com",
        "advertising.com",
        "moatads.com",
        "scorecardresearch.com",
        "quantserve.com",
        "zedo.com",
        "popads.net",
        "popcash.net",
        "propellerads.com",
        "adsterra.com",
        "highperformanceformat.com",
        "profitablegatecpm.com",
        "effectivegatecpm.com",
        "exoclick.com",
        "realsrv.com",
        "juicyads.com",
        "trafficjunky.com",
        "mgid.com",
        "adskeeper.com",
        "revcontent.com",
        "adroll.com",
        "adsrvr.org",
        "adform.net",
        "amazon-adsystem.com",
        "smartadserver.com",
        "bidswitch.net",
        "sharethrough.com",
        "teads.tv",
        "spotxchange.com",
        "33across.com",
        "lijit.com",
        "media.net",
        "yandexadexchange.net",
        "an.yandex.ru",
        "mc.yandex.ru",
        "ads.yahoo.com",
        "gemini.yahoo.com",
        "applovin.com",
        "unityads.unity3d.com",
        "vungle.com",
        "inmobi.com",
        "chartboost.com",
        "tapjoy.com",
        "flurry.com",
        "hotjar.com",
        "clarity.ms",
        "bat.bing.com",
        "adcolony.com",
        "onclickalgo.com",
        "onclkds.com",
        "pushwoosh.com",
        "alexametrics.com",
        "admob.com",
        "adsafeprotected.com",
        "doubleverify.com",
        "demdex.net",
        "krxd.net",
        "bluekai.com",
        "adzerk.net",
        "buysellads.com",
        "carbonads.com",
        "revive-adserver.net",
        "hilltopads.net",
        "clickadu.com",
        "acint.net",
        "admaven.com",
        "bidvertiser.com"
    )

    private val AD_PATH_MARKERS = listOf(
        "/pagead/",
        "/api/stats/ads",
        "/ptracking?",
        "/get_midroll_info",
        "/pcs/activeview",
        "/ads/ga-audiences",
        "/popunder",
        "/banner_ad"
    )

    fun extractHost(url: String): String {
        return runCatching {
            URI(url).host?.lowercase(Locale.US)?.removePrefix("www.") ?: ""
        }.getOrDefault("")
    }

    private fun hostMatchesSuffix(host: String, suffix: String): Boolean {
        return host == suffix || host.endsWith(".$suffix")
    }

    fun isAdRequest(requestUrl: String, pageUrl: String? = null): Boolean {
        val lower = requestUrl.lowercase(Locale.US)
        if (!lower.startsWith("http://") && !lower.startsWith("https://")) {
            return false
        }
        val reqHost = extractHost(requestUrl)
        if (reqHost.isBlank()) return false

        // Never block YouTube InnerTube player API or video/CDN playback endpoints
        if (lower.contains("/youtubei/v1/player") || lower.contains("/iframe_api")) {
            return false
        }
        if (WHITELIST_HOST_SUFFIXES.any { hostMatchesSuffix(reqHost, it) }) {
            return false
        }

        // Check known ad/tracker domains
        if (AD_HOST_SUFFIXES.any { hostMatchesSuffix(reqHost, it) }) {
            return true
        }

        // Check known YouTube/web ad path markers even on first-party host
        if (AD_PATH_MARKERS.any { lower.contains(it) }) {
            return true
        }

        // Block third-party ad subdomains like ads.example.com or adserver.example.com
        val pageHost = pageUrl?.let { extractHost(it) }.orEmpty()
        if (pageHost.isNotBlank() && reqHost != pageHost) {
            if (reqHost.startsWith("ads.") ||
                reqHost.startsWith("ad.") ||
                reqHost.startsWith("adserver.") ||
                reqHost.startsWith("track.") ||
                reqHost.startsWith("tracker.") ||
                reqHost.startsWith("analytics.")
            ) {
                // Keep TikTok/YouTube/Facebook analytics unblocked only if same parent platform
                val sameBase = pageHost.substringAfterLast('.', "") == reqHost.substringAfterLast('.', "") &&
                    reqHost.endsWith(pageHost.substringAfter('.', pageHost))
                if (!sameBase) return true
            }
        }

        return false
    }

    fun isPopupAdNavigation(requestUrl: String, pageUrl: String?): Boolean {
        return isAdRequest(requestUrl, pageUrl)
    }

    fun emptyAdResponse(): WebResourceResponse {
        return WebResourceResponse(
            "text/plain",
            "utf-8",
            ByteArrayInputStream(ByteArray(0))
        )
    }

    const val AD_BLOCK_COSMETIC_JS: String = """
        (function() {
            try {
                if (!document.getElementById('__dl_adblock_css')) {
                    var style = document.createElement('style');
                    style.id = '__dl_adblock_css';
                    style.textContent = [
                        'ins.adsbygoogle',
                        '.adsbygoogle',
                        '[id^="div-gpt-ad"]',
                        '[id*="google_ads_iframe"]',
                        '[class*="ad-banner"]',
                        '[class*="ad_banner"]',
                        '.ytp-ad-overlay-container',
                        '.ytp-ad-image-overlay',
                        '.video-ads.ytp-ad-module',
                        'ytm-promoted-sparkles-web-renderer',
                        'ytm-companion-slot-renderer',
                        'ytd-ad-slot-renderer',
                        'ytd-promoted-sparkles-web-renderer',
                        'ytd-display-ad-renderer',
                        'ytd-banner-promo-renderer'
                    ].join(',') + '{ display: none !important; visibility: hidden !important; height: 0 !important; }';
                    (document.head || document.documentElement).appendChild(style);
                }

                // Auto-skip active YouTube video ads safely when .ad-showing is present
                var player = document.querySelector('.html5-video-player');
                if (player && player.classList.contains('ad-showing')) {
                    var skipBtn = document.querySelector('.ytp-ad-skip-button, .ytp-skip-ad-button, .ytp-ad-skip-button-modern');
                    if (skipBtn) {
                        skipBtn.click();
                    } else {
                        var v = player.querySelector('video');
                        if (v && isFinite(v.duration) && v.duration > 0 && v.currentTime < v.duration - 0.5) {
                            v.muted = true;
                            v.currentTime = v.duration;
                        }
                    }
                }
            } catch (e) {}
        })();
    """
}
