package com.example.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.TimeUnit

data class AppUpdateInfo(
    val tagName: String,
    val versionName: String,
    val releaseNotes: String,
    val apkDownloadUrl: String,
    val apkFileName: String,
    val apkSizeBytes: Long,
    val htmlUrl: String
)

sealed interface UpdateState {
    data object Idle : UpdateState
    data object Checking : UpdateState
    data class UpToDate(val currentVersion: String) : UpdateState
    data class UpdateAvailable(val info: AppUpdateInfo) : UpdateState
    data class Downloading(
        val info: AppUpdateInfo,
        val downloadedBytes: Long,
        val totalBytes: Long
    ) : UpdateState
    data class ReadyToInstall(val info: AppUpdateInfo, val apkFile: File) : UpdateState
    data class NoReleaseYet(val releasesUrl: String) : UpdateState
    data class Error(val message: String) : UpdateState
}

enum class InstallLaunchResult {
    LAUNCHED,
    PERMISSION_REQUIRED,
    FAILED
}

class AppUpdater {

    private val client: OkHttpClient = OkHttpClient.Builder()
        .followRedirects(true)
        .followSslRedirects(true)
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()

    suspend fun checkLatestRelease(currentVersionName: String): UpdateState = withContext(Dispatchers.IO) {
        try {
            val request = Request.Builder()
                .url(LATEST_RELEASE_API)
                .get()
                .header("Accept", "application/vnd.github+json")
                .header("User-Agent", "DownloadApp-Updater/$currentVersionName")
                .build()

            client.newCall(request).execute().use { response ->
                when {
                    response.code == 404 -> {
                        return@withContext UpdateState.NoReleaseYet(RELEASES_PAGE_URL)
                    }
                    response.code == 403 -> {
                        return@withContext UpdateState.Error("GitHub API rate limit (HTTP 403)")
                    }
                    !response.isSuccessful -> {
                        return@withContext UpdateState.Error("HTTP ${response.code}")
                    }
                }

                val body = response.body?.string().orEmpty()
                if (body.isBlank()) {
                    return@withContext UpdateState.Error("Empty response")
                }

                val info = parseLatestReleaseJson(body)
                    ?: return@withContext UpdateState.NoReleaseYet(RELEASES_PAGE_URL)

                if (isNewerVersion(info.tagName, currentVersionName)) {
                    UpdateState.UpdateAvailable(info)
                } else {
                    UpdateState.UpToDate(currentVersionName)
                }
            }
        } catch (ex: Exception) {
            UpdateState.Error(ex.localizedMessage ?: "Network error")
        }
    }

    suspend fun downloadApk(
        context: Context,
        info: AppUpdateInfo,
        onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit
    ): Result<File> = withContext(Dispatchers.IO) {
        try {
            val updatesDir = File(context.filesDir, UPDATES_DIR_NAME)
            if (updatesDir.exists()) {
                updatesDir.listFiles()?.forEach { runCatching { it.delete() } }
            } else {
                updatesDir.mkdirs()
            }

            val targetFile = File(updatesDir, sanitizeApkFileName(info.apkFileName))
            val request = Request.Builder()
                .url(info.apkDownloadUrl)
                .get()
                .header("Accept", "application/octet-stream")
                .header("User-Agent", "DownloadApp-Updater")
                .build()

            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    return@withContext Result.failure(
                        IllegalStateException("HTTP ${response.code}")
                    )
                }
                val body = response.body ?: return@withContext Result.failure(
                    IllegalStateException("Empty APK body")
                )
                val totalBytes = body.contentLength().takeIf { it > 0L } ?: info.apkSizeBytes
                var downloaded = 0L
                var lastEmit = 0L
                val buffer = ByteArray(32 * 1024)

                FileOutputStream(targetFile).use { out ->
                    body.byteStream().use { input ->
                        while (isActive) {
                            val read = input.read(buffer)
                            if (read == -1) break
                            out.write(buffer, 0, read)
                            downloaded += read
                            val now = System.currentTimeMillis()
                            if (now - lastEmit >= 120L || (totalBytes > 0L && downloaded >= totalBytes)) {
                                lastEmit = now
                                onProgress(downloaded, totalBytes)
                            }
                        }
                    }
                }
                onProgress(downloaded, if (totalBytes > 0L) totalBytes else downloaded)
            }

            if (!targetFile.exists() || targetFile.length() < MIN_VALID_APK_BYTES) {
                runCatching { targetFile.delete() }
                return@withContext Result.failure(
                    IllegalStateException("Downloaded APK is invalid or too small")
                )
            }

            Result.success(targetFile)
        } catch (ex: Exception) {
            Result.failure(ex)
        }
    }

    private fun parseLatestReleaseJson(rawJson: String): AppUpdateInfo? {
        return runCatching {
            val obj = JSONObject(rawJson)
            val tagName = obj.optString("tag_name").trim()
            if (tagName.isBlank()) return@runCatching null
            val releaseNotes = obj.optString("body").trim()
            val htmlUrl = obj.optString("html_url").ifBlank { RELEASES_PAGE_URL }
            val assets = obj.optJSONArray("assets") ?: return@runCatching null

            var chosenUrl = ""
            var chosenName = ""
            var chosenSize = -1L

            for (i in 0 until assets.length()) {
                val asset = assets.optJSONObject(i) ?: continue
                val name = asset.optString("name").trim()
                val downloadUrl = asset.optString("browser_download_url").trim()
                if (!name.lowercase().endsWith(".apk") || downloadUrl.isBlank()) continue
                val size = asset.optLong("size", -1L)

                val isPreferred = name.contains("universal", ignoreCase = true) ||
                    name.contains("arm64", ignoreCase = true) ||
                    name.contains("release", ignoreCase = true) ||
                    chosenUrl.isBlank()
                if (chosenUrl.isBlank() || (isPreferred && !chosenName.contains("universal", ignoreCase = true))) {
                    chosenUrl = downloadUrl
                    chosenName = name
                    chosenSize = size
                }
            }

            if (chosenUrl.isBlank()) return@runCatching null

            AppUpdateInfo(
                tagName = tagName,
                versionName = normalizeVersion(tagName),
                releaseNotes = releaseNotes,
                apkDownloadUrl = chosenUrl,
                apkFileName = chosenName,
                apkSizeBytes = chosenSize,
                htmlUrl = htmlUrl
            )
        }.getOrNull()
    }

    companion object {
        const val GITHUB_REPO = "hoiclub/Dawnload"
        const val LATEST_RELEASE_API = "https://api.github.com/repos/$GITHUB_REPO/releases/latest"
        const val RELEASES_PAGE_URL = "https://github.com/$GITHUB_REPO/releases"
        private const val UPDATES_DIR_NAME = "updates"
        private const val MIN_VALID_APK_BYTES = 100L * 1024L

        fun normalizeVersion(raw: String): String {
            return raw.trim()
                .removePrefix("v")
                .removePrefix("V")
                .trim()
        }

        fun compareVersions(remoteRaw: String, localRaw: String): Int {
            val remoteClean = normalizeVersion(remoteRaw).substringBefore('-').substringBefore('+')
            val localClean = normalizeVersion(localRaw).substringBefore('-').substringBefore('+')

            val remoteParts = remoteClean.split('.').map { it.toIntOrNull() ?: 0 }
            val localParts = localClean.split('.').map { it.toIntOrNull() ?: 0 }
            val maxLen = maxOf(remoteParts.size, localParts.size)

            for (i in 0 until maxLen) {
                val r = remoteParts.getOrElse(i) { 0 }
                val l = localParts.getOrElse(i) { 0 }
                if (r != l) return r.compareTo(l)
            }
            return 0
        }

        fun isNewerVersion(remoteTag: String, currentVersionName: String): Boolean {
            return compareVersions(remoteTag, currentVersionName) > 0
        }

        fun sanitizeApkFileName(raw: String): String {
            val cleaned = raw
                .replace(Regex("[^a-zA-Z0-9._-]"), "_")
                .trim()
                .ifBlank { "update.apk" }
            return if (cleaned.lowercase().endsWith(".apk")) cleaned else "$cleaned.apk"
        }

        fun canRequestPackageInstalls(context: Context): Boolean {
            return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.packageManager.canRequestPackageInstalls()
            } else {
                true
            }
        }

        fun openInstallUnknownAppsSettings(context: Context) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val intent = Intent(
                    Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:${context.packageName}")
                ).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                runCatching { context.startActivity(intent) }
            }
        }

        fun launchApkInstaller(context: Context, apkFile: File): InstallLaunchResult {
            if (!apkFile.exists()) return InstallLaunchResult.FAILED
            if (!canRequestPackageInstalls(context)) {
                openInstallUnknownAppsSettings(context)
                return InstallLaunchResult.PERMISSION_REQUIRED
            }
            return runCatching {
                val uri = FileProvider.getUriForFile(
                    context,
                    "${context.packageName}.fileprovider",
                    apkFile
                )
                val intent = Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(uri, "application/vnd.android.package-archive")
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(intent)
                InstallLaunchResult.LAUNCHED
            }.getOrDefault(InstallLaunchResult.FAILED)
        }

        fun openReleasesPage(context: Context, url: String = RELEASES_PAGE_URL) {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            runCatching { context.startActivity(intent) }
        }
    }
}
