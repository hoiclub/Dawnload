package com.example.data.local

import androidx.room.TypeConverter
import com.example.data.model.DownloadStatus
import com.example.data.model.FileCategory

class Converters {
    @TypeConverter
    fun fromDownloadStatus(value: DownloadStatus): String = value.name

    @TypeConverter
    fun toDownloadStatus(value: String): DownloadStatus =
        runCatching { DownloadStatus.valueOf(value) }.getOrDefault(DownloadStatus.FAILED)

    @TypeConverter
    fun fromFileCategory(value: FileCategory): String = value.name

    @TypeConverter
    fun toFileCategory(value: String): FileCategory =
        runCatching { FileCategory.valueOf(value) }.getOrDefault(FileCategory.OTHER)
}
