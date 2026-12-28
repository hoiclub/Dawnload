package com.example

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.example.engine.MediaExtractor
import com.example.util.UrlExtractor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

    @get:Rule
    val composeTestRule = createAndroidComposeRule<MainActivity>()

    @Test
    fun `read string from context`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val appName = context.getString(R.string.app_name)
        assertEquals("Download", appName)
    }

    @Test
    fun `extract url from browser share intent`() {
        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, "Tải file này: https://example.com/archive/build.zip?v=2")
        }
        val url = UrlExtractor.extractUrlFromIntent(shareIntent)
        assertEquals("https://example.com/archive/build.zip?v=2", url)
    }

    @Test
    fun `extract url from view intent`() {
        val viewIntent = Intent(Intent.ACTION_VIEW, Uri.parse("https://cdn.example.com/app-release.apk"))
        val url = UrlExtractor.extractUrlFromIntent(viewIntent)
        assertEquals("https://cdn.example.com/app-release.apk", url)
        assertTrue(UrlExtractor.looksLikeDownloadableUrl(url!!))
    }

    @Test
    fun `launch MainActivity and navigate all tabs without crash`() {
        composeTestRule.waitForIdle()
        // Trigger MediaExtractor initialization and regex compilation
        assertNotNull(
            MediaExtractor.classifyInterceptedUrl(
                requestUrl = "https://cdn.example.org/hls/master.m3u8",
                pageUrl = "https://example.org/watch",
                pageTitle = "Watch",
                userAgent = "Mozilla/5.0",
                cookie = null
            )
        )
        // Navigate to Settings tab
        composeTestRule.onNodeWithTag("nav_settings").performClick()
        composeTestRule.waitForIdle()
        // Navigate to Browser tab
        composeTestRule.onNodeWithTag("nav_browser").performClick()
        composeTestRule.waitForIdle()
        // Navigate back to Downloads tab
        composeTestRule.onNodeWithTag("nav_downloads").performClick()
        composeTestRule.waitForIdle()
    }
}
