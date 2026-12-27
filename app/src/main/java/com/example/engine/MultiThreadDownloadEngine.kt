package com.example.engine

import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.core.content.ContextCompat
import com.example.data.local.DownloadEntity
import com.example.data.local.DownloadSegmentEntity
import com.example.data.model.DownloadStatus
import com.example.data.model.FileCategory
import com.example.data.preferences.SettingsRepository
import com.example.data.repository.DownloadRepository
import com.example.service.DownloadForegroundService
import com.example.util.FileOpener
import com.example.util.Formatters
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.net.URL
import java.nio.ByteBuffer
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicLongArray
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

data class LiveTaskTelemetry(
    val taskId: Long,
    val speedBytesPerSec: Long,
    val downloadedBytes: Long,
    val segmentDownloaded: List<Long>
)

sealed interface EngineEvent {
    data class DownloadCompleted(val taskId: Long, val fileName: String) : EngineEvent
    data class DownloadFailed(val taskId: Long, val fileName: String, val reason: String) : EngineEvent
}

sealed interface RefreshLinkOutcome {
    data class RefreshedAndResumed(val preservedProgress: Boolean) : RefreshLinkOutcome
    data class NeedsReplace(val reason: String, val sourcePageUrl: String?) : RefreshLinkOutcome
}

private class HttpForbiddenException(val code: Int, message: String) : IllegalStateException(message)
private class DetectedHlsPlaylistException(val resolvedUrl: String) : IllegalStateException("Detected HLS playlist")

class MultiThreadDownloadEngine(
    private val context: Context,
    private val repository: DownloadRepository,
    private val settingsRepository: SettingsRepository
) {
    companion object {
        fun isFullFileResponse(
            httpCode: Int,
            useQueryRange: Boolean,
            contentLength: Long,
            knownTotalBytes: Long,
            requestedChunkSize: Long
        ): Boolean {
            if (httpCode != 200) return false
            if (!useQueryRange) return true
            // googlevideo.com normally returns HTTP 200 (not 206) for &range=start-end chunk requests.
            // Only treat it as a full-file response if the server clearly ignored &range=.
            return knownTotalBytes > 0L && contentLength >= knownTotalBytes && knownTotalBytes > requestedChunkSize
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val client: OkHttpClient = OkHttpClient.Builder()
        .followRedirects(true)
        .followSslRedirects(true)
        .connectTimeout(25, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    private val linkProbe = LinkProbe(client)

    private val activeJobs = ConcurrentHashMap<Long, Job>()
    private val liveTelemetryMap = ConcurrentHashMap<Long, LiveTaskTelemetry>()

    private val _liveTelemetry = MutableStateFlow<Map<Long, LiveTaskTelemetry>>(emptyMap())
    val liveTelemetry: StateFlow<Map<Long, LiveTaskTelemetry>> = _liveTelemetry.asStateFlow()

    private val _totalSpeed = MutableStateFlow(0L)
    val totalSpeed: StateFlow<Long> = _totalSpeed.asStateFlow()

    private val _events = MutableSharedFlow<EngineEvent>(extraBufferCapacity = 16)
    val events: SharedFlow<EngineEvent> = _events.asSharedFlow()

    init {
        scope.launch {
            val stale = repository.getDownloadsByStatuses(
                listOf(DownloadStatus.DOWNLOADING, DownloadStatus.CONNECTING)
            )
            stale.forEach {
                repository.updateStatus(it.id, DownloadStatus.PAUSED, 0L, null)
            }
        }
    }

    suspend fun probeUrl(
        url: String,
        userAgent: String? = null,
        referer: String? = null,
        cookie: String? = null,
        suggestedFileName: String? = null,
        suggestedMimeType: String? = null
    ): ProbeResult = linkProbe.probe(url, userAgent, referer, cookie, suggestedFileName, suggestedMimeType)

    suspend fun expandHlsVariants(hlsItem: DetectedMediaItem): List<DetectedMediaItem> =
        MediaExtractor.expandHlsMasterPlaylist(client, hlsItem)

    suspend fun expandDashVariants(dashItem: DetectedMediaItem): List<DetectedMediaItem> =
        MediaExtractor.expandDashManifest(client, dashItem)

    suspend fun probeMediaMetadata(item: DetectedMediaItem): DetectedMediaItem =
        MediaExtractor.probeMediaMetadata(client, item)

    suspend fun extractYouTubeStreams(url: String, fallbackTitle: String = ""): List<DetectedMediaItem> =
        YouTubeExtractor.extractStreams(client, url, fallbackTitle)

    fun enqueueAndStart(
        url: String,
        fileName: String,
        mimeType: String,
        totalBytes: Long,
        supportsRanges: Boolean,
        threadCount: Int,
        etag: String? = null,
        userAgent: String? = null,
        referer: String? = null,
        cookie: String? = null,
        extractAudioOnly: Boolean = false,
        secondaryAudioUrl: String? = null,
        sourcePageUrl: String? = null
    ) {
        scope.launch {
            val uniqueFile = Formatters.ensureUniqueFile(repository.getDownloadsDirectory(), fileName)
            val category = if (extractAudioOnly) {
                FileCategory.AUDIO
            } else {
                FileCategory.fromFileNameAndMime(uniqueFile.name, mimeType)
            }
            val needsPostProcess = extractAudioOnly || !secondaryAudioUrl.isNullOrBlank()
            val entity = DownloadEntity(
                url = url.trim(),
                fileName = uniqueFile.name,
                mimeType = mimeType.ifBlank { if (extractAudioOnly) "audio/mp4" else "application/octet-stream" },
                category = category,
                localFilePath = uniqueFile.absolutePath,
                // When extracting audio or muxing separate video+audio, always probe the actual source stream size
                totalBytes = if (needsPostProcess) -1L else totalBytes,
                downloadedBytes = 0L,
                threadCount = threadCount.coerceIn(1, 16),
                supportsRanges = supportsRanges,
                status = DownloadStatus.QUEUED,
                etag = etag,
                userAgent = userAgent,
                referer = referer,
                cookie = cookie,
                extractAudioOnly = extractAudioOnly,
                secondaryAudioUrl = secondaryAudioUrl,
                sourcePageUrl = sourcePageUrl
            )
            repository.insertDownload(entity)
            scheduleQueue()
        }
    }

    fun startOrResume(taskId: Long) {
        scope.launch {
            val existing = repository.getDownload(taskId) ?: return@launch
            if (existing.task.status == DownloadStatus.COMPLETED) return@launch
            if (activeJobs.containsKey(taskId)) return@launch
            repository.updateStatus(taskId, DownloadStatus.QUEUED, 0L, null)
            scheduleQueue()
        }
    }

    fun pause(taskId: Long) {
        scope.launch {
            val job = activeJobs.remove(taskId)
            job?.cancel()
            liveTelemetryMap.remove(taskId)
            publishTelemetry()
            repository.updateStatus(taskId, DownloadStatus.PAUSED, 0L, null)
            scheduleQueue()
        }
    }

    fun pauseAll() {
        scope.launch {
            val ids = activeJobs.keys.toList()
            ids.forEach { id ->
                activeJobs.remove(id)?.cancel()
                liveTelemetryMap.remove(id)
                repository.updateStatus(id, DownloadStatus.PAUSED, 0L, null)
            }
            val queued = repository.getDownloadsByStatuses(listOf(DownloadStatus.QUEUED))
            queued.forEach { repository.updateStatus(it.id, DownloadStatus.PAUSED, 0L, null) }
            publishTelemetry()
            stopForegroundServiceIfIdle()
        }
    }

    fun resumeAll() {
        scope.launch {
            val paused = repository.getDownloadsByStatuses(listOf(DownloadStatus.PAUSED, DownloadStatus.FAILED))
            paused.forEach { repository.updateStatus(it.id, DownloadStatus.QUEUED, 0L, null) }
            scheduleQueue()
        }
    }

    fun deleteTask(task: DownloadEntity, deleteFile: Boolean) {
        scope.launch {
            activeJobs.remove(task.id)?.cancel()
            liveTelemetryMap.remove(task.id)
            publishTelemetry()
            repository.deleteDownload(task, deleteFile)
            scheduleQueue()
        }
    }

    suspend fun refreshTaskLink(taskId: Long): RefreshLinkOutcome {
        activeJobs.remove(taskId)?.cancel()
        liveTelemetryMap.remove(taskId)
        publishTelemetry()

        val withSegments = repository.getDownload(taskId)
            ?: return RefreshLinkOutcome.NeedsReplace("Không tìm thấy tác vụ", null)
        val task = withSegments.task

        val isYt = listOfNotNull(task.sourcePageUrl, task.referer, task.url)
            .any { YouTubeExtractor.extractVideoId(it) != null }
        if (isYt) {
            val refreshed = refreshYouTubeTaskOn403(task, allowSameUrl = true, keepCompatibleSegments = true)
            if (refreshed.first) {
                repository.updateStatus(taskId, DownloadStatus.QUEUED, 0L, null)
                scheduleQueue()
                return RefreshLinkOutcome.RefreshedAndResumed(refreshed.second)
            }
            return RefreshLinkOutcome.NeedsReplace(
                reason = "Không thể tự lấy lại luồng YouTube mới",
                sourcePageUrl = task.sourcePageUrl ?: task.referer
            )
        }

        val probe = linkProbe.probe(
            url = task.url,
            userAgent = task.userAgent,
            referer = task.referer,
            cookie = task.cookie,
            suggestedFileName = task.fileName,
            suggestedMimeType = task.mimeType
        )
        if (probe.isSuccess) {
            val canKeep = canPreservePartialProgress(
                task = task,
                existingSegments = withSegments.segments,
                newTotalBytes = probe.contentLength,
                newSupportsRanges = probe.supportsRanges,
                newEtag = probe.etag
            )
            if (canKeep) {
                repository.updateDownload(
                    task.copy(
                        url = probe.resolvedUrl,
                        userAgent = task.userAgent,
                        referer = task.referer,
                        cookie = task.cookie,
                        errorMessage = null,
                        status = DownloadStatus.QUEUED,
                        speedBytesPerSec = 0L
                    )
                )
            } else {
                cleanupPartialTaskFiles(task)
                repository.replaceSegments(taskId, emptyList())
                repository.updateDownload(
                    task.copy(
                        url = probe.resolvedUrl,
                        totalBytes = if (probe.contentLength > 0L) probe.contentLength else task.totalBytes,
                        supportsRanges = probe.supportsRanges,
                        etag = probe.etag ?: task.etag,
                        downloadedBytes = 0L,
                        errorMessage = null,
                        status = DownloadStatus.QUEUED,
                        speedBytesPerSec = 0L
                    )
                )
            }
            scheduleQueue()
            return RefreshLinkOutcome.RefreshedAndResumed(canKeep)
        }

        return RefreshLinkOutcome.NeedsReplace(
            reason = probe.errorMessage ?: "Liên kết đã hết hạn hoặc bị từ chối",
            sourcePageUrl = task.sourcePageUrl ?: task.referer
        )
    }

    suspend fun replaceTaskLink(
        taskId: Long,
        newUrl: String,
        keepProgressIfCompatible: Boolean = true,
        userAgent: String? = null,
        referer: String? = null,
        cookie: String? = null,
        secondaryAudioUrl: String? = null,
        extractAudioOnly: Boolean? = null,
        mimeType: String? = null,
        sourcePageUrl: String? = null
    ): Result<Boolean> {
        val cleanUrl = newUrl.trim()
        if (!cleanUrl.startsWith("http://", true) && !cleanUrl.startsWith("https://", true)) {
            return Result.failure(IllegalArgumentException("Liên kết không hợp lệ"))
        }

        activeJobs.remove(taskId)?.cancel()
        liveTelemetryMap.remove(taskId)
        publishTelemetry()

        val withSegments = repository.getDownload(taskId)
            ?: return Result.failure(IllegalStateException("Không tìm thấy tác vụ"))
        val task = withSegments.task

        // If the user pasted a YouTube webpage URL as replacement, auto-extract its streams
        if (YouTubeExtractor.extractVideoId(cleanUrl) != null) {
            val ytTask = task.copy(sourcePageUrl = cleanUrl)
            val refreshed = refreshYouTubeTaskOn403(ytTask, allowSameUrl = true, keepCompatibleSegments = keepProgressIfCompatible)
            if (!refreshed.first) {
                return Result.failure(IllegalStateException("Không trích xuất được luồng từ liên kết YouTube mới"))
            }
            repository.updateStatus(taskId, DownloadStatus.QUEUED, 0L, null)
            scheduleQueue()
            return Result.success(refreshed.second)
        }

        val isHls = isHlsTask(cleanUrl, mimeType.orEmpty())
        val effUa = userAgent ?: task.userAgent
        val effRef = referer ?: task.referer
        val effCookie = cookie ?: task.cookie
        val effExtractAudio = extractAudioOnly ?: task.extractAudioOnly
        val effSecondaryAudio = secondaryAudioUrl
        val effSourcePage = sourcePageUrl ?: task.sourcePageUrl

        if (isHls || effExtractAudio || !effSecondaryAudio.isNullOrBlank()) {
            cleanupPartialTaskFiles(task)
            repository.replaceSegments(taskId, emptyList())
            repository.updateDownload(
                task.copy(
                    url = cleanUrl,
                    mimeType = mimeType ?: task.mimeType,
                    totalBytes = -1L,
                    downloadedBytes = 0L,
                    supportsRanges = true,
                    userAgent = effUa,
                    referer = effRef,
                    cookie = effCookie,
                    extractAudioOnly = effExtractAudio,
                    secondaryAudioUrl = effSecondaryAudio,
                    sourcePageUrl = effSourcePage,
                    errorMessage = null,
                    status = DownloadStatus.QUEUED,
                    speedBytesPerSec = 0L
                )
            )
            scheduleQueue()
            return Result.success(false)
        }

        val probe = linkProbe.probe(
            url = cleanUrl,
            userAgent = effUa,
            referer = effRef,
            cookie = effCookie,
            suggestedFileName = task.fileName,
            suggestedMimeType = mimeType ?: task.mimeType
        )
        val resolvedUrl = if (probe.isSuccess) probe.resolvedUrl else cleanUrl
        val canKeep = keepProgressIfCompatible && probe.isSuccess && canPreservePartialProgress(
            task = task,
            existingSegments = withSegments.segments,
            newTotalBytes = probe.contentLength,
            newSupportsRanges = probe.supportsRanges,
            newEtag = probe.etag
        )

        if (canKeep) {
            repository.updateDownload(
                task.copy(
                    url = resolvedUrl,
                    userAgent = effUa,
                    referer = effRef,
                    cookie = effCookie,
                    secondaryAudioUrl = null,
                    sourcePageUrl = effSourcePage,
                    errorMessage = null,
                    status = DownloadStatus.QUEUED,
                    speedBytesPerSec = 0L
                )
            )
        } else {
            cleanupPartialTaskFiles(task)
            repository.replaceSegments(taskId, emptyList())
            repository.updateDownload(
                task.copy(
                    url = resolvedUrl,
                    mimeType = if (probe.isSuccess && probe.mimeType.isNotBlank()) probe.mimeType else (mimeType ?: task.mimeType),
                    totalBytes = if (probe.isSuccess && probe.contentLength > 0L) probe.contentLength else -1L,
                    downloadedBytes = 0L,
                    supportsRanges = if (probe.isSuccess) probe.supportsRanges else false,
                    etag = if (probe.isSuccess) probe.etag else null,
                    userAgent = effUa,
                    referer = effRef,
                    cookie = effCookie,
                    extractAudioOnly = false,
                    secondaryAudioUrl = null,
                    sourcePageUrl = effSourcePage,
                    errorMessage = null,
                    status = DownloadStatus.QUEUED,
                    speedBytesPerSec = 0L
                )
            )
        }
        scheduleQueue()
        return Result.success(canKeep)
    }

    private fun canPreservePartialProgress(
        task: DownloadEntity,
        existingSegments: List<DownloadSegmentEntity>,
        newTotalBytes: Long,
        newSupportsRanges: Boolean,
        newEtag: String?
    ): Boolean {
        if (task.downloadedBytes <= 0L || existingSegments.isEmpty()) return false
        if (task.extractAudioOnly || !task.secondaryAudioUrl.isNullOrBlank()) return false
        if (!newSupportsRanges || newTotalBytes <= 0L || newTotalBytes != task.totalBytes) return false
        if (!task.etag.isNullOrBlank() && !newEtag.isNullOrBlank() && task.etag != newEtag) return false
        val targetFile = File(task.localFilePath)
        return targetFile.exists() && targetFile.length() == task.totalBytes
    }

    private fun cleanupPartialTaskFiles(task: DownloadEntity) {
        runCatching { File(task.localFilePath).delete() }
        val parent = File(task.localFilePath).parentFile
        val baseName = File(task.localFilePath).name
        runCatching { File(parent, "$baseName.src_tmp").delete() }
        runCatching { File(parent, "$baseName.aud_tmp").delete() }
    }

    private suspend fun scheduleQueue() {
        val settings = settingsRepository.settingsFlow.first()
        val maxConcurrent = settings.maxConcurrentDownloads.coerceIn(1, 5)
        if (activeJobs.size >= maxConcurrent) {
            ensureForegroundServiceRunning()
            return
        }

        val queuedTasks = repository.getDownloadsByStatuses(listOf(DownloadStatus.QUEUED))
        for (task in queuedTasks) {
            if (activeJobs.size >= maxConcurrent) break
            if (!activeJobs.containsKey(task.id)) {
                launchDownloadJob(task.id, settings.wifiOnly)
            }
        }
        if (activeJobs.isNotEmpty()) {
            ensureForegroundServiceRunning()
        } else {
            stopForegroundServiceIfIdle()
        }
    }

    private fun launchDownloadJob(taskId: Long, wifiOnly: Boolean) {
        val job = scope.launch {
            try {
                executeDownload(taskId, wifiOnly)
            } catch (_: CancellationException) {
                // Paused or canceled cleanly
            } catch (ex: Exception) {
                val item = repository.getDownload(taskId)
                repository.updateStatus(
                    taskId = taskId,
                    status = DownloadStatus.FAILED,
                    speed = 0L,
                    error = ex.localizedMessage ?: "Lỗi tải xuống không xác định"
                )
                item?.let {
                    _events.tryEmit(
                        EngineEvent.DownloadFailed(
                            taskId,
                            it.task.fileName,
                            ex.localizedMessage ?: "Lỗi kết nối"
                        )
                    )
                }
            } finally {
                activeJobs.remove(taskId)
                liveTelemetryMap.remove(taskId)
                publishTelemetry()
                scheduleQueue()
            }
        }
        activeJobs[taskId] = job
    }

    private suspend fun executeDownload(
        taskId: Long,
        wifiOnly: Boolean,
        failedClients: MutableSet<String> = mutableSetOf(),
        retryCount: Int = 0
    ) {
        val snapshot = repository.getDownload(taskId)?.task
        try {
            executeDownloadInternal(taskId, wifiOnly)
        } catch (ex: HttpForbiddenException) {
            val currentTask = repository.getDownload(taskId)?.task ?: snapshot
            val maxRetries = 3
            if (retryCount < maxRetries && currentTask != null) {
                MediaExtractor.extractGoogleVideoClient(currentTask.url)?.let { failedClients.add(it) }
                currentTask.secondaryAudioUrl?.let { sec ->
                    MediaExtractor.extractGoogleVideoClient(sec)?.let { failedClients.add(it) }
                }
                val isYouTube = listOfNotNull(currentTask.sourcePageUrl, currentTask.referer, currentTask.url)
                    .any { YouTubeExtractor.extractVideoId(it) != null }
                if (isYouTube && refreshYouTubeTaskOn403(
                        task = currentTask,
                        excludedClients = failedClients.toSet()
                    ).first
                ) {
                    executeDownload(
                        taskId = taskId,
                        wifiOnly = wifiOnly,
                        failedClients = failedClients,
                        retryCount = retryCount + 1
                    )
                    return
                }
            }
            throw ex
        }
    }

    private suspend fun refreshYouTubeTaskOn403(
        task: DownloadEntity,
        allowSameUrl: Boolean = false,
        keepCompatibleSegments: Boolean = false,
        excludedClients: Set<String> = emptySet()
    ): Pair<Boolean, Boolean> {
        val ytPageUrl = listOfNotNull(task.sourcePageUrl, task.referer, task.url)
            .firstOrNull { YouTubeExtractor.extractVideoId(it) != null } ?: return false to false

        val freshStreams = YouTubeExtractor.extractStreams(
            client = client,
            pageUrl = ytPageUrl,
            fallbackTitle = task.fileName.substringBeforeLast('.'),
            excludedClients = excludedClients
        )
        if (freshStreams.isEmpty()) return false to false

        val wantsAudio = task.extractAudioOnly || task.category == FileCategory.AUDIO
        val chosen = if (wantsAudio) {
            freshStreams.firstOrNull { it.isAudioOnly && !it.extractAudioFromVideo && (allowSameUrl || it.url != task.url) }
                ?: freshStreams.firstOrNull { it.isAudioOnly && (allowSameUrl || it.url != task.url) }
                ?: freshStreams.firstOrNull { !it.isAudioOnly }?.copy(extractAudioFromVideo = true)
        } else {
            val targetHeight = Regex("(\\d{3,4})p").find(task.fileName)?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 720
            val videoCandidates = freshStreams.filter { !it.isAudioOnly && (allowSameUrl || it.url != task.url) }
                .ifEmpty { freshStreams.filter { !it.isAudioOnly } }
            videoCandidates.minByOrNull { kotlin.math.abs(it.resolutionHeight - targetHeight) }
        } ?: return false to false

        val isGoogleVideo = MediaExtractor.isGoogleVideoPlaybackUrl(chosen.url)
        val needsPostProcess = chosen.extractAudioFromVideo || !chosen.companionAudioUrl.isNullOrBlank()
        val existingSegments = if (keepCompatibleSegments) repository.getSegments(task.id) else emptyList()
        val canKeep = keepCompatibleSegments &&
            !needsPostProcess &&
            !chosen.isHls &&
            (!isGoogleVideo || existingSegments.size <= 1) &&
            canPreservePartialProgress(
                task = task,
                existingSegments = existingSegments,
                newTotalBytes = chosen.contentLength,
                newSupportsRanges = !isGoogleVideo,
                newEtag = null
            )

        val updated = if (canKeep) {
            task.copy(
                url = chosen.url,
                mimeType = chosen.mimeType,
                supportsRanges = if (isGoogleVideo) false else task.supportsRanges,
                userAgent = chosen.userAgent,
                referer = chosen.referer,
                cookie = chosen.cookie,
                sourcePageUrl = ytPageUrl,
                errorMessage = null
            )
        } else {
            repository.replaceSegments(task.id, emptyList())
            cleanupPartialTaskFiles(task)
            task.copy(
                url = chosen.url,
                mimeType = chosen.mimeType,
                totalBytes = if (needsPostProcess || chosen.isHls) -1L else chosen.contentLength,
                downloadedBytes = 0L,
                supportsRanges = !isGoogleVideo,
                userAgent = chosen.userAgent,
                referer = chosen.referer,
                cookie = chosen.cookie,
                extractAudioOnly = chosen.extractAudioFromVideo,
                secondaryAudioUrl = chosen.companionAudioUrl,
                sourcePageUrl = ytPageUrl,
                errorMessage = null
            )
        }
        repository.updateDownload(updated)
        return true to canKeep
    }

    private suspend fun executeDownloadInternal(taskId: Long, wifiOnly: Boolean) {
        if (wifiOnly && !isUnmeteredOrWifi()) {
            repository.updateStatus(
                taskId,
                DownloadStatus.PAUSED,
                0L,
                "Đang bật chế độ Chỉ tải qua Wi-Fi"
            )
            return
        }

        repository.updateStatus(taskId, DownloadStatus.CONNECTING, 0L, null)
        var withSegments = repository.getDownload(taskId) ?: return
        var task = withSegments.task

        val isHls = isHlsTask(task.url, task.mimeType)

        if (isHls) {
            executeHlsDownload(task)
            return
        }

        if (task.totalBytes <= 0L) {
            val probe = linkProbe.probe(
                url = task.url,
                userAgent = task.userAgent,
                referer = task.referer,
                cookie = task.cookie,
                suggestedFileName = task.fileName,
                suggestedMimeType = task.mimeType
            )
            if (!probe.isSuccess) {
                val err = probe.errorMessage ?: "Không thể kết nối máy chủ"
                if (err.contains("403") || err.contains("401")) {
                    throw HttpForbiddenException(403, err)
                }
                throw IllegalStateException(err)
            }
            repository.updateMetadata(
                taskId = taskId,
                totalBytes = probe.contentLength,
                supportsRanges = probe.supportsRanges,
                fileName = task.fileName,
                mimeType = if (task.extractAudioOnly) task.mimeType else probe.mimeType,
                etag = probe.etag
            )
            withSegments = repository.getDownload(taskId) ?: return
            task = withSegments.task

            // If probing revealed this extensionless URL is actually an HLS playlist, switch to HLS downloader
            if (isHlsTask(task.url, task.mimeType)) {
                executeHlsDownload(task)
                return
            }
        }

        val targetFile = File(task.localFilePath)
        targetFile.parentFile?.mkdirs()
        val needsTempSource = task.extractAudioOnly || !task.secondaryAudioUrl.isNullOrBlank()
        val downloadTargetFile = if (needsTempSource) {
            File(targetFile.parentFile, "${targetFile.name}.src_tmp")
        } else {
            targetFile
        }

        val isGoogleVideo = MediaExtractor.isGoogleVideoPlaybackUrl(task.url)
        var segments = withSegments.segments.sortedBy { it.segmentIndex }
        val minChunkSize = 64L * 1024L
        val hostMaxThreads = if (isGoogleVideo) 1 else task.threadCount
        val effectiveThreads = if (!isGoogleVideo && task.supportsRanges && task.totalBytes >= 256L * 1024L) {
            val maxBySize = (task.totalBytes / minChunkSize).toInt().coerceAtLeast(1)
            hostMaxThreads.coerceIn(1, minOf(16, maxBySize))
        } else {
            1
        }

        // Collapse legacy multi-segment googlevideo.com tasks (e.g. 3 threads stored in Room)
        // into a single sequential connection to avoid concurrent-range HTTP 403 rejections.
        if (isGoogleVideo && segments.size > 1) {
            runCatching {
                if (downloadTargetFile.exists()) downloadTargetFile.delete()
            }
            segments = buildSegments(taskId, task.totalBytes, 1)
            repository.replaceSegments(taskId, segments)
            segments = repository.getSegments(taskId).sortedBy { it.segmentIndex }
            repository.updateMetadata(
                taskId = taskId,
                totalBytes = task.totalBytes,
                supportsRanges = false,
                fileName = task.fileName,
                mimeType = task.mimeType,
                etag = task.etag
            )
            repository.updateProgress(taskId, 0L, 0L)
            task = task.copy(supportsRanges = false, downloadedBytes = 0L)
        } else if (segments.isEmpty()) {
            segments = buildSegments(taskId, task.totalBytes, effectiveThreads)
            repository.replaceSegments(taskId, segments)
            segments = repository.getSegments(taskId).sortedBy { it.segmentIndex }
        }

        if (!isGoogleVideo && task.totalBytes > 0L) {
            RandomAccessFile(downloadTargetFile, "rw").use { raf ->
                if (raf.length() != task.totalBytes) {
                    raf.setLength(task.totalBytes)
                }
            }
        }

        repository.updateStatus(taskId, DownloadStatus.DOWNLOADING, 0L, null)

        val segmentProgress = AtomicLongArray(segments.size)
        segments.forEachIndexed { idx, seg -> segmentProgress.set(idx, seg.downloadedBytes) }

        val ua = task.userAgent?.takeIf { it.isNotBlank() } ?: LinkProbe.DEFAULT_USER_AGENT
        val canMultiThread = !isGoogleVideo && task.supportsRanges && task.totalBytes > 0L && segments.size > 1

        coroutineScope {
            val tickerJob = launch {
                var lastTotal = sumAtomic(segmentProgress)
                var lastTime = System.currentTimeMillis()
                while (isActive) {
                    delay(350L)
                    val now = System.currentTimeMillis()
                    val currentTotal = sumAtomic(segmentProgress)
                    val deltaBytes = (currentTotal - lastTotal).coerceAtLeast(0L)
                    val deltaMs = (now - lastTime).coerceAtLeast(1L)
                    val speed = (deltaBytes * 1000L) / deltaMs
                    lastTotal = currentTotal
                    lastTime = now

                    val segSnapshot = List(segments.size) { i -> segmentProgress.get(i) }
                    liveTelemetryMap[taskId] = LiveTaskTelemetry(
                        taskId = taskId,
                        speedBytesPerSec = speed,
                        downloadedBytes = currentTotal,
                        segmentDownloaded = segSnapshot
                    )
                    publishTelemetry()

                    repository.updateProgress(taskId, currentTotal, speed)
                    segments.forEachIndexed { i, seg ->
                        val dl = segmentProgress.get(i)
                        val done = seg.totalSegmentBytes > 0 && dl >= seg.totalSegmentBytes
                        repository.updateSegmentProgress(seg.id, dl, done)
                    }
                }
            }

            var hlsRedirectDetected: DetectedHlsPlaylistException? = null
            try {
                try {
                    if (canMultiThread) {
                        val segmentJobs = segments.mapIndexed { idx, seg ->
                            async(Dispatchers.IO) {
                                downloadSegmentRange(
                                    task = task,
                                    segment = seg,
                                    targetFile = downloadTargetFile,
                                    userAgent = ua,
                                    onBytesWritten = { newDownloaded ->
                                        segmentProgress.set(idx, newDownloaded)
                                    }
                                )
                            }
                        }
                        val allPartialSupported = segmentJobs.awaitAll().all { it }
                        if (!allPartialSupported) {
                            segments = buildSegments(taskId, task.totalBytes, 1)
                            repository.replaceSegments(taskId, segments)
                            segments = repository.getSegments(taskId)
                            segmentProgress.set(0, 0L)
                            downloadSingleStream(
                                task = task,
                                targetFile = downloadTargetFile,
                                userAgent = ua,
                                onBytesWritten = { written -> segmentProgress.set(0, written) }
                            )
                        }
                    } else {
                        val seg = segments.first()
                        if (!isGoogleVideo && task.supportsRanges && task.totalBytes > 0L) {
                            val ok = downloadSegmentRange(
                                task = task,
                                segment = seg,
                                targetFile = downloadTargetFile,
                                userAgent = ua,
                                onBytesWritten = { written -> segmentProgress.set(0, written) }
                            )
                            if (!ok) {
                                segmentProgress.set(0, 0L)
                                downloadSingleStream(
                                    task = task,
                                    targetFile = downloadTargetFile,
                                    userAgent = ua,
                                    onBytesWritten = { written -> segmentProgress.set(0, written) }
                                )
                            }
                        } else {
                            segmentProgress.set(0, 0L)
                            downloadSingleStream(
                                task = task,
                                targetFile = downloadTargetFile,
                                userAgent = ua,
                                onBytesWritten = { written -> segmentProgress.set(0, written) }
                            )
                        }
                    }
                } catch (hlsRedirect: DetectedHlsPlaylistException) {
                    hlsRedirectDetected = hlsRedirect
                }
            } finally {
                tickerJob.cancel()
                if (hlsRedirectDetected == null) {
                    val finalTotal = sumAtomic(segmentProgress)
                    segments.forEachIndexed { i, seg ->
                        if (i < segmentProgress.length()) {
                            val dl = segmentProgress.get(i)
                            val done = seg.totalSegmentBytes > 0 && dl >= seg.totalSegmentBytes
                            repository.updateSegmentProgress(seg.id, dl, done)
                        }
                    }
                    repository.updateProgress(taskId, finalTotal, 0L)
                }
            }

            hlsRedirectDetected?.let { hlsRedirect ->
                val hlsTask = task.copy(
                    url = hlsRedirect.resolvedUrl,
                    mimeType = "application/vnd.apple.mpegurl",
                    totalBytes = -1L
                )
                repository.replaceSegments(taskId, emptyList())
                repository.updateMetadata(
                    taskId = taskId,
                    totalBytes = -1L,
                    supportsRanges = true,
                    fileName = hlsTask.fileName,
                    mimeType = "application/vnd.apple.mpegurl",
                    etag = null
                )
                executeHlsDownload(hlsTask)
                return@coroutineScope
            }
        }

        if (task.extractAudioOnly) {
            val finalized = finalizeExtractedAudio(task, downloadTargetFile, targetFile)
            _events.tryEmit(EngineEvent.DownloadCompleted(taskId, finalized.name))
            return
        }

        if (!task.secondaryAudioUrl.isNullOrBlank()) {
            val finalized = finalizeMuxedVideoAndAudio(task, downloadTargetFile, targetFile, ua)
            _events.tryEmit(EngineEvent.DownloadCompleted(taskId, finalized.name))
            return
        }

        val actualLen = targetFile.length()
        if ((task.mimeType.startsWith("video/", true) || task.mimeType.startsWith("audio/", true)) && actualLen < 1024L) {
            throw IllegalStateException("Tệp tải về không hợp lệ hoặc quá nhỏ ($actualLen bytes)")
        }
        val finalSize = if (task.totalBytes > 0L && actualLen > 0L) actualLen else actualLen
        val publicUri = exportFinishedFile(
            localFile = targetFile,
            displayName = task.fileName,
            mimeType = task.mimeType
        )
        repository.markCompleted(taskId, finalSize, publicUri)
        _events.tryEmit(EngineEvent.DownloadCompleted(taskId, task.fileName))
    }

    private suspend fun exportFinishedFile(
        localFile: File,
        displayName: String,
        mimeType: String
    ): String? {
        val currentSettings = settingsRepository.settingsFlow.first()
        return FileOpener.exportDownloadedFile(
            context = context,
            localFile = localFile,
            displayName = displayName,
            mimeType = mimeType,
            folderMode = currentSettings.downloadFolderMode,
            customFolderUri = currentSettings.customFolderUri
        )
    }

    private fun isHlsTask(url: String, mimeType: String): Boolean {
        val lower = url.lowercase()
        val path = lower.substringBefore('?').substringBefore('#')
        return path.endsWith(".m3u8") ||
            lower.contains(".m3u8?") ||
            lower.contains("format=m3u8") ||
            lower.contains("type=hls") ||
            lower.contains("mpegurl") ||
            mimeType.contains("mpegurl", ignoreCase = true)
    }

    private fun parseHexBytes(raw: String): ByteArray {
        val hex = raw.removePrefix("0x").removePrefix("0X").padStart(32, '0').takeLast(32)
        val out = ByteArray(16)
        for (i in 0 until 16) {
            out[i] = hex.substring(i * 2, i * 2 + 2).toInt(16).toByte()
        }
        return out
    }

    private fun buildSequenceIv(sequence: Long): ByteArray {
        val buffer = ByteBuffer.allocate(16)
        buffer.putLong(0L)
        buffer.putLong(sequence)
        return buffer.array()
    }

    private fun decryptAes128(data: ByteArray, key: ByteArray, iv: ByteArray): ByteArray {
        if (data.isEmpty()) return data
        val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(iv))
        return cipher.doFinal(data)
    }

    /**
     * Multi-threaded HLS (.m3u8) segment downloader: resolves master -> media playlist (up to 2 hops),
     * uses progressive header fallback (no forced Origin), retries transient segment failures,
     * supports AES-128 decryption, smooth progress estimation, and separate HLS audio muxing.
     */
    private suspend fun executeHlsDownload(task: DownloadEntity) = coroutineScope {
        val ua = task.userAgent?.takeIf { it.isNotBlank() } ?: LinkProbe.DEFAULT_USER_AGENT
        val targetFile = File(task.localFilePath)
        targetFile.parentFile?.mkdirs()

        val writeFile = if (task.extractAudioOnly || !task.secondaryAudioUrl.isNullOrBlank()) {
            File(targetFile.parentFile, "${targetFile.name}.src_tmp")
        } else {
            targetFile
        }

        val discoveredAudioUrl = downloadHlsPlaylistToFile(
            taskId = task.id,
            playlistInputUrl = task.url,
            outputFile = writeFile,
            threadCount = task.threadCount,
            userAgent = ua,
            referer = task.referer,
            cookie = task.cookie,
            reportProgress = true,
            taskFileName = task.fileName
        )

        if (task.extractAudioOnly) {
            val finalized = finalizeExtractedAudio(task, writeFile, targetFile)
            _events.tryEmit(EngineEvent.DownloadCompleted(task.id, finalized.name))
            return@coroutineScope
        }

        val audioHlsOrDirect = task.secondaryAudioUrl?.takeIf { it.isNotBlank() } ?: discoveredAudioUrl
        if (!audioHlsOrDirect.isNullOrBlank()) {
            val tempAudioFile = File(targetFile.parentFile, "${targetFile.name}.aud_tmp")
            try {
                if (isHlsTask(audioHlsOrDirect, "")) {
                    downloadHlsPlaylistToFile(
                        taskId = task.id,
                        playlistInputUrl = audioHlsOrDirect,
                        outputFile = tempAudioFile,
                        threadCount = task.threadCount.coerceAtMost(6),
                        userAgent = ua,
                        referer = task.referer,
                        cookie = task.cookie,
                        reportProgress = false,
                        taskFileName = task.fileName
                    )
                } else {
                    downloadDirectUrlToFile(audioHlsOrDirect, tempAudioFile, ua, task.referer, task.cookie)
                }
                val muxed = MediaTrackMuxer.muxVideoAndAudio(
                    videoFile = writeFile,
                    audioFile = tempAudioFile,
                    outputFile = targetFile,
                    isWebm = false
                )
                if (!muxed && writeFile.exists() && writeFile.length() > 1024L) {
                    writeFile.copyTo(targetFile, overwrite = true)
                }
            } catch (_: Exception) {
                // Keep the downloaded video cleanly even if companion audio fails
                if (writeFile.exists() && writeFile.length() > 1024L) {
                    writeFile.copyTo(targetFile, overwrite = true)
                }
            } finally {
                runCatching { writeFile.delete() }
                runCatching { tempAudioFile.delete() }
            }
        }

        val finalSize = targetFile.length()
        if (finalSize < 1024L) {
            throw IllegalStateException("Tệp HLS tải về không hợp lệ hoặc quá nhỏ ($finalSize bytes)")
        }
        repository.updateMetadata(
            taskId = task.id,
            totalBytes = finalSize,
            supportsRanges = true,
            fileName = task.fileName,
            mimeType = "video/mp4",
            etag = null
        )
        val publicUri = exportFinishedFile(
            localFile = targetFile,
            displayName = task.fileName,
            mimeType = "video/mp4"
        )
        repository.markCompleted(task.id, finalSize, publicUri)
        _events.tryEmit(EngineEvent.DownloadCompleted(task.id, task.fileName))
    }

    private suspend fun downloadHlsPlaylistToFile(
        taskId: Long,
        playlistInputUrl: String,
        outputFile: File,
        threadCount: Int,
        userAgent: String,
        referer: String?,
        cookie: String?,
        reportProgress: Boolean,
        taskFileName: String
    ): String? = coroutineScope {
        var playlistUrl = playlistInputUrl
        var playlistText = MediaExtractor.executeWithHeaderFallback(
            client = client,
            url = playlistUrl,
            userAgent = userAgent,
            referer = referer,
            cookie = cookie,
            retryOnNonMediaBlock = true
        ).use { resp ->
            if (!resp.isSuccessful) throw IllegalStateException("Lỗi tải HLS HTTP ${resp.code}")
            playlistUrl = resp.request.url.toString()
            resp.body?.string().orEmpty()
        }
        if (!playlistText.contains("#EXTM3U")) {
            throw IllegalStateException("Máy chủ không trả về danh sách phát HLS hợp lệ")
        }

        var discoveredAudioUrl: String? = null
        var hops = 0
        while (playlistText.contains("#EXT-X-STREAM-INF") && hops < 2) {
            hops++
            val base = URL(playlistUrl)
            var bestBw = -1L
            var bestUrl: String? = null
            var pendingBw = 0L
            for (line in playlistText.lines().map { it.trim() }) {
                if (line.startsWith("#EXT-X-MEDIA:") && line.contains("TYPE=AUDIO", true)) {
                    val uri = Regex("URI=\"([^\"]+)\"").find(line)?.groupValues?.getOrNull(1)
                    if (!uri.isNullOrBlank() && (line.contains("DEFAULT=YES", true) || discoveredAudioUrl == null)) {
                        discoveredAudioUrl = runCatching { URL(base, uri).toString() }.getOrNull()
                    }
                } else if (line.startsWith("#EXT-X-STREAM-INF:")) {
                    pendingBw = Regex("(?:AVERAGE-)?BANDWIDTH=(\\d+)").find(line)?.groupValues?.getOrNull(1)?.toLongOrNull() ?: 0L
                } else if (line.isNotEmpty() && !line.startsWith("#")) {
                    if (pendingBw >= bestBw) {
                        bestBw = pendingBw
                        bestUrl = runCatching { URL(base, line).toString() }.getOrNull()
                    }
                }
            }
            if (bestUrl.isNullOrBlank()) break
            playlistUrl = bestUrl
            playlistText = MediaExtractor.executeWithHeaderFallback(
                client = client,
                url = playlistUrl,
                userAgent = userAgent,
                referer = referer,
                cookie = cookie,
                retryOnNonMediaBlock = true
            ).use { resp ->
                if (!resp.isSuccessful) throw IllegalStateException("Lỗi tải playlist HTTP ${resp.code}")
                playlistUrl = resp.request.url.toString()
                resp.body?.string().orEmpty()
            }
        }

        data class HlsSegmentSpec(
            val url: String,
            val keyUrl: String?,
            val ivBytes: ByteArray?,
            val sequenceNumber: Long
        )

        val base = URL(playlistUrl)
        val segments = mutableListOf<HlsSegmentSpec>()
        var mediaSequence = 0L
        var activeKeyUrl: String? = null
        var activeExplicitIv: ByteArray? = null

        for (rawLine in playlistText.lines()) {
            val line = rawLine.trim()
            if (line.startsWith("#EXT-X-MEDIA-SEQUENCE:")) {
                mediaSequence = line.substringAfter(':').trim().toLongOrNull() ?: 0L
            } else if (line.startsWith("#EXT-X-KEY:")) {
                val method = Regex("METHOD=([^,\\s]+)").find(line)?.groupValues?.getOrNull(1).orEmpty()
                if (method.equals("AES-128", ignoreCase = true)) {
                    val uri = Regex("URI=\"([^\"]+)\"").find(line)?.groupValues?.getOrNull(1)
                    activeKeyUrl = if (!uri.isNullOrBlank()) runCatching { URL(base, uri).toString() }.getOrNull() else null
                    val ivHex = Regex("IV=([^,\\s]+)").find(line)?.groupValues?.getOrNull(1)
                    activeExplicitIv = ivHex?.let { runCatching { parseHexBytes(it) }.getOrNull() }
                } else if (method.equals("NONE", ignoreCase = true)) {
                    activeKeyUrl = null
                    activeExplicitIv = null
                } else if (method.isNotBlank()) {
                    throw IllegalStateException("Luồng HLS sử dụng mã hóa DRM không hỗ trợ ($method)")
                }
            } else if (line.startsWith("#EXT-X-MAP:")) {
                val mapUri = Regex("URI=\"([^\"]+)\"").find(line)?.groupValues?.getOrNull(1)
                if (!mapUri.isNullOrBlank()) {
                    runCatching { URL(base, mapUri).toString() }.getOrNull()?.let { mapUrl ->
                        segments.add(
                            HlsSegmentSpec(
                                url = mapUrl,
                                keyUrl = activeKeyUrl,
                                ivBytes = activeExplicitIv,
                                sequenceNumber = mediaSequence
                            )
                        )
                    }
                }
            } else if (line.isNotEmpty() && !line.startsWith("#")) {
                runCatching { URL(base, line).toString() }.getOrNull()?.let { segUrl ->
                    segments.add(
                        HlsSegmentSpec(
                            url = segUrl,
                            keyUrl = activeKeyUrl,
                            ivBytes = activeExplicitIv,
                            sequenceNumber = mediaSequence
                        )
                    )
                    mediaSequence++
                }
            }
        }
        if (segments.isEmpty()) {
            throw IllegalStateException("Không tìm thấy phân đoạn video trong luồng HLS")
        }

        val keyCache = ConcurrentHashMap<String, ByteArray>()
        outputFile.parentFile?.mkdirs()
        val tempDir = File(outputFile.parentFile, ".hls_tmp_${taskId}_${System.nanoTime()}")
        runCatching { tempDir.deleteRecursively() }
        tempDir.mkdirs()

        if (reportProgress) {
            repository.updateStatus(taskId, DownloadStatus.DOWNLOADING, 0L, null)
        }
        val totalBytesCounter = AtomicLong(0L)
        val completedSegs = AtomicLong(0L)
        val partFiles = Array(segments.size) { idx ->
            File(tempDir, "seg_${idx.toString().padStart(6, '0')}.part")
        }
        val semaphore = Semaphore(threadCount.coerceIn(1, 16))

        val tickerJob = if (reportProgress) {
            launch {
                var lastBytes = 0L
                var lastTime = System.currentTimeMillis()
                while (isActive) {
                    delay(350L)
                    val now = System.currentTimeMillis()
                    val cur = totalBytesCounter.get()
                    val done = completedSegs.get()
                    val delta = (cur - lastBytes).coerceAtLeast(0L)
                    val speed = (delta * 1000L) / (now - lastTime).coerceAtLeast(1L)
                    lastBytes = cur
                    lastTime = now
                    if (done > 0L && cur > 0L) {
                        val estTotal = ((cur / done.toDouble()) * segments.size).toLong().coerceAtLeast(cur)
                        repository.updateMetadata(
                            taskId = taskId,
                            totalBytes = estTotal,
                            supportsRanges = true,
                            fileName = taskFileName,
                            mimeType = "application/vnd.apple.mpegurl",
                            etag = null
                        )
                    }
                    liveTelemetryMap[taskId] = LiveTaskTelemetry(
                        taskId = taskId,
                        speedBytesPerSec = speed,
                        downloadedBytes = cur,
                        segmentDownloaded = emptyList()
                    )
                    publishTelemetry()
                    repository.updateProgress(taskId, cur, speed)
                }
            }
        } else null

        try {
            segments.mapIndexed { idx, spec ->
                async(Dispatchers.IO) {
                    semaphore.withPermit {
                        var lastErr: Exception? = null
                        var segBytes: ByteArray? = null
                        for (attempt in 1..3) {
                            try {
                                segBytes = MediaExtractor.executeWithHeaderFallback(
                                    client = client,
                                    url = spec.url,
                                    userAgent = userAgent,
                                    referer = referer,
                                    cookie = cookie
                                ).use { resp ->
                                    if (!resp.isSuccessful) throw IllegalStateException("Lỗi phân đoạn HLS ${resp.code}")
                                    resp.body?.bytes() ?: ByteArray(0)
                                }
                                break
                            } catch (ce: CancellationException) {
                                throw ce
                            } catch (ex: Exception) {
                                lastErr = ex
                                if (attempt < 3) delay(300L * attempt)
                            }
                        }
                        val rawBytes = segBytes ?: throw (lastErr ?: IllegalStateException("Lỗi tải phân đoạn HLS"))
                        val decryptedBytes = if (!spec.keyUrl.isNullOrBlank()) {
                            val keyBytes = keyCache[spec.keyUrl] ?: MediaExtractor.executeWithHeaderFallback(
                                client = client,
                                url = spec.keyUrl,
                                userAgent = userAgent,
                                referer = referer,
                                cookie = cookie
                            ).use { kr ->
                                if (!kr.isSuccessful) throw IllegalStateException("Lỗi tải khóa giải mã HLS ${kr.code}")
                                val k = kr.body?.bytes() ?: ByteArray(0)
                                if (k.size != 16) throw IllegalStateException("Khóa giải mã HLS không hợp lệ (${k.size} bytes)")
                                keyCache.putIfAbsent(spec.keyUrl, k) ?: k
                            }
                            val iv = spec.ivBytes ?: buildSequenceIv(spec.sequenceNumber)
                            decryptAes128(rawBytes, keyBytes, iv)
                        } else {
                            rawBytes
                        }
                        val finalBytes = MediaExtractor.stripDisguisedImageHeaderIfTs(decryptedBytes)
                        FileOutputStream(partFiles[idx]).use { it.write(finalBytes) }
                        totalBytesCounter.addAndGet(finalBytes.size.toLong())
                        completedSegs.incrementAndGet()
                    }
                }
            }.awaitAll()

            val copyBuffer = ByteArray(64 * 1024)
            FileOutputStream(outputFile).use { out ->
                for (partFile in partFiles) {
                    if (partFile.exists()) {
                        FileInputStream(partFile).use { input ->
                            while (true) {
                                val read = input.read(copyBuffer)
                                if (read == -1) break
                                out.write(copyBuffer, 0, read)
                            }
                        }
                    }
                }
            }
        } finally {
            tickerJob?.cancel()
            runCatching { tempDir.deleteRecursively() }
        }
        discoveredAudioUrl
    }

    private suspend fun finalizeExtractedAudio(
        task: DownloadEntity,
        tempVideoFile: File,
        desiredAudioFile: File
    ): File {
        return try {
            val extracted = AudioTrackExtractor.extractAudio(tempVideoFile, desiredAudioFile)
            if (!extracted.success) {
                runCatching { desiredAudioFile.delete() }
                throw IllegalStateException("Video không có luồng âm thanh hỗ trợ tách audio")
            }
            val finalFile = if (!desiredAudioFile.name.endsWith(".${extracted.extension}", ignoreCase = true)) {
                val baseName = desiredAudioFile.nameWithoutExtension
                val renamed = Formatters.ensureUniqueFile(
                    desiredAudioFile.parentFile ?: repository.getDownloadsDirectory(),
                    "$baseName.${extracted.extension}"
                )
                if (desiredAudioFile.renameTo(renamed)) renamed else desiredAudioFile
            } else {
                desiredAudioFile
            }
            val finalSize = finalFile.length()
            repository.updateFinalOutput(
                taskId = task.id,
                fileName = finalFile.name,
                localFilePath = finalFile.absolutePath,
                mimeType = extracted.mimeType,
                category = FileCategory.AUDIO,
                totalBytes = finalSize
            )
            val publicUri = exportFinishedFile(
                localFile = finalFile,
                displayName = finalFile.name,
                mimeType = extracted.mimeType
            )
            repository.markCompleted(task.id, finalSize, publicUri)
            finalFile
        } finally {
            runCatching { tempVideoFile.delete() }
        }
    }

    private suspend fun finalizeMuxedVideoAndAudio(
        task: DownloadEntity,
        tempVideoFile: File,
        outputVideoFile: File,
        userAgent: String
    ): File {
        val audioUrl = task.secondaryAudioUrl.orEmpty()
        val tempAudioFile = File(outputVideoFile.parentFile, "${outputVideoFile.name}.aud_tmp")
        return try {
            downloadDirectUrlToFile(audioUrl, tempAudioFile, userAgent, task.referer, task.cookie)
            val isWebm = task.mimeType.contains("webm", ignoreCase = true)
            val muxed = MediaTrackMuxer.muxVideoAndAudio(
                videoFile = tempVideoFile,
                audioFile = tempAudioFile,
                outputFile = outputVideoFile,
                isWebm = isWebm
            )
            if (!muxed) {
                // Fallback: if audio mux fails, keep the video track cleanly rather than failing completely
                if (tempVideoFile.exists() && tempVideoFile.length() > 1024L) {
                    tempVideoFile.copyTo(outputVideoFile, overwrite = true)
                } else {
                    throw IllegalStateException("Không thể ghép luồng video và âm thanh")
                }
            }
            val finalSize = outputVideoFile.length()
            repository.updateMetadata(
                taskId = task.id,
                totalBytes = finalSize,
                supportsRanges = task.supportsRanges,
                fileName = outputVideoFile.name,
                mimeType = task.mimeType,
                etag = task.etag
            )
            val publicUri = exportFinishedFile(
                localFile = outputVideoFile,
                displayName = outputVideoFile.name,
                mimeType = task.mimeType
            )
            repository.markCompleted(task.id, finalSize, publicUri)
            outputVideoFile
        } finally {
            runCatching { tempVideoFile.delete() }
            runCatching { tempAudioFile.delete() }
        }
    }

    private suspend fun downloadDirectUrlToFile(
        url: String,
        targetFile: File,
        userAgent: String,
        referer: String? = null,
        cookie: String? = null
    ) = coroutineScope {
        targetFile.parentFile?.mkdirs()
        if (MediaExtractor.isGoogleVideoPlaybackUrl(url)) {
            downloadGoogleVideoWithFallback(
                url = url,
                targetFile = targetFile,
                userAgent = userAgent,
                referer = referer,
                cookie = cookie,
                fallbackTotalBytes = -1L,
                errorPrefix = "Lỗi tải luồng âm thanh kèm theo",
                onBytesWritten = {},
                onTotalBytesKnown = null
            )
            return@coroutineScope
        }

        MediaExtractor.executeWithHeaderFallback(
            client = client,
            url = url,
            userAgent = userAgent,
            referer = referer,
            cookie = cookie
        ).use { resp ->
            if (resp.code in setOf(401, 403)) {
                throw HttpForbiddenException(resp.code, "Lỗi tải luồng âm thanh kèm theo (HTTP ${resp.code})")
            }
            if (!resp.isSuccessful) {
                throw IllegalStateException("Lỗi tải luồng âm thanh kèm theo (HTTP ${resp.code})")
            }
            val respMime = resp.header("Content-Type").orEmpty().lowercase()
            if (respMime.startsWith("text/") || respMime.contains("html") || respMime.contains("json")) {
                throw IllegalStateException("Luồng âm thanh trả về dữ liệu không hợp lệ ($respMime)")
            }
            val body = resp.body ?: throw IllegalStateException("Phản hồi âm thanh rỗng")
            val buffer = ByteArray(32 * 1024)
            FileOutputStream(targetFile).use { out ->
                body.byteStream().use { input ->
                    while (isActive) {
                        val read = input.read(buffer)
                        if (read == -1) break
                        out.write(buffer, 0, read)
                    }
                }
            }
        }
    }

    private suspend fun downloadSegmentRange(
        task: DownloadEntity,
        segment: DownloadSegmentEntity,
        targetFile: File,
        userAgent: String,
        onBytesWritten: (Long) -> Unit
    ): Boolean = coroutineScope {
        val segTotal = segment.totalSegmentBytes
        if (segTotal > 0 && segment.downloadedBytes >= segTotal) {
            onBytesWritten(segTotal)
            return@coroutineScope true
        }
        val currentStart = segment.startByte + segment.downloadedBytes
        if (MediaExtractor.isGoogleVideoPlaybackUrl(task.url)) {
            return@coroutineScope false
        }

        MediaExtractor.executeWithHeaderFallback(
            client = client,
            url = task.url,
            userAgent = userAgent,
            referer = task.referer,
            cookie = task.cookie,
            extraHeaders = mapOf("Range" to "bytes=$currentStart-${segment.endByte}")
        ).use { resp ->
            if (resp.code == 200 && currentStart > 0L) {
                return@coroutineScope false
            }
            if (resp.code in setOf(401, 403)) {
                throw HttpForbiddenException(resp.code, "Máy chủ trả về mã lỗi HTTP ${resp.code}")
            }
            if (!resp.isSuccessful && resp.code != 206) {
                throw IllegalStateException("Máy chủ trả về mã lỗi HTTP ${resp.code}")
            }
            val respMime = resp.header("Content-Type").orEmpty().lowercase()
            if (respMime.contains("mpegurl")) {
                throw DetectedHlsPlaylistException(resp.request.url.toString())
            }
            if ((task.mimeType.startsWith("video/", true) || task.mimeType.startsWith("audio/", true)) &&
                (respMime.startsWith("image/", true) || respMime.startsWith("text/") || respMime.contains("html") || respMime.contains("json"))
            ) {
                // Fall back to single-stream download so we can inspect the first bytes for disguised HLS/TS/MP4 headers.
                return@coroutineScope false
            }
            val body = resp.body ?: throw IllegalStateException("Phản hồi rỗng từ máy chủ")
            var writtenInSeg = segment.downloadedBytes
            val buffer = ByteArray(32 * 1024)
            RandomAccessFile(targetFile, "rw").use { raf ->
                raf.seek(currentStart)
                body.byteStream().use { input ->
                    while (isActive) {
                        val read = input.read(buffer)
                        if (read == -1) break
                        val maxAllowed = if (segTotal > 0) (segTotal - writtenInSeg).toInt().coerceAtMost(read) else read
                        if (maxAllowed > 0) {
                            raf.write(buffer, 0, maxAllowed)
                            writtenInSeg += maxAllowed
                            onBytesWritten(writtenInSeg)
                        }
                        if (segTotal > 0 && writtenInSeg >= segTotal) break
                    }
                }
            }
        }
        true
    }

    private suspend fun downloadGoogleVideoWithFallback(
        url: String,
        targetFile: File,
        userAgent: String,
        referer: String?,
        cookie: String?,
        fallbackTotalBytes: Long,
        errorPrefix: String,
        onBytesWritten: (Long) -> Unit,
        onTotalBytesKnown: (suspend (Long) -> Unit)?
    ) = coroutineScope {
        val cleanUrl = MediaExtractor.cleanGoogleVideoUrl(url)
        var knownLen = MediaExtractor.extractGoogleVideoContentLength(url)
            .takeIf { it > 0L } ?: fallbackTotalBytes
        val buffer = ByteArray(32 * 1024)
        var lastForbidden: HttpForbiddenException? = null
        var offset = 0L

        RandomAccessFile(targetFile, "rw").use { raf ->
            raf.setLength(0L)

            // Strategy 1: Plain streaming GET without range query param or Range header.
            var plainFinished = false
            try {
                val req = Request.Builder()
                    .url(cleanUrl)
                    .get()
                    .apply {
                        MediaExtractor.applyGoogleVideoHeaders(this, url, userAgent, referer, cookie)
                    }
                    .build()
                client.newCall(req).execute().use { resp ->
                    if (resp.code in setOf(401, 403)) {
                        throw HttpForbiddenException(resp.code, "$errorPrefix HTTP ${resp.code}")
                    }
                    if (!resp.isSuccessful && resp.code != 206) {
                        throw IllegalStateException("$errorPrefix HTTP ${resp.code}")
                    }
                    val respMime = resp.header("Content-Type").orEmpty().lowercase()
                    if (respMime.startsWith("text/") || respMime.contains("html") || respMime.contains("json")) {
                        throw IllegalStateException("Máy chủ trả về trang web/lỗi thay vì file media ($respMime)")
                    }
                    val body = resp.body ?: throw IllegalStateException("Phản hồi rỗng từ máy chủ")
                    val contentLen = body.contentLength()
                    if (knownLen <= 0L && contentLen > 0L) {
                        knownLen = contentLen
                        onTotalBytesKnown?.invoke(knownLen)
                    }
                    raf.seek(0L)
                    body.byteStream().use { input ->
                        while (isActive) {
                            val read = input.read(buffer)
                            if (read == -1) break
                            raf.write(buffer, 0, read)
                            offset += read
                            onBytesWritten(offset)
                        }
                    }
                    plainFinished = offset > 0L && (knownLen <= 0L || offset >= knownLen)
                }
            } catch (ex: HttpForbiddenException) {
                lastForbidden = ex
            } catch (ex: CancellationException) {
                throw ex
            } catch (_: Exception) {
                // Fall back to sequential chunked modes below if plain GET drops before completing.
            }
            if (plainFinished) return@coroutineScope

            // Strategy 2 (&range= query param) and Strategy 3 (HTTP Range: header) sequential 2 MB chunks.
            val chunkBytes = 2L * 1024L * 1024L
            val chunkModes = listOf(true, false) // true = &range= query param, false = HTTP Range header
            for (useQueryRange in chunkModes) {
                if (!isActive) return@coroutineScope
                val modeStartOffset = offset
                var modeSucceeded = false
                try {
                    while (isActive) {
                        if (knownLen > 0L && offset >= knownLen) {
                            modeSucceeded = true
                            break
                        }
                        val endByte = if (knownLen > 0L) {
                            minOf(offset + chunkBytes - 1L, knownLen - 1L)
                        } else {
                            offset + chunkBytes - 1L
                        }
                        val reqUrl = if (useQueryRange) {
                            MediaExtractor.withGoogleVideoRange(url, offset, endByte)
                        } else {
                            cleanUrl
                        }
                        val req = Request.Builder()
                            .url(reqUrl)
                            .get()
                            .apply {
                                if (!useQueryRange) {
                                    header("Range", "bytes=$offset-$endByte")
                                }
                                MediaExtractor.applyGoogleVideoHeaders(this, url, userAgent, referer, cookie)
                            }
                            .build()
                        var chunkRead = 0L
                        val reqStart = offset
                        val requestedSize = (endByte - reqStart) + 1L
                        client.newCall(req).execute().use { resp ->
                            if (resp.code in setOf(401, 403)) {
                                throw HttpForbiddenException(resp.code, "$errorPrefix HTTP ${resp.code}")
                            }
                            if (resp.code == 416 && offset > 0L) {
                                modeSucceeded = true
                                return@use
                            }
                            if (!resp.isSuccessful && resp.code != 206) {
                                throw IllegalStateException("$errorPrefix HTTP ${resp.code}")
                            }
                            val respMime = resp.header("Content-Type").orEmpty().lowercase()
                            if (respMime.startsWith("text/") || respMime.contains("html") || respMime.contains("json")) {
                                throw IllegalStateException("Máy chủ trả về trang web/lỗi thay vì file media ($respMime)")
                            }
                            val contentRangeTotal = resp.header("Content-Range")
                                ?.substringAfter('/', "")
                                ?.toLongOrNull()
                                ?.takeIf { it > 0L }
                            if (knownLen <= 0L && contentRangeTotal != null) {
                                knownLen = contentRangeTotal
                                onTotalBytesKnown?.invoke(knownLen)
                            }
                            val body = resp.body ?: throw IllegalStateException("Phản hồi rỗng từ máy chủ")
                            val fullFileResp = isFullFileResponse(
                                httpCode = resp.code,
                                useQueryRange = useQueryRange,
                                contentLength = body.contentLength(),
                                knownTotalBytes = knownLen,
                                requestedChunkSize = requestedSize
                            )
                            if (fullFileResp && reqStart > 0L) {
                                // Server ignored range and returned from byte 0; restart cleanly.
                                raf.seek(0L)
                                raf.setLength(0L)
                                offset = 0L
                            } else {
                                raf.seek(reqStart)
                            }
                            body.byteStream().use { input ->
                                while (isActive) {
                                    val read = input.read(buffer)
                                    if (read == -1) break
                                    raf.write(buffer, 0, read)
                                    chunkRead += read
                                    onBytesWritten(offset + chunkRead)
                                }
                            }
                            if (fullFileResp) {
                                offset = chunkRead
                                modeSucceeded = true
                                return@use
                            }
                        }
                        if (modeSucceeded) break
                        if (chunkRead <= 0L) {
                            if (offset > 0L && (knownLen <= 0L || offset >= knownLen)) {
                                modeSucceeded = true
                            }
                            break
                        }
                        offset += chunkRead
                        if (knownLen <= 0L && chunkRead < requestedSize) {
                            modeSucceeded = true
                            break
                        }
                    }
                    if (modeSucceeded && (knownLen <= 0L || offset >= knownLen)) {
                        return@coroutineScope
                    }
                } catch (ex: HttpForbiddenException) {
                    lastForbidden = ex
                    if (offset == modeStartOffset && modeStartOffset > 0L) {
                        // Try next mode from the same offset before failing out to client rotation.
                        continue
                    }
                } catch (ex: CancellationException) {
                    throw ex
                } catch (ex: Exception) {
                    if (!useQueryRange) throw ex
                }
            }
        }
        throw lastForbidden ?: IllegalStateException("$errorPrefix HTTP 403")
    }

    private suspend fun downloadSingleStream(
        task: DownloadEntity,
        targetFile: File,
        userAgent: String,
        onBytesWritten: (Long) -> Unit
    ) = coroutineScope {
        if (MediaExtractor.isGoogleVideoPlaybackUrl(task.url)) {
            downloadGoogleVideoWithFallback(
                url = task.url,
                targetFile = targetFile,
                userAgent = userAgent,
                referer = task.referer,
                cookie = task.cookie,
                fallbackTotalBytes = task.totalBytes,
                errorPrefix = "Máy chủ trả về mã lỗi",
                onBytesWritten = onBytesWritten,
                onTotalBytesKnown = { len ->
                    if (task.totalBytes <= 0L) {
                        repository.updateMetadata(
                            taskId = task.id,
                            totalBytes = len,
                            supportsRanges = false,
                            fileName = task.fileName,
                            mimeType = task.mimeType,
                            etag = task.etag
                        )
                    }
                }
            )
            return@coroutineScope
        }

        val expectsMedia = task.mimeType.startsWith("video/", true) || task.mimeType.startsWith("audio/", true)
        MediaExtractor.executeWithHeaderFallback(
            client = client,
            url = task.url,
            userAgent = userAgent,
            referer = task.referer,
            cookie = task.cookie,
            retryOnNonMediaBlock = expectsMedia
        ).use { resp ->
            if (resp.code in setOf(401, 403)) {
                throw HttpForbiddenException(resp.code, "Máy chủ trả về mã lỗi HTTP ${resp.code}")
            }
            if (!resp.isSuccessful) {
                throw IllegalStateException("Máy chủ trả về mã lỗi HTTP ${resp.code}")
            }
            val respMime = resp.header("Content-Type").orEmpty().lowercase()
            if (respMime.contains("mpegurl")) {
                throw DetectedHlsPlaylistException(resp.request.url.toString())
            }
            val isSuspiciousMime = (task.mimeType.startsWith("video/", true) || task.mimeType.startsWith("audio/", true)) &&
                (respMime.startsWith("image/", true) || respMime.startsWith("text/", true) ||
                    respMime.contains("html") || respMime.contains("json"))
            val body = resp.body ?: throw IllegalStateException("Phản hồi rỗng từ máy chủ")
            val contentLength = body.contentLength()
            var written = 0L
            val buffer = ByteArray(32 * 1024)
            RandomAccessFile(targetFile, "rw").use { raf ->
                raf.setLength(0L)
                body.byteStream().use { input ->
                    // Read up to 4 KB upfront so we can reliably sniff disguised HLS (#EXTM3U), MP4/WebM, or MPEG-TS sync bytes.
                    val headBuf = ByteArray(4096)
                    var headLen = 0
                    while (headLen < headBuf.size && isActive) {
                        val r = input.read(headBuf, headLen, headBuf.size - headLen)
                        if (r == -1) break
                        headLen += r
                    }
                    if (headLen > 0) {
                        val headBytes = headBuf.copyOf(headLen)
                        if (MediaExtractor.isHlsPlaylistBytes(headBytes)) {
                            throw DetectedHlsPlaylistException(resp.request.url.toString())
                        }
                        var writeOffset = 0
                        if (isSuspiciousMime) {
                            val tsOffset = MediaExtractor.findMpegTsSyncOffset(headBytes)
                            val isMediaMagic = MediaExtractor.isMp4OrWebmMagic(headBytes) || tsOffset >= 0
                            if (!isMediaMagic) {
                                throw IllegalStateException("Máy chủ trả về tệp ảnh/trang web thay vì video ($respMime)")
                            }
                            if (tsOffset > 0) {
                                writeOffset = tsOffset.coerceAtMost(headLen)
                            }
                        }
                        if (contentLength > 0 && task.totalBytes <= 0L) {
                            repository.updateMetadata(
                                taskId = task.id,
                                totalBytes = contentLength,
                                supportsRanges = false,
                                fileName = task.fileName,
                                mimeType = task.mimeType,
                                etag = task.etag
                            )
                        }
                        val firstWrite = headLen - writeOffset
                        if (firstWrite > 0) {
                            raf.write(headBuf, writeOffset, firstWrite)
                            written += firstWrite
                            onBytesWritten(written)
                        }
                    } else if (isSuspiciousMime) {
                        throw IllegalStateException("Máy chủ trả về tệp ảnh/trang web thay vì video ($respMime)")
                    }
                    while (isActive) {
                        val read = input.read(buffer)
                        if (read == -1) break
                        raf.write(buffer, 0, read)
                        written += read
                        onBytesWritten(written)
                    }
                }
            }
        }
    }

    private fun buildSegments(taskId: Long, totalBytes: Long, threadCount: Int): List<DownloadSegmentEntity> {
        if (totalBytes <= 0L || threadCount <= 1) {
            val end = if (totalBytes > 0L) totalBytes - 1L else -1L
            return listOf(
                DownloadSegmentEntity(
                    taskId = taskId,
                    segmentIndex = 0,
                    startByte = 0L,
                    endByte = end,
                    downloadedBytes = 0L,
                    isCompleted = false
                )
            )
        }
        val chunkSize = totalBytes / threadCount
        return List(threadCount) { idx ->
            val start = idx * chunkSize
            val end = if (idx == threadCount - 1) totalBytes - 1L else ((idx + 1) * chunkSize) - 1L
            DownloadSegmentEntity(
                taskId = taskId,
                segmentIndex = idx,
                startByte = start,
                endByte = end,
                downloadedBytes = 0L,
                isCompleted = false
            )
        }
    }

    private fun sumAtomic(arr: AtomicLongArray): Long {
        var total = 0L
        for (i in 0 until arr.length()) {
            total += arr.get(i)
        }
        return total
    }

    private fun publishTelemetry() {
        val snapshot = liveTelemetryMap.toMap()
        _liveTelemetry.value = snapshot
        _totalSpeed.value = snapshot.values.sumOf { it.speedBytesPerSec }
    }

    private fun isUnmeteredOrWifi(): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return true
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        return caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) ||
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
    }

    private fun ensureForegroundServiceRunning() {
        val intent = Intent(context, DownloadForegroundService::class.java).apply {
            action = DownloadForegroundService.ACTION_START
        }
        runCatching { ContextCompat.startForegroundService(context, intent) }
    }

    private fun stopForegroundServiceIfIdle() {
        if (activeJobs.isEmpty()) {
            val intent = Intent(context, DownloadForegroundService::class.java).apply {
                action = DownloadForegroundService.ACTION_STOP
            }
            runCatching { context.startService(intent) }
        }
    }
}
