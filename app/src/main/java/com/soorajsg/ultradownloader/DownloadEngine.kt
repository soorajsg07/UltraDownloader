package com.soorajsg.ultradownloader

import android.content.Context
import android.net.Uri
import android.os.Environment
import android.webkit.MimeTypeMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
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
    val error: String? = null
) {
    val progress: Int
        get() = if (totalBytes > 0L) ((downloadedBytes * 100L) / totalBytes).toInt().coerceIn(0, 100) else 0
}

data class DownloadProbe(
    val url: String,
    val fileName: String,
    val totalBytes: Long,
    val acceptsRanges: Boolean,
    val contentType: String?,
    val finalUrl: String
)

class DownloadEngine(context: Context) {
    private val app = context.applicationContext
    private val root = File(app.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), "UltraDownloader")
    private val metadataDir = File(app.filesDir, "download_tasks")
    private val tasks = ConcurrentHashMap<String, DownloadTask>()
    private val jobs = ConcurrentHashMap<String, MutableList<Future<*>>>()
    private val cancelled = ConcurrentHashMap<String, AtomicBoolean>()
    private val downloaded = ConcurrentHashMap<String, AtomicLong>()
    private val pool = Executors.newFixedThreadPool(32)

    init {
        root.mkdirs()
        metadataDir.mkdirs()
        restoreTasks()
    }

    suspend fun inspect(rawUrl: String): DownloadProbe = withContext(Dispatchers.IO) {
        val uri = Uri.parse(rawUrl.trim())
        require((uri.scheme == "https" || uri.scheme == "http") && !uri.host.isNullOrBlank()) {
            "Enter a valid HTTP or HTTPS media URL."
        }
        val connection = (URL(rawUrl.trim()).openConnection() as HttpURLConnection).apply {
            requestMethod = "HEAD"
            connectTimeout = 15000
            readTimeout = 15000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "UltraDownloader/1.0")
        }
        try {
            val code = connection.responseCode
            require(code in 200..399) { "Server returned HTTP $code. This server may not allow HEAD requests." }
            val finalUrl = connection.url.toString()
            val disposition = connection.getHeaderField("Content-Disposition").orEmpty()
            val fromHeader = Regex("""filename\*?=(?:UTF-8''|")?([^;"]+)""", RegexOption.IGNORE_CASE)
                .find(disposition)?.groupValues?.get(1)?.trim('"')
            val pathName = Uri.parse(finalUrl).lastPathSegment
            val extension = MimeTypeMap.getSingleton().getExtensionFromMimeType(connection.contentType?.substringBefore(";"))
            val safeName = (fromHeader ?: pathName ?: "download_${System.currentTimeMillis()}.${extension ?: "bin"}")
                .substringAfterLast('/').replace(Regex("[^A-Za-z0-9._-]"), "_").take(120)
                .ifBlank { "download_${System.currentTimeMillis()}.bin" }
            DownloadProbe(
                url = rawUrl.trim(),
                fileName = safeName,
                totalBytes = connection.getHeaderFieldLong("Content-Length", -1L),
                acceptsRanges = connection.getHeaderField("Accept-Ranges")?.contains("bytes", true) == true,
                contentType = connection.contentType,
                finalUrl = finalUrl
            )
        } finally {
            connection.disconnect()
        }
    }

    fun enqueue(probe: DownloadProbe, requestedConnections: Int = 8): String {
        require(probe.acceptsRanges && probe.totalBytes > 0L) {
            "This server does not advertise byte-range support or a known file size. Use the standard single-stream downloader instead."
        }
        val id = UUID.randomUUID().toString()
        val count = minOf(requestedConnections.coerceIn(1, 32).toLong(), probe.totalBytes).toInt().coerceAtLeast(1)
        val task = DownloadTask(id, probe.url, uniqueFileName(probe.fileName), probe.totalBytes, 0L, count, TaskState.QUEUED)
        tasks[id] = task
        downloaded[id] = AtomicLong(0L)
        cancelled[id] = AtomicBoolean(false)
        save(task)
        start(task)
        return id
    }

    @Synchronized
    private fun start(task: DownloadTask) {
        val current = tasks[task.id] ?: return
        if (current.state == TaskState.RUNNING || current.state == TaskState.COMPLETED) return
        val runToken = AtomicBoolean(false)
        cancelled[task.id] = runToken
        tasks[task.id] = current.copy(state = TaskState.RUNNING, error = null)
        save(tasks.getValue(task.id))
        val partDir = File(root, "${task.id}.parts").apply { mkdirs() }
        val futures = mutableListOf<Future<*>>()
        val segments = task.connections
        repeat(segments) { index ->
            val start = (task.totalBytes * index) / segments
            val end = (task.totalBytes * (index + 1)) / segments - 1L
            val part = File(partDir, "$index.part")
            futures += pool.submit {
                try {
                    fetchSegment(task, index, start, end, part)
                } catch (e: Exception) {
                    if (!runToken.get()) fail(task.id, e.message ?: "Segment download failed")
                }
            }
        }
        jobs[task.id] = futures
        pool.submit {
            futures.forEach { try { it.get() } catch (_: Exception) {} }
            if (cancelled[task.id]?.get() == true) return@submit
            val latest = tasks[task.id] ?: return@submit
            if (latest.state == TaskState.FAILED || latest.state == TaskState.PAUSED) return@submit
            try {
                val output = File(root, task.fileName)
                RandomAccessFile(output, "rw").use { target ->
                    target.setLength(task.totalBytes)
                    repeat(segments) { i ->
                        val part = File(partDir, "$i.part")
                        part.inputStream().use { input ->
                            target.seek((task.totalBytes * i) / segments)
                            run {
                                val buffer = ByteArray(64 * 1024)
                                while (true) {
                                    val count = input.read(buffer)
                                    if (count < 0) break
                                    target.write(buffer, 0, count)
                                }
                            }
                        }
                    }
                }
                partDir.deleteRecursively()
                update(task.id) { it.copy(downloadedBytes = task.totalBytes, state = TaskState.COMPLETED, error = null) }
            } catch (e: Exception) {
                fail(task.id, e.message ?: "Could not assemble downloaded file")
            }
        }
    }

    private fun fetchSegment(task: DownloadTask, index: Int, start: Long, end: Long, part: File, runToken: AtomicBoolean) {
        var offset = if (part.exists()) part.length() else 0L
        if (offset > end - start + 1L) {
            part.delete()
            offset = 0L
        }
        if (offset == end - start + 1L) return
        val connection = (URL(task.url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 20000
            readTimeout = 30000
            setRequestProperty("User-Agent", "UltraDownloader/1.0")
            setRequestProperty("Range", "bytes=${start + offset}-$end")
        }
        try {
            val code = connection.responseCode
            if (code != HttpURLConnection.HTTP_PARTIAL) {
                throw IllegalStateException("Server stopped supporting byte ranges (HTTP $code).")
            }
            connection.inputStream.use { input ->
                part.outputStream(true).use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        if (runToken.get()) return
                        val count = input.read(buffer)
                        if (count < 0) break
                        if (runToken.get()) return
                        output.write(buffer, 0, count)
                        addBytes(task.id, count.toLong())
                    }
                }
            }
            if (part.length() != end - start + 1L) {
                throw IllegalStateException("Segment $index was incomplete; resume and retry.")
            }
        } finally {
            connection.disconnect()
        }
    }

    private fun addBytes(id: String, count: Long) {
        val value = downloaded.getOrPut(id) { AtomicLong(tasks[id]?.downloadedBytes ?: 0L) }.addAndGet(count)
        update(id) { it.copy(downloadedBytes = value.coerceAtMost(it.totalBytes)) }
    }

    fun pause(id: String) {
        cancelled.getOrPut(id) { AtomicBoolean(false) }.set(true)
        jobs[id]?.forEach { it.cancel(true) }
        update(id) { it.copy(state = TaskState.PAUSED) }
    }

    fun resume(id: String) {
        val task = tasks[id] ?: return
        if (task.state != TaskState.PAUSED && task.state != TaskState.FAILED) return
        val partDir = File(root, "$id.parts")
        val bytes = partDir.listFiles()?.sumOf { it.length() } ?: 0L
        downloaded[id] = AtomicLong(bytes)
        update(id) { it.copy(downloadedBytes = bytes, state = TaskState.QUEUED, error = null) }
        start(tasks.getValue(id))
    }

    fun cancel(id: String, deletePartial: Boolean = false) {
        cancelled.getOrPut(id) { AtomicBoolean(false) }.set(true)
        jobs[id]?.forEach { it.cancel(true) }
        if (deletePartial) File(root, "$id.parts").deleteRecursively()
        update(id) { it.copy(state = TaskState.CANCELLED) }
    }

    fun listTasks(): List<DownloadTask> = tasks.values.sortedByDescending { it.id }

    fun completedFile(id: String): File? {
        val task = tasks[id] ?: return null
        return if (task.state == TaskState.COMPLETED) File(root, task.fileName).takeIf { it.exists() } else null
    }

    private fun fail(id: String, message: String) {
        update(id) { it.copy(state = TaskState.FAILED, error = message) }
    }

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
            val ext = name.substringAfterLast('.', "")
            candidate = if (ext.isEmpty()) "$base ($index)" else "$base ($index).$ext"
            index++
        }
        return candidate
    }

    private fun save(task: DownloadTask) {
        try {
            val json = JSONObject().apply {
                put("id", task.id); put("url", task.url); put("fileName", task.fileName)
                put("totalBytes", task.totalBytes); put("downloadedBytes", task.downloadedBytes)
                put("connections", task.connections); put("state", task.state.name)
                put("error", task.error)
            }
            File(metadataDir, "${task.id}.json").writeText(json.toString())
        } catch (_: Exception) {}
    }

    private fun restoreTasks() {
        metadataDir.listFiles { file -> file.extension == "json" }?.forEach { file ->
            try {
                val j = JSONObject(file.readText())
                val state = runCatching { TaskState.valueOf(j.getString("state")) }.getOrDefault(TaskState.FAILED)
                val restored = DownloadTask(
                    id = j.getString("id"), url = j.getString("url"), fileName = j.getString("fileName"),
                    totalBytes = j.getLong("totalBytes"), downloadedBytes = j.getLong("downloadedBytes"),
                    connections = j.getInt("connections"), state = if (state == TaskState.RUNNING || state == TaskState.QUEUED) TaskState.PAUSED else state,
                    error = j.optString("error").takeIf { it.isNotBlank() && it != "null" }
                )
                tasks[restored.id] = restored
                downloaded[restored.id] = AtomicLong(restored.downloadedBytes)
                cancelled[restored.id] = AtomicBoolean(false)
                if (restored.state == TaskState.PAUSED) save(restored)
            } catch (_: Exception) {}
        }
    }
}
