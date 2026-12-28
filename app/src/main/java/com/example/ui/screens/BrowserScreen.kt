package com.example.ui.screens

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.view.View
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.URLUtil
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.BookmarkAdd
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Radar
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.data.local.BookmarkEntity
import com.example.data.local.BrowserHistoryEntity
import com.example.data.local.DownloadEntity
import com.example.engine.AdBlocker
import com.example.engine.DetectedMediaItem
import com.example.engine.MediaExtractor
import com.example.engine.RequestHeadersUtil
import com.example.ui.components.BrowserHistorySheet
import com.example.ui.components.MediaQualitySheet
import com.example.ui.theme.EmeraldSpeedBright
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.LocalAppStrings
import com.example.util.UrlExtractor
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

private class BrowserPageSnapshot(
    @Volatile var url: String = "https://www.google.com",
    @Volatile var title: String = ""
)

private class MediaJsBridge(
    private val onJsonReceived: (json: String, pageUrl: String, pageTitle: String) -> Unit,
    private val onSpaUrlChanged: (url: String, title: String) -> Unit,
    private val onPlaybackTriggered: () -> Unit
) {
    @JavascriptInterface
    fun onMediaDetected(json: String) {
        onJsonReceived(json, "", "")
    }

    @JavascriptInterface
    fun onMediaDetected(json: String, pageUrl: String, pageTitle: String) {
        onJsonReceived(json, pageUrl, pageTitle)
    }

    @JavascriptInterface
    fun onUrlChanged(newUrl: String, newTitle: String) {
        onSpaUrlChanged(newUrl, newTitle)
    }

    @JavascriptInterface
    fun onPlaybackStarted() {
        onPlaybackTriggered()
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun BrowserScreen(
    isActiveTab: Boolean,
    pendingUrl: String?,
    onPendingUrlConsumed: () -> Unit,
    bookmarks: List<BookmarkEntity>,
    history: List<BrowserHistoryEntity>,
    detectedMedia: List<DetectedMediaItem>,
    isExtractingMedia: Boolean = false,
    verifyingMediaCount: Int = 0,
    filteredJunkCount: Int = 0,
    autoSniffEnabled: Boolean,
    adBlockEnabled: Boolean,
    recaptureTargetTask: DownloadEntity? = null,
    onCancelRecapture: () -> Unit = {},
    onRecaptureMediaSelected: (DetectedMediaItem) -> Unit = {},
    onToggleAdBlock: (Boolean) -> Unit,
    onRecordHistory: (url: String, title: String) -> Unit,
    onDeleteHistoryEntry: (Long) -> Unit,
    onClearHistory: () -> Unit,
    onInterceptDownload: (
        url: String,
        fileName: String?,
        mimeType: String?,
        contentLength: Long,
        userAgent: String?,
        referer: String?,
        cookie: String?,
        customHeadersJson: String?
    ) -> Unit,
    onMediaDetected: (List<DetectedMediaItem>) -> Unit,
    onNetworkMediaSniffed: (DetectedMediaItem, String) -> Unit = { item, _ -> onMediaDetected(listOf(item)) },
    onQuickDownloadMedia: (DetectedMediaItem) -> Unit,
    onCustomizeDownloadMedia: (DetectedMediaItem) -> Unit,
    onClearDetectedMedia: () -> Unit,
    onBrowserUrlChanged: (url: String, title: String) -> Unit = { _, _ -> },
    onForceRescanUrl: (url: String, title: String) -> Unit = { _, _ -> },
    onAddBookmark: (title: String, url: String) -> Unit,
    onDeleteBookmark: (Long) -> Unit,
    modifier: Modifier = Modifier
) {
    val strings = LocalAppStrings.current
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current

    var showHomeDashboard by remember { mutableStateOf(pendingUrl.isNullOrBlank()) }
    var currentUrl by remember { mutableStateOf("https://www.google.com") }
    var omniboxText by remember { mutableStateOf("") }
    var pageTitle by remember { mutableStateOf(strings.browserHomeTitle) }
    var loadProgress by remember { mutableIntStateOf(0) }
    var isLoading by remember { mutableStateOf(false) }
    var canGoBack by remember { mutableStateOf(false) }
    var canGoForward by remember { mutableStateOf(false) }
    var showQualitySheet by remember { mutableStateOf(false) }
    var showHistorySheet by remember { mutableStateOf(false) }
    var blockedAdsCount by remember { mutableIntStateOf(0) }

    val latestOnMediaDetected by rememberUpdatedState(onMediaDetected)
    val latestOnNetworkMediaSniffed by rememberUpdatedState(onNetworkMediaSniffed)
    val latestOnInterceptDownload by rememberUpdatedState(onInterceptDownload)
    val latestAutoSniff by rememberUpdatedState(autoSniffEnabled)
    val latestAdBlockEnabled by rememberUpdatedState(adBlockEnabled)
    val latestOnBrowserUrlChanged by rememberUpdatedState(onBrowserUrlChanged)
    val latestOnForceRescanUrl by rememberUpdatedState(onForceRescanUrl)
    val latestOnRecordHistory by rememberUpdatedState(onRecordHistory)
    val mainHandler = remember { Handler(Looper.getMainLooper()) }
    val pageSnapshot = remember { BrowserPageSnapshot(url = currentUrl, title = pageTitle) }

    val webView = remember {
        WebView(context).apply {
            CookieManager.getInstance().setAcceptCookie(true)
            CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)

            settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                useWideViewPort = true
                loadWithOverviewMode = true
                builtInZoomControls = true
                displayZoomControls = false
                mediaPlaybackRequiresUserGesture = false
                mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            }

            val webViewUa = settings.userAgentString
            val selfView = this
            addJavascriptInterface(
                MediaJsBridge(
                    onJsonReceived = { json, jsUrl, jsTitle ->
                        mainHandler.post {
                            val activeUrl = jsUrl.ifBlank { currentUrl }
                            val activeTitle = jsTitle.ifBlank { pageTitle }
                            val cookie = runCatching { CookieManager.getInstance().getCookie(activeUrl) }.getOrNull()
                            val parsed = MediaExtractor.parseJsExtractedJson(
                                jsonString = json,
                                pageUrl = activeUrl,
                                pageTitle = activeTitle,
                                userAgent = webViewUa,
                                cookie = cookie
                            )
                            if (parsed.isNotEmpty()) {
                                latestOnMediaDetected(parsed)
                            }
                        }
                    },
                    onSpaUrlChanged = { newUrl, newTitle ->
                        mainHandler.post {
                            if (newUrl.isNotBlank() && newUrl != currentUrl) {
                                currentUrl = newUrl
                                omniboxText = newUrl
                                if (newTitle.isNotBlank()) pageTitle = newTitle
                                pageSnapshot.url = newUrl
                                pageSnapshot.title = pageTitle
                                latestOnBrowserUrlChanged(newUrl, pageTitle)
                                latestOnRecordHistory(newUrl, pageTitle)
                            }
                        }
                    },
                    onPlaybackTriggered = {
                        if (latestAutoSniff) {
                            mainHandler.postDelayed({
                                selfView.evaluateJavascript(MediaExtractor.BROWSER_MEDIA_SCAN_JS, null)
                            }, 300L)
                            mainHandler.postDelayed({
                                selfView.evaluateJavascript(MediaExtractor.BROWSER_MEDIA_SCAN_JS, null)
                            }, 1500L)
                        }
                    }
                ),
                "AndroidMediaBridge"
            )

            setDownloadListener { url, userAgent, contentDisposition, mimetype, contentLength ->
                val guessedName = URLUtil.guessFileName(url, contentDisposition, mimetype)
                val cookie = runCatching { CookieManager.getInstance().getCookie(url) }.getOrNull()
                latestOnInterceptDownload(
                    url,
                    guessedName,
                    mimetype,
                    contentLength,
                    userAgent,
                    currentUrl,
                    cookie,
                    null
                )
            }

            webChromeClient = object : WebChromeClient() {
                override fun onProgressChanged(view: WebView?, newProgress: Int) {
                    loadProgress = newProgress
                    isLoading = newProgress in 1..99
                }

                override fun onReceivedTitle(view: WebView?, title: String?) {
                    if (!title.isNullOrBlank()) {
                        pageTitle = title
                        pageSnapshot.title = title
                        val active = view?.url ?: currentUrl
                        if (active.startsWith("http://", true) || active.startsWith("https://", true)) {
                            latestOnRecordHistory(active, title)
                        }
                    }
                }
            }

            webViewClient = object : WebViewClient() {
                override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                    if (!url.isNullOrBlank()) {
                        if (url != currentUrl) {
                            onClearDetectedMedia()
                            blockedAdsCount = 0
                        }
                        currentUrl = url
                        omniboxText = url
                        pageSnapshot.url = url
                        latestOnBrowserUrlChanged(url, pageTitle)
                    }
                    isLoading = true
                    canGoBack = view?.canGoBack() == true
                    canGoForward = view?.canGoForward() == true
                    if (latestAdBlockEnabled) {
                        view?.evaluateJavascript(AdBlocker.AD_BLOCK_COSMETIC_JS, null)
                    }
                    if (latestAutoSniff) {
                        view?.evaluateJavascript(MediaExtractor.BROWSER_SPA_AND_PLAYER_HOOK_JS, null)
                        mainHandler.postDelayed({
                            view?.evaluateJavascript(MediaExtractor.BROWSER_SPA_AND_PLAYER_HOOK_JS, null)
                            view?.evaluateJavascript(MediaExtractor.BROWSER_MEDIA_SCAN_JS, null)
                        }, 800L)
                    }
                }

                override fun doUpdateVisitedHistory(view: WebView?, url: String?, isReload: Boolean) {
                    super.doUpdateVisitedHistory(view, url, isReload)
                    if (!url.isNullOrBlank() && url != currentUrl) {
                        currentUrl = url
                        omniboxText = url
                        pageSnapshot.url = url
                        if (!view?.title.isNullOrBlank()) {
                            pageTitle = view?.title ?: pageTitle
                            pageSnapshot.title = pageTitle
                        }
                        latestOnBrowserUrlChanged(url, pageTitle)
                        latestOnRecordHistory(url, pageTitle)
                    }
                    canGoBack = view?.canGoBack() == true
                    canGoForward = view?.canGoForward() == true
                }

                override fun onPageFinished(view: WebView?, url: String?) {
                    if (!url.isNullOrBlank()) {
                        currentUrl = url
                        omniboxText = url
                        pageSnapshot.url = url
                        if (!view?.title.isNullOrBlank()) {
                            pageTitle = view?.title ?: pageTitle
                            pageSnapshot.title = pageTitle
                        }
                        latestOnBrowserUrlChanged(url, pageTitle)
                        latestOnRecordHistory(url, pageTitle)
                    }
                    isLoading = false
                    canGoBack = view?.canGoBack() == true
                    canGoForward = view?.canGoForward() == true
                    if (latestAdBlockEnabled) {
                        view?.evaluateJavascript(AdBlocker.AD_BLOCK_COSMETIC_JS, null)
                    }
                    if (latestAutoSniff) {
                        view?.evaluateJavascript(MediaExtractor.BROWSER_SPA_AND_PLAYER_HOOK_JS, null)
                        view?.evaluateJavascript(MediaExtractor.BROWSER_MEDIA_SCAN_JS, null)
                    }
                }

                override fun shouldOverrideUrlLoading(
                    view: WebView?,
                    request: WebResourceRequest?
                ): Boolean {
                    val reqUrl = request?.url?.toString() ?: return false
                    if (!reqUrl.startsWith("http://", true) && !reqUrl.startsWith("https://", true)) {
                        return true
                    }
                    if (latestAdBlockEnabled && AdBlocker.isPopupAdNavigation(reqUrl, currentUrl)) {
                        mainHandler.post { blockedAdsCount++ }
                        return true
                    }
                    if (!MediaExtractor.isLikelyWebPageUrl(reqUrl) && UrlExtractor.looksLikeDownloadableUrl(reqUrl)) {
                        val guessedName = URLUtil.guessFileName(reqUrl, null, null)
                        val cookie = runCatching { CookieManager.getInstance().getCookie(reqUrl) }.getOrNull()
                        val customHeadersJson = RequestHeadersUtil.toJson(
                            RequestHeadersUtil.filterCapturableHeaders(request.requestHeaders.orEmpty())
                        )
                        latestOnInterceptDownload(
                            reqUrl,
                            guessedName,
                            null,
                            -1L,
                            view?.settings?.userAgentString,
                            currentUrl,
                            cookie,
                            customHeadersJson
                        )
                        return true
                    }
                    return false
                }

                override fun shouldInterceptRequest(
                    view: WebView?,
                    request: WebResourceRequest?
                ): WebResourceResponse? {
                    val reqUrl = request?.url?.toString()
                    if (!reqUrl.isNullOrBlank()) {
                        val activePageUrl = pageSnapshot.url
                        if (latestAdBlockEnabled && AdBlocker.isAdRequest(reqUrl, activePageUrl)) {
                            mainHandler.post { blockedAdsCount++ }
                            return AdBlocker.emptyAdResponse()
                        }
                        if (latestAutoSniff) {
                            val activeTitle = pageSnapshot.title
                            val cookie = runCatching { CookieManager.getInstance().getCookie(reqUrl) }.getOrNull()
                            val item = MediaExtractor.classifyInterceptedUrl(
                                requestUrl = reqUrl,
                                pageUrl = activePageUrl,
                                pageTitle = activeTitle,
                                userAgent = webViewUa,
                                cookie = cookie,
                                requestHeaders = request.requestHeaders.orEmpty()
                            )
                            if (item != null) {
                                mainHandler.post {
                                    latestOnNetworkMediaSniffed(item, activePageUrl)
                                }
                            }
                        }
                    }
                    return super.shouldInterceptRequest(view, request)
                }
            }
        }
    }

    fun navigateTo(rawInput: String) {
        val target = UrlExtractor.normalizeBrowserInput(rawInput)
        onClearDetectedMedia()
        blockedAdsCount = 0
        currentUrl = target
        omniboxText = target
        pageSnapshot.url = target
        showHomeDashboard = false
        focusManager.clearFocus()
        webView.loadUrl(target)
    }

    LaunchedEffect(pendingUrl) {
        if (!pendingUrl.isNullOrBlank()) {
            navigateTo(pendingUrl)
            onPendingUrlConsumed()
        }
    }

    LaunchedEffect(isActiveTab) {
        if (isActiveTab) {
            webView.onResume()
            webView.resumeTimers()
        } else {
            webView.onPause()
            webView.pauseTimers()
        }
    }

    LaunchedEffect(isActiveTab, showHomeDashboard, autoSniffEnabled, adBlockEnabled, currentUrl) {
        if (isActiveTab && !showHomeDashboard && (autoSniffEnabled || adBlockEnabled)) {
            while (isActive) {
                delay(2500L)
                if (adBlockEnabled) {
                    webView.evaluateJavascript(AdBlocker.AD_BLOCK_COSMETIC_JS, null)
                }
                if (autoSniffEnabled) {
                    webView.evaluateJavascript(MediaExtractor.BROWSER_MEDIA_SCAN_JS, null)
                }
            }
        }
    }

    DisposableEffect(webView) {
        onDispose {
            webView.stopLoading()
            webView.destroy()
        }
    }

    BackHandler(enabled = isActiveTab && !showHomeDashboard) {
        if (webView.canGoBack()) {
            webView.goBack()
        } else {
            showHomeDashboard = true
        }
    }

    Box(modifier = modifier.fillMaxSize().alpha(if (isActiveTab) 1f else 0f)) {
        Column(modifier = Modifier.fillMaxSize()) {
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                tonalElevation = 2.dp
            ) {
                Column {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 6.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        IconButton(onClick = { showHomeDashboard = true }) {
                            Icon(Icons.Rounded.Home, contentDescription = strings.browserHomeTitle)
                        }

                        OutlinedTextField(
                            value = omniboxText,
                            onValueChange = { omniboxText = it },
                            placeholder = { Text(strings.browserUrlHint) },
                            leadingIcon = {
                                Icon(
                                    imageVector = if (currentUrl.startsWith("https://")) Icons.Rounded.Lock else Icons.Rounded.Language,
                                    contentDescription = null,
                                    tint = if (currentUrl.startsWith("https://")) EmeraldSpeedBright else MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(18.dp)
                                )
                            },
                            trailingIcon = {
                                IconButton(
                                    onClick = {
                                        if (isLoading) webView.stopLoading()
                                        else if (!showHomeDashboard) webView.reload()
                                    }
                                ) {
                                    Icon(
                                        imageVector = if (isLoading) Icons.Rounded.Close else Icons.Rounded.Refresh,
                                        contentDescription = if (isLoading) strings.stopDesc else strings.reloadDesc
                                    )
                                }
                            },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                            keyboardActions = KeyboardActions(onGo = { navigateTo(omniboxText) }),
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("browser_url_input")
                        )

                        IconButton(
                            onClick = { onToggleAdBlock(!adBlockEnabled) },
                            modifier = Modifier.testTag("browser_adblock_toggle")
                        ) {
                            if (adBlockEnabled && blockedAdsCount > 0) {
                                BadgedBox(
                                    badge = {
                                        Badge { Text(if (blockedAdsCount > 99) "99+" else "$blockedAdsCount") }
                                    }
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Shield,
                                        contentDescription = strings.adBlockOnDesc,
                                        tint = EmeraldSpeedBright
                                    )
                                }
                            } else {
                                Icon(
                                    imageVector = if (adBlockEnabled) Icons.Rounded.Shield else Icons.Outlined.Shield,
                                    contentDescription = if (adBlockEnabled) strings.adBlockOnDesc else strings.adBlockOffDesc,
                                    tint = if (adBlockEnabled) EmeraldSpeedBright else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }

                        IconButton(
                            onClick = { showHistorySheet = true },
                            modifier = Modifier.testTag("browser_history_button")
                        ) {
                            Icon(Icons.Rounded.History, contentDescription = strings.historyBtnDesc)
                        }

                        if (!showHomeDashboard) {
                            IconButton(
                                onClick = { onAddBookmark(pageTitle, currentUrl) }
                            ) {
                                Icon(Icons.Rounded.BookmarkAdd, contentDescription = strings.bookmarkAddDesc)
                            }
                        }
                    }

                    if (!showHomeDashboard) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 2.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                IconButton(
                                    onClick = { if (webView.canGoBack()) webView.goBack() },
                                    enabled = canGoBack
                                ) {
                                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = strings.backDesc)
                                }
                                IconButton(
                                    onClick = { if (webView.canGoForward()) webView.goForward() },
                                    enabled = canGoForward
                                ) {
                                    Icon(Icons.AutoMirrored.Rounded.ArrowForward, contentDescription = strings.forwardDesc)
                                }
                                if (adBlockEnabled && blockedAdsCount > 0) {
                                    Surface(
                                        color = EmeraldSpeedBright.copy(alpha = 0.14f),
                                        shape = RoundedCornerShape(8.dp)
                                    ) {
                                        Text(
                                            text = "AdBlock: $blockedAdsCount ${strings.adsBlockedBadge}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = EmeraldSpeedBright,
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                        )
                                    }
                                }
                            }
                            TextButton(
                                onClick = {
                                    if (detectedMedia.isEmpty()) {
                                        latestOnForceRescanUrl(currentUrl, pageTitle)
                                    }
                                    webView.evaluateJavascript(MediaExtractor.BROWSER_SPA_AND_PLAYER_HOOK_JS, null)
                                    webView.evaluateJavascript(MediaExtractor.BROWSER_MEDIA_SCAN_JS, null)
                                    showQualitySheet = true
                                }
                            ) {
                                Icon(
                                    Icons.Rounded.Radar,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(
                                    text = if (detectedMedia.isNotEmpty()) {
                                        "Media (${detectedMedia.size})"
                                    } else {
                                        strings.scanMedia
                                    },
                                    style = MaterialTheme.typography.labelMedium
                                )
                            }
                        }
                    }

                    if (recaptureTargetTask != null) {
                        Surface(
                            color = MaterialTheme.colorScheme.primaryContainer,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Link,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                    modifier = Modifier.size(18.dp)
                                )
                                Text(
                                    text = "${strings.recaptureBannerPrefix} ${recaptureTargetTask.fileName}",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                IconButton(
                                    onClick = onCancelRecapture,
                                    modifier = Modifier.size(32.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Close,
                                        contentDescription = strings.cancel,
                                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                        }
                    }

                    AnimatedVisibility(visible = isLoading) {
                        LinearProgressIndicator(
                            progress = { loadProgress / 100f },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(3.dp)
                        )
                    }
                }
            }

            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            ) {
                AndroidView(
                    factory = { webView },
                    update = { view ->
                        view.visibility = if (isActiveTab && !showHomeDashboard) View.VISIBLE else View.GONE
                    },
                    modifier = Modifier.fillMaxSize()
                )

                if (showHomeDashboard) {
                    Surface(
                        color = MaterialTheme.colorScheme.background,
                        modifier = Modifier.fillMaxSize()
                    ) {
                        BrowserHomeDashboard(
                            bookmarks = bookmarks,
                            recentHistory = history.take(6),
                            onOpenUrl = { url -> navigateTo(url) },
                            onDeleteBookmark = onDeleteBookmark,
                            onOpenHistorySheet = { showHistorySheet = true },
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                }
            }
        }

        AnimatedVisibility(
            visible = isActiveTab && !showHomeDashboard,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(16.dp)
        ) {
            ExtendedFloatingActionButton(
                onClick = {
                    if (detectedMedia.isEmpty() && !isExtractingMedia) {
                        latestOnForceRescanUrl(currentUrl, pageTitle)
                    }
                    webView.evaluateJavascript(MediaExtractor.BROWSER_SPA_AND_PLAYER_HOOK_JS, null)
                    webView.evaluateJavascript(MediaExtractor.BROWSER_MEDIA_SCAN_JS, null)
                    showQualitySheet = true
                },
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
                modifier = Modifier.testTag("browser_media_download_fab")
            ) {
                if ((isExtractingMedia || verifyingMediaCount > 0) && detectedMedia.isEmpty()) {
                    CircularProgressIndicator(
                        color = MaterialTheme.colorScheme.onPrimary,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Text(strings.scanMedia)
                } else if (detectedMedia.isNotEmpty()) {
                    BadgedBox(
                        badge = {
                            Badge { Text("${detectedMedia.size}") }
                        }
                    ) {
                        Icon(Icons.Rounded.Download, contentDescription = strings.downloadMediaBtn)
                    }
                    Spacer(modifier = Modifier.width(10.dp))
                    Text("${strings.downloadMediaBtn} (${detectedMedia.size})")
                } else {
                    Icon(Icons.Rounded.Radar, contentDescription = strings.scanMedia)
                    Spacer(modifier = Modifier.width(10.dp))
                    Text(strings.downloadMediaBtn)
                }
            }
        }
    }

    if (showQualitySheet) {
        MediaQualitySheet(
            mediaItems = detectedMedia,
            isExtracting = isExtractingMedia,
            verifyingCount = verifyingMediaCount,
            filteredJunkCount = filteredJunkCount,
            onQuickDownload = { item ->
                if (recaptureTargetTask != null) {
                    showQualitySheet = false
                    onRecaptureMediaSelected(item)
                } else {
                    onQuickDownloadMedia(item)
                }
            },
            onCustomizeDownload = { item ->
                if (recaptureTargetTask != null) {
                    showQualitySheet = false
                    onRecaptureMediaSelected(item)
                } else {
                    onCustomizeDownloadMedia(item)
                }
            },
            onRescanPage = {
                latestOnForceRescanUrl(currentUrl, pageTitle)
                webView.evaluateJavascript(MediaExtractor.BROWSER_SPA_AND_PLAYER_HOOK_JS, null)
                webView.evaluateJavascript(MediaExtractor.BROWSER_MEDIA_SCAN_JS, null)
            },
            onClearList = onClearDetectedMedia,
            onDismiss = { showQualitySheet = false }
        )
    }

    if (showHistorySheet) {
        BrowserHistorySheet(
            history = history,
            onOpenUrl = { url -> navigateTo(url) },
            onDeleteEntry = onDeleteHistoryEntry,
            onClearAll = onClearHistory,
            onDismiss = { showHistorySheet = false }
        )
    }
}

@Composable
private fun BrowserHomeDashboard(
    bookmarks: List<BookmarkEntity>,
    recentHistory: List<BrowserHistoryEntity>,
    onOpenUrl: (String) -> Unit,
    onDeleteBookmark: (Long) -> Unit,
    onOpenHistorySheet: () -> Unit,
    modifier: Modifier = Modifier
) {
    val strings = LocalAppStrings.current
    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Surface(
            color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f),
            shape = RoundedCornerShape(18.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier.padding(14.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    Icons.Rounded.AutoAwesome,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary
                )
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = strings.browserBannerTitle,
                        style = MaterialTheme.typography.titleSmall
                    )
                    Text(
                        text = strings.browserBannerSubtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        if (recentHistory.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = strings.recentHistoryTitle,
                        style = MaterialTheme.typography.titleSmall
                    )
                    TextButton(onClick = onOpenHistorySheet) {
                        Icon(
                            Icons.Rounded.History,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(strings.historySheetTitle)
                    }
                }

                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(recentHistory, key = { it.id }) { entry ->
                        AssistChip(
                            onClick = { onOpenUrl(entry.url) },
                            leadingIcon = {
                                Icon(
                                    Icons.Rounded.History,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                            },
                            label = {
                                Text(
                                    text = entry.title.ifBlank { entry.url },
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.width(120.dp)
                                )
                            }
                        )
                    }
                }
            }
        }

        Text(
            text = strings.quickAccessTitle,
            style = MaterialTheme.typography.titleMedium
        )

        LazyVerticalGrid(
            columns = GridCells.Adaptive(minSize = 155.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            contentPadding = PaddingValues(bottom = 24.dp),
            modifier = Modifier.weight(1f)
        ) {
            items(bookmarks, key = { it.id }) { bookmark ->
                Card(
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceContainerLow
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .clickable { onOpenUrl(bookmark.url) }
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(34.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(MaterialTheme.colorScheme.secondaryContainer),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    Icons.Rounded.Language,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSecondaryContainer,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                            if (!bookmark.isPinned) {
                                IconButton(
                                    onClick = { onDeleteBookmark(bookmark.id) },
                                    modifier = Modifier.size(32.dp)
                                ) {
                                    Icon(
                                        Icons.Rounded.DeleteOutline,
                                        contentDescription = strings.deleteBookmarkDesc,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                        }
                        Text(
                            text = bookmark.title,
                            style = MaterialTheme.typography.titleSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = bookmark.subtitle.ifBlank { bookmark.url },
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = if (bookmark.subtitle.isBlank()) JetBrainsMonoFontFamily else null,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}
