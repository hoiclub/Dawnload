package com.example.engine

import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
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
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.RandomAccessFile
import java.net.SocketTimeoutException
import java.nio.ByteBuffer
import java.util.Locale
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
private class TransientHttpException(val code: Int, message: String) : IOException(message)
private class DetectedHlsPlaylistException(val resolvedUrl: String) : IllegalStateException("Detected HLS playlist")
private class DetectedDashManifestException(val resolvedUrl: String) : IllegalStateException("Detected DASH manifest")

class MultiThreadDownloadEngine(
    private val context: Context,
    private val repository: DownloadRepository,
    private val settingsRepository: SettingsRepository
) {
    companion object {
        private val BACKOFF_DELAYS_MS = longArrayOf(1_000L, 2_000L, 4_000L, 8_000L, 16_000L)
        private const val MAX_RETRY_ATTEMPTS = 5
        private const val SEGMENT_IO_BUFFER_BYTES = 64 * 1024

        fun isFullFileResponse(
            httpCode: Int,
            useQueryRange: Boolean,
            contentLength: Long,
            knownTotalBytes: Long,
            requestedChunkSize: Long
        ): Boolean {
            if (httpCode != 200) return false
            if (!useQueryRange) return true
            return knownTotalBytes > 0L && contentLength >= knownTotalBytes && knownTotalBytes > requestedChunkSize
        }

        fun backoffDelayMs(attemptZeroBased: Int): Long {
            val idx = attemptZeroBased.coerceIn(0, BACKOFF_DELAYS_MS.lastIndex)
            return BACKOFF_DELAYS_MS[idx]
        }

        fun isRetryableHttpCode(code: Int): Boolean = code == 408 || code == 429 || code in 500..599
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
    private val bandwidthLimiter = BandwidthLimiter(0L)

    private val activeJobs = ConcurrentHashMap<Long, Job>()
    private val liveTelemetryMap = ConcurrentHashMap<Long, LiveTaskTelemetry>()

    private val networkGeneration = AtomicLong(0L)
    private val networkChangedFlow = MutableSharedFlow<Long>(extraBufferCapacity = 8)

    private val _liveTelemetry = MutableStateFlow<Map<Long, LiveTaskTelemetry>>(emptyMap())
    val liveTelemetry: StateFlow<Map<Long, LiveTaskTelemetry>> = _liveTelemetry.asStateFlow()

    private val _totalSpeed = MutableStateFlow(0L)
    val totalSpeed: StateFlow<Long> = _totalSpeed.asStateFlow()

    private val _events = MutableSharedFlow<EngineEvent>(extraBufferCapacity = 16)
    val events: SharedFlow<EngineEvent> = _events.asSharedFlow()

    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            val gen = networkGeneration.incrementAndGet()
            networkChangedFlow.tryEmit(gen)
        }

        override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
            // Wi-Fi <-> Cellular handoff or newly validated internet
            if (networkCapabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) {
                val gen = networkGeneration.incrementAndGet()
                networkChangedFlow.tryEmit(gen)
            }
        }
    }

    init {
        scope.launch {
            settingsRepository.settingsFlow.collect { settings ->
                bandwidthLimiter.bytesPerSecLimit = settings.speedLimitBytesPerSec
            }
        }

        runCatching {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            cm?.registerDefaultNetworkCallback(networkCallback)
        }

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
        suggestedMimeType: String? = null,
        customHeaders: Map<String, String> = emptyMap()
    ): ProbeResult = linkProbe.probe(
        url = url,
        userAgent = userAgent,
        referer = referer,
        cookie = cookie,
        suggestedFileName = suggestedFileName,
        suggestedMimeType = suggestedMimeType,
        customHeaders = customHeaders
    )

    suspend fun expandHlsVariants(hlsItem: DetectedMediaItem): List<DetectedMediaItem> =
        MediaExtractor.expandHlsMasterPlaylist(client, hlsItem)

    suspend fun expandDashVariants(dashItem: DetectedMediaItem): List<DetectedMediaItem> =
        MediaExtractor.expandDashManifest(client, dashItem)

    suspend fun probeMediaMetadata(item: DetectedMediaItem): DetectedMediaItem =
        MediaExtractor.probeMediaMetadata(client, item)

    suspend fun verifyAndProbeMedia(item: DetectedMediaItem): MediaProbeOutcome =
        MediaExtractor.verifyAndProbeMedia(client, item)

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
        sourcePageUrl: String? = null,
        customHeadersJson: String? = null
    ) {
        scope.launch {
            val uniqueFile = Formatters.ensureUniqueFile(repository.getDownloadsDirectory(), fileName)
            val category = if (extractAudioOnly) {
                FileCategory.AUDIO
            } else {
                FileCategory.fromFileNameAndMime(uniqueFile.name, mimeType)
            }
            val isManifest = isHlsTask(url, mimeType) || isDashTask(url, mimeType)
            val needsPostProcess = extractAudioOnly || !secondaryAudioUrl.isNullOrBlank() || isManifest
            val entity = DownloadEntity(
                url = url.trim(),
                fileName = uniqueFile.name,
                mimeType = mimeType.ifBlank { if (extractAudioOnly) "audio/mp4" else "application/octet-stream" },
                category = category,
                localFilePath = uniqueFile.absolutePath,
                totalBytes = if (needsPostProcess) -1L else totalBytes,
                downloadedBytes = 0L,
                threadCount = threadCount.coerceIn(1, 16),
                supportsRanges = supportsRanges,
                status = DownloadStatus.QUEUED,
                etag = etag,
                userAgent = userAgent,
                referer = referer,
                cookie = cookie,
                customHeadersJson = customHeadersJson,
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
            cleanupTempSegmentDir(task.id, File(task.localFilePath).parentFile)
            repository.deleteDownload(task, deleteFile)
            scheduleQueue()
        }
    }

    suspend fun renameTask(taskId: Long, newRawName: String): Result<String> {
        val withSegs = repository.getDownload(taskId)
            ?: return Result.failure(IllegalStateException("Không tìm thấy tác vụ"))
        val task = withSegs.task
        val cleaned = newRawName
            .replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "_")
            .trim()
            .trim('.')
        if (cleaned.isBlank()) {
            return Result.failure(IllegalArgumentException("Tên tệp không hợp lệ"))
        }

        val currentFile = File(task.localFilePath)
        val currentExt = currentFile.extension.takeIf { it.isNotBlank() }
        val targetNameWithExt = if (currentExt != null && !cleaned.contains('.')) {
            "$cleaned.$currentExt"
        } else {
            cleaned
        }
        val safeName = Formatters.sanitizeFileName(targetNameWithExt, task.mimeType)
        if (safeName == task.fileName) return Result.success(safeName)

        val dir = currentFile.parentFile ?: repository.getDownloadsDirectory()
        val destFile = Formatters.ensureUniqueFile(dir, safeName)

        val renamedOnDisk = if (currentFile.exists()) {
            currentFile.renameTo(destFile)
        } else {
            true
        }
        if (!renamedOnDisk) {
            return Result.failure(IllegalStateException("Không thể đổi tên tệp trên thiết bị"))
        }

        val newCategory = FileCategory.fromFileNameAndMime(destFile.name, task.mimeType)
        repository.renameDownload(taskId, destFile.name, destFile.absolutePath, newCategory)

        if (task.status == DownloadStatus.COMPLETED && destFile.exists()) {
            val newPublicUri = runCatching {
                exportFinishedFile(destFile, destFile.name, task.mimeType)
            }.getOrNull()
            if (newPublicUri != null) {
                repository.updatePublicUri(taskId, newPublicUri)
            }
        }
        return Result.success(destFile.name)
    }

    suspend fun refreshTaskLink(taskId: Long): RefreshLinkOutcome {
        activeJobs.remove(taskId)?.cancel()
        liveTelemetryMap.remove(taskId)
        publishTelemetry()

        val withSegments = repository.getDownload(taskId)
            ?: return RefreshLinkOutcome.NeedsReplace("Không tìm thấy tác vụ", null)
        val task = withSegments.task
        val customHeaders = RequestHeadersUtil.fromJson(task.customHeadersJson)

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
            url = task.url.substringBefore("#dash_rep="),
            userAgent = task.userAgent,
            referer = task.referer,
            cookie = task.cookie,
            suggestedFileName = task.fileName,
            suggestedMimeType = task.mimeType,
            customHeaders = customHeaders
        )
        if (probe.isSuccess) {
            val isManifest = isHlsTask(task.url, probe.mimeType) || isDashTask(task.url, probe.mimeType)
            val canKeep = isManifest || canPreservePartialProgress(
                task = task,
                existingSegments = withSegments.segments,
                newTotalBytes = probe.contentLength,
                newSupportsRanges = probe.supportsRanges,
                newEtag = probe.etag
            )
            if (canKeep) {
                repository.updateDownload(
                    task.copy(
                        url = if (isManifest) task.url else probe.resolvedUrl,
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
        sourcePageUrl: String? = null,
        customHeadersJson: String? = null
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

        val isManifest = isHlsTask(cleanUrl, mimeType.orEmpty()) || isDashTask(cleanUrl, mimeType.orEmpty())
        val effUa = userAgent ?: task.userAgent
        val effRef = referer ?: task.referer
        val effCookie = cookie ?: task.cookie
        val effCustomJson = customHeadersJson ?: task.customHeadersJson
        val effCustomHeaders = RequestHeadersUtil.fromJson(effCustomJson)
        val effExtractAudio = extractAudioOnly ?: task.extractAudioOnly
        val effSecondaryAudio = secondaryAudioUrl
        val effSourcePage = sourcePageUrl ?: task.sourcePageUrl

        if (isManifest || effExtractAudio || !effSecondaryAudio.isNullOrBlank()) {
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
                    customHeadersJson = effCustomJson,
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
            suggestedMimeType = mimeType ?: task.mimeType,
            customHeaders = effCustomHeaders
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
                    customHeadersJson = effCustomJson,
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
                    customHeadersJson = effCustomJson,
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
        val targetFile = File(task.localFilePath)
        val parent = targetFile.parentFile
        val baseName = targetFile.name
        runCatching { targetFile.delete() }
        runCatching { File(parent, "$baseName.src_tmp").delete() }
        runCatching { File(parent, "$baseName.aud_tmp").delete() }
        runCatching { File(parent, "$baseName.remux_tmp.mp4").delete() }
        cleanupTempSegmentDir(task.id, parent)
    }

    private fun getTempSegmentDir(taskId: Long, parentDir: File?): File {
        val dir = File(parentDir ?: repository.getDownloadsDirectory(), ".seg_tmp_$taskId")
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    private fun cleanupTempSegmentDir(taskId: Long, parentDir: File?) {
        runCatching {
            val dir = File(parentDir ?: repository.getDownloadsDirectory(), ".seg_tmp_$taskId")
            if (dir.exists()) dir.deleteRecursively()
        }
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
                val msg = ex.localizedMessage ?: "Lỗi tải xuống không xác định"
                repository.updateStatus(
                    taskId = taskId,
                    status = DownloadStatus.FAILED,
                    speed = 0L,
                    error = msg
                )
                item?.let {
                    _events.tryEmit(EngineEvent.DownloadFailed(taskId, it.task.fileName, msg))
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

    private suspend fun <T> executeWithBackoff(
        maxAttempts: Int = MAX_RETRY_ATTEMPTS,
        block: suspend (attempt: Int) -> T
    ): T {
        var lastErr: Exception? = null
        for (attempt in 0 until maxAttempts) {
            try {
                return block(attempt)
            } catch (ce: CancellationException) {
                throw ce
            } catch (hf: HttpForbiddenException) {
                throw hf
            } catch (hls: DetectedHlsPlaylistException) {
                throw hls
            } catch (dash: DetectedDashManifestException) {
                throw dash
            } catch (ex: Exception) {
                val retryable = ex is TransientHttpException ||
                    ex is SocketTimeoutException ||
                    ex is IOException
                if (!retryable || attempt >= maxAttempts - 1) throw ex
                lastErr = ex
                val waitMs = backoffDelayMs(attempt)
                val startGen = networkGeneration.get()
                withTimeoutOrNull(waitMs) {
                    networkChangedFlow.first { it > startGen }
                }
            }
        }
        throw lastErr ?: IOException("Lỗi kết nối sau nhiều lần thử lại")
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
            if (retryCount < 3 && currentTask != null) {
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
                    executeDownload(taskId, wifiOnly, failedClients, retryCount + 1)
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
        val customHeaders = RequestHeadersUtil.fromJson(task.customHeadersJson)

        if (isHlsTask(task.url, task.mimeType)) {
            executeHlsDownload(task, customHeaders)
            return
        }
        if (isDashTask(task.url, task.mimeType)) {
            executeDashDownload(task, customHeaders)
            return
        }

        if (task.totalBytes <= 0L) {
            val probe = executeWithBackoff(maxAttempts = 3) {
                linkProbe.probe(
                    url = task.url,
                    userAgent = task.userAgent,
                    referer = task.referer,
                    cookie = task.cookie,
                    suggestedFileName = task.fileName,
                    suggestedMimeType = task.mimeType,
                    customHeaders = customHeaders
                )
            }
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

            if (isHlsTask(task.url, task.mimeType)) {
                executeHlsDownload(task, customHeaders)
                return
            }
            if (isDashTask(task.url, task.mimeType)) {
                executeDashDownload(task, customHeaders)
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

        if (isGoogleVideo && segments.size > 1) {
            runCatching { if (downloadTargetFile.exists()) downloadTargetFile.delete() }
            segments = buildSegments(taskId, task.totalBytes, 1)
            repository.replaceSegments(taskId, segments)
            segments = repository.getSegments(taskId).sortedBy { it.segmentIndex }
            repository.updateMetadata(taskId, task.totalBytes, false, task.fileName, task.mimeType, task.etag)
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
                    liveTelemetryMap[taskId] = LiveTaskTelemetry(taskId, speed, currentTotal, segSnapshot)
                    publishTelemetry()

                    repository.updateProgress(taskId, currentTotal, speed)
                    segments.forEachIndexed { i, seg ->
                        val dl = segmentProgress.get(i)
                        val done = seg.totalSegmentBytes > 0 && dl >= seg.totalSegmentBytes
                        repository.updateSegmentProgress(seg.id, dl, done)
                    }
                }
            }

            var hlsRedirect: DetectedHlsPlaylistException? = null
            var dashRedirect: DetectedDashManifestException? = null
            try {
                try {
                    if (canMultiThread) {
                        val segmentJobs = segments.mapIndexed { idx, seg ->
                            async(Dispatchers.IO) {
                                downloadSegmentRangeWithRetry(
                                    task = task,
                                    segment = seg,
                                    targetFile = downloadTargetFile,
                                    userAgent = ua,
                                    customHeaders = customHeaders,
                                    progressArray = segmentProgress,
                                    segmentArrayIndex = idx
                                )
                            }
                        }
                        val allPartialSupported = segmentJobs.awaitAll().all { it }
                        if (!allPartialSupported) {
                            segments = buildSegments(taskId, task.totalBytes, 1)
                            repository.replaceSegments(taskId, segments)
                            segments = repository.getSegments(taskId)
                            segmentProgress.set(0, 0L)
                            executeWithBackoff {
                                downloadSingleStream(
                                    task = task,
                                    targetFile = downloadTargetFile,
                                    userAgent = ua,
                                    customHeaders = customHeaders,
                                    onBytesWritten = { written -> segmentProgress.set(0, written) }
                                )
                            }
                        }
                    } else {
                        val seg = segments.first()
                        if (!isGoogleVideo && task.supportsRanges && task.totalBytes > 0L) {
                            val ok = downloadSegmentRangeWithRetry(
                                task = task,
                                segment = seg,
                                targetFile = downloadTargetFile,
                                userAgent = ua,
                                customHeaders = customHeaders,
                                progressArray = segmentProgress,
                                segmentArrayIndex = 0
                            )
                            if (!ok) {
                                segmentProgress.set(0, 0L)
                                executeWithBackoff {
                                    downloadSingleStream(
                                        task = task,
                                        targetFile = downloadTargetFile,
                                        userAgent = ua,
                                        customHeaders = customHeaders,
                                        onBytesWritten = { written -> segmentProgress.set(0, written) }
                                    )
                                }
                            }
                        } else {
                            segmentProgress.set(0, 0L)
                            executeWithBackoff {
                                downloadSingleStream(
                                    task = task,
                                    targetFile = downloadTargetFile,
                                    userAgent = ua,
                                    customHeaders = customHeaders,
                                    onBytesWritten = { written -> segmentProgress.set(0, written) }
                                )
                            }
                        }
                    }
                } catch (ex: DetectedHlsPlaylistException) {
                    hlsRedirect = ex
                } catch (ex: DetectedDashManifestException) {
                    dashRedirect = ex
                }
            } finally {
                tickerJob.cancel()
                if (hlsRedirect == null && dashRedirect == null) {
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

            hlsRedirect?.let { r ->
                val hlsTask = task.copy(url = r.resolvedUrl, mimeType = "application/vnd.apple.mpegurl", totalBytes = -1L)
                repository.replaceSegments(taskId, emptyList())
                repository.updateMetadata(taskId, -1L, true, hlsTask.fileName, "application/vnd.apple.mpegurl", null)
                executeHlsDownload(hlsTask, customHeaders)
                return@coroutineScope
            }
            dashRedirect?.let { r ->
                val dashTask = task.copy(url = r.resolvedUrl, mimeType = "application/dash+xml", totalBytes = -1L)
                repository.replaceSegments(taskId, emptyList())
                repository.updateMetadata(taskId, -1L, true, dashTask.fileName, "application/dash+xml", null)
                executeDashDownload(dashTask, customHeaders)
                return@coroutineScope
            }
        }

        if (task.extractAudioOnly) {
            val finalized = finalizeExtractedAudio(task, downloadTargetFile, targetFile)
            _events.tryEmit(EngineEvent.DownloadCompleted(taskId, finalized.name))
            return
        }

        if (!task.secondaryAudioUrl.isNullOrBlank()) {
            val finalized = finalizeMuxedVideoAndAudio(task, downloadTargetFile, targetFile, ua, customHeaders)
            _events.tryEmit(EngineEvent.DownloadCompleted(taskId, finalized.name))
            return
        }

        val actualLen = targetFile.length()
        if ((task.mimeType.startsWith("video/", true) || task.mimeType.startsWith("audio/", true)) && actualLen < 1024L) {
            throw IllegalStateException("Tệp tải về không hợp lệ hoặc quá nhỏ ($actualLen bytes)")
        }

        // Ensure every downloaded video is exported as a clean .mp4 container whenever MediaMuxer supports the codec
        val finalizedVideo = ensureMp4OutputForVideo(task, targetFile)
        val publicUri = exportFinishedFile(
            localFile = finalizedVideo.first,
            displayName = finalizedVideo.first.name,
            mimeType = finalizedVideo.second
        )
        repository.markCompleted(taskId, finalizedVideo.first.length(), publicUri)
        _events.tryEmit(EngineEvent.DownloadCompleted(taskId, finalizedVideo.first.name))
    }

    /**
     * Losslessly remuxes non-MP4 video containers (MKV/MOV/AVI/WebM/TS) into .mp4 without re-encoding.
     * Falls back gracefully to the original file if Android MediaMuxer does not support the codec.
     */
    private suspend fun ensureMp4OutputForVideo(
        task: DownloadEntity,
        downloadedFile: File
    ): Pair<File, String> {
        val isVideo = task.category == FileCategory.VIDEO || task.mimeType.startsWith("video/", true)
        if (!isVideo || task.extractAudioOnly) return downloadedFile to task.mimeType

        val isMp4Ext = downloadedFile.name.endsWith(".mp4", ignoreCase = true)
        val looksLikeTs = runCatching {
            FileInputStream(downloadedFile).use { input ->
                val buf = ByteArray(4096)
                val n = input.read(buf)
                if (n > 0) MediaExtractor.findMpegTsSyncOffset(buf.copyOf(n)) >= 0 else false
            }
        }.getOrDefault(false)

        if (isMp4Ext && !looksLikeTs) {
            return downloadedFile to "video/mp4"
        }

        val baseName = downloadedFile.nameWithoutExtension.ifBlank { "video_${task.id}" }
        val desiredMp4 = if (isMp4Ext) {
            downloadedFile
        } else {
            Formatters.ensureUniqueFile(
                downloadedFile.parentFile ?: repository.getDownloadsDirectory(),
                "$baseName.mp4"
            )
        }

        val remuxed = MediaTrackMuxer.remuxToMp4(downloadedFile, desiredMp4)
        if (remuxed) {
            if (!isMp4Ext && desiredMp4.absolutePath != downloadedFile.absolutePath) {
                runCatching { downloadedFile.delete() }
            }
            repository.updateFinalOutput(
                taskId = task.id,
                fileName = desiredMp4.name,
                localFilePath = desiredMp4.absolutePath,
                mimeType = "video/mp4",
                category = FileCategory.VIDEO,
                totalBytes = desiredMp4.length()
            )
            return desiredMp4 to "video/mp4"
        }
        return downloadedFile to task.mimeType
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
        val lower = url.lowercase(Locale.US)
        val path = lower.substringBefore('?').substringBefore('#')
        return path.endsWith(".m3u8") ||
            lower.contains(".m3u8?") ||
            lower.contains("format=m3u8") ||
            lower.contains("type=hls") ||
            lower.contains("mpegurl") ||
            mimeType.contains("mpegurl", ignoreCase = true)
    }

    private fun isDashTask(url: String, mimeType: String): Boolean {
        val lower = url.lowercase(Locale.US)
        val path = lower.substringBefore('?').substringBefore('#')
        return path.endsWith(".mpd") ||
            lower.contains(".mpd?") ||
            lower.contains("#dash_rep=") ||
            lower.contains("format=dash") ||
            lower.contains("dash+xml") ||
            mimeType.contains("dash+xml", ignoreCase = true)
    }

    private fun decryptAes128(data: ByteArray, key: ByteArray, iv: ByteArray): ByteArray {
        if (data.isEmpty()) return data
        val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(iv))
        return cipher.doFinal(data)
    }

    /**
     * Resumable multi-threaded HLS (.m3u8) downloader with AES-128 decryption,
     * #EXT-X-MAP init, #EXT-X-BYTERANGE, exponential backoff retry, bandwidth limiting,
     * and lossless remux to .mp4.
     */
    private suspend fun executeHlsDownload(
        task: DownloadEntity,
        customHeaders: Map<String, String>
    ) = coroutineScope {
        val ua = task.userAgent?.takeIf { it.isNotBlank() } ?: LinkProbe.DEFAULT_USER_AGENT
        val targetFile = File(task.localFilePath)
        targetFile.parentFile?.mkdirs()

        val rawStreamFile = File(targetFile.parentFile, "${targetFile.name}.src_tmp")
        val tempDir = getTempSegmentDir(task.id, targetFile.parentFile)

        val discoveredAudioUrl = downloadHlsPlaylistToFile(
            taskId = task.id,
            playlistInputUrl = task.url,
            outputFile = rawStreamFile,
            tempDir = tempDir,
            threadCount = task.threadCount,
            userAgent = ua,
            referer = task.referer,
            cookie = task.cookie,
            customHeaders = customHeaders,
            reportProgress = true,
            taskFileName = task.fileName
        )

        if (task.extractAudioOnly) {
            val finalized = finalizeExtractedAudio(task, rawStreamFile, targetFile)
            cleanupTempSegmentDir(task.id, targetFile.parentFile)
            _events.tryEmit(EngineEvent.DownloadCompleted(task.id, finalized.name))
            return@coroutineScope
        }

        val audioHlsOrDirect = task.secondaryAudioUrl?.takeIf { it.isNotBlank() } ?: discoveredAudioUrl
        var mp4Ready = false
        if (!audioHlsOrDirect.isNullOrBlank()) {
            val tempAudioFile = File(targetFile.parentFile, "${targetFile.name}.aud_tmp")
            val audioTempDir = File(tempDir, "audio")
            try {
                if (isHlsTask(audioHlsOrDirect, "")) {
                    downloadHlsPlaylistToFile(
                        taskId = task.id,
                        playlistInputUrl = audioHlsOrDirect,
                        outputFile = tempAudioFile,
                        tempDir = audioTempDir,
                        threadCount = task.threadCount.coerceAtMost(6),
                        userAgent = ua,
                        referer = task.referer,
                        cookie = task.cookie,
                        customHeaders = customHeaders,
                        reportProgress = false,
                        taskFileName = task.fileName
                    )
                } else {
                    downloadDirectUrlToFile(audioHlsOrDirect, tempAudioFile, ua, task.referer, task.cookie, customHeaders)
                }
                mp4Ready = MediaTrackMuxer.muxVideoAndAudioToMp4(rawStreamFile, tempAudioFile, targetFile)
            } catch (_: Exception) {
                mp4Ready = false
            } finally {
                runCatching { tempAudioFile.delete() }
            }
        }

        if (!mp4Ready) {
            mp4Ready = MediaTrackMuxer.remuxToMp4(rawStreamFile, targetFile)
        }
        if (!mp4Ready && rawStreamFile.exists() && rawStreamFile.length() > 1024L) {
            rawStreamFile.copyTo(targetFile, overwrite = true)
        }
        runCatching { rawStreamFile.delete() }
        cleanupTempSegmentDir(task.id, targetFile.parentFile)

        val finalSize = targetFile.length()
        if (finalSize < 1024L) {
            throw IllegalStateException("Tệp HLS tải về không hợp lệ hoặc quá nhỏ ($finalSize bytes)")
        }
        val finalMp4Name = if (targetFile.name.endsWith(".mp4", true)) targetFile.name else "${targetFile.nameWithoutExtension}.mp4"
        val finalFile = if (finalMp4Name != targetFile.name) {
            val renamed = Formatters.ensureUniqueFile(targetFile.parentFile ?: repository.getDownloadsDirectory(), finalMp4Name)
            if (targetFile.renameTo(renamed)) renamed else targetFile
        } else {
            targetFile
        }

        repository.updateFinalOutput(
            taskId = task.id,
            fileName = finalFile.name,
            localFilePath = finalFile.absolutePath,
            mimeType = "video/mp4",
            category = FileCategory.VIDEO,
            totalBytes = finalFile.length()
        )
        val publicUri = exportFinishedFile(finalFile, finalFile.name, "video/mp4")
        repository.markCompleted(task.id, finalFile.length(), publicUri)
        _events.tryEmit(EngineEvent.DownloadCompleted(task.id, finalFile.name))
    }

    /**
     * Resumable multi-threaded DASH (.mpd) segment downloader with lossless MP4 muxing.
     */
    private suspend fun executeDashDownload(
        task: DownloadEntity,
        customHeaders: Map<String, String>
    ) = coroutineScope {
        val ua = task.userAgent?.takeIf { it.isNotBlank() } ?: LinkProbe.DEFAULT_USER_AGENT
        val mpdUrl = task.url.substringBefore("#dash_rep=")
        val desiredRepId = task.url.substringAfter("#dash_rep=", "").takeIf { it.isNotBlank() }

        val (fetchedUrl, xml) = executeWithBackoff(maxAttempts = 3) {
            MediaExtractor.executeWithHeaderFallback(
                client = client,
                url = mpdUrl,
                userAgent = ua,
                referer = task.referer,
                cookie = task.cookie,
                customHeaders = customHeaders,
                retryOnNonMediaBlock = true
            ).use { resp ->
                if (resp.code in setOf(401, 403)) throw HttpForbiddenException(resp.code, "Lỗi tải DASH HTTP ${resp.code}")
                if (isRetryableHttpCode(resp.code)) throw TransientHttpException(resp.code, "HTTP ${resp.code}")
                if (!resp.isSuccessful) throw IllegalStateException("Lỗi tải DASH HTTP ${resp.code}")
                resp.request.url.toString() to resp.body?.string().orEmpty()
            }
        }
        if (!xml.contains("<MPD", ignoreCase = true)) {
            throw IllegalStateException("Máy chủ không trả về manifest DASH (.mpd) hợp lệ")
        }

        val parsed = PlaylistParser.parseDashMpd(xml, fetchedUrl)
        val wantsAudio = task.extractAudioOnly || task.category == FileCategory.AUDIO
        val chosenVideo = if (!wantsAudio) {
            parsed.videoTracks.firstOrNull { desiredRepId != null && it.id == desiredRepId }
                ?: parsed.videoTracks.firstOrNull()
        } else null
        val chosenAudio = if (wantsAudio) {
            parsed.audioTracks.firstOrNull { desiredRepId != null && it.id == desiredRepId }
                ?: parsed.audioTracks.firstOrNull()
        } else {
            chosenVideo?.companionAudio ?: parsed.audioTracks.firstOrNull()
        }

        val mainTrack = (if (wantsAudio) chosenAudio else chosenVideo)
            ?: throw IllegalStateException("Không tìm thấy luồng media trong tệp DASH")

        val targetFile = File(task.localFilePath)
        targetFile.parentFile?.mkdirs()
        val tempDir = getTempSegmentDir(task.id, targetFile.parentFile)
        val rawVideoFile = File(targetFile.parentFile, "${targetFile.name}.src_tmp")
        val rawAudioFile = File(targetFile.parentFile, "${targetFile.name}.aud_tmp")

        repository.updateStatus(task.id, DownloadStatus.DOWNLOADING, 0L, null)

        if (mainTrack.isSingleFileBaseUrl && !mainTrack.baseUrl.isNullOrBlank()) {
            downloadDirectUrlToFile(mainTrack.baseUrl, rawVideoFile, ua, task.referer, task.cookie, customHeaders)
        } else {
            downloadDashSegmentsToFile(
                taskId = task.id,
                taskFileName = task.fileName,
                segments = mainTrack.segments,
                outputFile = rawVideoFile,
                tempDir = File(tempDir, "video"),
                threadCount = task.threadCount,
                userAgent = ua,
                referer = task.referer,
                cookie = task.cookie,
                customHeaders = customHeaders,
                reportProgress = true
            )
        }

        if (wantsAudio) {
            val finalized = finalizeExtractedAudio(task, rawVideoFile, targetFile)
            cleanupTempSegmentDir(task.id, targetFile.parentFile)
            _events.tryEmit(EngineEvent.DownloadCompleted(task.id, finalized.name))
            return@coroutineScope
        }

        var mp4Ready = false
        if (chosenAudio != null) {
            try {
                if (chosenAudio.isSingleFileBaseUrl && !chosenAudio.baseUrl.isNullOrBlank()) {
                    downloadDirectUrlToFile(chosenAudio.baseUrl, rawAudioFile, ua, task.referer, task.cookie, customHeaders)
                } else {
                    downloadDashSegmentsToFile(
                        taskId = task.id,
                        taskFileName = task.fileName,
                        segments = chosenAudio.segments,
                        outputFile = rawAudioFile,
                        tempDir = File(tempDir, "audio"),
                        threadCount = task.threadCount.coerceAtMost(6),
                        userAgent = ua,
                        referer = task.referer,
                        cookie = task.cookie,
                        customHeaders = customHeaders,
                        reportProgress = false
                    )
                }
                mp4Ready = MediaTrackMuxer.muxVideoAndAudioToMp4(rawVideoFile, rawAudioFile, targetFile)
            } catch (_: Exception) {
                mp4Ready = false
            } finally {
                runCatching { rawAudioFile.delete() }
            }
        }

        if (!mp4Ready) {
            mp4Ready = MediaTrackMuxer.remuxToMp4(rawVideoFile, targetFile)
        }
        if (!mp4Ready && rawVideoFile.exists() && rawVideoFile.length() > 1024L) {
            rawVideoFile.copyTo(targetFile, overwrite = true)
        }
        runCatching { rawVideoFile.delete() }
        cleanupTempSegmentDir(task.id, targetFile.parentFile)

        val finalSize = targetFile.length()
        if (finalSize < 1024L) {
            throw IllegalStateException("Tệp DASH tải về không hợp lệ hoặc quá nhỏ ($finalSize bytes)")
        }
        val finalMp4Name = if (targetFile.name.endsWith(".mp4", true)) targetFile.name else "${targetFile.nameWithoutExtension}.mp4"
        val finalFile = if (finalMp4Name != targetFile.name) {
            val renamed = Formatters.ensureUniqueFile(targetFile.parentFile ?: repository.getDownloadsDirectory(), finalMp4Name)
            if (targetFile.renameTo(renamed)) renamed else targetFile
        } else {
            targetFile
        }
        repository.updateFinalOutput(task.id, finalFile.name, finalFile.absolutePath, "video/mp4", FileCategory.VIDEO, finalFile.length())
        val publicUri = exportFinishedFile(finalFile, finalFile.name, "video/mp4")
        repository.markCompleted(task.id, finalFile.length(), publicUri)
        _events.tryEmit(EngineEvent.DownloadCompleted(task.id, finalFile.name))
    }

    private suspend fun downloadDashSegmentsToFile(
        taskId: Long,
        taskFileName: String,
        segments: List<PlaylistParser.DashSegment>,
        outputFile: File,
        tempDir: File,
        threadCount: Int,
        userAgent: String,
        referer: String?,
        cookie: String?,
        customHeaders: Map<String, String>,
        reportProgress: Boolean
    ) = coroutineScope {
        if (segments.isEmpty()) throw IllegalStateException("Không tìm thấy phân đoạn trong tệp DASH")
        tempDir.mkdirs()

        val partFiles = Array(segments.size) { idx ->
            File(tempDir, "dash_${idx.toString().padStart(6, '0')}.part")
        }
        var preDownloadedBytes = 0L
        var preCompletedSegs = 0L
        partFiles.forEach { pf ->
            if (pf.exists() && pf.length() > 0L) {
                preDownloadedBytes += pf.length()
                preCompletedSegs++
            }
        }

        val totalBytesCounter = AtomicLong(preDownloadedBytes)
        val completedSegs = AtomicLong(preCompletedSegs)
        val semaphore = Semaphore(threadCount.coerceIn(1, 16))

        val tickerJob = if (reportProgress) {
            launch {
                var lastBytes = preDownloadedBytes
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
                        repository.updateMetadata(taskId, estTotal, true, taskFileName, "application/dash+xml", null)
                    }
                    liveTelemetryMap[taskId] = LiveTaskTelemetry(taskId, speed, cur, emptyList())
                    publishTelemetry()
                    repository.updateProgress(taskId, cur, speed)
                }
            }
        } else null

        try {
            segments.mapIndexed { idx, seg ->
                async(Dispatchers.IO) {
                    val partFile = partFiles[idx]
                    if (partFile.exists() && partFile.length() > 0L) return@async
                    semaphore.withPermit {
                        val extra = if (!seg.byteRange.isNullOrBlank()) {
                            mapOf("Range" to "bytes=${seg.byteRange}")
                        } else emptyMap()
                        val bytes = executeWithBackoff {
                            MediaExtractor.executeWithHeaderFallback(
                                client = client,
                                url = seg.url,
                                userAgent = userAgent,
                                referer = referer,
                                cookie = cookie,
                                extraHeaders = extra,
                                customHeaders = customHeaders
                            ).use { resp ->
                                if (resp.code in setOf(401, 403)) throw HttpForbiddenException(resp.code, "Lỗi phân đoạn DASH HTTP ${resp.code}")
                                if (isRetryableHttpCode(resp.code)) throw TransientHttpException(resp.code, "HTTP ${resp.code}")
                                if (!resp.isSuccessful && resp.code != 206) {
                                    throw IllegalStateException("Lỗi phân đoạn DASH HTTP ${resp.code}")
                                }
                                resp.body?.bytes() ?: ByteArray(0)
                            }
                        }
                        bandwidthLimiter.acquire(bytes.size)
                        val tmpPart = File(tempDir, "${partFile.name}.writing")
                        FileOutputStream(tmpPart).use { it.write(bytes) }
                        if (!tmpPart.renameTo(partFile)) {
                            tmpPart.copyTo(partFile, overwrite = true)
                            tmpPart.delete()
                        }
                        totalBytesCounter.addAndGet(bytes.size.toLong())
                        completedSegs.incrementAndGet()
                    }
                }
            }.awaitAll()

            val copyBuffer = ByteArray(SEGMENT_IO_BUFFER_BYTES)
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
        }
    }

    private suspend fun downloadHlsPlaylistToFile(
        taskId: Long,
        playlistInputUrl: String,
        outputFile: File,
        tempDir: File,
        threadCount: Int,
        userAgent: String,
        referer: String?,
        cookie: String?,
        customHeaders: Map<String, String>,
        reportProgress: Boolean,
        taskFileName: String
    ): String? = coroutineScope {
        var playlistUrl = playlistInputUrl
        var playlistText = executeWithBackoff(maxAttempts = 3) {
            MediaExtractor.executeWithHeaderFallback(
                client = client,
                url = playlistUrl,
                userAgent = userAgent,
                referer = referer,
                cookie = cookie,
                retryOnNonMediaBlock = true,
                customHeaders = customHeaders
            ).use { resp ->
                if (resp.code in setOf(401, 403)) throw HttpForbiddenException(resp.code, "Lỗi tải HLS HTTP ${resp.code}")
                if (isRetryableHttpCode(resp.code)) throw TransientHttpException(resp.code, "HTTP ${resp.code}")
                if (!resp.isSuccessful) throw IllegalStateException("Lỗi tải HLS HTTP ${resp.code}")
                playlistUrl = resp.request.url.toString()
                resp.body?.string().orEmpty()
            }
        }
        if (!PlaylistParser.isHlsPlaylist(playlistText)) {
            throw IllegalStateException("Máy chủ không trả về danh sách phát HLS hợp lệ")
        }

        var discoveredAudioUrl: String? = null
        var hops = 0
        while (PlaylistParser.isMasterHlsPlaylist(playlistText) && hops < 2) {
            hops++
            val master = PlaylistParser.parseHlsMaster(playlistText, playlistUrl)
            if (discoveredAudioUrl == null) {
                discoveredAudioUrl = master.audioTracks.firstOrNull { it.isDefault }?.url
                    ?: master.audioTracks.firstOrNull()?.url
            }
            val bestVariant = master.variants.firstOrNull() ?: break
            playlistUrl = bestVariant.url
            if (bestVariant.companionAudio != null) {
                discoveredAudioUrl = bestVariant.companionAudio.url
            }
            playlistText = executeWithBackoff(maxAttempts = 3) {
                MediaExtractor.executeWithHeaderFallback(
                    client = client,
                    url = playlistUrl,
                    userAgent = userAgent,
                    referer = referer,
                    cookie = cookie,
                    retryOnNonMediaBlock = true,
                    customHeaders = customHeaders
                ).use { resp ->
                    if (isRetryableHttpCode(resp.code)) throw TransientHttpException(resp.code, "HTTP ${resp.code}")
                    if (!resp.isSuccessful) throw IllegalStateException("Lỗi tải playlist HTTP ${resp.code}")
                    playlistUrl = resp.request.url.toString()
                    resp.body?.string().orEmpty()
                }
            }
        }

        val parsedMedia = PlaylistParser.parseHlsMediaPlaylist(playlistText, playlistUrl)
        if (parsedMedia.hasUnsupportedDrm) {
            throw IllegalStateException("Luồng HLS sử dụng mã hóa DRM không hỗ trợ (${parsedMedia.unsupportedDrmMethod})")
        }
        val segments = parsedMedia.segments
        if (segments.isEmpty()) {
            throw IllegalStateException("Không tìm thấy phân đoạn video trong luồng HLS")
        }

        val keyCache = ConcurrentHashMap<String, ByteArray>()
        outputFile.parentFile?.mkdirs()
        tempDir.mkdirs()

        val partFiles = Array(segments.size) { idx ->
            File(tempDir, "seg_${idx.toString().padStart(6, '0')}.part")
        }

        var preDownloadedBytes = 0L
        var preCompletedSegs = 0L
        partFiles.forEach { pf ->
            if (pf.exists() && pf.length() > 0L) {
                preDownloadedBytes += pf.length()
                preCompletedSegs++
            }
        }

        if (reportProgress) {
            repository.updateStatus(taskId, DownloadStatus.DOWNLOADING, 0L, null)
        }
        val totalBytesCounter = AtomicLong(preDownloadedBytes)
        val completedSegs = AtomicLong(preCompletedSegs)
        val semaphore = Semaphore(threadCount.coerceIn(1, 16))

        val tickerJob = if (reportProgress) {
            launch {
                var lastBytes = preDownloadedBytes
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
                        repository.updateMetadata(taskId, estTotal, true, taskFileName, "application/vnd.apple.mpegurl", null)
                    }
                    liveTelemetryMap[taskId] = LiveTaskTelemetry(taskId, speed, cur, emptyList())
                    publishTelemetry()
                    repository.updateProgress(taskId, cur, speed)
                }
            }
        } else null

        try {
            segments.mapIndexed { idx, spec ->
                async(Dispatchers.IO) {
                    val partFile = partFiles[idx]
                    if (partFile.exists() && partFile.length() > 0L) {
                        return@async // Resume support: skip already downloaded valid segment!
                    }
                    semaphore.withPermit {
                        val rangeExtra = spec.byteRange?.let { mapOf("Range" to it.toRangeHeader()) } ?: emptyMap()
                        val rawBytes = executeWithBackoff {
                            MediaExtractor.executeWithHeaderFallback(
                                client = client,
                                url = spec.url,
                                userAgent = userAgent,
                                referer = referer,
                                cookie = cookie,
                                extraHeaders = rangeExtra,
                                customHeaders = customHeaders
                            ).use { resp ->
                                if (resp.code in setOf(401, 403)) throw HttpForbiddenException(resp.code, "Lỗi phân đoạn HLS HTTP ${resp.code}")
                                if (isRetryableHttpCode(resp.code)) throw TransientHttpException(resp.code, "HTTP ${resp.code}")
                                if (!resp.isSuccessful && resp.code != 206) {
                                    throw IllegalStateException("Lỗi phân đoạn HLS HTTP ${resp.code}")
                                }
                                resp.body?.bytes() ?: ByteArray(0)
                            }
                        }
                        bandwidthLimiter.acquire(rawBytes.size)
                        val decryptedBytes = if (!spec.keyUrl.isNullOrBlank()) {
                            val keyBytes = keyCache[spec.keyUrl] ?: executeWithBackoff(maxAttempts = 3) {
                                MediaExtractor.executeWithHeaderFallback(
                                    client = client,
                                    url = spec.keyUrl,
                                    userAgent = userAgent,
                                    referer = referer,
                                    cookie = cookie,
                                    customHeaders = customHeaders
                                ).use { kr ->
                                    if (isRetryableHttpCode(kr.code)) throw TransientHttpException(kr.code, "HTTP ${kr.code}")
                                    if (!kr.isSuccessful) throw IllegalStateException("Lỗi tải khóa giải mã HLS ${kr.code}")
                                    val k = kr.body?.bytes() ?: ByteArray(0)
                                    if (k.size != 16) throw IllegalStateException("Khóa giải mã HLS không hợp lệ (${k.size} bytes)")
                                    keyCache.putIfAbsent(spec.keyUrl, k) ?: k
                                }
                            }
                            val iv = spec.ivBytes ?: PlaylistParser.buildSequenceIv(spec.sequenceNumber)
                            decryptAes128(rawBytes, keyBytes, iv)
                        } else {
                            rawBytes
                        }
                        val finalBytes = MediaExtractor.stripDisguisedImageHeaderIfTs(decryptedBytes)
                        val tmpPart = File(tempDir, "${partFile.name}.writing")
                        FileOutputStream(tmpPart).use { it.write(finalBytes) }
                        if (!tmpPart.renameTo(partFile)) {
                            tmpPart.copyTo(partFile, overwrite = true)
                            tmpPart.delete()
                        }
                        totalBytesCounter.addAndGet(finalBytes.size.toLong())
                        completedSegs.incrementAndGet()
                    }
                }
            }.awaitAll()

            val copyBuffer = ByteArray(SEGMENT_IO_BUFFER_BYTES)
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
            repository.updateFinalOutput(task.id, finalFile.name, finalFile.absolutePath, extracted.mimeType, FileCategory.AUDIO, finalSize)
            val publicUri = exportFinishedFile(finalFile, finalFile.name, extracted.mimeType)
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
        userAgent: String,
        customHeaders: Map<String, String>
    ): File {
        val audioUrl = task.secondaryAudioUrl.orEmpty()
        val tempAudioFile = File(outputVideoFile.parentFile, "${outputVideoFile.name}.aud_tmp")
        return try {
            downloadDirectUrlToFile(audioUrl, tempAudioFile, userAgent, task.referer, task.cookie, customHeaders)
            var mp4Muxed = MediaTrackMuxer.muxVideoAndAudioToMp4(tempVideoFile, tempAudioFile, outputVideoFile)
            if (!mp4Muxed) {
                mp4Muxed = MediaTrackMuxer.remuxToMp4(tempVideoFile, outputVideoFile)
            }
            if (!mp4Muxed) {
                if (tempVideoFile.exists() && tempVideoFile.length() > 1024L) {
                    tempVideoFile.copyTo(outputVideoFile, overwrite = true)
                } else {
                    throw IllegalStateException("Không thể ghép luồng video và âm thanh")
                }
            }
            val finalFile = if (!outputVideoFile.name.endsWith(".mp4", true) && mp4Muxed) {
                val renamed = Formatters.ensureUniqueFile(
                    outputVideoFile.parentFile ?: repository.getDownloadsDirectory(),
                    "${outputVideoFile.nameWithoutExtension}.mp4"
                )
                if (outputVideoFile.renameTo(renamed)) renamed else outputVideoFile
            } else {
                outputVideoFile
            }
            val finalSize = finalFile.length()
            repository.updateFinalOutput(task.id, finalFile.name, finalFile.absolutePath, "video/mp4", FileCategory.VIDEO, finalSize)
            val publicUri = exportFinishedFile(finalFile, finalFile.name, "video/mp4")
            repository.markCompleted(task.id, finalSize, publicUri)
            finalFile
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
        cookie: String? = null,
        customHeaders: Map<String, String> = emptyMap()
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

        executeWithBackoff {
            MediaExtractor.executeWithHeaderFallback(
                client = client,
                url = url,
                userAgent = userAgent,
                referer = referer,
                cookie = cookie,
                customHeaders = customHeaders
            ).use { resp ->
                if (resp.code in setOf(401, 403)) {
                    throw HttpForbiddenException(resp.code, "Lỗi tải luồng âm thanh kèm theo (HTTP ${resp.code})")
                }
                if (isRetryableHttpCode(resp.code)) {
                    throw TransientHttpException(resp.code, "HTTP ${resp.code}")
                }
                if (!resp.isSuccessful) {
                    throw IllegalStateException("Lỗi tải luồng âm thanh kèm theo (HTTP ${resp.code})")
                }
                val respMime = resp.header("Content-Type").orEmpty().lowercase(Locale.US)
                if (respMime.startsWith("text/") || respMime.contains("html") || respMime.contains("json")) {
                    throw IllegalStateException("Luồng âm thanh trả về dữ liệu không hợp lệ ($respMime)")
                }
                val body = resp.body ?: throw IllegalStateException("Phản hồi âm thanh rỗng")
                val buffer = ByteArray(SEGMENT_IO_BUFFER_BYTES)
                FileOutputStream(targetFile).use { out ->
                    body.byteStream().use { input ->
                        while (isActive) {
                            val read = input.read(buffer)
                            if (read == -1) break
                            bandwidthLimiter.acquire(read)
                            out.write(buffer, 0, read)
                        }
                    }
                }
            }
        }
    }

    /**
     * Downloads a byte-range segment concurrently using FileChannel positional writes
     * with exponential backoff retry on transient network drops / Wi-Fi <-> 4G handoff.
     */
    private suspend fun downloadSegmentRangeWithRetry(
        task: DownloadEntity,
        segment: DownloadSegmentEntity,
        targetFile: File,
        userAgent: String,
        customHeaders: Map<String, String>,
        progressArray: AtomicLongArray,
        segmentArrayIndex: Int
    ): Boolean = coroutineScope {
        val segTotal = segment.totalSegmentBytes
        if (segTotal > 0 && progressArray.get(segmentArrayIndex) >= segTotal) {
            return@coroutineScope true
        }
        if (MediaExtractor.isGoogleVideoPlaybackUrl(task.url)) {
            return@coroutineScope false
        }

        executeWithBackoff {
            val alreadyDone = progressArray.get(segmentArrayIndex)
            if (segTotal > 0 && alreadyDone >= segTotal) return@executeWithBackoff true
            val currentStart = segment.startByte + alreadyDone

            MediaExtractor.executeWithHeaderFallback(
                client = client,
                url = task.url,
                userAgent = userAgent,
                referer = task.referer,
                cookie = task.cookie,
                extraHeaders = mapOf("Range" to "bytes=$currentStart-${segment.endByte}"),
                customHeaders = customHeaders
            ).use { resp ->
                if (resp.code == 200 && currentStart > 0L) {
                    return@use false
                }
                if (resp.code in setOf(401, 403)) {
                    throw HttpForbiddenException(resp.code, "Máy chủ trả về mã lỗi HTTP ${resp.code}")
                }
                if (isRetryableHttpCode(resp.code)) {
                    throw TransientHttpException(resp.code, "HTTP ${resp.code}")
                }
                if (!resp.isSuccessful && resp.code != 206) {
                    throw IllegalStateException("Máy chủ trả về mã lỗi HTTP ${resp.code}")
                }
                val respMime = resp.header("Content-Type").orEmpty().lowercase(Locale.US)
                if (respMime.contains("mpegurl")) {
                    throw DetectedHlsPlaylistException(resp.request.url.toString())
                }
                if (respMime.contains("dash+xml")) {
                    throw DetectedDashManifestException(resp.request.url.toString())
                }
                val expectsMedia = task.mimeType.startsWith("video/", true) || task.mimeType.startsWith("audio/", true)
                if (expectsMedia &&
                    (respMime.startsWith("image/", true) || respMime.startsWith("text/") || respMime.contains("html") || respMime.contains("json"))
                ) {
                    return@use false
                }
                val body = resp.body ?: throw IOException("Phản hồi rỗng từ máy chủ")
                var writtenInSeg = alreadyDone
                val buffer = ByteArray(SEGMENT_IO_BUFFER_BYTES)
                RandomAccessFile(targetFile, "rw").use { raf ->
                    val channel = raf.channel
                    body.byteStream().use { input ->
                        if (expectsMedia && segment.startByte == 0L && alreadyDone == 0L) {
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
                                if (MediaExtractor.isDashManifestBytes(headBytes)) {
                                    throw DetectedDashManifestException(resp.request.url.toString())
                                }
                                if (MediaExtractor.isHtmlBytes(headBytes) ||
                                    MediaExtractor.isJsonBytes(headBytes) ||
                                    MediaExtractor.isRealImageBytes(headBytes)
                                ) {
                                    throw IllegalStateException("Máy chủ trả về tệp ảnh/trang web/JSON thay vì video ($respMime)")
                                }
                                val tsOffset = MediaExtractor.findMpegTsSyncOffset(headBytes).coerceAtLeast(0).coerceAtMost(headLen)
                                val firstWrite = if (segTotal > 0) {
                                    (segTotal - writtenInSeg).toInt().coerceAtMost(headLen - tsOffset)
                                } else {
                                    headLen - tsOffset
                                }
                                if (firstWrite > 0) {
                                    bandwidthLimiter.acquire(firstWrite)
                                    val byteBuf = ByteBuffer.wrap(headBuf, tsOffset, firstWrite)
                                    var pos = segment.startByte + writtenInSeg
                                    while (byteBuf.hasRemaining()) {
                                        pos += channel.write(byteBuf, pos)
                                    }
                                    writtenInSeg += firstWrite
                                    progressArray.set(segmentArrayIndex, writtenInSeg)
                                }
                            }
                        }
                        while (isActive && (segTotal <= 0 || writtenInSeg < segTotal)) {
                            val read = input.read(buffer)
                            if (read == -1) break
                            val maxAllowed = if (segTotal > 0) (segTotal - writtenInSeg).toInt().coerceAtMost(read) else read
                            if (maxAllowed > 0) {
                                bandwidthLimiter.acquire(maxAllowed)
                                val byteBuf = ByteBuffer.wrap(buffer, 0, maxAllowed)
                                var pos = segment.startByte + writtenInSeg
                                while (byteBuf.hasRemaining()) {
                                    pos += channel.write(byteBuf, pos)
                                }
                                writtenInSeg += maxAllowed
                                progressArray.set(segmentArrayIndex, writtenInSeg)
                            }
                            if (segTotal > 0 && writtenInSeg >= segTotal) break
                        }
                    }
                }
                true
            }
        }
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
            var plainFinished = false
            try {
                val req = Request.Builder()
                    .url(cleanUrl)
                    .get()
                    .apply { MediaExtractor.applyGoogleVideoHeaders(this, url, userAgent, referer, cookie) }
                    .build()
                client.newCall(req).execute().use { resp ->
                    if (resp.code in setOf(401, 403)) throw HttpForbiddenException(resp.code, "$errorPrefix HTTP ${resp.code}")
                    if (!resp.isSuccessful && resp.code != 206) throw IllegalStateException("$errorPrefix HTTP ${resp.code}")
                    val respMime = resp.header("Content-Type").orEmpty().lowercase(Locale.US)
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
                            bandwidthLimiter.acquire(read)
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
            }
            if (plainFinished) return@coroutineScope

            val chunkBytes = 2L * 1024L * 1024L
            for (useQueryRange in listOf(true, false)) {
                if (!isActive) return@coroutineScope
                val modeStartOffset = offset
                var modeSucceeded = false
                try {
                    while (isActive) {
                        if (knownLen > 0L && offset >= knownLen) {
                            modeSucceeded = true
                            break
                        }
                        val endByte = if (knownLen > 0L) minOf(offset + chunkBytes - 1L, knownLen - 1L) else offset + chunkBytes - 1L
                        val reqUrl = if (useQueryRange) MediaExtractor.withGoogleVideoRange(url, offset, endByte) else cleanUrl
                        val req = Request.Builder()
                            .url(reqUrl)
                            .get()
                            .apply {
                                if (!useQueryRange) header("Range", "bytes=$offset-$endByte")
                                MediaExtractor.applyGoogleVideoHeaders(this, url, userAgent, referer, cookie)
                            }
                            .build()
                        var chunkRead = 0L
                        val reqStart = offset
                        val requestedSize = (endByte - reqStart) + 1L
                        client.newCall(req).execute().use { resp ->
                            if (resp.code in setOf(401, 403)) throw HttpForbiddenException(resp.code, "$errorPrefix HTTP ${resp.code}")
                            if (resp.code == 416 && offset > 0L) {
                                modeSucceeded = true
                                return@use
                            }
                            if (!resp.isSuccessful && resp.code != 206) throw IllegalStateException("$errorPrefix HTTP ${resp.code}")
                            val respMime = resp.header("Content-Type").orEmpty().lowercase(Locale.US)
                            if (respMime.startsWith("text/") || respMime.contains("html") || respMime.contains("json")) {
                                throw IllegalStateException("Máy chủ trả về trang web/lỗi thay vì file media ($respMime)")
                            }
                            val contentRangeTotal = resp.header("Content-Range")?.substringAfter('/', "")?.toLongOrNull()?.takeIf { it > 0L }
                            if (knownLen <= 0L && contentRangeTotal != null) {
                                knownLen = contentRangeTotal
                                onTotalBytesKnown?.invoke(knownLen)
                            }
                            val body = resp.body ?: throw IllegalStateException("Phản hồi rỗng từ máy chủ")
                            val fullFileResp = isFullFileResponse(resp.code, useQueryRange, body.contentLength(), knownLen, requestedSize)
                            if (fullFileResp && reqStart > 0L) {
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
                                    bandwidthLimiter.acquire(read)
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
                            if (offset > 0L && (knownLen <= 0L || offset >= knownLen)) modeSucceeded = true
                            break
                        }
                        offset += chunkRead
                        if (knownLen <= 0L && chunkRead < requestedSize) {
                            modeSucceeded = true
                            break
                        }
                    }
                    if (modeSucceeded && (knownLen <= 0L || offset >= knownLen)) return@coroutineScope
                } catch (ex: HttpForbiddenException) {
                    lastForbidden = ex
                    if (offset == modeStartOffset && modeStartOffset > 0L) continue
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
        customHeaders: Map<String, String>,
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
                        repository.updateMetadata(task.id, len, false, task.fileName, task.mimeType, task.etag)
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
            retryOnNonMediaBlock = expectsMedia,
            customHeaders = customHeaders
        ).use { resp ->
            if (resp.code in setOf(401, 403)) {
                throw HttpForbiddenException(resp.code, "Máy chủ trả về mã lỗi HTTP ${resp.code}")
            }
            if (isRetryableHttpCode(resp.code)) {
                throw TransientHttpException(resp.code, "HTTP ${resp.code}")
            }
            if (!resp.isSuccessful) {
                throw IllegalStateException("Máy chủ trả về mã lỗi HTTP ${resp.code}")
            }
            val respMime = resp.header("Content-Type").orEmpty().lowercase(Locale.US)
            if (respMime.contains("mpegurl")) {
                throw DetectedHlsPlaylistException(resp.request.url.toString())
            }
            if (respMime.contains("dash+xml")) {
                throw DetectedDashManifestException(resp.request.url.toString())
            }
            val isSuspiciousMime = expectsMedia &&
                (respMime.startsWith("image/", true) || respMime.startsWith("text/") ||
                    respMime.contains("html") || respMime.contains("json"))
            val body = resp.body ?: throw IllegalStateException("Phản hồi rỗng từ máy chủ")
            val contentLength = body.contentLength()
            var written = 0L
            val buffer = ByteArray(SEGMENT_IO_BUFFER_BYTES)
            RandomAccessFile(targetFile, "rw").use { raf ->
                raf.setLength(0L)
                body.byteStream().use { input ->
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
                        if (MediaExtractor.isDashManifestBytes(headBytes)) {
                            throw DetectedDashManifestException(resp.request.url.toString())
                        }
                        var writeOffset = 0
                        if (expectsMedia) {
                            if (MediaExtractor.isHtmlBytes(headBytes) ||
                                MediaExtractor.isJsonBytes(headBytes) ||
                                MediaExtractor.isRealImageBytes(headBytes)
                            ) {
                                throw IllegalStateException("Máy chủ trả về tệp ảnh/trang web/JSON thay vì video ($respMime)")
                            }
                            val tsOffset = MediaExtractor.findMpegTsSyncOffset(headBytes)
                            if (isSuspiciousMime) {
                                val isMediaMagic = MediaExtractor.isVideoOrAudioContainerMagic(headBytes)
                                if (!isMediaMagic) {
                                    throw IllegalStateException("Máy chủ trả về tệp ảnh/trang web thay vì video ($respMime)")
                                }
                            }
                            if (tsOffset > 0) {
                                writeOffset = tsOffset.coerceAtMost(headLen)
                            }
                        }
                        if (contentLength > 0 && task.totalBytes <= 0L) {
                            repository.updateMetadata(task.id, contentLength, false, task.fileName, task.mimeType, task.etag)
                        }
                        val firstWrite = headLen - writeOffset
                        if (firstWrite > 0) {
                            bandwidthLimiter.acquire(firstWrite)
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
                        bandwidthLimiter.acquire(read)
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
