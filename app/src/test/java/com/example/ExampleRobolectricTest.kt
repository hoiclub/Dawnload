package com.example

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.example.util.UrlExtractor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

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
}
