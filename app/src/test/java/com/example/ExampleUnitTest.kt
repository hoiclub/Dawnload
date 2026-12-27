package com.example

import com.example.data.model.FileCategory
import com.example.engine.MediaExtractor
import com.example.engine.MediaPlatform
import com.example.util.Formatters
import com.example.util.UrlExtractor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ExampleUnitTest {

    @Test
    fun `content disposition filename parsing`() {
        val header = """attachment; filename*=UTF-8''ubuntu-24.04%20desktop.iso"""
        assertEquals("ubuntu-24.04 desktop.iso", Formatters.parseContentDispositionFileName(header))
    }

    @Test
    fun `byte and speed formatting`() {
        assertEquals("1.00 MB", Formatters.formatBytes(1024L * 1024L))
        assertEquals("5.00 MB/s", Formatters.formatSpeed(5L * 1024L * 1024L))
        assertEquals("01:05", Formatters.formatEta(65L * 1024L, 1024L))
    }

    @Test
    fun `downloadable url detection`() {
        assertTrue(UrlExtractor.looksLikeDownloadableUrl("https://files.test/video.mp4?token=abc"))
        assertTrue(UrlExtractor.looksLikeDownloadableUrl("https://files.test/release.apk"))
        assertFalse(UrlExtractor.looksLikeDownloadableUrl("https://news.ycombinator.com/"))
    }

    @Test
    fun `file category detection`() {
        assertEquals(FileCategory.APK, FileCategory.fromFileNameAndMime("app.apk", null))
        assertEquals(FileCategory.ARCHIVE, FileCategory.fromFileNameAndMime("bundle.tar.gz", null))
        assertEquals(FileCategory.VIDEO, FileCategory.fromFileNameAndMime("clip.mp4", "video/mp4"))
    }

    @Test
    fun `media extractor webpage vs direct file heuristic`() {
        assertTrue(MediaExtractor.isLikelyWebPageUrl("https://www.youtube.com/watch?v=dQw4w9WgXcQ"))
        assertTrue(MediaExtractor.isLikelyWebPageUrl("https://www.tiktok.com/@user/video/12345"))
        assertTrue(MediaExtractor.isLikelyWebPageUrl("https://m.facebook.com/reel/987654"))
        assertFalse(MediaExtractor.isLikelyWebPageUrl("https://cdn.example.com/archive.zip"))
    }

    @Test
    fun `media extractor classifies hls and social video streams`() {
        val hls = MediaExtractor.classifyInterceptedUrl(
            requestUrl = "https://cdn.example.com/video/master.m3u8?token=123",
            pageUrl = "https://www.tiktok.com/@demo/video/1",
            pageTitle = "Demo Clip",
            userAgent = null,
            cookie = null
        )
        assertNotNull(hls)
        assertTrue(hls!!.isHls)
        assertEquals(MediaPlatform.TIKTOK, hls.platform)
    }

    @Test
    fun `duration formatting and hls duration parsing`() {
        assertEquals("01:05", Formatters.formatDuration(65L))
        assertEquals("1:01:05", Formatters.formatDuration(3665L))
        assertEquals("--:--", Formatters.formatDuration(-1L))

        val playlist = """
            #EXTM3U
            #EXT-X-TARGETDURATION:10
            #EXTINF:10.0,
            seg1.ts
            #EXTINF:12.5,
            seg2.ts
            #EXTINF:7.5,
            seg3.ts
            #EXT-X-ENDLIST
        """.trimIndent()
        assertEquals(30L, MediaExtractor.parseHlsDurationSeconds(playlist))
    }

    @Test
    fun `youtube intercepted url parses clen and dur and audio synthesis works`() {
        val ytVideo = MediaExtractor.classifyInterceptedUrl(
            requestUrl = "https://rr1---sn.googlevideo.com/videoplayback?itag=22&clen=52428800&dur=200.4&mime=video%2Fmp4",
            pageUrl = "https://m.youtube.com/watch?v=abc",
            pageTitle = "Sample Video",
            userAgent = null,
            cookie = null
        )
        assertNotNull(ytVideo)
        assertEquals(52428800L, ytVideo!!.contentLength)
        assertEquals(200L, ytVideo.durationSeconds)
        assertFalse(ytVideo.isAudioOnly)

        val synthesized = MediaExtractor.synthesizeAudioOption(listOf(ytVideo), "Chỉ âm thanh")
        assertNotNull(synthesized)
        assertTrue(synthesized!!.isAudioOnly)
        assertTrue(synthesized.extractAudioFromVideo)
        assertEquals("M4A", synthesized.format)
        assertEquals(200L, synthesized.durationSeconds)
        assertTrue(synthesized.contentLength > 0L)
        assertTrue(synthesized.isEstimatedSize)
    }

    @Test
    fun `youtube video id parsing and ump sabr filtering`() {
        assertEquals("dQw4w9WgXcQ", com.example.engine.YouTubeExtractor.extractVideoId("https://m.youtube.com/watch?v=dQw4w9WgXcQ&t=10"))
        assertEquals("dQw4w9WgXcQ", com.example.engine.YouTubeExtractor.extractVideoId("https://youtu.be/dQw4w9WgXcQ?si=xyz"))
        assertEquals("dQw4w9WgXcQ", com.example.engine.YouTubeExtractor.extractVideoId("https://www.youtube.com/shorts/dQw4w9WgXcQ"))
        assertEquals("dQw4w9WgXcQ", com.example.engine.YouTubeExtractor.extractVideoId("https://www.youtube.com/live/dQw4w9WgXcQ"))
        assertEquals("dQw4w9WgXcQ", com.example.engine.YouTubeExtractor.extractVideoId("https://music.youtube.com/watch?v=dQw4w9WgXcQ"))

        // UMP and SABR chunks must always be rejected
        val ump = MediaExtractor.classifyInterceptedUrl(
            requestUrl = "https://rr1---sn.googlevideo.com/videoplayback?itag=137&ump=1&srfvp=1&clen=5000000",
            pageUrl = "https://m.youtube.com/watch?v=dQw4w9WgXcQ",
            pageTitle = "Test",
            userAgent = null,
            cookie = null
        )
        assertEquals(null, ump)

        val sabr = MediaExtractor.classifyInterceptedUrl(
            requestUrl = "https://rr1---sn.googlevideo.com/videoplayback?itag=137&sabr=1&clen=5000000",
            pageUrl = "https://m.youtube.com/watch?v=dQw4w9WgXcQ",
            pageTitle = "Test",
            userAgent = null,
            cookie = null
        )
        assertEquals(null, sabr)

        // Clean non-UMP googlevideo fallback must be retained and strip playback range params
        val cleanFallback = MediaExtractor.classifyInterceptedUrl(
            requestUrl = "https://rr1---sn.googlevideo.com/videoplayback?itag=22&clen=52428800&dur=200.0&range=0-65535&mime=video%2Fmp4",
            pageUrl = "https://m.youtube.com/watch?v=dQw4w9WgXcQ",
            pageTitle = "Test",
            userAgent = null,
            cookie = null
        )
        assertNotNull(cleanFallback)
        assertFalse(cleanFallback!!.url.contains("range="))
        assertEquals(52428800L, cleanFallback.contentLength)
        assertEquals(200L, cleanFallback.durationSeconds)
    }

    @Test
    fun `youtube share text and platform detection`() {
        val shareText = "Xem video này nhé: https://youtu.be/dQw4w9WgXcQ?si=abc123!"
        val extracted = UrlExtractor.extractFirstHttpUrl(shareText)
        assertEquals("https://youtu.be/dQw4w9WgXcQ?si=abc123!", extracted)
        assertEquals("dQw4w9WgXcQ", com.example.engine.YouTubeExtractor.extractVideoId(extracted!!))
        assertEquals(MediaPlatform.YOUTUBE, MediaExtractor.detectPlatform(extracted))
        assertEquals(MediaPlatform.YOUTUBE, MediaExtractor.detectPlatform("https://music.youtube.com/watch?v=dQw4w9WgXcQ"))
        assertEquals(MediaPlatform.YOUTUBE, MediaExtractor.detectPlatform("https://rr1---sn.googlevideo.com/videoplayback?itag=22"))
    }

    @Test
    fun `googlevideo url helpers rewrite range and extract clen`() {
        val rawUrl = "https://rr2---sn-42u.googlevideo.com/videoplayback?expire=1700000000&itag=137&clen=12345678&range=0-999&rn=4&rbuf=1200&c=ANDROID_VR"
        assertTrue(MediaExtractor.isGoogleVideoPlaybackUrl(rawUrl))
        assertFalse(MediaExtractor.isGoogleVideoPlaybackUrl("https://cdn.example.com/movie.mp4"))
        assertEquals(12345678L, MediaExtractor.extractGoogleVideoContentLength(rawUrl))
        assertEquals(-1L, MediaExtractor.extractGoogleVideoContentLength("https://rr2---sn-42u.googlevideo.com/videoplayback?itag=18"))

        val ranged = MediaExtractor.withGoogleVideoRange(rawUrl, 1024L, 2047L)
        assertTrue(ranged.contains("range=1024-2047"))
        assertFalse(ranged.contains("range=0-999"))
        assertFalse(ranged.contains("rn=4"))
        assertFalse(ranged.contains("rbuf=1200"))
        assertTrue(ranged.contains("c=ANDROID_VR"))
        assertTrue(ranged.contains("clen=12345678"))
    }

    @Test
    fun `adblocker blocks ad networks without blocking video playback streams`() {
        val page = "https://m.youtube.com/watch?v=dQw4w9WgXcQ"
        assertTrue(com.example.engine.AdBlocker.isAdRequest("https://googleads.g.doubleclick.net/pagead/id", page))
        assertTrue(com.example.engine.AdBlocker.isAdRequest("https://pagead2.googlesyndication.com/pagead/js/adsbygoogle.js", page))
        assertTrue(com.example.engine.AdBlocker.isAdRequest("https://cdn.popads.net/pop.js", "https://example.com"))
        assertTrue(com.example.engine.AdBlocker.isAdRequest("https://m.youtube.com/api/stats/ads?v=1", page))
        assertTrue(com.example.engine.AdBlocker.isAdRequest("https://ads.somenetwork.com/banner.js", "https://news.site.org"))

        // Critical video/media endpoints must never be blocked
        assertFalse(com.example.engine.AdBlocker.isAdRequest("https://rr1---sn.googlevideo.com/videoplayback?itag=22", page))
        assertFalse(com.example.engine.AdBlocker.isAdRequest("https://m.youtube.com/youtubei/v1/player?key=abc", page))
        assertFalse(com.example.engine.AdBlocker.isAdRequest("https://v16-webapp.tiktokcdn.com/video/tos/clip.mp4", "https://www.tiktok.com"))
        assertFalse(com.example.engine.AdBlocker.isAdRequest("https://video.xx.fbcdn.net/v/t42.1790-2/clip.mp4", "https://m.facebook.com"))
        assertFalse(com.example.engine.AdBlocker.isAdRequest("https://vod-progressive.akamaized.net/exp=1/clip.mp4", "https://vimeo.com"))
        assertFalse(com.example.engine.AdBlocker.isAdRequest("https://skyfire.vimeocdn.com/playlist.m3u8", "https://vimeo.com"))
        assertFalse(com.example.engine.AdBlocker.isAdRequest("https://video.twimg.com/ext_tw_video/123/pu/vid/1280x720/clip.mp4", "https://x.com"))
        assertFalse(com.example.engine.AdBlocker.isAdRequest("https://v.redd.it/abc123/DASH_720.mp4", "https://www.reddit.com"))
        assertFalse(com.example.engine.AdBlocker.isAdRequest("https://proxy.dmcdn.net/video/master.m3u8", "https://www.dailymotion.com"))
        assertFalse(com.example.engine.AdBlocker.isAdRequest("https://vz-123.b-cdn.net/playlist.m3u8", "https://example.org"))
        assertFalse(com.example.engine.AdBlocker.isAdRequest("https://customer-abc.cloudflarestream.com/id/manifest/video.m3u8", "https://example.org"))
    }

    @Test
    fun `modern stream classification handles dash extensionless hls social cdns and rejects segments`() {
        // MPEG-DASH manifest
        val dash = MediaExtractor.classifyInterceptedUrl(
            requestUrl = "https://v.redd.it/xyz99/DASHPlaylist.mpd?a=1",
            pageUrl = "https://www.reddit.com/r/videos/comments/xyz99/",
            pageTitle = "Reddit Video",
            userAgent = "Mozilla/5.0",
            cookie = null
        )
        assertNotNull(dash)
        assertTrue(dash!!.isDash)
        assertEquals(MediaPlatform.REDDIT, dash.platform)

        // Extensionless HLS route with query param
        val extlessHls = MediaExtractor.classifyInterceptedUrl(
            requestUrl = "https://stream.example.com/api/video/123?format=m3u8&token=abc",
            pageUrl = "https://example.com/watch/123",
            pageTitle = "Watch",
            userAgent = null,
            cookie = null
        )
        assertNotNull(extlessHls)
        assertTrue(extlessHls!!.isHls)

        // Social CDNs (X/Twitter, Vimeo, Reddit)
        val tw = MediaExtractor.classifyInterceptedUrl(
            requestUrl = "https://video.twimg.com/ext_tw_video/1/pu/vid/1280x720/out.mp4?tag=12",
            pageUrl = "https://x.com/user/status/1",
            pageTitle = "Tweet Video",
            userAgent = null,
            cookie = null
        )
        assertNotNull(tw)
        assertEquals(MediaPlatform.TWITTER, tw!!.platform)
        assertEquals(720, tw.resolutionHeight)

        val vimeo = MediaExtractor.classifyInterceptedUrl(
            requestUrl = "https://vod-progressive.akamaized.net/exp=1/1080p.mp4",
            pageUrl = "https://vimeo.com/123456",
            pageTitle = "Vimeo Clip",
            userAgent = null,
            cookie = null
        )
        assertNotNull(vimeo)
        assertEquals(MediaPlatform.VIMEO, vimeo!!.platform)

        // Facebook/Instagram bytestart & byteend params stripped
        val fb = MediaExtractor.classifyInterceptedUrl(
            requestUrl = "https://video.xx.fbcdn.net/v/t42.1790-2/clip.mp4?oh=abc&bytestart=0&byteend=65535",
            pageUrl = "https://m.facebook.com/watch/?v=123",
            pageTitle = "FB Video",
            userAgent = null,
            cookie = null
        )
        assertNotNull(fb)
        assertFalse(fb!!.url.contains("bytestart="))
        assertFalse(fb.url.contains("byteend="))

        // Reject segments & init chunks
        assertEquals(
            null,
            MediaExtractor.classifyInterceptedUrl(
                requestUrl = "https://cdn.example.com/hls/seg_001.ts",
                pageUrl = "https://example.com",
                pageTitle = "T",
                userAgent = null,
                cookie = null
            )
        )
        assertEquals(
            null,
            MediaExtractor.classifyInterceptedUrl(
                requestUrl = "https://cdn.example.com/dash/chunk_01.m4s",
                pageUrl = "https://example.com",
                pageTitle = "T",
                userAgent = null,
                cookie = null
            )
        )
        assertEquals(
            null,
            MediaExtractor.classifyInterceptedUrl(
                requestUrl = "https://v.redd.it/xyz/init.mp4",
                pageUrl = "https://www.reddit.com",
                pageTitle = "T",
                userAgent = null,
                cookie = null
            )
        )
    }

    @Test
    fun `dash mpd parser extracts video resolutions and companion audio`() {
        assertEquals(125L, MediaExtractor.parseIsoDurationSeconds("PT2M5.4S"))
        assertEquals(3661L, MediaExtractor.parseIsoDurationSeconds("PT1H1M1S"))

        val mpdXml = """
            <MPD mediaPresentationDuration="PT1M30S">
              <Period>
                <AdaptationSet contentType="video" mimeType="video/mp4">
                  <Representation id="1" height="1080" bandwidth="4000000">
                    <BaseURL>DASH_1080.mp4</BaseURL>
                  </Representation>
                  <Representation id="2" height="720" bandwidth="2000000">
                    <BaseURL>DASH_720.mp4</BaseURL>
                  </Representation>
                </AdaptationSet>
                <AdaptationSet contentType="audio" mimeType="audio/mp4">
                  <Representation id="3" bandwidth="128000">
                    <BaseURL>DASH_audio.mp4</BaseURL>
                  </Representation>
                </AdaptationSet>
              </Period>
            </MPD>
        """.trimIndent()

        val base = java.net.URL("https://v.redd.it/abc/DASHPlaylist.mpd")
        val parent = com.example.engine.DetectedMediaItem(
            url = base.toString(),
            title = "Sample Reddit",
            qualityLabel = "DASH Stream",
            platform = MediaPlatform.REDDIT,
            isDash = true
        )
        val parsed = MediaExtractor.parseDashMpdXml(mpdXml, base, parent)
        assertEquals(3, parsed.size)
        val v1080 = parsed.first { it.resolutionHeight == 1080 }
        assertEquals("https://v.redd.it/abc/DASH_1080.mp4", v1080.url)
        assertEquals("https://v.redd.it/abc/DASH_audio.mp4", v1080.companionAudioUrl)
        assertEquals(90L, v1080.durationSeconds)
        assertTrue(v1080.contentLength > 0L)
        assertTrue(parsed.any { it.isAudioOnly && it.url == "https://v.redd.it/abc/DASH_audio.mp4" })
    }

    @Test
    fun `app updater version comparison and apk name sanitization`() {
        assertEquals("1.2.3", com.example.update.AppUpdater.normalizeVersion("v1.2.3"))
        assertEquals("2.0", com.example.update.AppUpdater.normalizeVersion("V2.0"))
        assertTrue(com.example.update.AppUpdater.isNewerVersion("v1.1", "1.0"))
        assertTrue(com.example.update.AppUpdater.isNewerVersion("v1.10", "1.2"))
        assertTrue(com.example.update.AppUpdater.isNewerVersion("1.0.1", "1.0"))
        assertFalse(com.example.update.AppUpdater.isNewerVersion("v1.0", "1.0"))
        assertFalse(com.example.update.AppUpdater.isNewerVersion("v0.9.9", "1.0"))
        assertEquals(0, com.example.update.AppUpdater.compareVersions("v1.0.0", "1.0"))
        assertEquals("Download-v1.1.apk", com.example.update.AppUpdater.sanitizeApkFileName("Download-v1.1.apk"))
        assertEquals("my_app_v2.apk", com.example.update.AppUpdater.sanitizeApkFileName("my app/v2"))
    }

    @Test
    fun `googlevideo client extraction cleaning and excluded client rotation`() {
        val rawUrl = "https://rr3---sn.googlevideo.com/videoplayback?expire=1700000000&itag=140&clen=49660559&c=android_vr&range=0-16383&rn=2&rbuf=500&bytestart=0&byteend=999"
        assertEquals("ANDROID_VR", MediaExtractor.extractGoogleVideoClient(rawUrl))
        assertEquals(null, MediaExtractor.extractGoogleVideoClient("https://rr3---sn.googlevideo.com/videoplayback?itag=140"))

        val cleaned = MediaExtractor.cleanGoogleVideoUrl(rawUrl)
        assertFalse(cleaned.contains("range="))
        assertFalse(cleaned.contains("rn="))
        assertFalse(cleaned.contains("rbuf="))
        assertFalse(cleaned.contains("bytestart="))
        assertFalse(cleaned.contains("byteend="))
        assertTrue(cleaned.contains("c=android_vr"))
        assertTrue(cleaned.contains("clen=49660559"))

        assertFalse(com.example.engine.YouTubeExtractor.shouldSkipClient("ANDROID_VR", emptySet()))
        assertTrue(com.example.engine.YouTubeExtractor.shouldSkipClient("ANDROID_VR", setOf("android_vr")))
        assertTrue(com.example.engine.YouTubeExtractor.shouldSkipClient("ios", setOf("ANDROID_VR", "IOS")))
        assertFalse(com.example.engine.YouTubeExtractor.shouldSkipClient("WEB_EMBEDDED_PLAYER", setOf("ANDROID_VR", "IOS")))
    }

    @Test
    fun `googlevideo query range http 200 chunk is not treated as full file`() {
        val total = 59_055_800L
        val chunk = 2_097_152L
        // googlevideo.com returns HTTP 200 for &range=start-end chunks
        assertFalse(
            com.example.engine.MultiThreadDownloadEngine.isFullFileResponse(
                httpCode = 200,
                useQueryRange = true,
                contentLength = chunk,
                knownTotalBytes = total,
                requestedChunkSize = chunk
            )
        )
        // HTTP 200 with unknown length on &range= must still continue chunk loop
        assertFalse(
            com.example.engine.MultiThreadDownloadEngine.isFullFileResponse(
                httpCode = 200,
                useQueryRange = true,
                contentLength = chunk,
                knownTotalBytes = -1L,
                requestedChunkSize = chunk
            )
        )
        // HTTP 200 ignoring &range= and returning full file IS a full-file response
        assertTrue(
            com.example.engine.MultiThreadDownloadEngine.isFullFileResponse(
                httpCode = 200,
                useQueryRange = true,
                contentLength = total,
                knownTotalBytes = total,
                requestedChunkSize = chunk
            )
        )
        // HTTP 200 for standard HTTP Range header IS a full-file response
        assertTrue(
            com.example.engine.MultiThreadDownloadEngine.isFullFileResponse(
                httpCode = 200,
                useQueryRange = false,
                contentLength = total,
                knownTotalBytes = total,
                requestedChunkSize = chunk
            )
        )
        // HTTP 206 is always partial
        assertFalse(
            com.example.engine.MultiThreadDownloadEngine.isFullFileResponse(
                httpCode = 206,
                useQueryRange = false,
                contentLength = chunk,
                knownTotalBytes = total,
                requestedChunkSize = chunk
            )
        )
    }

    @Test
    fun `download folder mode resolution and saf tree uri formatting`() {
        assertEquals(
            "Download",
            com.example.util.FileOpener.resolveDownloadsSubfolder(
                com.example.data.preferences.DownloadFolderMode.DOWNLOAD_SUBFOLDER
            )
        )
        assertEquals(
            null,
            com.example.util.FileOpener.resolveDownloadsSubfolder(
                com.example.data.preferences.DownloadFolderMode.DOWNLOADS_ROOT
            )
        )
        assertEquals(
            "Bộ nhớ trong/Movies/MyVideos",
            com.example.util.FileOpener.formatTreeUriDisplayName(
                "content://com.android.externalstorage.documents/tree/primary%3AMovies%2FMyVideos",
                "Bộ nhớ trong"
            )
        )
        assertEquals(
            "ABCD-1234/Music",
            com.example.util.FileOpener.formatTreeUriDisplayName(
                "content://com.android.externalstorage.documents/tree/ABCD-1234%3AMusic",
                "Bộ nhớ trong"
            )
        )
        assertEquals(
            "Bộ nhớ trong",
            com.example.util.FileOpener.formatTreeUriDisplayName(
                "content://com.android.externalstorage.documents/tree/primary%3A",
                "Bộ nhớ trong"
            )
        )
    }

    @Test
    fun `hls master parser expands 240p 360p 480p 720p 1080p portrait and audio without tiny manifest size`() {
        val master = """
            #EXTM3U
            #EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="aud",NAME="Default",DEFAULT=YES,URI="audio/index.m3u8"
            #EXT-X-STREAM-INF:BANDWIDTH=400000,RESOLUTION=426x240,AUDIO="aud"
            240p/index.m3u8
            #EXT-X-STREAM-INF:BANDWIDTH=800000,RESOLUTION=640x360,AUDIO="aud"
            360p/index.m3u8
            #EXT-X-STREAM-INF:BANDWIDTH=1400000,RESOLUTION=854x480,NAME=480p,AUDIO="aud"
            480p/index.m3u8
            #EXT-X-STREAM-INF:BANDWIDTH=2800000,RESOLUTION=720x1280,AUDIO="aud"
            720p/index.m3u8
            #EXT-X-STREAM-INF:BANDWIDTH=5000000,RESOLUTION=1920x1080,AUDIO="aud"
            1080p/index.m3u8
        """.trimIndent()

        val base = java.net.URL("https://cdn.example.org/videos/42/master.m3u8")
        val parent = com.example.engine.DetectedMediaItem(
            url = base.toString(),
            title = "Regular Web Video",
            qualityLabel = "HLS Stream",
            contentLength = 482L, // tiny manifest size must NOT leak to variants
            durationSeconds = 120L,
            platform = MediaPlatform.HLS,
            isHls = true
        )

        val variants = MediaExtractor.parseHlsMasterVariants(master, base, parent)
        val videos = variants.filter { !it.isAudioOnly }
        val audios = variants.filter { it.isAudioOnly }

        assertEquals(listOf(1080, 720, 480, 360, 240), videos.map { it.resolutionHeight })
        assertEquals(1, audios.size)
        assertEquals("https://cdn.example.org/videos/42/audio/index.m3u8", audios.first().url)
        assertTrue(videos.all { it.companionAudioUrl == "https://cdn.example.org/videos/42/audio/index.m3u8" })
        // Portrait 720x1280 must be labeled 720p HD, not 1280p
        assertEquals("720p HD", videos.first { it.resolutionHeight == 720 }.qualityLabel)
        assertEquals("240p", videos.first { it.resolutionHeight == 240 }.qualityLabel)
        assertEquals("360p", videos.first { it.resolutionHeight == 360 }.qualityLabel)
        // Estimated size must be based on bitrate * duration, NOT 482 bytes manifest size
        assertEquals((5_000_000L * 120L) / 8L, videos.first { it.resolutionHeight == 1080 }.contentLength)
        assertTrue(videos.all { it.isEstimatedSize && it.contentLength > 1_000_000L })
    }

    @Test
    fun `regular web junk filter parent master inference and unknown quality height`() {
        assertTrue(MediaExtractor.isLikelyJunkMediaUrl("https://cdn.example.org/assets/blank.mp4"))
        assertTrue(MediaExtractor.isLikelyJunkMediaUrl("https://cdn.example.org/v/init.mp4"))
        assertTrue(MediaExtractor.isLikelyJunkMediaUrl("https://cdn.example.org/thumb/sprite_01.mp4"))
        assertFalse(MediaExtractor.isLikelyJunkMediaUrl("https://cdn.example.org/movies/ep01_720p.mp4"))

        val inferred = MediaExtractor.inferCandidateMasterHlsUrls("https://cdn.example.org/hls/720p/index.m3u8?tok=abc")
        assertTrue(inferred.contains("https://cdn.example.org/hls/master.m3u8?tok=abc"))
        assertTrue(inferred.contains("https://cdn.example.org/hls/playlist.m3u8?tok=abc"))
        assertTrue(MediaExtractor.inferCandidateMasterHlsUrls("https://cdn.example.org/hls/video.m3u8").isEmpty())

        val unknownHls = MediaExtractor.classifyInterceptedUrl(
            requestUrl = "https://cdn.example.org/stream/master.m3u8",
            pageUrl = "https://example.org/watch",
            pageTitle = "Watch",
            userAgent = null,
            cookie = null
        )
        assertNotNull(unknownHls)
        assertEquals(0, unknownHls!!.resolutionHeight)

        val mp4240 = MediaExtractor.classifyInterceptedUrl(
            requestUrl = "https://cdn.example.org/videos/clip_240p.mp4",
            pageUrl = "https://example.org/watch",
            pageTitle = "Watch",
            userAgent = null,
            cookie = null
        )
        assertNotNull(mp4240)
        assertEquals(240, mp4240!!.resolutionHeight)
        assertEquals("240p", mp4240.qualityLabel)
    }

    @Test
    fun `disguised hls dash mp4 webm and mpeg ts detection and fake png stripping`() {
        // Plain and UTF-8 BOM HLS playlists
        assertTrue(MediaExtractor.isHlsPlaylistBytes("#EXTM3U\n#EXT-X-TARGETDURATION:6\n".toByteArray(Charsets.UTF_8)))
        val bomHls = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte(), ' '.code.toByte()) +
            "#EXTM3U\nseg1.png\n".toByteArray(Charsets.UTF_8)
        assertTrue(MediaExtractor.isHlsPlaylistBytes(bomHls))
        val fakePngOnly = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A) + ByteArray(600) { 0x11 }
        assertFalse(MediaExtractor.isHlsPlaylistBytes(fakePngOnly))

        // DASH MPD detection
        assertTrue(MediaExtractor.isDashManifestBytes("<?xml version=\"1.0\"?><MPD mediaPresentationDuration=\"PT10S\"></MPD>".toByteArray(Charsets.UTF_8)))
        assertFalse(MediaExtractor.isDashManifestBytes(fakePngOnly))

        // MP4 ftyp and WebM EBML magic detection
        val mp4Head = byteArrayOf(0x00, 0x00, 0x00, 0x20, 'f'.code.toByte(), 't'.code.toByte(), 'y'.code.toByte(), 'p'.code.toByte(), 'i'.code.toByte(), 's'.code.toByte(), 'o'.code.toByte(), 'm'.code.toByte())
        val webmHead = byteArrayOf(0x1A.toByte(), 0x45.toByte(), 0xDF.toByte(), 0xA3.toByte(), 0x01, 0x00)
        assertTrue(MediaExtractor.isMp4OrWebmMagic(mp4Head))
        assertTrue(MediaExtractor.isMp4OrWebmMagic(webmHead))
        assertFalse(MediaExtractor.isMp4OrWebmMagic(fakePngOnly))

        // Real PNG without 0x47 TS sync bytes must return -1 and stay untouched
        assertEquals(-1, MediaExtractor.findMpegTsSyncOffset(fakePngOnly))
        assertEquals(fakePngOnly.size, MediaExtractor.stripDisguisedImageHeaderIfTs(fakePngOnly).size)

        // Fake 70-byte PNG header prepended before 4 x 188-byte MPEG-TS packets
        val fakeHeaderLen = 70
        val tsPayloadLen = 4 * 188
        val disguisedTs = ByteArray(fakeHeaderLen + tsPayloadLen) { 0x22 }
        disguisedTs[0] = 0x89.toByte()
        disguisedTs[1] = 0x50
        disguisedTs[2] = 0x4E
        disguisedTs[3] = 0x47
        for (pkt in 0 until 4) {
            disguisedTs[fakeHeaderLen + pkt * 188] = 0x47
        }
        assertEquals(fakeHeaderLen, MediaExtractor.findMpegTsSyncOffset(disguisedTs))
        assertTrue(MediaExtractor.isDisguisedMediaBytes(disguisedTs))
        val stripped = MediaExtractor.stripDisguisedImageHeaderIfTs(disguisedTs)
        assertEquals(tsPayloadLen, stripped.size)
        assertEquals(0x47.toByte(), stripped[0])
        assertEquals(0x47.toByte(), stripped[188])
    }

    @Test
    fun `suggested filename normalizes vietnamese diacritics cleanly`() {
        val item = com.example.engine.DetectedMediaItem(
            url = "https://cdn.example.org/videos/ep152.mp4",
            title = "Tiên Nghịch Tập 152 Thuyết Minh | HOATHINH3D",
            qualityLabel = "Gốc / Auto",
            mimeType = "video/mp4",
            format = "MP4",
            platform = MediaPlatform.WEB
        )
        val fileName = item.suggestedFileName
        assertTrue("Expected Goc_Auto in $fileName", fileName.contains("Goc_Auto"))
        assertFalse("Unexpected mangled Gc__Auto in $fileName", fileName.contains("Gc__Auto"))
        assertTrue(fileName.endsWith(".mp4"))
    }
}

