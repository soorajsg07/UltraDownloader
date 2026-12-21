
package com.soorajsg.ultradownloader

import android.app.DownloadManager
import android.content.Context
import android.net.Uri
import android.os.Environment

data class DownloadProgress(
    val downloadedBytes: Long,
    val totalBytes: Long,
    val status: Int
) {
    val percentage: Int
        get() = if (totalBytes > 0) {
            ((downloadedBytes * 100) / totalBytes)
                .toInt()
                .coerceIn(0, 100)
        } else {
            0
        }
}

class DownloadController(context: Context) {

    private val appContext = context.applicationContext

    private val downloadManager =
        appContext.getSystemService(
            Context.DOWNLOAD_SERVICE
        ) as DownloadManager

    fun startDownload(format: MediaFormat): Long {

        val downloadUrl = format.downloadUrl
            ?: throw IllegalArgumentException(
                "Download URL is not available."
            )

        val uri = Uri.parse(downloadUrl)

        require(
            uri.scheme == "https" || uri.scheme == "http"
        ) {
            "Only HTTP and HTTPS downloads are supported."
        }

        val extension = format.container.lowercase()

        val originalName = uri.lastPathSegment
            ?.substringBefore("?")
            ?.replace(Regex("[^A-Za-z0-9._-]"), "_")
            ?.takeIf { it.isNotBlank() }

        val fileName = if (
            originalName != null &&
            originalName.contains(".")
        ) {
            originalName
        } else {
            "UltraDownloader_${System.currentTimeMillis()}.$extension"
        }

        val mimeType = when (extension) {
            "mp4" -> "video/mp4"
            "webm" -> "video/webm"
            "mov" -> "video/quicktime"
            "mp3" -> "audio/mpeg"
            "m4a" -> "audio/mp4"
            "wav" -> "audio/wav"
            "aac" -> "audio/aac"
            "ogg" -> "audio/ogg"
            else -> "application/octet-stream"
        }

        val request = DownloadManager.Request(uri)
            .setTitle(fileName)
            .setDescription("Downloading with UltraDownloader")
            .setMimeType(mimeType)
            .setNotificationVisibility(
                DownloadManager.Request
                    .VISIBILITY_VISIBLE_NOTIFY_COMPLETED
            )
            .setDestinationInExternalPublicDir(
                Environment.DIRECTORY_DOWNLOADS,
                fileName
            )
            .setAllowedOverMetered(true)
            .setAllowedOverRoaming(false)

        return downloadManager.enqueue(request)
    }

    fun startDirectUrl(
        downloadUrl: String,
        headers: Map<String, String> = emptyMap()
    ): Long {
        val uri = Uri.parse(downloadUrl.trim())
        require(
            (uri.scheme == "https" || uri.scheme == "http") &&
                !uri.host.isNullOrBlank()
        ) {
            "Only valid HTTP and HTTPS media links can be downloaded."
        }

        val pathName = uri.lastPathSegment
            ?.substringBefore("?")
            ?.replace(Regex("[^A-Za-z0-9._-]"), "_")
            ?.take(100)
            ?.takeIf { it.isNotBlank() }

        val fileName = pathName?.takeIf { it.contains(".") }
            ?: "UltraDownloader_${System.currentTimeMillis()}.bin"

        val extension = fileName.substringAfterLast(".", "").lowercase()
        val mimeType = when (extension) {
            "mp4", "m4v" -> "video/mp4"
            "webm" -> "video/webm"
            "mov" -> "video/quicktime"
            "mp3" -> "audio/mpeg"
            "m4a" -> "audio/mp4"
            "wav" -> "audio/wav"
            "aac" -> "audio/aac"
            "ogg", "oga" -> "audio/ogg"
            "pdf" -> "application/pdf"
            "zip" -> "application/zip"
            else -> "application/octet-stream"
        }

        val request = DownloadManager.Request(uri)
            .setTitle(fileName)
            .setDescription("Downloading selected media with UltraDownloader")
            .setMimeType(mimeType)
            .setNotificationVisibility(
                DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED
            )
            .setDestinationInExternalPublicDir(
                Environment.DIRECTORY_DOWNLOADS,
                fileName
            )
            .setAllowedOverMetered(true)
            .setAllowedOverRoaming(false)

        headers.forEach { (name, value) ->
            if (name.isNotBlank() && value.isNotBlank() &&
                name.matches(Regex("[A-Za-z0-9-]+")) &&
                !value.contains("\\r") && !value.contains("\\n")
            ) {
                request.addRequestHeader(name, value)
            }
        }

        return downloadManager.enqueue(request)
    }

    fun getProgress(downloadId: Long): DownloadProgress? {

        val query = DownloadManager.Query()
            .setFilterById(downloadId)

        downloadManager.query(query).use { cursor ->

            if (!cursor.moveToFirst()) {
                return null
            }

            val downloaded = cursor.getLong(
                cursor.getColumnIndexOrThrow(
                    DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR
                )
            )

            val total = cursor.getLong(
                cursor.getColumnIndexOrThrow(
                    DownloadManager.COLUMN_TOTAL_SIZE_BYTES
                )
            )

            val status = cursor.getInt(
                cursor.getColumnIndexOrThrow(
                    DownloadManager.COLUMN_STATUS
                )
            )

            return DownloadProgress(
                downloadedBytes = downloaded,
                totalBytes = total,
                status = status
            )
        }
    }

    fun cancelDownload(downloadId: Long) {
        downloadManager.remove(downloadId)
    }
}
