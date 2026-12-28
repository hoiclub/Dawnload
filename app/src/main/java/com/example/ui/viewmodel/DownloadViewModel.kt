package com.example.ui.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.DownloadApplication
import com.example.data.local.BookmarkEntity
import com.example.data.local.BrowserHistoryEntity
import com.example.data.local.DownloadEntity
import com.example.data.local.DownloadWithSegments
import com.example.data.model.DownloadStatus
import com.example.data.model.FileCategory
import com.example.data.preferences.UserSettings
import com.example.engine.DetectedMediaItem
import com.example.engine.EngineEvent
import com.example.engine.LiveTaskTelemetry
import com.example.engine.MediaExtractor
import com.example.engine.MediaPlatform
import com.example.engine.MediaProbeOutcome
import com.example.engine.MediaVerificationStatus
import com.example.engine.RefreshLinkOutcome
import com.example.engine.RequestHeadersUtil
import com.example.engine.YouTubeExtractor
import com.example.BuildConfig
import com.example.ui.theme.AppLanguage
import com.example.ui.theme.ThemeMode
import com.example.ui.theme.stringsForLanguage
import com.example.update.AppUpdateInfo
import com.example.update.AppUpdater
import com.example.update.InstallLaunchResult
import com.example.update.UpdateState
import com.example.util.Formatters
import com.example.util.UrlExtractor
import kotlinx.coroutines.Job
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

enum class DownloadFilter(val labelVi: String) {
    ALL("Tất cả"),
    ACTIVE("Đang tải"),
    PAUSED("Tạm dừng"),
    COMPLETED("Hoàn tất"),
    FAILED("Lỗi")
}

enum class DownloadSort {
    NEWEST,
    STATUS,
    NAME,
    SIZE
}

enum class LinkSource(val labelVi: String) {
    MANUAL("Nhập thủ công"),
    INTERNAL_BROWSER("Trình duyệt tích hợp"),
    BROWSER_SNIFFER("Nhận diện Media từ Web"),
    EXTERNAL_BROWSER("Trình duyệt ngoài / Chia sẻ"),
    CLIPBOARD("Bộ nhớ tạm (Clipboard)")
}

data class IncomingLinkPrompt(
    val url: String,
    val platform: MediaPlatform,
    val isLikelyWebPage: Boolean
)

data class AddDownloadDraft(
    val url: String = "",
    val fileName: String = "",
    val mimeType: String = "application/octet-stream",
    val totalBytes: Long = -1L,
    val supportsRanges: Boolean = false,
    val threadCount: Int = 8,
    val etag: String? = null,
    val userAgent: String? = null,
    val referer: String? = null,
    val cookie: String? = null,
    val customHeadersJson: String? = null,
    val source: LinkSource = LinkSource.MANUAL,
    val extractAudioOnly: Boolean = false,
    val secondaryAudioUrl: String? = null,
    val sourcePageUrl: String? = null,
    val isProbing: Boolean = false,
    val probeError: String? = null
)

data class DownloadsUiState(
    val items: List<DownloadWithSegments> = emptyList(),
    val liveTelemetry: Map<Long, LiveTaskTelemetry> = emptyMap(),
    val totalSpeedBytesPerSec: Long = 0L,
    val activeCount: Int = 0,
    val completedCount: Int = 0,
    val selectedFilter: DownloadFilter = DownloadFilter.ALL,
    val selectedSort: DownloadSort = DownloadSort.NEWEST,
    val selectedCategory: FileCategory = FileCategory.ALL,
    val searchQuery: String = "",
    val settings: UserSettings = UserSettings()
)

class DownloadViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application as DownloadApplication
    private val repository = app.downloadRepository
    private val settingsRepository = app.settingsRepository
    private val engine = app.downloadEngine

    private val selectedFilter = MutableStateFlow(DownloadFilter.ALL)
    private val selectedSort = MutableStateFlow(DownloadSort.NEWEST)
    private val selectedCategory = MutableStateFlow(FileCategory.ALL)
    private val searchQuery = MutableStateFlow("")

    private val _addDownloadDraft = MutableStateFlow<AddDownloadDraft?>(null)
    val addDownloadDraft: StateFlow<AddDownloadDraft?> = _addDownloadDraft.asStateFlow()

    private val _incomingLinkPrompt = MutableStateFlow<IncomingLinkPrompt?>(null)
    val incomingLinkPrompt: StateFlow<IncomingLinkPrompt?> = _incomingLinkPrompt.asStateFlow()

    private val _pendingBrowserUrl = MutableStateFlow<String?>(null)
    val pendingBrowserUrl: StateFlow<String?> = _pendingBrowserUrl.asStateFlow()

    private val _selectedTaskId = MutableStateFlow<Long?>(null)
    val selectedTaskId: StateFlow<Long?> = _selectedTaskId.asStateFlow()

    private val _clipboardCandidateUrl = MutableStateFlow<String?>(null)
    val clipboardCandidateUrl: StateFlow<String?> = _clipboardCandidateUrl.asStateFlow()
    private var lastDismissedClipboardUrl: String? = null

    private val _detectedMedia = MutableStateFlow<List<DetectedMediaItem>>(emptyList())
    val detectedMedia: StateFlow<List<DetectedMediaItem>> = _detectedMedia.asStateFlow()
    private val expandedHlsUrls = HashSet<String>()
    private val expandedDashUrls = HashSet<String>()
    private val expandedMasterUrls = HashSet<String>()
    private val probedMediaUrls = HashSet<String>()
    private val rejectedMediaUrls = HashSet<String>()
    private val verifyingMediaUrls = HashSet<String>()
    private val verifySemaphore = Semaphore(4)
    @Volatile
    private var mediaSessionGeneration = 0

    private val _verifyingMediaCount = MutableStateFlow(0)
    val verifyingMediaCount: StateFlow<Int> = _verifyingMediaCount.asStateFlow()

    private val _rejectedJunkCount = MutableStateFlow(0)
    val rejectedJunkCount: StateFlow<Int> = _rejectedJunkCount.asStateFlow()

    private val _standaloneQualityItems = MutableStateFlow<List<DetectedMediaItem>?>(null)
    val standaloneQualityItems: StateFlow<List<DetectedMediaItem>?> = _standaloneQualityItems.asStateFlow()

    private val _isExtractingMedia = MutableStateFlow(false)
    val isExtractingMedia: StateFlow<Boolean> = _isExtractingMedia.asStateFlow()

    private val _snackbarMessage = MutableStateFlow<String?>(null)
    val snackbarMessage: StateFlow<String?> = _snackbarMessage.asStateFlow()

    private val _replaceLinkTargetTask = MutableStateFlow<DownloadEntity?>(null)
    val replaceLinkTargetTask: StateFlow<DownloadEntity?> = _replaceLinkTargetTask.asStateFlow()

    private val _browserRecaptureTask = MutableStateFlow<DownloadEntity?>(null)
    val browserRecaptureTask: StateFlow<DownloadEntity?> = _browserRecaptureTask.asStateFlow()

    private val appUpdater = AppUpdater()
    private val _updateState = MutableStateFlow<UpdateState>(UpdateState.Idle)
    val updateState: StateFlow<UpdateState> = _updateState.asStateFlow()
    private var updateJob: Job? = null

    private var probeJob: Job? = null
    private var youtubeExtractJob: Job? = null
    private var lastExtractedYtVideoId: String? = null
    private val verifiedYtVideoIds = HashSet<String>()
    private var lastStandaloneYoutubeUrl: String? = null
    private var lastAutoExtractedDraftUrl: String? = null

    val bookmarks: StateFlow<List<BookmarkEntity>> = repository.bookmarks
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val browserHistory: StateFlow<List<BrowserHistoryEntity>> = repository.browserHistory
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val settings: StateFlow<UserSettings> = settingsRepository.settingsFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), UserSettings())

    val uiState: StateFlow<DownloadsUiState> = combine(
        repository.allDownloads,
        engine.liveTelemetry,
        engine.totalSpeed,
        selectedFilter,
        selectedSort,
        selectedCategory,
        searchQuery,
        settingsRepository.settingsFlow
    ) { values ->
        @Suppress("UNCHECKED_CAST")
        val allItems = values[0] as List<DownloadWithSegments>
        @Suppress("UNCHECKED_CAST")
        val telemetry = values[1] as Map<Long, LiveTaskTelemetry>
        val totalSpeed = values[2] as Long
        val filter = values[3] as DownloadFilter
        val sort = values[4] as DownloadSort
        val category = values[5] as FileCategory
        val query = values[6] as String
        val userSettings = values[7] as UserSettings

        val activeCount = allItems.count {
            it.task.status == DownloadStatus.DOWNLOADING ||
                it.task.status == DownloadStatus.CONNECTING ||
                it.task.status == DownloadStatus.QUEUED
        }
        val completedCount = allItems.count { it.task.status == DownloadStatus.COMPLETED }

        val filtered = allItems.filter { item ->
            val statusMatches = when (filter) {
                DownloadFilter.ALL -> true
                DownloadFilter.ACTIVE -> item.task.status in setOf(
                    DownloadStatus.DOWNLOADING,
                    DownloadStatus.CONNECTING,
                    DownloadStatus.QUEUED
                )
                DownloadFilter.PAUSED -> item.task.status == DownloadStatus.PAUSED
                DownloadFilter.COMPLETED -> item.task.status == DownloadStatus.COMPLETED
                DownloadFilter.FAILED -> item.task.status in setOf(
                    DownloadStatus.FAILED,
                    DownloadStatus.CANCELED
                )
            }
            val categoryMatches = category == FileCategory.ALL || item.task.category == category
            val queryMatches = query.isBlank() ||
                item.task.fileName.contains(query, ignoreCase = true) ||
                item.task.url.contains(query, ignoreCase = true)
            statusMatches && categoryMatches && queryMatches
        }

        val sorted = when (sort) {
            DownloadSort.NEWEST -> filtered.sortedByDescending { it.task.createdAt }
            DownloadSort.STATUS -> filtered.sortedWith(
                compareBy<DownloadWithSegments> { item ->
                    when (item.task.status) {
                        DownloadStatus.DOWNLOADING, DownloadStatus.CONNECTING, DownloadStatus.QUEUED -> 0
                        DownloadStatus.PAUSED -> 1
                        DownloadStatus.COMPLETED -> 2
                        DownloadStatus.FAILED, DownloadStatus.CANCELED -> 3
                    }
                }.thenByDescending { it.task.createdAt }
            )
            DownloadSort.NAME -> filtered.sortedBy { it.task.fileName.lowercase() }
            DownloadSort.SIZE -> filtered.sortedByDescending { it.task.totalBytes }
        }

        DownloadsUiState(
            items = sorted,
            liveTelemetry = telemetry,
            totalSpeedBytesPerSec = totalSpeed,
            activeCount = activeCount,
            completedCount = completedCount,
            selectedFilter = filter,
            selectedSort = sort,
            selectedCategory = category,
            searchQuery = query,
            settings = userSettings
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), DownloadsUiState())

    init {
        viewModelScope.launch {
            engine.events.collect { event ->
                val str = stringsForLanguage(settings.value.language)
                when (event) {
                    is EngineEvent.DownloadCompleted -> {
                        _snackbarMessage.value = "${str.msgDownloadCompleted}: ${event.fileName}"
                    }
                    is EngineEvent.DownloadFailed -> {
                        _snackbarMessage.value = "${str.msgDownloadFailed} ${event.fileName}: ${event.reason}"
                    }
                }
            }
        }
    }

    fun consumeSnackbar() {
        _snackbarMessage.value = null
    }

    fun setFilter(filter: DownloadFilter) {
        selectedFilter.value = filter
    }

    fun setSortOrder(sort: DownloadSort) {
        selectedSort.value = sort
    }

    fun setCategory(category: FileCategory) {
        selectedCategory.value = category
    }

    fun setSearchQuery(query: String) {
        searchQuery.value = query
    }

    /**
     * Triggered when an external browser (Chrome, Edge, TikTok, YouTube, Facebook...)
     * shares or opens a link into the Download app. Shows a 2-option chooser:
     * 1) Open in Download's Browser (auto-detect media & pick quality)
     * 2) Direct multi-thread Download
     */
    fun onExternalLinkReceived(url: String) {
        val platform = MediaExtractor.detectPlatform(url)
        val isWebPage = MediaExtractor.isLikelyWebPageUrl(url)
        _incomingLinkPrompt.value = IncomingLinkPrompt(
            url = url,
            platform = platform,
            isLikelyWebPage = isWebPage
        )
    }

    fun dismissIncomingLinkPrompt() {
        _incomingLinkPrompt.value = null
    }

    fun chooseIncomingOpenInBrowser() {
        val prompt = _incomingLinkPrompt.value ?: return
        _incomingLinkPrompt.value = null
        _pendingBrowserUrl.value = prompt.url
    }

    fun chooseIncomingDirectDownload() {
        val prompt = _incomingLinkPrompt.value ?: return
        _incomingLinkPrompt.value = null
        if (YouTubeExtractor.extractVideoId(prompt.url) != null) {
            extractAndShowStandaloneYouTube(prompt.url)
        } else {
            openAddDownloadSheet(
                initialUrl = prompt.url,
                source = LinkSource.EXTERNAL_BROWSER
            )
        }
    }

    fun dismissStandaloneQualitySheet() {
        _standaloneQualityItems.value = null
    }

    fun rescanStandaloneYouTube() {
        lastStandaloneYoutubeUrl?.let { extractAndShowStandaloneYouTube(it) }
    }

    fun extractAndShowStandaloneYouTube(youtubeUrl: String) {
        val str = stringsForLanguage(settings.value.language)
        lastStandaloneYoutubeUrl = youtubeUrl
        _isExtractingMedia.value = true
        if (_standaloneQualityItems.value == null) {
            _standaloneQualityItems.value = emptyList()
        }
        youtubeExtractJob?.cancel()
        youtubeExtractJob = viewModelScope.launch {
            try {
                val streams = engine.extractYouTubeStreams(youtubeUrl)
                if (streams.isNotEmpty()) {
                    YouTubeExtractor.extractVideoId(youtubeUrl)?.let { verifiedYtVideoIds.add(it) }
                    _addDownloadDraft.value = null
                    _standaloneQualityItems.value = streams
                } else {
                    _standaloneQualityItems.value = null
                    _snackbarMessage.value = str.msgYoutubeExtractFailed
                }
            } finally {
                _isExtractingMedia.value = false
            }
        }
    }

    fun onBrowserUrlChanged(pageUrl: String, pageTitle: String) {
        val ytId = YouTubeExtractor.extractVideoId(pageUrl)
        if (ytId != null) {
            if (ytId != lastExtractedYtVideoId) {
                lastExtractedYtVideoId = ytId
                clearDetectedMedia()
                launchYouTubePageExtraction(pageUrl, pageTitle, ytId)
            }
        } else {
            if (lastExtractedYtVideoId != null) {
                lastExtractedYtVideoId = null
                youtubeExtractJob?.cancel()
                _isExtractingMedia.value = false
                clearDetectedMedia()
            }
        }
    }

    fun forceRescanBrowserUrl(pageUrl: String, pageTitle: String) {
        val ytId = YouTubeExtractor.extractVideoId(pageUrl)
        if (ytId != null) {
            lastExtractedYtVideoId = ytId
            verifiedYtVideoIds.remove(ytId)
            launchYouTubePageExtraction(pageUrl, pageTitle, ytId)
            return
        }
        // Regular websites: clear expansion/probe/rejection caches and re-verify existing items
        val currentItems = _detectedMedia.value.filter { !it.extractAudioFromVideo }
        expandedHlsUrls.clear()
        expandedDashUrls.clear()
        expandedMasterUrls.clear()
        probedMediaUrls.clear()
        rejectedMediaUrls.clear()
        _rejectedJunkCount.value = 0
        if (currentItems.isNotEmpty()) {
            recordDetectedMedia(currentItems)
        }
    }

    private fun launchYouTubePageExtraction(pageUrl: String, pageTitle: String, ytId: String) {
        youtubeExtractJob?.cancel()
        _isExtractingMedia.value = true
        youtubeExtractJob = viewModelScope.launch {
            try {
                val streams = engine.extractYouTubeStreams(pageUrl, pageTitle)
                if (streams.isNotEmpty()) {
                    verifiedYtVideoIds.add(ytId)
                    _detectedMedia.value = emptyList()
                    expandedHlsUrls.clear()
                    expandedDashUrls.clear()
                    probedMediaUrls.clear()
                    recordDetectedMedia(streams)
                }
            } finally {
                _isExtractingMedia.value = false
            }
        }
    }

    fun openUrlInBuiltInBrowser(url: String) {
        _pendingBrowserUrl.value = url
    }

    fun consumePendingBrowserUrl() {
        _pendingBrowserUrl.value = null
    }

    fun openAddDownloadSheet(
        initialUrl: String = "",
        source: LinkSource = LinkSource.MANUAL,
        suggestedFileName: String? = null,
        suggestedMimeType: String? = null,
        suggestedLength: Long = -1L,
        userAgent: String? = null,
        referer: String? = null,
        cookie: String? = null,
        customHeadersJson: String? = null,
        extractAudioOnly: Boolean = false,
        secondaryAudioUrl: String? = null,
        sourcePageUrl: String? = null
    ) {
        val defaultThreads = settings.value.defaultThreads
        val sanitizedName = if (!suggestedFileName.isNullOrBlank()) {
            Formatters.sanitizeFileName(suggestedFileName, suggestedMimeType)
        } else if (initialUrl.isNotBlank()) {
            Formatters.sanitizeFileName(initialUrl.substringAfterLast('/'), suggestedMimeType)
        } else {
            ""
        }

        _addDownloadDraft.value = AddDownloadDraft(
            url = initialUrl,
            fileName = sanitizedName,
            mimeType = suggestedMimeType ?: if (extractAudioOnly) "audio/mp4" else "application/octet-stream",
            totalBytes = suggestedLength,
            supportsRanges = false,
            threadCount = defaultThreads,
            userAgent = userAgent,
            referer = referer,
            cookie = cookie,
            customHeadersJson = customHeadersJson,
            source = source,
            extractAudioOnly = extractAudioOnly,
            secondaryAudioUrl = secondaryAudioUrl,
            sourcePageUrl = sourcePageUrl,
            isProbing = UrlExtractor.isValidHttpUrl(initialUrl)
        )
        if (UrlExtractor.isValidHttpUrl(initialUrl)) {
            if (YouTubeExtractor.extractVideoId(initialUrl) != null) {
                extractAndShowStandaloneYouTube(initialUrl)
            } else {
                probeDraftUrl(initialUrl, userAgent, referer, cookie, customHeadersJson, suggestedFileName, suggestedMimeType)
            }
        }
    }

    fun updateDraftUrl(url: String) {
        _addDownloadDraft.update { current ->
            current?.copy(url = url, probeError = null)
        }
        val trimmed = url.trim()
        if (UrlExtractor.isValidHttpUrl(trimmed) &&
            YouTubeExtractor.extractVideoId(trimmed) != null &&
            trimmed != lastAutoExtractedDraftUrl
        ) {
            lastAutoExtractedDraftUrl = trimmed
            extractAndShowStandaloneYouTube(trimmed)
        }
    }

    fun updateDraftFileName(fileName: String) {
        _addDownloadDraft.update { current ->
            current?.copy(fileName = fileName)
        }
    }

    fun updateDraftThreadCount(threads: Int) {
        _addDownloadDraft.update { current ->
            current?.copy(threadCount = threads.coerceIn(1, 16))
        }
    }

    fun triggerDraftProbe() {
        val draft = _addDownloadDraft.value ?: return
        val str = stringsForLanguage(settings.value.language)
        if (!UrlExtractor.isValidHttpUrl(draft.url)) {
            _addDownloadDraft.update {
                it?.copy(probeError = str.msgEnterValidHttpUrl)
            }
            return
        }
        val trimmed = draft.url.trim()
        if (YouTubeExtractor.extractVideoId(trimmed) != null) {
            extractAndShowStandaloneYouTube(trimmed)
            return
        }
        probeDraftUrl(trimmed, draft.userAgent, draft.referer, draft.cookie, draft.customHeadersJson, null, null)
    }

    private fun probeDraftUrl(
        url: String,
        userAgent: String?,
        referer: String?,
        cookie: String?,
        customHeadersJson: String?,
        suggestedFileName: String?,
        suggestedMimeType: String?
    ) {
        probeJob?.cancel()
        _addDownloadDraft.update { it?.copy(isProbing = true, probeError = null) }
        probeJob = viewModelScope.launch {
            val result = engine.probeUrl(
                url = url,
                userAgent = userAgent,
                referer = referer,
                cookie = cookie,
                suggestedFileName = suggestedFileName,
                suggestedMimeType = suggestedMimeType,
                customHeaders = RequestHeadersUtil.fromJson(customHeadersJson)
            )
            _addDownloadDraft.update { current ->
                if (current == null) return@update null
                current.copy(
                    url = if (result.isSuccess) result.resolvedUrl else current.url,
                    fileName = if (current.extractAudioOnly) current.fileName else if (result.fileName.isNotBlank()) result.fileName else current.fileName,
                    mimeType = if (current.extractAudioOnly) current.mimeType else result.mimeType,
                    totalBytes = if (current.extractAudioOnly) current.totalBytes else if (result.contentLength > 0) result.contentLength else current.totalBytes,
                    supportsRanges = result.supportsRanges,
                    etag = result.etag,
                    isProbing = false,
                    probeError = if (result.isSuccess) null else result.errorMessage
                )
            }
        }
    }

    fun dismissAddDownloadSheet() {
        probeJob?.cancel()
        _addDownloadDraft.value = null
    }

    fun confirmStartDownload() {
        val draft = _addDownloadDraft.value ?: return
        val str = stringsForLanguage(settings.value.language)
        val cleanUrl = draft.url.trim()
        if (!UrlExtractor.isValidHttpUrl(cleanUrl)) {
            _addDownloadDraft.update {
                it?.copy(probeError = str.msgInvalidUrl)
            }
            return
        }
        if (YouTubeExtractor.extractVideoId(cleanUrl) != null) {
            extractAndShowStandaloneYouTube(cleanUrl)
            return
        }
        val finalName = Formatters.sanitizeFileName(
            draft.fileName.ifBlank { cleanUrl.substringAfterLast('/') },
            draft.mimeType
        )
        engine.enqueueAndStart(
            url = cleanUrl,
            fileName = finalName,
            mimeType = draft.mimeType,
            totalBytes = draft.totalBytes,
            supportsRanges = draft.supportsRanges,
            threadCount = draft.threadCount,
            etag = draft.etag,
            userAgent = draft.userAgent,
            referer = draft.referer,
            cookie = draft.cookie,
            extractAudioOnly = draft.extractAudioOnly,
            secondaryAudioUrl = draft.secondaryAudioUrl,
            sourcePageUrl = draft.sourcePageUrl,
            customHeadersJson = draft.customHeadersJson
        )
        _addDownloadDraft.value = null
        _clipboardCandidateUrl.value = null
        _snackbarMessage.value = "${str.msgDownloadAdded} \"$finalName\" (${draft.threadCount} ${str.threadsWord})"
    }

    fun quickStartMediaDownload(item: DetectedMediaItem) {
        val str = stringsForLanguage(settings.value.language)
        val defaultThreads = settings.value.defaultThreads
        val finalName = item.suggestedFileName
        engine.enqueueAndStart(
            url = item.url,
            fileName = finalName,
            mimeType = item.mimeType,
            totalBytes = if (item.extractAudioFromVideo || !item.companionAudioUrl.isNullOrBlank()) -1L else item.contentLength,
            supportsRanges = true,
            threadCount = defaultThreads,
            userAgent = item.userAgent,
            referer = item.referer,
            cookie = item.cookie,
            extractAudioOnly = item.extractAudioFromVideo,
            secondaryAudioUrl = item.companionAudioUrl,
            sourcePageUrl = item.sourcePageUrl,
            customHeadersJson = item.customHeadersJson
        )
        _snackbarMessage.value = "${str.msgDownloadAdded} \"$finalName\" (${item.qualityLabel} • $defaultThreads ${str.threadsWord})"
    }

    fun openAddSheetForMedia(item: DetectedMediaItem) {
        openAddDownloadSheet(
            initialUrl = item.url,
            source = LinkSource.BROWSER_SNIFFER,
            suggestedFileName = item.suggestedFileName,
            suggestedMimeType = item.mimeType,
            suggestedLength = if (item.extractAudioFromVideo || !item.companionAudioUrl.isNullOrBlank()) -1L else item.contentLength,
            userAgent = item.userAgent,
            referer = item.referer,
            cookie = item.cookie,
            customHeadersJson = item.customHeadersJson,
            extractAudioOnly = item.extractAudioFromVideo,
            secondaryAudioUrl = item.companionAudioUrl,
            sourcePageUrl = item.sourcePageUrl
        )
    }

    fun onClipboardTextChecked(rawText: String?) {
        if (!settings.value.autoCatchClipboard) return
        val extracted = UrlExtractor.extractFirstHttpUrl(rawText) ?: return
        if (extracted == lastDismissedClipboardUrl) return
        if (uiState.value.items.any { it.task.url == extracted }) return
        _clipboardCandidateUrl.value = extracted
    }

    fun acceptClipboardCandidate() {
        val url = _clipboardCandidateUrl.value ?: return
        lastDismissedClipboardUrl = url
        _clipboardCandidateUrl.value = null
        onExternalLinkReceived(url)
    }

    fun dismissClipboardCandidate() {
        lastDismissedClipboardUrl = _clipboardCandidateUrl.value
        _clipboardCandidateUrl.value = null
    }

    fun recordSniffedNetworkMedia(item: DetectedMediaItem, pageUrl: String) {
        val ytId = YouTubeExtractor.extractVideoId(pageUrl) ?: lastExtractedYtVideoId
        if (ytId != null && ytId in verifiedYtVideoIds && item.platform == MediaPlatform.YOUTUBE) {
            return
        }
        recordDetectedMedia(listOf(item))
    }

    private fun isGenericQualityLabel(label: String): Boolean {
        val l = label.trim().lowercase()
        return l.isBlank() || l in setOf("auto", "video", "hls stream", "dash stream", "gốc / auto", "gốc (hd)", "hd / auto")
    }

    fun recordDetectedMedia(items: List<DetectedMediaItem>) {
        if (!settings.value.autoSniffBrowserMedia || items.isEmpty()) return
        val activeYt = lastExtractedYtVideoId
        val sessionGen = mediaSessionGeneration
        val filteredIncoming = if (activeYt != null && activeYt in verifiedYtVideoIds) {
            items.filter { it.isVerifiedStream || it.platform != MediaPlatform.YOUTUBE || it.isHls }
        } else {
            items
        }.filterNot { item ->
            val norm = MediaExtractor.normalizeKeyUrl(item.url)
            item.verificationStatus == MediaVerificationStatus.REJECTED ||
                MediaExtractor.isLikelyJunkMediaUrl(item.url) ||
                norm in rejectedMediaUrls ||
                item.url in expandedMasterUrls
        }
        if (filteredIncoming.isEmpty()) return

        val readyItems = filteredIncoming.filter {
            it.isVerifiedStream ||
                it.verificationStatus == MediaVerificationStatus.VERIFIED ||
                it.extractAudioFromVideo
        }
        val pendingItems = filteredIncoming.filterNot {
            it.isVerifiedStream ||
                it.verificationStatus == MediaVerificationStatus.VERIFIED ||
                it.extractAudioFromVideo
        }

        val str = stringsForLanguage(settings.value.language)
        if (readyItems.isNotEmpty()) {
            _detectedMedia.update { current ->
                val merged = LinkedHashMap<String, DetectedMediaItem>()
                for (existing in current) {
                    val norm = MediaExtractor.normalizeKeyUrl(existing.url)
                    if (!existing.extractAudioFromVideo &&
                        existing.url !in expandedMasterUrls &&
                        norm !in rejectedMediaUrls
                    ) {
                        merged[existing.uniqueKey] = existing
                    }
                }
                for (item in readyItems) {
                    if (item.extractAudioFromVideo) continue
                    val norm = MediaExtractor.normalizeKeyUrl(item.url)
                    if (item.url in expandedMasterUrls || norm in rejectedMediaUrls) continue
                    val prev = merged[item.uniqueKey]
                    val bestDuration = maxOf(item.durationSeconds, prev?.durationSeconds ?: -1L)
                    val isStream = item.isHls || item.isDash || prev?.isHls == true || prev?.isDash == true
                    val bestSize = when {
                        item.contentLength > 0 && !item.isEstimatedSize -> item.contentLength
                        prev != null && prev.contentLength > 0 && !prev.isEstimatedSize -> prev.contentLength
                        item.contentLength > 0 -> item.contentLength
                        else -> prev?.contentLength ?: -1L
                    }
                    val bestEst = when {
                        item.contentLength > 0 && !item.isEstimatedSize -> false
                        prev != null && prev.contentLength > 0 && !prev.isEstimatedSize -> false
                        item.contentLength > 0 -> item.isEstimatedSize
                        else -> prev?.isEstimatedSize ?: false
                    }
                    val mergedItem = if (prev == null) {
                        item
                    } else {
                        val primary = when {
                            (item.isHls && !prev.isHls) || (item.isDash && !prev.isDash) -> item
                            (prev.isHls && !item.isHls) || (prev.isDash && !item.isDash) -> prev
                            item.resolutionHeight > prev.resolutionHeight -> item
                            prev.resolutionHeight > item.resolutionHeight -> prev
                            !isGenericQualityLabel(item.qualityLabel) && isGenericQualityLabel(prev.qualityLabel) -> item
                            else -> prev
                        }
                        val chosenLabel = if (!isGenericQualityLabel(primary.qualityLabel)) {
                            primary.qualityLabel
                        } else if (!isGenericQualityLabel(item.qualityLabel)) {
                            item.qualityLabel
                        } else {
                            prev.qualityLabel
                        }
                        primary.copy(
                            qualityLabel = chosenLabel,
                            resolutionHeight = maxOf(item.resolutionHeight, prev.resolutionHeight),
                            durationSeconds = bestDuration,
                            contentLength = if (isStream && bestSize in 1L..20_000L) -1L else bestSize,
                            isEstimatedSize = if (isStream && bestSize in 1L..20_000L) false else bestEst,
                            bitrateBps = maxOf(item.bitrateBps, prev.bitrateBps),
                            isHls = item.isHls || prev.isHls,
                            isDash = (item.isDash || prev.isDash) && !(item.isHls || prev.isHls),
                            isVerifiedStream = item.isVerifiedStream || prev.isVerifiedStream,
                            verificationStatus = if (item.verificationStatus == MediaVerificationStatus.VERIFIED ||
                                prev.verificationStatus == MediaVerificationStatus.VERIFIED
                            ) MediaVerificationStatus.VERIFIED else primary.verificationStatus,
                            isEncryptedAes128 = item.isEncryptedAes128 || prev.isEncryptedAes128,
                            hasUnsupportedDrm = item.hasUnsupportedDrm || prev.hasUnsupportedDrm,
                            isShortClip = item.isShortClip && (prev.isShortClip || prev.durationSeconds <= 0L),
                            companionAudioUrl = primary.companionAudioUrl ?: prev.companionAudioUrl,
                            companionAudioMime = primary.companionAudioMime ?: prev.companionAudioMime,
                            companionAudioSize = maxOf(primary.companionAudioSize, prev.companionAudioSize),
                            companionAudioUserAgent = primary.companionAudioUserAgent ?: prev.companionAudioUserAgent,
                            cookie = primary.cookie?.takeIf { it.isNotBlank() } ?: prev.cookie ?: item.cookie,
                            referer = primary.referer?.takeIf { it.isNotBlank() } ?: prev.referer ?: item.referer,
                            userAgent = primary.userAgent?.takeIf { it.isNotBlank() } ?: prev.userAgent ?: item.userAgent,
                            customHeaders = RequestHeadersUtil.mergeHeaders(
                                RequestHeadersUtil.mergeHeaders(prev.customHeaders, item.customHeaders),
                                primary.customHeaders
                            )
                        )
                    }
                    merged[mergedItem.uniqueKey] = mergedItem
                }

                // Drop tiny junk video files (e.g. < 50 KB tracking pixels/error pages) unless they are streams
                val validValues = merged.values.filter { item ->
                    item.isHls || item.isDash || item.isAudioOnly ||
                        item.contentLength <= 0L || item.contentLength >= 50_000L
                }

                // Propagate any known duration on this page across all streams missing duration
                val knownDuration = validValues
                    .map { it.durationSeconds }
                    .firstOrNull { it > 0L } ?: -1L

                // If fallback YouTube adaptive video streams lack companionAudioUrl, attach native audio stream if detected
                val fallbackAacAudio = validValues.firstOrNull {
                    it.platform == MediaPlatform.YOUTUBE && it.isAudioOnly && !it.extractAudioFromVideo &&
                        it.mimeType.contains("mp4", true)
                }
                val fallbackWebmAudio = validValues.firstOrNull {
                    it.platform == MediaPlatform.YOUTUBE && it.isAudioOnly && !it.extractAudioFromVideo &&
                        it.mimeType.contains("webm", true)
                }

                val enrichedList = validValues.map { item ->
                    val dur = if (item.durationSeconds > 0L) item.durationSeconds else knownDuration
                    val estSize = if (item.contentLength <= 0L && item.bitrateBps > 0L && dur > 0L) {
                        (item.bitrateBps * dur) / 8L
                    } else {
                        item.contentLength
                    }
                    val estFlag = item.isEstimatedSize || (item.contentLength <= 0L && estSize > 0L)
                    val needsAudioPair = item.platform == MediaPlatform.YOUTUBE &&
                        !item.isAudioOnly && !item.isHls &&
                        item.companionAudioUrl.isNullOrBlank() &&
                        item.qualityLabel.contains("Video", true)
                    val pairedAudio = if (needsAudioPair) {
                        if (item.mimeType.contains("webm", true)) fallbackWebmAudio else fallbackAacAudio
                    } else null

                    item.copy(
                        durationSeconds = dur,
                        contentLength = estSize,
                        isEstimatedSize = estFlag,
                        companionAudioUrl = item.companionAudioUrl ?: pairedAudio?.url,
                        companionAudioMime = item.companionAudioMime ?: pairedAudio?.mimeType,
                        companionAudioSize = if (item.companionAudioSize > 0L) item.companionAudioSize else (pairedAudio?.contentLength ?: -1L),
                        companionAudioUserAgent = item.companionAudioUserAgent ?: pairedAudio?.userAgent
                    )
                }.toMutableList()

                // Always ensure an "Audio Only" option is available when video streams are detected
                val synthesizedAudio = MediaExtractor.synthesizeAudioOption(enrichedList, str.audioOnlyLabel)
                if (synthesizedAudio != null) {
                    enrichedList.add(synthesizedAudio)
                }

                enrichedList
                    .sortedWith(
                        compareBy<DetectedMediaItem> { it.isAudioOnly }
                            .thenBy { it.isShortClip }
                            .thenByDescending { it.isVerifiedStream }
                            .thenByDescending { it.resolutionHeight > 0 }
                            .thenByDescending { it.resolutionHeight }
                            .thenByDescending { it.contentLength >= 150_000L || it.isHls || it.isDash }
                            .thenByDescending { it.contentLength }
                            .thenByDescending { it.detectedAt }
                    )
                    .take(40)
            }
        }

        // Verify ALL unverified incoming items asynchronously BEFORE showing them in the list
        pendingItems.forEach { candidate ->
            val normUrl = MediaExtractor.normalizeKeyUrl(candidate.url)
            if (normUrl in rejectedMediaUrls || !verifyingMediaUrls.add(normUrl)) return@forEach
            _verifyingMediaCount.update { it + 1 }
            viewModelScope.launch {
                try {
                    val outcome = verifySemaphore.withPermit {
                        engine.verifyAndProbeMedia(candidate)
                    }
                    if (sessionGen != mediaSessionGeneration) return@launch
                    when (outcome) {
                        is MediaProbeOutcome.Verified -> {
                            if (outcome.expandedVariants.isNotEmpty()) {
                                expandedMasterUrls.add(candidate.url)
                                expandedMasterUrls.add(outcome.item.url)
                                expandedHlsUrls.add(candidate.url)
                                expandedHlsUrls.add(outcome.item.url)
                                expandedDashUrls.add(candidate.url)
                                expandedDashUrls.add(outcome.item.url)
                                _detectedMedia.update { list ->
                                    list.filterNot { it.url == candidate.url || it.url == outcome.item.url }
                                }
                                recordDetectedMedia(outcome.expandedVariants)
                            } else {
                                recordDetectedMedia(listOf(outcome.item))
                            }
                        }
                        is MediaProbeOutcome.Rejected -> {
                            rejectedMediaUrls.add(normUrl)
                            _detectedMedia.update { list ->
                                list.filterNot { MediaExtractor.normalizeKeyUrl(it.url) == normUrl }
                            }
                            _rejectedJunkCount.update { it + 1 }
                        }
                    }
                } finally {
                    verifyingMediaUrls.remove(normUrl)
                    if (sessionGen == mediaSessionGeneration) {
                        _verifyingMediaCount.update { (it - 1).coerceAtLeast(0) }
                    }
                }
            }
        }

        // Expand verified HLS Master Playlists asynchronously into multi-quality variants (drop if dead/fake)
        readyItems.filter { it.isHls }.forEach { hls ->
            if (expandedHlsUrls.add(hls.url)) {
                viewModelScope.launch {
                    val variants = engine.expandHlsVariants(hls)
                    if (sessionGen != mediaSessionGeneration) return@launch
                    if (variants.isNotEmpty()) {
                        val expandedToDifferentUrls = variants.any { it.url != hls.url }
                        if (expandedToDifferentUrls) {
                            expandedMasterUrls.add(hls.url)
                            _detectedMedia.update { list -> list.filterNot { it.url == hls.url } }
                        }
                        val marked = variants.map {
                            it.copy(isVerifiedStream = true, verificationStatus = MediaVerificationStatus.VERIFIED)
                        }
                        recordDetectedMedia(marked)
                    } else {
                        val normUrl = MediaExtractor.normalizeKeyUrl(hls.url)
                        rejectedMediaUrls.add(normUrl)
                        _detectedMedia.update { list -> list.filterNot { MediaExtractor.normalizeKeyUrl(it.url) == normUrl } }
                        _rejectedJunkCount.update { it + 1 }
                    }
                }
            }
        }

        // Expand verified MPEG-DASH (.mpd) manifests asynchronously (drop if dead/fake)
        readyItems.filter { it.isDash && !it.url.contains("#dash_rep=") }.forEach { dash ->
            if (expandedDashUrls.add(dash.url)) {
                viewModelScope.launch {
                    val variants = engine.expandDashVariants(dash)
                    if (sessionGen != mediaSessionGeneration) return@launch
                    if (variants.isNotEmpty()) {
                        expandedMasterUrls.add(dash.url)
                        _detectedMedia.update { list -> list.filterNot { it.url == dash.url } }
                        val marked = variants.map {
                            it.copy(isVerifiedStream = true, verificationStatus = MediaVerificationStatus.VERIFIED)
                        }
                        recordDetectedMedia(marked)
                    } else {
                        val normUrl = MediaExtractor.normalizeKeyUrl(dash.url)
                        rejectedMediaUrls.add(normUrl)
                        _detectedMedia.update { list -> list.filterNot { MediaExtractor.normalizeKeyUrl(it.url) == normUrl } }
                        _rejectedJunkCount.update { it + 1 }
                    }
                }
            }
        }

        // Probe verified items missing size/duration (and remove if verification reveals HTML/image/error)
        readyItems.filter {
            !it.extractAudioFromVideo && (it.contentLength <= 0L || (it.isHls && it.durationSeconds <= 0L))
        }.take(16).forEach { candidate ->
            if (probedMediaUrls.add(candidate.url)) {
                viewModelScope.launch {
                    val outcome = verifySemaphore.withPermit {
                        engine.verifyAndProbeMedia(candidate)
                    }
                    if (sessionGen != mediaSessionGeneration) return@launch
                    when (outcome) {
                        is MediaProbeOutcome.Verified -> {
                            if (outcome.expandedVariants.isNotEmpty()) {
                                expandedMasterUrls.add(candidate.url)
                                _detectedMedia.update { list -> list.filterNot { it.url == candidate.url } }
                                recordDetectedMedia(outcome.expandedVariants)
                            } else {
                                val probed = outcome.item
                                val discoveredStreamType = (probed.isHls && !candidate.isHls) || (probed.isDash && !candidate.isDash)
                                if (discoveredStreamType ||
                                    probed.contentLength != candidate.contentLength ||
                                    probed.durationSeconds != candidate.durationSeconds ||
                                    probed.isEncryptedAes128 != candidate.isEncryptedAes128 ||
                                    probed.hasUnsupportedDrm != candidate.hasUnsupportedDrm ||
                                    probed.isShortClip != candidate.isShortClip
                                ) {
                                    recordDetectedMedia(listOf(probed))
                                }
                            }
                        }
                        is MediaProbeOutcome.Rejected -> {
                            val normUrl = MediaExtractor.normalizeKeyUrl(candidate.url)
                            rejectedMediaUrls.add(normUrl)
                            _detectedMedia.update { list ->
                                list.filterNot { MediaExtractor.normalizeKeyUrl(it.url) == normUrl }
                            }
                            _rejectedJunkCount.update { it + 1 }
                        }
                    }
                }
            }
        }
    }

    fun clearDetectedMedia() {
        mediaSessionGeneration++
        _detectedMedia.value = emptyList()
        expandedHlsUrls.clear()
        expandedDashUrls.clear()
        expandedMasterUrls.clear()
        probedMediaUrls.clear()
        rejectedMediaUrls.clear()
        verifyingMediaUrls.clear()
        _verifyingMediaCount.value = 0
        _rejectedJunkCount.value = 0
    }

    fun selectTaskDetail(taskId: Long?) {
        _selectedTaskId.value = taskId
    }

    fun pauseTask(taskId: Long) = engine.pause(taskId)
    fun resumeTask(taskId: Long) = engine.startOrResume(taskId)
    fun pauseAll() = engine.pauseAll()
    fun resumeAll() = engine.resumeAll()
    fun deleteTask(task: DownloadEntity, deleteFile: Boolean) {
        if (_selectedTaskId.value == task.id) _selectedTaskId.value = null
        engine.deleteTask(task, deleteFile)
    }

    fun clearCompleted() {
        viewModelScope.launch { repository.clearCompleted() }
    }

    fun addBookmark(title: String, url: String) {
        val str = stringsForLanguage(settings.value.language)
        viewModelScope.launch {
            repository.addBookmark(title.ifBlank { url }, url)
            _snackbarMessage.value = str.msgBookmarkSaved
        }
    }

    fun deleteBookmark(id: Long) {
        viewModelScope.launch { repository.deleteBookmark(id) }
    }

    fun recordBrowserHistory(url: String, title: String) {
        viewModelScope.launch {
            repository.recordBrowserVisit(url = url, title = title)
        }
    }

    fun deleteHistoryEntry(id: Long) {
        viewModelScope.launch { repository.deleteHistoryEntry(id) }
    }

    fun clearBrowserHistory() {
        val str = stringsForLanguage(settings.value.language)
        viewModelScope.launch {
            repository.clearBrowserHistory()
            _snackbarMessage.value = str.historyClearedMsg
        }
    }

    fun openReplaceLinkDialog(task: DownloadEntity) {
        _replaceLinkTargetTask.value = task
    }

    fun dismissReplaceLinkDialog() {
        _replaceLinkTargetTask.value = null
    }

    fun refreshTaskLink(taskId: Long) {
        val str = stringsForLanguage(settings.value.language)
        _snackbarMessage.value = str.msgRefreshingLink
        viewModelScope.launch {
            when (val outcome = engine.refreshTaskLink(taskId)) {
                is RefreshLinkOutcome.RefreshedAndResumed -> {
                    _snackbarMessage.value = str.msgLinkRefreshedResumed
                }
                is RefreshLinkOutcome.NeedsReplace -> {
                    val task = repository.getDownload(taskId)?.task
                    if (task != null) {
                        _replaceLinkTargetTask.value = task
                    }
                    _snackbarMessage.value = str.msgLinkRefreshNeedManual
                }
            }
        }
    }

    fun confirmReplaceLink(taskId: Long, newUrl: String, keepProgress: Boolean) {
        val str = stringsForLanguage(settings.value.language)
        viewModelScope.launch {
            val result = engine.replaceTaskLink(
                taskId = taskId,
                newUrl = newUrl,
                keepProgressIfCompatible = keepProgress
            )
            if (result.isSuccess) {
                _replaceLinkTargetTask.value = null
                _snackbarMessage.value = str.msgLinkReplacedResumed
            } else {
                _snackbarMessage.value = result.exceptionOrNull()?.localizedMessage ?: str.msgLinkReplaceFailed
            }
        }
    }

    fun startBrowserRecaptureForTask(task: DownloadEntity) {
        val targetUrl = task.sourcePageUrl?.takeIf { it.isNotBlank() }
            ?: task.referer?.takeIf { it.isNotBlank() }
            ?: return
        _replaceLinkTargetTask.value = null
        _selectedTaskId.value = null
        _browserRecaptureTask.value = task
        _pendingBrowserUrl.value = targetUrl
    }

    fun cancelBrowserRecapture() {
        _browserRecaptureTask.value = null
    }

    fun completeBrowserRecaptureWithMedia(item: DetectedMediaItem) {
        val targetTask = _browserRecaptureTask.value ?: return
        val str = stringsForLanguage(settings.value.language)
        _browserRecaptureTask.value = null
        viewModelScope.launch {
            val result = engine.replaceTaskLink(
                taskId = targetTask.id,
                newUrl = item.url,
                keepProgressIfCompatible = true,
                userAgent = item.userAgent,
                referer = item.referer,
                cookie = item.cookie,
                secondaryAudioUrl = item.companionAudioUrl,
                extractAudioOnly = item.extractAudioFromVideo,
                mimeType = item.mimeType,
                sourcePageUrl = item.sourcePageUrl,
                customHeadersJson = item.customHeadersJson
            )
            _snackbarMessage.value = if (result.isSuccess) {
                str.msgLinkReplacedResumed
            } else {
                result.exceptionOrNull()?.localizedMessage ?: str.msgLinkReplaceFailed
            }
        }
    }

    fun renameTask(taskId: Long, newName: String) {
        val str = stringsForLanguage(settings.value.language)
        viewModelScope.launch {
            val result = engine.renameTask(taskId, newName)
            result.onSuccess { renamed ->
                _snackbarMessage.value = "${str.msgFileRenamed} $renamed"
            }.onFailure { err ->
                _snackbarMessage.value = err.localizedMessage ?: str.msgRenameFailed
            }
        }
    }

    fun setDefaultThreads(threads: Int) {
        viewModelScope.launch { settingsRepository.setDefaultThreads(threads) }
    }

    fun setMaxConcurrentDownloads(count: Int) {
        viewModelScope.launch { settingsRepository.setMaxConcurrentDownloads(count) }
    }

    fun setSpeedLimitBytesPerSec(bytesPerSec: Long) {
        viewModelScope.launch { settingsRepository.setSpeedLimitBytesPerSec(bytesPerSec) }
    }

    fun setAutoCatchClipboard(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setAutoCatchClipboard(enabled) }
    }

    fun setAutoSniffBrowserMedia(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setAutoSniffBrowserMedia(enabled) }
    }

    fun setAdBlockEnabled(enabled: Boolean) {
        val str = stringsForLanguage(settings.value.language)
        viewModelScope.launch {
            settingsRepository.setAdBlockEnabled(enabled)
            _snackbarMessage.value = if (enabled) str.adBlockEnabledMsg else str.adBlockDisabledMsg
        }
    }

    fun setWifiOnly(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setWifiOnly(enabled) }
    }

    fun setThemeMode(mode: ThemeMode) {
        viewModelScope.launch { settingsRepository.setThemeMode(mode) }
    }

    fun setLanguage(language: AppLanguage) {
        viewModelScope.launch { settingsRepository.setLanguage(language) }
    }

    fun setDownloadFolderMode(mode: com.example.data.preferences.DownloadFolderMode) {
        val str = stringsForLanguage(settings.value.language)
        viewModelScope.launch {
            settingsRepository.setDownloadFolderMode(mode)
            val label = when (mode) {
                com.example.data.preferences.DownloadFolderMode.DOWNLOAD_SUBFOLDER -> str.storageModeSubfolder
                com.example.data.preferences.DownloadFolderMode.DOWNLOADS_ROOT -> str.storageModeDownloadsRoot
                com.example.data.preferences.DownloadFolderMode.CUSTOM_TREE ->
                    settings.value.customFolderDisplayName ?: str.storageModeCustom
            }
            _snackbarMessage.value = "${str.msgStorageUpdated} $label"
        }
    }

    fun setCustomDownloadFolder(uriString: String, displayName: String) {
        val str = stringsForLanguage(settings.value.language)
        viewModelScope.launch {
            settingsRepository.setCustomDownloadFolder(uriString, displayName)
            _snackbarMessage.value = "${str.msgStorageUpdated} $displayName"
        }
    }

    fun showMessage(message: String) {
        _snackbarMessage.value = message
    }

    fun checkForAppUpdate() {
        val str = stringsForLanguage(settings.value.language)
        if (_updateState.value is UpdateState.Checking || _updateState.value is UpdateState.Downloading) return
        updateJob?.cancel()
        _updateState.value = UpdateState.Checking
        updateJob = viewModelScope.launch {
            val result = appUpdater.checkLatestRelease(BuildConfig.VERSION_NAME)
            _updateState.value = result
            if (result is UpdateState.UpToDate) {
                _snackbarMessage.value = "${str.upToDateMsg} (v${result.currentVersion})"
            }
        }
    }

    fun downloadAppUpdate(info: AppUpdateInfo) {
        updateJob?.cancel()
        _updateState.value = UpdateState.Downloading(info, 0L, info.apkSizeBytes)
        updateJob = viewModelScope.launch {
            val result = appUpdater.downloadApk(
                context = app,
                info = info,
                onProgress = { downloaded, total ->
                    _updateState.value = UpdateState.Downloading(info, downloaded, total)
                }
            )
            result.onSuccess { apkFile ->
                _updateState.value = UpdateState.ReadyToInstall(info, apkFile)
                installUpdateApk(apkFile)
            }.onFailure { err ->
                val str = stringsForLanguage(settings.value.language)
                _updateState.value = UpdateState.Error("${str.updateErrorPrefix} ${err.localizedMessage ?: "Error"}")
            }
        }
    }

    fun installUpdateApk(apkFile: File) {
        val str = stringsForLanguage(settings.value.language)
        when (AppUpdater.launchApkInstaller(app, apkFile)) {
            InstallLaunchResult.LAUNCHED -> Unit
            InstallLaunchResult.PERMISSION_REQUIRED -> {
                _snackbarMessage.value = str.installPermissionNeededMsg
            }
            InstallLaunchResult.FAILED -> {
                _snackbarMessage.value = "${str.updateErrorPrefix} APK"
            }
        }
    }

    fun dismissUpdateDialog() {
        if (_updateState.value is UpdateState.Downloading) {
            updateJob?.cancel()
        }
        _updateState.value = UpdateState.Idle
    }
}
