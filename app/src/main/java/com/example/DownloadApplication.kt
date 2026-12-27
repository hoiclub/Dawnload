package com.example

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.os.Build
import com.example.data.local.AppDatabase
import com.example.data.preferences.SettingsRepository
import com.example.data.repository.DownloadRepository
import com.example.engine.MultiThreadDownloadEngine
import com.example.service.DownloadForegroundService

class DownloadApplication : Application() {

    lateinit var database: AppDatabase
        private set
    lateinit var settingsRepository: SettingsRepository
        private set
    lateinit var downloadRepository: DownloadRepository
        private set
    lateinit var downloadEngine: MultiThreadDownloadEngine
        private set

    override fun onCreate() {
        super.onCreate()
        createNotificationChannels()
        database = AppDatabase.getInstance(this)
        settingsRepository = SettingsRepository(this)
        downloadRepository = DownloadRepository(this, database.downloadDao())
        downloadEngine = MultiThreadDownloadEngine(this, downloadRepository, settingsRepository)
    }

    private fun createNotificationChannels() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = getSystemService(NotificationManager::class.java) ?: return
            val progressChannel = NotificationChannel(
                DownloadForegroundService.CHANNEL_PROGRESS_ID,
                getString(R.string.channel_progress_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = getString(R.string.channel_progress_desc)
            }
            val completeChannel = NotificationChannel(
                DownloadForegroundService.CHANNEL_COMPLETE_ID,
                getString(R.string.channel_complete_name),
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = getString(R.string.channel_complete_desc)
            }
            manager.createNotificationChannel(progressChannel)
            manager.createNotificationChannel(completeChannel)
        }
    }
}
