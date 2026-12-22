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
    val supportsRanges: Boolean,
    val state: TaskState,
    val error: String? = null,
    val speedBytesPerSecond: Long = 0L,
    val speedLimitBytesPerSecond: Long = 0L,
    val createdAtMillis: Long = System.currentTimeMillis()
) {
    val progress: Int
        get() = if (totalBytes > 0L) {
            ((downloadedBytes * 100L) / totalBytes).toInt().coerceIn(0, 100)
        } else 0

    val etaSeconds: Long?
        get() = if (totalBytes > 0L && speedBytesPerSecond > 0L) {
            ((totalBytes - downloadedBytes).coerceAtLeast(0L) / speedBytesPerSecond)
        } else null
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
    private val speedWindows = ConcurrentHashMap<String, Pair<Long, Long>>()
    private val startedAtNanos = ConcurrentHashMap<String, Long>()
    private val startedAtBytes = ConcurrentHashMap<String, Long>()
    private val requestHeaders = ConcurrentHashMap<String, Map<String, String>>()
    private val validators = ConcurrentHashMap<String, Pair<String?, String?>>()
    private val pool = Executors.newFixedThreadPool(32)

    init {
        root.mkdirs()
        metadataDir.mkdirs()
        restoreTasks()
    }

    fun outputDirectory(): File = root

    fun listTasks(): List<DownloadTask> =
        tasks.values.sortedByDescending { it.createdAtMillis }

    fun completedFile(id: String): File? {
        val task = tasks[id] ?: return null
        return if (task.state == TaskState.COMPLETED) {
            File(root, task.fileName).takeIf { it.exists() }
        } else null
    }

    fun inspect(
        rawUrl: String,
        headers: Map<String, String> = emptyMap()
    ): DownloadProbe {
        val parsed = Uri.parse(rawUrl.trim())
        require(
            (parsed.scheme == "https" || parsed.scheme == "http") &&
                !parsed.host.isNullOrBlank()
        ) { "Enter a valid HTTP or HTTPS URL." }

        val connection = (URL(rawUrl.trim()).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 15000
            readTimeout = 15000
            instanceFollowRedirects = true
            setRequestProperty("Accept-Encoding", "identity")
            setRequestProperty("Range", "bytes=0-0")
            setRequestProperty("User-Agent", "UltraDownloader/1.0")
            applySafeHeaders(headers)
        }

        return try {
            val code = connection.responseCode
            require(code in 200..399) {
                "Server returned HTTP $code. The link may require a valid session or may have expired."
            }

            val finalUrl = connection.url.toString()
            val rangeHeader = connection.getHeaderField("Content-Range").orEmpty()
            val rangeMatch = Regex(
                """bytes\s+(\d+)-(\d+)/(\d+|\*)""",
                RegexOption.IGNORE_CASE
            ).find(rangeHeader)

            val rangeTotal = rangeMatch?.groupValues?.get(3)?.toLongOrNull()
            val contentLength = connection.getHeaderFieldLong("Content-Length", -1L)
            val total = when {
                code == HttpURLConnection.HTTP_PARTIAL -> rangeTotal ?: -1L
                contentLength > 0L -> contentLength
                else -> -1L
            }

            val supportsRanges =
                code == HttpURLConnection.HTTP_PARTIAL &&
                    rangeMatch != null &&
                    rangeMatch.groupValues[1].toLongOrNull() == 0L &&
                    rangeMatch.groupValues[2].toLongOrNull() == 0L &&
                    rangeTotal != null && rangeTotal > 0L

            val disposition = connection.getHeaderField("Content-Disposition").orEmpty()
            val headerName = Regex(
                """filename\*?=(?:UTF-8''|")?([^;"]+)""",
                RegexOption.IGNORE_CASE
            ).find(disposition)?.groupValues?.get(1)
                ?.trim('"')
                ?.let { runCatching { java.net.URLDecoder.decode(it, "UTF-8") }.getOrDefault(it) }

            val pathName = Uri.parse(finalUrl).lastPathSegment
            val mimeExtension = MimeTypeMap.getSingleton()
                .getExtensionFromMimeType(connection.contentType?.substringBefore(";"))
            val generated = "download_${System.currentTimeMillis()}.${mimeExtension ?: "bin"}"
            val candidate = headerName ?: pathName ?: generated
            val fileName = candidate.substringAfterLast('/')
                .replace(Regex("[^A-Za-z0-9._-]"), "_")
                .take(120)
                .ifBlank { generated }

            DownloadProbe(
                url = rawUrl.trim(),
                fileName = fileName,
                totalBytes = total,
                acceptsRanges = supportsRanges,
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
    fun enqueue(
        probe: DownloadProbe,
        requestedConnections: Int = 8,
        requestedFileName: String = probe.fileName,
        headers: Map<String, String> = emptyMap(),
        speedLimitBytesPerSecond: Long = 0L
    ): String {
        val count = if (probe.acceptsRanges && probe.totalBytes > 0L) {
            minOf(requestedConnections.coerceIn(1, 32).toLong(), probe.totalBytes).toInt().coerceAtLeast(1)
        } else {
            1
        }

        val safeName = requestedFileName.trim()
            .replace(Regex("[^A-Za-z0-9._-]"), "_")
            .take(120)
            .ifBlank { probe.fileName }

        val id = UUID.randomUUID().toString()
        val task = DownloadTask(
            id = id,
            url = probe.finalUrl,
            fileName = uniqueFileName(safeName),
            totalBytes = probe.totalBytes,
            downloadedBytes = 0L,
            connections = count,
            supportsRanges = probe.acceptsRanges && probe.totalBytes > 0L,
            state = TaskState.QUEUED,
            speedLimitBytesPerSecond = speedLimitBytesPerSecond.coerceAtLeast(0L)
        )
        tasks[id] = task
        byteCounters[id] = AtomicLong(0L)
        requestHeaders[id] = headers.filterKeys { it.isNotBlank() }
        validators[id] = probe.etag to probe.lastModified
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
        startedAtNanos[task.id] = System.nanoTime()
        startedAtBytes[task.id] = byteCounters[task.id]?.get() ?: current.downloadedBytes
        speedWindows.remove(task.id)

        val running = current.copy(
            state = TaskState.RUNNING,
            error = null,
            speedBytesPerSecond = 0L
        )
        tasks[task.id] = running
        save(running)

        val futures = mutableListOf<Future<*>>()
        if (running.supportsRanges && running.connections > 1) {
            startMultipart(running, token, futures)
        } else {
            futures += pool.submit {
                try {
                    downloadSingleStream(running, token)
                } catch (e: Exception) {
                    if (!token.get()) fail(running.id, e.message ?: "Download failed", token)
                }
            }
            jobs[task.id] = futures
        }
    }

    private fun startMultipart(
        task: DownloadTask,
        token: AtomicBoolean,
        futures: MutableList<Future<*>>
    ) {
        val partDir = File(root, "${task.id}.parts").apply { mkdirs() }
        val initialBytes = partDir.listFiles()?.sumOf { it.length() } ?: 0L
        byteCounters[task.id] = AtomicLong(initialBytes)
        startedAtBytes[task.id] = initialBytes
        update(task.id) {
            it.copy(
                downloadedBytes = initialBytes.coerceAtMost(it.totalBytes),
                state = TaskState.RUNNING
            )
        }

        repeat(task.connections) { index ->
            val startByte = (task.totalBytes * index) / task.connections
            val endByte = (task.totalBytes * (index + 1)) / task.connections - 1L
            val part = File(partDir, "$index.part")
            futures += pool.submit {
                try {
                    fetchSegment(task, startByte, endByte, part, token)
                } catch (e: Exception) {
                    if (!token.get()) fail(task.id, e.message ?: "Segment download failed", token)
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
                        if (token.get()) return@submit
                        val startByte = (latest.totalBytes * index) / latest.connections
                        val endByte = (latest.totalBytes * (index + 1)) / latest.connections - 1L
                        val part = File(partDir, "$index.part")
                        val expectedLength = endByte - startByte + 1L
                        require(part.exists() && part.length() == expectedLength) {
                            "Part ${index + 1} is incomplete. Resume the task to retry."
                        }
                        target.seek(startByte)
                        part.inputStream().use { input ->
                            val buffer = ByteArray(64 * 1024)
                            while (true) {
                                if (token.get()) return@submit
                                val size = input.read(buffer)
                                if (size < 0) break
                                if (token.get()) return@submit
                                target.write(buffer, 0, size)
                            }
                        }
                    }
                }
                partDir.deleteRecursively()
                update(task.id) {
                    it.copy(
                        downloadedBytes = it.totalBytes,
                        state = TaskState.COMPLETED,
                        speedBytesPerSecond = 0L,
                        error = null
                    )
                }
            } catch (e: Exception) {
                fail(task.id, e.message ?: "Could not assemble the downloaded file", token)
            }
        }
    }

    private fun downloadSingleStream(task: DownloadTask, token: AtomicBoolean) {
        val partial = File(root, "${task.id}.single.part")
        var offset = if (partial.exists()) partial.length() else 0L
        var connection = openConnection(task, if (offset > 0L) "bytes=$offset-" else null)

        try {
            var code = connection.responseCode
            if (offset > 0L && code != HttpURLConnection.HTTP_PARTIAL) {
                connection.disconnect()
                partial.delete()
                offset = 0L
                connection = openConnection(task, null)
                code = connection.responseCode
            }
            require(code in 200..299) {
                "Server returned HTTP $code while starting the download."
            }

            val responseRange = connection.getHeaderField("Content-Range").orEmpty()
            val responseTotal = Regex(
                """bytes\s+\d+-\d+/(\d+)""",
                RegexOption.IGNORE_CASE
            ).find(responseRange)?.groupValues?.get(1)?.toLongOrNull()
            val responseLength = connection.getHeaderFieldLong("Content-Length", -1L)
            val total = when {
                responseTotal != null -> responseTotal
                responseLength > 0L && code == HttpURLConnection.HTTP_OK -> responseLength
                task.totalBytes > 0L -> task.totalBytes
                else -> -1L
            }

            update(task.id) {
                it.copy(
                    totalBytes = total,
                    downloadedBytes = offset,
                    supportsRanges = code == HttpURLConnection.HTTP_PARTIAL || it.supportsRanges
                )
            }
            byteCounters[task.id] = AtomicLong(offset)
            startedAtBytes[task.id] = offset

            connection.inputStream.use { input ->
                FileOutputStream(partial, offset > 0L && code == HttpURLConnection.HTTP_PARTIAL).use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        if (token.get()) return
                        val size = input.read(buffer)
                        if (size < 0) break
                        if (token.get()) return
                        output.write(buffer, 0, size)
                        recordBytes(task.id, size.toLong())
                        throttle(task.id, token)
                    }
                    output.fd.sync()
                }
            }

            if (token.get()) return
            val finalBytes = partial.length()
            val latest = tasks[task.id] ?: return
            require(latest.totalBytes <= 0L || finalBytes == latest.totalBytes) {
                "The server closed the connection early. Resume the download to continue."
            }
            val output = File(root, latest.fileName)
            if (output.exists()) output.delete()
            require(partial.renameTo(output)) {
                "Download completed but the file could not be moved into the download folder."
            }
            update(task.id) {
                it.copy(
                    totalBytes = finalBytes,
                    downloadedBytes = finalBytes,
                    state = TaskState.COMPLETED,
                    speedBytesPerSecond = 0L,
                    error = null
                )
            }
        } finally {
            connection.disconnect()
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

        val connection = openConnection(task, "bytes=${startByte + offset}-$endByte")
        try {
            val code = connection.responseCode
            require(code == HttpURLConnection.HTTP_PARTIAL) {
                "The server did not honour a range request (HTTP $code). Multi-part mode is unavailable for this link."
            }
            val contentRange = connection.getHeaderField("Content-Range").orEmpty()
            val match = Regex(
                """bytes\s+(\d+)-(\d+)/(\d+|\*)""",
                RegexOption.IGNORE_CASE
            ).find(contentRange)
            require(
                match != null &&
                    match.groupValues[1].toLong() == startByte + offset &&
                    match.groupValues[2].toLong() == endByte &&
                    (match.groupValues[3] == "*" || match.groupValues[3].toLong() == task.totalBytes)
            ) {
                "The server returned an unexpected byte range. Download stopped to protect file integrity."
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
                        recordBytes(task.id, size.toLong())
                        throttle(task.id, token)
                    }
                    output.fd.sync()
                }
            }
            require(part.length() == segmentLength) {
                "A part ended early. Resume the download to continue."
            }
        } finally {
            connection.disconnect()
        }
    }

    private fun openConnection(task: DownloadTask, range: String?): HttpURLConnection {
        return (URL(task.url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 20000
            readTimeout = 30000
            instanceFollowRedirects = true
            setRequestProperty("Accept-Encoding", "identity")
            setRequestProperty("User-Agent", "UltraDownloader/1.0")
            if (range != null) setRequestProperty("Range", range)
            val safeHeaders = requestHeaders[task.id].orEmpty()
            applySafeHeaders(safeHeaders)
            val validator = validators[task.id]?.first?.takeIf { !it.startsWith("W/") }
                ?: validators[task.id]?.second
            if (range != null && validator != null) setRequestProperty("If-Range", validator)
        }
    }

    private fun HttpURLConnection.applySafeHeaders(headers: Map<String, String>) {
        headers.forEach { (name, value) ->
            if (
                name.matches(Regex("[A-Za-z0-9-]+")) &&
                value.isNotBlank() &&
                !value.contains("\\r") &&
                !value.contains("\\n") &&
                !name.equals("Range", true) &&
                !name.equals("Host", true) &&
                !name.equals("Content-Length", true)
            ) {
                setRequestProperty(name, value)
            }
        }
    }

    private fun recordBytes(id: String, count: Long) {
        val now = System.nanoTime()
        val current = byteCounters.getOrPut(id) { AtomicLong(0L) }.addAndGet(count)
        val previous = speedWindows[id]
        if (previous == null) {
            speedWindows[id] = current to now
        } else {
            val elapsed = now - previous.second
            if (elapsed >= 750_000_000L) {
                val speed = ((current - previous.first).coerceAtLeast(0L) * 1_000_000_000L) / elapsed
                speedWindows[id] = current to now
                update(id) { it.copy(downloadedBytes = current, speedBytesPerSecond = speed) }
            } else {
                update(id) { it.copy(downloadedBytes = current) }
            }
        }
    }

    private fun throttle(id: String, token: AtomicBoolean) {
        val task = tasks[id] ?: return
        val limit = task.speedLimitBytesPerSecond
        if (limit <= 0L) return
        val start = startedAtNanos[id] ?: return
        val elapsedNanos = (System.nanoTime() - start).coerceAtLeast(1L)
        val allowedBytes = (limit * elapsedNanos) / 1_000_000_000L
        val actualBytes = byteCounters[id]?.get() ?: 0L
        val baselineBytes = startedAtBytes[id] ?: 0L
        val excess = (actualBytes - baselineBytes).coerceAtLeast(0L) - allowedBytes
        if (excess > 64L * 1024L) {
            val delayMs = ((excess - 64L * 1024L) * 1000L / limit).coerceAtMost(1000L)
            if (!token.get() && delayMs > 0L) Thread.sleep(delayMs)
        }
    }

    fun pause(id: String) {
        tokens[id]?.set(true)
        update(id) { it.copy(state = TaskState.PAUSED, speedBytesPerSecond = 0L) }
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

    fun cancel(id: String, deletePartial: Boolean = true) {
        tokens[id]?.set(true)
        update(id) { it.copy(state = TaskState.CANCELLED, speedBytesPerSecond = 0L) }
        if (deletePartial) {
            File(root, "$id.parts").deleteRecursively()
            File(root, "$id.single.part").delete()
            tasks[id]?.let { File(root, it.fileName).delete() }
        }
    }

    fun removeTask(id: String, deleteFile: Boolean = false) {
        val task = tasks[id] ?: return
        if (task.state == TaskState.RUNNING) cancel(id)
        tasks.remove(id)
        tokens.remove(id)
        byteCounters.remove(id)
        speedWindows.remove(id)
        startedAtNanos.remove(id)
        startedAtBytes.remove(id)
        requestHeaders.remove(id)
        validators.remove(id)
        File(metadataDir, "$id.json").delete()
        if (deleteFile) File(root, task.fileName).delete()
    }

    fun clearFinished() {
        tasks.values.filter {
            it.state == TaskState.COMPLETED || it.state == TaskState.CANCELLED
        }.forEach { removeTask(it.id) }
    }

    @Synchronized
    private fun fail(id: String, message: String, token: AtomicBoolean) {
        token.set(true)
        update(id) { it.copy(state = TaskState.FAILED, speedBytesPerSecond = 0L, error = message) }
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
        while (
            File(root, candidate).exists() ||
            tasks.values.any { it.fileName.equals(candidate, ignoreCase = true) }
        ) {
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
                put("supportsRanges", task.supportsRanges)
                put("state", task.state.name)
                put("error", task.error)
                put("speedLimitBytesPerSecond", task.speedLimitBytesPerSecond)
                put("createdAtMillis", task.createdAtMillis)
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
                    totalBytes = json.optLong("totalBytes", -1L),
                    downloadedBytes = json.optLong("downloadedBytes", 0L),
                    connections = json.optInt("connections", 1),
                    supportsRanges = json.optBoolean("supportsRanges", false),
                    state = restoredState,
                    error = json.optString("error").takeIf { it.isNotBlank() && it != "null" },
                    speedLimitBytesPerSecond = json.optLong("speedLimitBytesPerSecond", 0L),
                    createdAtMillis = json.optLong("createdAtMillis", System.currentTimeMillis())
                )
                tasks[task.id] = task
                byteCounters[task.id] = AtomicLong(task.downloadedBytes)
                if (restoredState == TaskState.PAUSED) save(task)
            }
        }
    }
}
