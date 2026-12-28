package com.example.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import com.example.data.model.DownloadStatus
import kotlinx.coroutines.flow.Flow

@Dao
interface DownloadDao {

    @Transaction
    @Query("SELECT * FROM downloads ORDER BY createdAt DESC")
    fun observeAllDownloadsWithSegments(): Flow<List<DownloadWithSegments>>

    @Transaction
    @Query("SELECT * FROM downloads WHERE id = :taskId")
    fun observeDownloadWithSegments(taskId: Long): Flow<DownloadWithSegments?>

    @Transaction
    @Query("SELECT * FROM downloads WHERE id = :taskId")
    suspend fun getDownloadWithSegments(taskId: Long): DownloadWithSegments?

    @Query("SELECT * FROM downloads WHERE status IN (:statuses) ORDER BY createdAt ASC")
    suspend fun getDownloadsByStatuses(statuses: List<DownloadStatus>): List<DownloadEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertDownload(download: DownloadEntity): Long

    @Update
    suspend fun updateDownload(download: DownloadEntity)

    @Query("UPDATE downloads SET status = :status, speedBytesPerSec = :speed, errorMessage = :error WHERE id = :taskId")
    suspend fun updateStatus(
        taskId: Long,
        status: DownloadStatus,
        speed: Long = 0L,
        error: String? = null
    )

    @Query("UPDATE downloads SET downloadedBytes = :downloadedBytes, speedBytesPerSec = :speed WHERE id = :taskId")
    suspend fun updateProgress(taskId: Long, downloadedBytes: Long, speed: Long)

    @Query("UPDATE downloads SET totalBytes = :totalBytes, supportsRanges = :supportsRanges, fileName = :fileName, mimeType = :mimeType, etag = :etag WHERE id = :taskId")
    suspend fun updateMetadata(
        taskId: Long,
        totalBytes: Long,
        supportsRanges: Boolean,
        fileName: String,
        mimeType: String,
        etag: String?
    )

    @Query("UPDATE downloads SET fileName = :fileName, localFilePath = :localFilePath, mimeType = :mimeType, category = :category, totalBytes = :totalBytes WHERE id = :taskId")
    suspend fun updateFinalOutput(
        taskId: Long,
        fileName: String,
        localFilePath: String,
        mimeType: String,
        category: com.example.data.model.FileCategory,
        totalBytes: Long
    )

    @Query("UPDATE downloads SET status = :status, downloadedBytes = :downloadedBytes, speedBytesPerSec = 0, completedAt = :completedAt, publicUri = :publicUri WHERE id = :taskId")
    suspend fun markCompleted(
        taskId: Long,
        status: DownloadStatus = DownloadStatus.COMPLETED,
        downloadedBytes: Long,
        completedAt: Long,
        publicUri: String?
    )

    @Query("UPDATE downloads SET fileName = :fileName, localFilePath = :localFilePath, category = :category WHERE id = :taskId")
    suspend fun renameDownload(
        taskId: Long,
        fileName: String,
        localFilePath: String,
        category: com.example.data.model.FileCategory
    )

    @Query("UPDATE downloads SET publicUri = :publicUri WHERE id = :taskId")
    suspend fun updatePublicUri(taskId: Long, publicUri: String?)

    @Query("DELETE FROM downloads WHERE id = :taskId")
    suspend fun deleteDownloadById(taskId: Long)

    @Query("DELETE FROM downloads WHERE status = :status")
    suspend fun deleteByStatus(status: DownloadStatus)

    // Segments
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSegments(segments: List<DownloadSegmentEntity>)

    @Query("SELECT * FROM download_segments WHERE taskId = :taskId ORDER BY segmentIndex ASC")
    suspend fun getSegmentsForTask(taskId: Long): List<DownloadSegmentEntity>

    @Query("UPDATE download_segments SET downloadedBytes = :downloadedBytes, isCompleted = :isCompleted WHERE id = :segmentId")
    suspend fun updateSegmentProgress(segmentId: Long, downloadedBytes: Long, isCompleted: Boolean)

    @Query("DELETE FROM download_segments WHERE taskId = :taskId")
    suspend fun deleteSegmentsForTask(taskId: Long)

    // Bookmarks
    @Query("SELECT * FROM browser_bookmarks ORDER BY isPinned DESC, createdAt DESC")
    fun observeBookmarks(): Flow<List<BookmarkEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertBookmark(bookmark: BookmarkEntity): Long

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertBookmarks(bookmarks: List<BookmarkEntity>)

    @Query("DELETE FROM browser_bookmarks WHERE id = :id")
    suspend fun deleteBookmarkById(id: Long)

    @Query("SELECT COUNT(*) FROM browser_bookmarks")
    suspend fun getBookmarkCount(): Int

    // Browser History
    @Query("SELECT * FROM browser_history ORDER BY visitedAt DESC LIMIT 300")
    fun observeBrowserHistory(): Flow<List<BrowserHistoryEntity>>

    @Query("SELECT * FROM browser_history WHERE url = :url LIMIT 1")
    suspend fun getHistoryByUrl(url: String): BrowserHistoryEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertHistoryEntry(entry: BrowserHistoryEntity): Long

    @Query("DELETE FROM browser_history WHERE id = :id")
    suspend fun deleteHistoryById(id: Long)

    @Query("DELETE FROM browser_history")
    suspend fun clearBrowserHistory()
}
