package com.soorajsg.ultradownloader

import android.content.Context
import android.net.Uri
import android.os.Environment
import android.webkit.MimeTypeMap
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

enum class TaskState { QUEUED, RUNNING, PAUSED, COMPLETED, FAILED, CANCELLED }

data class DownloadTask(
    val id: String,
    val url: String,
    val fileName: String,
    val totalBytes: Long,
    val downloadedBytes: Long,
    val connections: Int,
    val state: TaskState,
    val error: String? = null,
    val etag: String? = null,
    val lastModified: String? = null
) {
    val progress: Int
        get() = if (totalBytes > 0L) {
            ((downloadedBytes * 100L) / totalBytes).toInt().coerceIn(0, 100)
        } else 0
}

data class DownloadProbe(
    val url: String,
    val fileName: String,
    val totalBytes: Long,
    val acceptsRanges: Boolean,
    val contentType: String?,
    val finalUrl: String,
    val etag: String?,
    val lastModified: String?
)

class DownloadEngine(context: Context) {
    private val app = context.applicationContext
    private val root = File(app.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), "UltraDownloader")
    private val metadataDir = File(app.filesDir, "download_tasks")
    private val tasks = ConcurrentHashMap<String, DownloadTask>()
    private val jobs = ConcurrentHashMap<String, List<Future<*>>>()
    private val tokens = ConcurrentHashMap<String, AtomicBoolean>()
    private val byteCounters = ConcurrentHashMap<String, AtomicLong>()
    private val pool = Executors.newFixedThreadPool(32)

    init {
        root.mkdirs()
        metadataDir.mkdirs()
        restoreTasks()
    }

    fun outputDirectory(): File = root

    fun listTasks(): List<DownloadTask> = tasks.values.sortedByDescending { it.id }

    fun completedFile(id: String): File? {
        val task = tasks[id] ?: return null
        return if (task.state == TaskState.COMPLETED) {
            File(root, task.fileName).takeIf { it.exists() }
        } else null
    }

    fun inspect(rawUrl: String): DownloadProbe {
        val parsed = Uri.parse(rawUrl.trim())
        require((parsed.scheme == "https" || parsed.scheme == "http") && !parsed.host.isNullOrBlank()) {
            "Enter a valid HTTP or HTTPS URL."
        }

        // Probe with a real one-byte range request. Some hosts reject HEAD but allow GET ranges.
        val connection = (URL(rawUrl.trim()).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 15000
            readTimeout = 15000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "UltraDownloader/1.0")
            setRequestProperty("Accept-Encoding", "identity")
            setRequestProperty("Range", "bytes=0-0")
        }

        return try {
            val code = connection.responseCode
            require(code in 200..399) {
                "Server returned HTTP $code. The server may block direct media requests."
            }

            val finalUrl = connection.url.toString()
            val contentRange = connection.getHeaderField("Content-Range").orEmpty()
            val rangeMatch = Regex("bytes (\\\\d+)-(\\\\d+)/(\\\\d+|\\\\*)", RegexOption.IGNORE_CASE)
                .find(contentRange)
            val totalBytes = if (code == HttpURLConnection.HTTP_PARTIAL && rangeMatch != null) {
                rangeMatch.groupValues[3].toLongOrNull() ?: -1L
            } else {
                connection.getHeaderFieldLong("Content-Length", -1L)
            }
            val rangeIsValid = code == HttpURLConnection.HTTP_PARTIAL &&
                rangeMatch != null &&
                rangeMatch.groupValues[1].toLongOrNull() == 0L &&
                rangeMatch.groupValues[2].toLongOrNull() == 0L &&
                totalBytes > 0L

            val disposition = connection.getHeaderField("Content-Disposition").orEmpty()
            val fromHeader = Regex("""filename\*?=(?:UTF-8''|")?([^;"]+)""", RegexOption.IGNORE_CASE)
                .find(disposition)?.groupValues?.get(1)?.trim('"')
                ?.let { runCatching { java.net.URLDecoder.decode(it, "UTF-8") }.getOrDefault(it) }
            val pathName = Uri.parse(finalUrl).lastPathSegment
            val extension = MimeTypeMap.getSingleton()
                .getExtensionFromMimeType(connection.contentType?.substringBefore(";"))
            val generatedName = "download_${System.currentTimeMillis()}.${extension ?: "bin"}"
            val candidate = fromHeader ?: pathName ?: generatedName
            val safeName = candidate.substringAfterLast('/')
                .replace(Regex("[^A-Za-z0-9._-]"), "_")
                .take(120)
                .ifBlank { generatedName }

            DownloadProbe(
                url = rawUrl.trim(),
                fileName = safeName,
                totalBytes = totalBytes,
                acceptsRanges = rangeIsValid,
                contentType = connection.contentType,
                finalUrl = finalUrl,
                etag = connection.getHeaderField("ETag")?.takeIf { it.isNotBlank() },
                lastModified = connection.getHeaderField("Last-Modified")?.takeIf { it.isNotBlank() }
            )
        } finally {
            connection.disconnect()
        }
    }

    @Synchronized
    fun enqueue(probe: DownloadProbe, requestedConnections: Int = 8): String {
        require(probe.acceptsRanges && probe.totalBytes > 0L) {
            "This server does not advertise byte-range support and a known file size. Use the standard downloader for this URL."
        }
        val id = UUID.randomUUID().toString()
        val count = minOf(requestedConnections.coerceIn(1, 32).toLong(), probe.totalBytes).toInt().coerceAtLeast(1)
        val task = DownloadTask(
            id = id,
            url = probe.finalUrl,
            fileName = uniqueFileName(probe.fileName),
            totalBytes = probe.totalBytes,
            downloadedBytes = 0L,
            connections = count,
            state = TaskState.QUEUED,
            etag = probe.etag,
            lastModified = probe.lastModified
        )
        tasks[id] = task
        byteCounters[id] = AtomicLong(0L)
        save(task)
        start(task)
        return id
    }

    @Synchronized
    private fun start(task: DownloadTask) {
        val current = tasks[task.id] ?: return
        if (current.state == TaskState.RUNNING || current.state == TaskState.COMPLETED) return

        val token = AtomicBoolean(false)
        tokens[task.id] = token
        val partDir = File(root, "${task.id}.parts").apply { mkdirs() }
        val initialBytes = partDir.listFiles()?.sumOf { it.length() } ?: 0L
        byteCounters[task.id] = AtomicLong(initialBytes)
        val running = current.copy(
            state = TaskState.RUNNING,
            downloadedBytes = initialBytes.coerceAtMost(current.totalBytes),
            error = null
        )
        tasks[task.id] = running
        save(running)

        val futures = mutableListOf<Future<*>>()
        repeat(running.connections) { index ->
            val startByte = (running.totalBytes * index) / running.connections
            val endByte = (running.totalBytes * (index + 1)) / running.connections - 1L
            val part = File(partDir, "$index.part")
            futures += pool.submit {
                try {
                    fetchSegment(running, startByte, endByte, part, token)
                } catch (e: Exception) {
                    if (!token.get()) fail(running.id, e.message ?: "Segment download failed", token)
                }
            }
        }
        jobs[task.id] = futures

        pool.submit {
            futures.forEach { future ->
                try { future.get() } catch (_: Exception) {}
            }
            if (token.get()) return@submit
            val latest = tasks[task.id] ?: return@submit
            if (latest.state != TaskState.RUNNING) return@submit
            try {
                val output = File(root, latest.fileName)
                RandomAccessFile(output, "rw").use { target ->
                    target.setLength(latest.totalBytes)
                    repeat(latest.connections) { index ->
                        val startByte = (latest.totalBytes * index) / latest.connections
                        val endByte = (latest.totalBytes * (index + 1)) / latest.connections - 1L
                        val part = File(partDir, "$index.part")
                        val expectedLength = endByte - startByte + 1L
                        require(part.exists() && part.length() == expectedLength) {
                            "Segment ${index + 1} is incomplete. Resume the download to retry."
                        }
                        target.seek(startByte)
                        part.inputStream().use { input ->
                            val buffer = ByteArray(64 * 1024)
                            while (true) {
                                val size = input.read(buffer)
                                if (size < 0) break
                                target.write(buffer, 0, size)
                            }
                        }
                    }
                }
                partDir.deleteRecursively()
                update(task.id) {
                    it.copy(downloadedBytes = it.totalBytes, state = TaskState.COMPLETED, error = null)
                }
            } catch (e: Exception) {
                fail(task.id, e.message ?: "Could not assemble the downloaded file", token)
            }
        }
    }

    private fun fetchSegment(
        task: DownloadTask,
        startByte: Long,
        endByte: Long,
        part: File,
        token: AtomicBoolean
    ) {
        var offset = if (part.exists()) part.length() else 0L
        val segmentLength = endByte - startByte + 1L
        if (offset > segmentLength) {
            part.delete()
            offset = 0L
        }
        if (offset == segmentLength) return

        val connection = (URL(task.url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 20000
            readTimeout = 30000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "UltraDownloader/1.0")
            setRequestProperty("Accept-Encoding", "identity")
            setRequestProperty("Range", "bytes=${startByte + offset}-$endByte")
            val validator = task.etag?.takeIf { !it.startsWith("W/") } ?: task.lastModified
            if (validator != null) setRequestProperty("If-Range", validator)
        }
        try {
            val code = connection.responseCode
            require(code == HttpURLConnection.HTTP_PARTIAL) {
                "The server did not honour the byte-range request (HTTP $code). Multi-part download is unavailable for this URL."
            }
            val contentRange = connection.getHeaderField("Content-Range").orEmpty()
            val match = Regex("""bytes (\d+)-(\d+)/(\d+|\*)""", RegexOption.IGNORE_CASE).find(contentRange)
            require(
                match != null &&
                    match.groupValues[1].toLong() == startByte + offset &&
                    match.groupValues[2].toLong() == endByte &&
                    (match.groupValues[3] == "*" || match.groupValues[3].toLong() == task.totalBytes)
            ) {
                "The server returned an unexpected byte range or file size. Download stopped to protect file integrity."
            }
            val responseEtag = connection.getHeaderField("ETag")
            if (task.etag != null && responseEtag != null && task.etag != responseEtag) {
                throw IllegalStateException("The remote file changed since inspection. Start a new download.")
            }
            connection.inputStream.use { input ->
                FileOutputStream(part, true).use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        if (token.get()) return
                        val size = input.read(buffer)
                        if (size < 0) break
                        if (token.get()) return
                        output.write(buffer, 0, size)
                        byteCounters.getOrPut(task.id) { AtomicLong(0L) }.addAndGet(size.toLong())
                        update(task.id) { it.copy(downloadedBytes = byteCounters[task.id]?.get()?.coerceAtMost(it.totalBytes) ?: it.downloadedBytes) }
                    }
                }
            }
            require(part.length() == segmentLength) {
                "A download segment ended early. Resume the task to continue."
            }
        } finally {
            connection.disconnect()
        }
    }

    fun pause(id: String) {
        tokens[id]?.set(true)
        update(id) { it.copy(state = TaskState.PAUSED) }
    }

    fun resume(id: String) {
        val task = tasks[id] ?: return
        if (task.state != TaskState.PAUSED && task.state != TaskState.FAILED) return
        val previousJobs = jobs[id].orEmpty()
        update(id) { it.copy(state = TaskState.QUEUED, error = null) }
        Thread {
            previousJobs.forEach { future -> runCatching { future.get() } }
            val latest = tasks[id] ?: return@Thread
            if (latest.state == TaskState.QUEUED) start(latest)
        }.apply {
            name = "UltraDownloader-Resume"
            isDaemon = true
            start()
        }
    }

    fun cancel(id: String, deletePartial: Boolean = false) {
        tokens[id]?.set(true)
        update(id) { it.copy(state = TaskState.CANCELLED) }
        if (deletePartial) File(root, "$id.parts").deleteRecursively()
    }

    @Synchronized
    private fun fail(id: String, message: String, token: AtomicBoolean) {
        token.set(true)
        update(id) { it.copy(state = TaskState.FAILED, error = message) }
    }

    @Synchronized
    private fun update(id: String, transform: (DownloadTask) -> DownloadTask) {
        val next = tasks[id]?.let(transform) ?: return
        tasks[id] = next
        save(next)
    }

    private fun uniqueFileName(name: String): String {
        var candidate = name
        var index = 1
        while (File(root, candidate).exists()) {
            val base = name.substringBeforeLast('.', name)
            val extension = name.substringAfterLast('.', "")
            candidate = if (extension.isEmpty()) "$base ($index)" else "$base ($index).$extension"
            index++
        }
        return candidate
    }

    private fun save(task: DownloadTask) {
        runCatching {
            val json = JSONObject().apply {
                put("id", task.id)
                put("url", task.url)
                put("fileName", task.fileName)
                put("totalBytes", task.totalBytes)
                put("downloadedBytes", task.downloadedBytes)
                put("connections", task.connections)
                put("state", task.state.name)
                put("error", task.error)
                put("etag", task.etag)
                put("lastModified", task.lastModified)
            }
            File(metadataDir, "${task.id}.json").writeText(json.toString())
        }
    }

    private fun restoreTasks() {
        metadataDir.listFiles { file -> file.extension == "json" }?.forEach { file ->
            runCatching {
                val json = JSONObject(file.readText())
                val savedState = runCatching {
                    TaskState.valueOf(json.getString("state"))
                }.getOrDefault(TaskState.FAILED)
                val restoredState = when (savedState) {
                    TaskState.RUNNING, TaskState.QUEUED -> TaskState.PAUSED
                    else -> savedState
                }
                val task = DownloadTask(
                    id = json.getString("id"),
                    url = json.getString("url"),
                    fileName = json.getString("fileName"),
                    totalBytes = json.getLong("totalBytes"),
                    downloadedBytes = json.optLong("downloadedBytes", 0L),
                    connections = json.getInt("connections"),
                    state = restoredState,
                    error = json.optString("error").takeIf { it.isNotBlank() && it != "null" },
                    etag = json.optString("etag").takeIf { it.isNotBlank() && it != "null" },
                    lastModified = json.optString("lastModified").takeIf { it.isNotBlank() && it != "null" }
                )
                tasks[task.id] = task
                byteCounters[task.id] = AtomicLong(task.downloadedBytes)
                if (restoredState == TaskState.PAUSED) save(task)
            }
        }
    }
}
