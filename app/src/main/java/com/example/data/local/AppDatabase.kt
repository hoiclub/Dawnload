package com.example.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

@Database(
    entities = [
        DownloadEntity::class,
        DownloadSegmentEntity::class,
        BookmarkEntity::class,
        BrowserHistoryEntity::class
    ],
    version = 7,
    exportSchema = false
)
@TypeConverters(Converters::class)
abstract class AppDatabase : RoomDatabase() {
    abstract fun downloadDao(): DownloadDao

    companion object {
        @Volatile
        private var INSTANCE: AppDatabase? = null

        fun getInstance(context: Context): AppDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: buildDatabase(context.applicationContext).also { INSTANCE = it }
            }
        }

        private fun buildDatabase(context: Context): AppDatabase {
            return Room.databaseBuilder(
                context,
                AppDatabase::class.java,
                "download_manager.db"
            )
                .fallbackToDestructiveMigration(true)
                .addCallback(object : Callback() {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        super.onCreate(db)
                        CoroutineScope(Dispatchers.IO).launch {
                            seedInitialBookmarks(getInstance(context).downloadDao())
                        }
                    }

                    override fun onOpen(db: SupportSQLiteDatabase) {
                        super.onOpen(db)
                        CoroutineScope(Dispatchers.IO).launch {
                            seedInitialBookmarks(getInstance(context).downloadDao())
                        }
                    }
                })
                .build()
        }

        private suspend fun seedInitialBookmarks(dao: DownloadDao) {
            if (dao.getBookmarkCount() == 0) {
                dao.insertBookmarks(
                    listOf(
                        BookmarkEntity(
                            title = "YouTube",
                            url = "https://m.youtube.com",
                            subtitle = "Bắt video & chọn nhiều chất lượng",
                            isPinned = true
                        ),
                        BookmarkEntity(
                            title = "TikTok",
                            url = "https://www.tiktok.com",
                            subtitle = "Tự nhận diện video TikTok",
                            isPinned = true
                        ),
                        BookmarkEntity(
                            title = "Facebook",
                            url = "https://m.facebook.com",
                            subtitle = "Nhận diện Reels & video HD/SD",
                            isPinned = true
                        ),
                        BookmarkEntity(
                            title = "Google Tìm kiếm",
                            url = "https://www.google.com",
                            subtitle = "Tìm kiếm trang web & tệp tải",
                            isPinned = true
                        ),
                        BookmarkEntity(
                            title = "Hetzner Speed Test",
                            url = "https://ash-speed.hetzner.com/",
                            subtitle = "File 100MB / 1GB test đa luồng",
                            isPinned = true
                        ),
                        BookmarkEntity(
                            title = "Internet Archive",
                            url = "https://archive.org",
                            subtitle = "Kho video, nhạc, PDF, ISO miễn phí",
                            isPinned = true
                        )
                    )
                )
            }
        }
    }
}
