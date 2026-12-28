package com.example.data.repository

import android.content.Context
import android.os.Environment
import com.example.data.local.BookmarkEntity
import com.example.data.local.BrowserHistoryEntity
import com.example.data.local.DownloadDao
import com.example.data.local.DownloadEntity
import com.example.data.local.DownloadSegmentEntity
import com.example.data.local.DownloadWithSegments
import com.example.data.model.DownloadStatus
import kotlinx.coroutines.flow.Flow
import java.io.File

class DownloadRepository(
    private val context: Context,
    private val dao: DownloadDao
) {
    val allDownloads: Flow<List<DownloadWithSegments>> = dao.observeAllDownloadsWithSegments()
    val bookmarks: Flow<List<BookmarkEntity>> = dao.observeBookmarks()
    val browserHistory: Flow<List<BrowserHistoryEntity>> = dao.observeBrowserHistory()

    fun getDownloadsDirectory(): File {
        val dir = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
            ?: File(context.filesDir, "Download")
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    fun observeDownload(taskId: Long): Flow<DownloadWithSegments?> = dao.observeDownloadWithSegments(taskId)

    suspend fun getDownload(taskId: Long): DownloadWithSegments? = dao.getDownloadWithSegments(taskId)

    suspend fun getDownloadsByStatuses(statuses: List<DownloadStatus>): List<DownloadEntity> =
        dao.getDownloadsByStatuses(statuses)

    suspend fun insertDownload(download: DownloadEntity): Long = dao.insertDownload(download)

    suspend fun updateDownload(download: DownloadEntity) = dao.updateDownload(download)

    suspend fun updateStatus(taskId: Long, status: DownloadStatus, speed: Long = 0L, error: String? = null) =
        dao.updateStatus(taskId, status, speed, error)

    suspend fun updateProgress(taskId: Long, downloadedBytes: Long, speed: Long) =
        dao.updateProgress(taskId, downloadedBytes, speed)

    suspend fun updateMetadata(
        taskId: Long,
        totalBytes: Long,
        supportsRanges: Boolean,
        fileName: String,
        mimeType: String,
        etag: String?
    ) = dao.updateMetadata(taskId, totalBytes, supportsRanges, fileName, mimeType, etag)

    suspend fun updateFinalOutput(
        taskId: Long,
        fileName: String,
        localFilePath: String,
        mimeType: String,
        category: com.example.data.model.FileCategory,
        totalBytes: Long
    ) = dao.updateFinalOutput(taskId, fileName, localFilePath, mimeType, category, totalBytes)

    suspend fun markCompleted(taskId: Long, downloadedBytes: Long, publicUri: String?) =
        dao.markCompleted(
            taskId = taskId,
            status = DownloadStatus.COMPLETED,
            downloadedBytes = downloadedBytes,
            completedAt = System.currentTimeMillis(),
            publicUri = publicUri
        )

    suspend fun replaceSegments(taskId: Long, segments: List<DownloadSegmentEntity>) {
        dao.deleteSegmentsForTask(taskId)
        dao.insertSegments(segments)
    }

    suspend fun getSegments(taskId: Long): List<DownloadSegmentEntity> = dao.getSegmentsForTask(taskId)

    suspend fun updateSegmentProgress(segmentId: Long, downloadedBytes: Long, isCompleted: Boolean) =
        dao.updateSegmentProgress(segmentId, downloadedBytes, isCompleted)

    suspend fun renameDownload(
        taskId: Long,
        fileName: String,
        localFilePath: String,
        category: com.example.data.model.FileCategory
    ) = dao.renameDownload(taskId, fileName, localFilePath, category)

    suspend fun updatePublicUri(taskId: Long, publicUri: String?) = dao.updatePublicUri(taskId, publicUri)

    suspend fun deleteDownload(task: DownloadEntity, deleteFile: Boolean) {
        if (deleteFile && task.localFilePath.isNotBlank()) {
            runCatching { File(task.localFilePath).delete() }
        }
        dao.deleteDownloadById(task.id)
    }

    suspend fun clearCompleted() {
        dao.deleteByStatus(DownloadStatus.COMPLETED)
    }

    suspend fun addBookmark(title: String, url: String, subtitle: String = "") {
        dao.insertBookmark(BookmarkEntity(title = title, url = url, subtitle = subtitle))
    }

    suspend fun deleteBookmark(id: Long) {
        dao.deleteBookmarkById(id)
    }

    suspend fun recordBrowserVisit(url: String, title: String) {
        val cleanUrl = url.trim()
        if (!cleanUrl.startsWith("http://", true) && !cleanUrl.startsWith("https://", true)) return
        val cleanTitle = title.trim().ifBlank { cleanUrl }
        val existing = dao.getHistoryByUrl(cleanUrl)
        val now = System.currentTimeMillis()
        if (existing != null) {
            val bestTitle = if (cleanTitle != cleanUrl) cleanTitle else existing.title
            dao.insertHistoryEntry(existing.copy(title = bestTitle, visitedAt = now))
        } else {
            dao.insertHistoryEntry(BrowserHistoryEntity(title = cleanTitle, url = cleanUrl, visitedAt = now))
        }
    }

    suspend fun deleteHistoryEntry(id: Long) {
        dao.deleteHistoryById(id)
    }

    suspend fun clearBrowserHistory() {
        dao.clearBrowserHistory()
    }
}
