package com.soorajsg.ultradownloader

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL

class DirectMediaFormatProvider : FormatProvider {

    override val providerName = "Direct media URL"

    override suspend fun getAvailableFormats(
        videoUrl: String
    ): FormatInfoResult = withContext(Dispatchers.IO) {

        var connection: HttpURLConnection? = null

        try {
            val url = URL(videoUrl.trim())

            require(
                url.protocol == "https" || url.protocol == "http"
            ) {
                "Only HTTP and HTTPS URLs are supported."
            }

            connection = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "HEAD"
                connectTimeout = 15000
                readTimeout = 15000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "UltraDownloader/1.0")
            }

            val responseCode = connection.responseCode

            if (responseCode !in 200..399) {
                throw Exception("Server returned HTTP $responseCode")
            }

            val mimeType = connection.contentType
                ?.substringBefore(";")
                ?.lowercase()

            val extension = url.path
                .substringAfterLast('.', "")
                .lowercase()

            val mediaDetails = when (mimeType) {
                "video/mp4" -> MediaType.VIDEO to "MP4"
                "video/webm" -> MediaType.VIDEO to "WEBM"
                "video/quicktime" -> MediaType.VIDEO to "MOV"
                "audio/mpeg" -> MediaType.AUDIO to "MP3"
                "audio/mp4" -> MediaType.AUDIO to "M4A"
                "audio/webm" -> MediaType.AUDIO to "WEBM"
                "audio/wav", "audio/x-wav" -> MediaType.AUDIO to "WAV"
                "audio/aac" -> MediaType.AUDIO to "AAC"

                else -> when (extension) {
                    "mp4" -> MediaType.VIDEO to "MP4"
                    "webm" -> MediaType.VIDEO to "WEBM"
                    "mov" -> MediaType.VIDEO to "MOV"
                    "mp3" -> MediaType.AUDIO to "MP3"
                    "m4a" -> MediaType.AUDIO to "M4A"
                    "wav" -> MediaType.AUDIO to "WAV"
                    "aac" -> MediaType.AUDIO to "AAC"
                    "ogg" -> MediaType.AUDIO to "OGG"
                    else -> null
                }
            }

            if (mediaDetails == null) {
                return@withContext FormatInfoResult(
                    formats = emptyList(),
                    sourceName = providerName,
                    success = false,
                    errorMessage = "This URL does not appear to be a supported direct media file."
                )
            }

            val (mediaType, container) = mediaDetails

            val format = MediaFormat(
                formatId = "direct-file",
                label = "$container ${mediaType.name.lowercase()}",
                mediaType = mediaType,
                container = container,
                fileSizeBytes = connection.contentLengthLong.takeIf { it > 0 },
                includesAudio = false,
                requiresMerging = false,
                downloadUrl = url.toString()
            )

            FormatInfoResult(
                formats = listOf(format),
                sourceName = providerName,
                success = true
            )

        } catch (e: Exception) {
            FormatInfoResult(
                formats = emptyList(),
                sourceName = providerName,
                success = false,
                errorMessage = e.message ?: "Unable to inspect this media URL."
            )
        } finally {
            connection?.disconnect()
        }
    }
}
