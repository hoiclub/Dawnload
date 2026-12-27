package com.example.util

import android.app.DownloadManager
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import com.example.data.preferences.DownloadFolderMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.net.URLDecoder

object FileOpener {

    fun resolveDownloadsSubfolder(mode: DownloadFolderMode): String? = when (mode) {
        DownloadFolderMode.DOWNLOAD_SUBFOLDER -> "Download"
        DownloadFolderMode.DOWNLOADS_ROOT -> null
        DownloadFolderMode.CUSTOM_TREE -> "Download" // Fallback subfolder if custom SAF export fails
    }

    fun formatTreeUriDisplayName(uriString: String?, internalLabel: String = "Bộ nhớ trong"): String {
        if (uriString.isNullOrBlank()) return ""
        val decoded = runCatching { URLDecoder.decode(uriString, "UTF-8") }.getOrDefault(uriString)
        val docPart = decoded.substringAfter("/tree/", "").substringBefore('?')
        if (docPart.isBlank()) return decoded.substringAfterLast('/').ifBlank { uriString }
        val volume = docPart.substringBefore(':', "")
        val relPath = docPart.substringAfter(':', "").trim('/')
        val volumeLabel = when {
            volume.equals("primary", ignoreCase = true) -> internalLabel
            volume.isBlank() -> internalLabel
            else -> volume
        }
        return if (relPath.isBlank()) volumeLabel else "$volumeLabel/$relPath"
    }

    suspend fun exportDownloadedFile(
        context: Context,
        localFile: File,
        displayName: String,
        mimeType: String,
        folderMode: DownloadFolderMode,
        customFolderUri: String?
    ): String? = withContext(Dispatchers.IO) {
        if (!localFile.exists()) return@withContext null
        val resolvedMime = mimeType.ifBlank {
            val ext = displayName.substringAfterLast('.', "").lowercase()
            MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "application/octet-stream"
        }

        if (folderMode == DownloadFolderMode.CUSTOM_TREE && !customFolderUri.isNullOrBlank()) {
            val customUri = exportToCustomTree(context, localFile, displayName, resolvedMime, customFolderUri)
            if (customUri != null) return@withContext customUri
        }

        val subfolder = resolveDownloadsSubfolder(folderMode)
        exportToPublicDownloads(
            context = context,
            localFile = localFile,
            displayName = displayName,
            mimeType = resolvedMime,
            relativeSubfolder = subfolder
        )
    }

    private fun exportToCustomTree(
        context: Context,
        localFile: File,
        displayName: String,
        mimeType: String,
        treeUriString: String
    ): String? {
        return runCatching {
            val resolver = context.contentResolver
            val treeUri = Uri.parse(treeUriString)
            val treeDocId = DocumentsContract.getTreeDocumentId(treeUri)
            val parentDocUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, treeDocId)
            val targetDocUri = DocumentsContract.createDocument(resolver, parentDocUri, mimeType, displayName)
                ?: return@runCatching null

            val copied = resolver.openOutputStream(targetDocUri)?.use { out ->
                localFile.inputStream().use { input ->
                    input.copyTo(out, bufferSize = 64 * 1024)
                }
                true
            } ?: false
            if (!copied) {
                runCatching { DocumentsContract.deleteDocument(resolver, targetDocUri) }
                return@runCatching null
            }
            targetDocUri.toString()
        }.getOrNull()
    }

    suspend fun exportToPublicDownloads(
        context: Context,
        localFile: File,
        displayName: String,
        mimeType: String,
        relativeSubfolder: String? = "Download"
    ): String? = withContext(Dispatchers.IO) {
        if (!localFile.exists()) return@withContext null
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            return@withContext null
        }
        runCatching {
            val resolver = context.contentResolver
            val resolvedMime = mimeType.ifBlank {
                val ext = displayName.substringAfterLast('.', "").lowercase()
                MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "application/octet-stream"
            }
            val cleanSubfolder = relativeSubfolder?.trim('/')?.takeIf { it.isNotBlank() }
            val relativePath = if (cleanSubfolder != null) {
                "${Environment.DIRECTORY_DOWNLOADS}/$cleanSubfolder"
            } else {
                Environment.DIRECTORY_DOWNLOADS
            }
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, displayName)
                put(MediaStore.Downloads.MIME_TYPE, resolvedMime)
                put(MediaStore.Downloads.RELATIVE_PATH, relativePath)
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: return@withContext null

            resolver.openOutputStream(uri)?.use { out ->
                localFile.inputStream().use { input ->
                    input.copyTo(out, bufferSize = 64 * 1024)
                }
            }

            values.clear()
            values.put(MediaStore.Downloads.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
            uri.toString()
        }.getOrNull()
    }

    fun openDownloadFolder(
        context: Context,
        folderMode: DownloadFolderMode,
        customFolderUri: String?
    ): Boolean {
        if (folderMode == DownloadFolderMode.CUSTOM_TREE && !customFolderUri.isNullOrBlank()) {
            val customIntent = Intent(Intent.ACTION_VIEW).apply {
                val treeUri = Uri.parse(customFolderUri)
                val docUri = runCatching {
                    DocumentsContract.buildDocumentUriUsingTree(
                        treeUri,
                        DocumentsContract.getTreeDocumentId(treeUri)
                    )
                }.getOrDefault(treeUri)
                setDataAndType(docUri, DocumentsContract.Document.MIME_TYPE_DIR)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (runCatching { context.startActivity(customIntent) }.isSuccess) {
                return true
            }
        }
        val downloadsIntent = Intent(DownloadManager.ACTION_VIEW_DOWNLOADS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        if (runCatching { context.startActivity(downloadsIntent) }.isSuccess) {
            return true
        }
        val fallback = Intent(Intent.ACTION_GET_CONTENT).apply {
            type = "*/*"
            addCategory(Intent.CATEGORY_OPENABLE)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return runCatching { context.startActivity(fallback); true }.getOrDefault(false)
    }

    fun getShareableUri(context: Context, localFilePath: String, publicUri: String?): Uri? {
        if (!publicUri.isNullOrBlank()) {
            return Uri.parse(publicUri)
        }
        val file = File(localFilePath)
        if (!file.exists()) return null
        return runCatching {
            FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        }.getOrNull()
    }

    fun openFile(context: Context, localFilePath: String, publicUri: String?, mimeType: String): Boolean {
        val uri = getShareableUri(context, localFilePath, publicUri) ?: return false
        val resolvedMime = mimeType.ifBlank { "*/*" }
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, resolvedMime)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return runCatching {
            context.startActivity(Intent.createChooser(intent, "Mở bằng").apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            })
            true
        }.getOrDefault(false)
    }

    fun shareFile(context: Context, localFilePath: String, publicUri: String?, mimeType: String): Boolean {
        val uri = getShareableUri(context, localFilePath, publicUri) ?: return false
        val resolvedMime = mimeType.ifBlank { "*/*" }
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = resolvedMime
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return runCatching {
            context.startActivity(Intent.createChooser(intent, "Chia sẻ tệp").apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            })
            true
        }.getOrDefault(false)
    }
}
