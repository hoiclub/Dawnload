package com.example.data.model

enum class FileCategory(val labelVi: String) {
    ALL("Tất cả"),
    VIDEO("Video"),
    AUDIO("Âm thanh"),
    ARCHIVE("Tệp nén"),
    DOCUMENT("Tài liệu"),
    APK("Ứng dụng APK"),
    IMAGE("Hình ảnh"),
    OTHER("Khác");

    companion object {
        fun fromFileNameAndMime(fileName: String, mimeType: String?): FileCategory {
            val ext = fileName.substringAfterLast('.', "").lowercase()
            val mime = mimeType?.lowercase().orEmpty()
            return when {
                ext in setOf("mp4", "mkv", "avi", "mov", "webm", "flv", "3gp", "m4v", "ts") ||
                    mime.startsWith("video/") -> VIDEO
                ext in setOf("mp3", "aac", "flac", "wav", "ogg", "m4a", "opus", "wma") ||
                    mime.startsWith("audio/") -> AUDIO
                ext in setOf("zip", "rar", "7z", "tar", "gz", "bz2", "xz", "iso", "img", "dmg", "bin") ||
                    mime.contains("zip") || mime.contains("rar") || mime.contains("7z") ||
                    mime.contains("tar") || mime.contains("gzip") || mime.contains("iso") -> ARCHIVE
                ext == "apk" || ext == "xapk" || ext == "apks" ||
                    mime == "application/vnd.android.package-archive" -> APK
                ext in setOf("pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "txt", "csv", "epub", "md", "json", "xml") ||
                    mime.startsWith("text/") || mime.contains("pdf") || mime.contains("document") ||
                    mime.contains("spreadsheet") -> DOCUMENT
                ext in setOf("jpg", "jpeg", "png", "gif", "webp", "svg", "bmp", "heic", "avif") ||
                    mime.startsWith("image/") -> IMAGE
                else -> OTHER
            }
        }
    }
}
