
package com.soorajsg.ultradownloader

enum class MediaType {
    VIDEO,
    AUDIO
}

data class MediaFormat(
    val formatId: String,
    val label: String,
    val mediaType: MediaType,
    val container: String,
    val resolution: String? = null,
    val fileSizeBytes: Long? = null,
    val includesAudio: Boolean = false,
    val requiresMerging: Boolean = false,
    val downloadUrl: String? = null
) {
    val formattedFileSize: String
        get() {
            val size = fileSizeBytes ?: return "Size unknown"

            return when {
                size >= 1024L * 1024L * 1024L ->
                    "%.2f GB".format(size / (1024.0 * 1024 * 1024))

                size >= 1024L * 1024L ->
                    "%.1f MB".format(size / (1024.0 * 1024))

                else ->
                    "%.1f KB".format(size / 1024.0)
            }
        }
}

data class FormatInfoResult(
    val formats: List<MediaFormat>,
    val sourceName: String,
    val success: Boolean,
    val errorMessage: String? = null
) {
    val videoFormats: List<MediaFormat>
        get() = formats.filter {
            it.mediaType == MediaType.VIDEO
        }

    val audioFormats: List<MediaFormat>
        get() = formats.filter {
            it.mediaType == MediaType.AUDIO
        }
}

interface FormatProvider {

    val providerName: String

    suspend fun getAvailableFormats(
        videoUrl: String
    ): FormatInfoResult
}
