package com.soorajsg.ultradownloader

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Divider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

private val DownloadBg = Color(0xFF0D0E14)
private val DownloadCard = Color(0xFF191B26)
private val DownloadPurple = Color(0xFF9565F5)
private val DownloadMuted = Color(0xFF9295A5)
private val DownloadGreen = Color(0xFF65D69A)
private val DownloadOrange = Color(0xFFFFB86C)
private val DownloadRed = Color(0xFFFF8A80)

data class DownloadStartItem(
    val probe: DownloadProbe,
    val fileName: String,
    val headers: Map<String, String>
)

@Composable
fun DownloadSetupDialog(
    urls: List<String>,
    headersByUrl: Map<String, Map<String, String>>,
    engine: DownloadEngine,
    onDismiss: () -> Unit,
    onStart: (List<DownloadStartItem>, Int, Long) -> Unit
) {
    var loading by remember(urls) { mutableStateOf(true) }
    var connectionCount by remember(urls) { mutableFloatStateOf(8f) }
    var speedLimitKb by remember(urls) { mutableFloatStateOf(0f) }
    var inspectionMessage by remember(urls) { mutableStateOf("") }
    val prepared = remember(urls) { mutableStateListOf<DownloadStartItem>() }
    val names = remember(urls) { mutableStateListOf<String>() }

    LaunchedEffect(urls) {
        prepared.clear()
        names.clear()
        loading = true
        val messages = mutableListOf<String>()

        urls.distinct().forEach { link ->
            val headers = headersByUrl[link].orEmpty()
            val inspected = withContext(Dispatchers.IO) {
                runCatching { engine.inspect(link, headers) }
            }

            val probe = inspected.getOrElse { error ->
                messages += "${link.take(55)}: ${error.message ?: "inspection unavailable"}"
                val safeName = android.net.Uri.parse(link).lastPathSegment
                    ?.substringBefore("?")
                    ?.replace(Regex("[^A-Za-z0-9._-]"), "_")
                    ?.take(100)
                    ?.takeIf { it.isNotBlank() }
                    ?: "download_${System.currentTimeMillis()}.bin"
                DownloadProbe(
                    url = link,
                    fileName = safeName,
                    totalBytes = -1L,
                    acceptsRanges = false,
                    contentType = null,
                    finalUrl = link,
                    etag = null,
                    lastModified = null
                )
            }
            prepared.add(DownloadStartItem(probe, probe.fileName, headers))
            names.add(probe.fileName)
        }

        inspectionMessage = when {
            messages.isEmpty() -> "Server inspection completed."
            messages.size == urls.size -> "Some servers blocked inspection. You can still try a single-connection download."
            else -> "Some links could not be inspected. Those links will use a single connection."
        }
        loading = false
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier.fillMaxWidth(0.94f),
            color = DownloadCard,
            shape = RoundedCornerShape(18.dp)
        ) {
            Column(
                modifier = Modifier
                    .padding(18.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                Text(
                    "Download file(s)",
                    color = Color.White,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    "Review the file details and download settings before starting.",
                    color = DownloadMuted,
                    fontSize = 12.sp
                )

                Spacer(Modifier.height(14.dp))

                if (loading) {
                    LinearProgressIndicator(
                        modifier = Modifier.fillMaxWidth(),
                        color = DownloadPurple
                    )
                    Text("Inspecting selected links…", color = DownloadMuted, fontSize = 12.sp)
                } else {
                    prepared.forEachIndexed { index, item ->
                        Card(
                            modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                            colors = CardDefaults.cardColors(containerColor = Color(0xFF10121A)),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Column(Modifier.padding(12.dp)) {
                                Text(
                                    item.probe.fileName,
                                    color = Color.White,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 13.sp
                                )
                                Text(
                                    "Size: ${formatDownloadBytes(item.probe.totalBytes)}",
                                    color = DownloadMuted,
                                    fontSize = 11.sp
                                )
                                Text(
                                    if (item.probe.acceptsRanges) {
                                        "Parallel parts available"
                                    } else {
                                        "Single connection fallback"
                                    },
                                    color = if (item.probe.acceptsRanges) DownloadGreen else DownloadOrange,
                                    fontSize = 11.sp
                                )
                                OutlinedTextField(
                                    value = names.getOrElse(index) { item.fileName },
                                    onValueChange = { names[index] = it },
                                    modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                                    singleLine = true,
                                    label = { Text("Save as") }
                                )
                            }
                        }
                    }

                    Text(
                        "Number of parts: ${connectionCount.toInt()}",
                        color = Color.White,
                        fontWeight = FontWeight.SemiBold
                    )
                    Slider(
                        value = connectionCount,
                        onValueChange = { connectionCount = it },
                        valueRange = 1f..32f,
                        steps = 30
                    )
                    Text(
                        "Servers without byte-range support will automatically use one connection.",
                        color = DownloadMuted,
                        fontSize = 11.sp
                    )

                    Spacer(Modifier.height(8.dp))
                    Text(
                        "Download speed limit: ${if (speedLimitKb <= 0f) "MAX" else "${speedLimitKb.toInt()} KB/s"}",
                        color = Color.White,
                        fontWeight = FontWeight.SemiBold
                    )
                    Slider(
                        value = speedLimitKb,
                        onValueChange = { speedLimitKb = it },
                        valueRange = 0f..2048f,
                        steps = 31
                    )
                    Text("0 = unlimited speed", color = DownloadMuted, fontSize = 11.sp)

                    if (inspectionMessage.isNotBlank()) {
                        Spacer(Modifier.height(6.dp))
                        Text(
                            inspectionMessage,
                            color = DownloadOrange,
                            fontSize = 11.sp
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "Save folder: ${engine.outputDirectory().absolutePath}",
                        color = DownloadMuted,
                        fontSize = 10.sp
                    )
                }

                Spacer(Modifier.height(12.dp))
                Divider(color = Color(0xFF353744))
                Spacer(Modifier.height(8.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(onClick = onDismiss) {
                        Text("CANCEL", color = DownloadMuted)
                    }
                    Spacer(Modifier.width(8.dp))
                    Button(
                        onClick = {
                            val items = prepared.mapIndexed { index, item ->
                                item.copy(fileName = names.getOrElse(index) { item.fileName })
                            }
                            val speedBytes = (speedLimitKb * 1024f).toLong()
                            onStart(items, connectionCount.toInt(), speedBytes)
                        },
                        enabled = !loading && prepared.isNotEmpty()
                    ) {
                        Icon(Icons.Default.Download, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text("START DOWNLOAD")
                    }
                }
            }
        }
    }
}

@Composable
fun DownloadManagerScreen(
    engine: DownloadEngine,
    onBack: () -> Unit,
    initialFilter: String = "ALL"
) {
    var tasks by remember { mutableStateOf(engine.listTasks()) }
    var filter by remember(initialFilter) { mutableStateOf(initialFilter) }

    BackHandler(enabled = true) {
        onBack()
    }

    LaunchedEffect(engine) {
        while (true) {
            tasks = engine.listTasks()
            delay(500)
        }
    }

    val downloading = tasks.filter {
        it.state == TaskState.RUNNING ||
            it.state == TaskState.QUEUED ||
            it.state == TaskState.PAUSED
    }
    val finished = tasks.filter { it.state == TaskState.COMPLETED }
    val errors = tasks.filter {
        it.state == TaskState.FAILED || it.state == TaskState.CANCELLED
    }
    val visible = when (filter) {
        "DOWNLOADING" -> downloading
        "FINISHED" -> finished
        "ERROR" -> errors
        else -> tasks
    }

    Surface(
        modifier = Modifier.fillMaxSize().safeDrawingPadding(),
        color = DownloadBg
    ) {
        Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
            Spacer(Modifier.height(12.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) {
                    Icon(Icons.Default.ArrowBack, contentDescription = "Back", tint = Color.White)
                }
                Column(Modifier.weight(1f)) {
                    Text("Download Manager", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                    Text("Pause, resume and manage your files", color = DownloadMuted, fontSize = 11.sp)
                }
                TextButton(onClick = { engine.clearFinished(); tasks = engine.listTasks() }) {
                    Text("CLEAR", color = DownloadPurple, fontSize = 11.sp)
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                FilterTab("ALL", tasks.size, filter == "ALL", Modifier.weight(1f)) { filter = "ALL" }
                FilterTab("DOWNLOADING", downloading.size, filter == "DOWNLOADING", Modifier.weight(1f)) { filter = "DOWNLOADING" }
                FilterTab("FINISHED", finished.size, filter == "FINISHED", Modifier.weight(1f)) { filter = "FINISHED" }
                FilterTab("ERROR", errors.size, filter == "ERROR", Modifier.weight(1f)) { filter = "ERROR" }
            }

            if (tasks.isNotEmpty()) {
                val knownTasks = tasks.filter { it.totalBytes > 0L }
                val allBytes = knownTasks.sumOf { it.totalBytes }
                val downloadedBytes = knownTasks.sumOf { it.downloadedBytes }
                val overallPercent = if (allBytes > 0L) {
                    ((downloadedBytes * 100L) / allBytes).toInt().coerceIn(0, 100)
                } else 0

                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = DownloadCard),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Column(Modifier.padding(12.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("OVERALL DOWNLOAD PROGRESS", color = DownloadPurple, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                            Spacer(Modifier.weight(1f))
                            Text(
                                if (allBytes > 0L) "$overallPercent%" else "In progress",
                                color = Color.White,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                        Spacer(Modifier.height(7.dp))
                        if (allBytes > 0L) {
                            LinearProgressIndicator(
                                progress = { overallPercent / 100f },
                                modifier = Modifier.fillMaxWidth(),
                                color = DownloadPurple,
                                trackColor = Color(0xFF303240)
                            )
                            Text(
                                "${formatDownloadBytes(downloadedBytes)} / ${formatDownloadBytes(allBytes)} across ${tasks.size} task(s)",
                                color = DownloadMuted,
                                fontSize = 10.sp
                            )
                        } else {
                            LinearProgressIndicator(
                                modifier = Modifier.fillMaxWidth(),
                                color = DownloadPurple,
                                trackColor = Color(0xFF303240)
                            )
                            Text(
                                "File size is not available for one or more tasks.",
                                color = DownloadMuted,
                                fontSize = 10.sp
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(10.dp))

            if (visible.isEmpty()) {
                Column(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Icon(Icons.Default.Download, contentDescription = null, tint = DownloadMuted)
                    Spacer(Modifier.height(8.dp))
                    Text("No downloads in this section", color = DownloadMuted)
                }
            } else {
                LazyColumn(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(9.dp)
                ) {
                    items(visible, key = { it.id }) { task ->
                        DownloadTaskCard(
                            task = task,
                            onPause = { engine.pause(task.id) },
                            onResume = { engine.resume(task.id) },
                            onCancel = { engine.cancel(task.id) },
                            onRemove = { engine.removeTask(task.id) }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun FilterTab(
    title: String,
    count: Int,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    TextButton(
        onClick = onClick,
        modifier = modifier
    ) {
        Text(
            "$title ($count)",
            color = if (selected) DownloadPurple else DownloadMuted,
            fontSize = 9.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
            maxLines = 1
        )
    }
}

@Composable
private fun DownloadTaskCard(
    task: DownloadTask,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onCancel: () -> Unit,
    onRemove: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = DownloadCard),
        shape = RoundedCornerShape(14.dp)
    ) {
        Column(Modifier.padding(13.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        task.fileName,
                        color = Color.White,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 13.sp,
                        maxLines = 2
                    )
                    Text(
                        when (task.state) {
                            TaskState.QUEUED -> "Queued"
                            TaskState.RUNNING -> "Downloading"
                            TaskState.PAUSED -> "Paused"
                            TaskState.COMPLETED -> "Completed"
                            TaskState.FAILED -> "Failed"
                            TaskState.CANCELLED -> "Cancelled"
                        },
                        color = when (task.state) {
                            TaskState.COMPLETED -> DownloadGreen
                            TaskState.FAILED, TaskState.CANCELLED -> DownloadRed
                            TaskState.PAUSED -> DownloadOrange
                            else -> DownloadMuted
                        },
                        fontSize = 11.sp
                    )
                }
                Text(
                    if (task.supportsRanges && task.connections > 1) {
                        "${task.connections} parts"
                    } else {
                        "1 connection"
                    },
                    color = DownloadMuted,
                    fontSize = 10.sp
                )
            }

            Spacer(Modifier.height(9.dp))
            if (task.totalBytes > 0L) {
                LinearProgressIndicator(
                    progress = { task.progress / 100f },
                    modifier = Modifier.fillMaxWidth(),
                    color = DownloadPurple,
                    trackColor = Color(0xFF303240)
                )
                Text(
                    "${task.progress}% • ${formatDownloadBytes(task.downloadedBytes)} / ${formatDownloadBytes(task.totalBytes)}",
                    color = DownloadMuted,
                    fontSize = 11.sp
                )
            } else {
                LinearProgressIndicator(
                    modifier = Modifier.fillMaxWidth(),
                    color = DownloadPurple,
                    trackColor = Color(0xFF303240)
                )
                Text(
                    "${formatDownloadBytes(task.downloadedBytes)} downloaded • total size unknown",
                    color = DownloadMuted,
                    fontSize = 11.sp
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    "Speed: ${formatDownloadSpeed(task.speedBytesPerSecond)}",
                    color = DownloadPurple,
                    fontSize = 11.sp
                )
                Text(
                    task.etaSeconds?.let { "ETA: ${formatEta(it)}" } ?: "ETA: --",
                    color = DownloadMuted,
                    fontSize = 11.sp
                )
            }

            task.error?.let {
                Text(it, color = DownloadRed, fontSize = 10.sp)
            }

            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                when (task.state) {
                    TaskState.RUNNING -> OutlinedButton(onClick = onPause) {
                        Icon(Icons.Default.Pause, contentDescription = null)
                        Text("PAUSE")
                    }
                    TaskState.PAUSED, TaskState.FAILED, TaskState.QUEUED -> OutlinedButton(onClick = onResume) {
                        Icon(Icons.Default.PlayArrow, contentDescription = null)
                        Text("RESUME")
                    }
                    else -> Unit
                }

                if (task.state == TaskState.RUNNING ||
                    task.state == TaskState.PAUSED ||
                    task.state == TaskState.QUEUED ||
                    task.state == TaskState.FAILED
                ) {
                    OutlinedButton(
                        onClick = onCancel,
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = DownloadRed)
                    ) {
                        Icon(Icons.Default.Cancel, contentDescription = null)
                        Text("CANCEL")
                    }
                }

                if (task.state == TaskState.COMPLETED || task.state == TaskState.CANCELLED) {
                    OutlinedButton(
                        onClick = onRemove,
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = DownloadMuted)
                    ) {
                        Icon(Icons.Default.Delete, contentDescription = null)
                        Text("REMOVE")
                    }
                }
            }

            if (task.state == TaskState.COMPLETED) {
                Text(
                    "Saved in: ${task.fileName} • ${engineOutputLabel()}",
                    color = DownloadGreen,
                    fontSize = 10.sp
                )
            }
        }
    }
}

private fun engineOutputLabel(): String = "UltraDownloader folder"

fun formatDownloadBytes(bytes: Long): String {
    if (bytes < 0L) return "Unknown"
    return when {
        bytes >= 1024L * 1024L * 1024L -> "%.2f GB".format(bytes / (1024.0 * 1024.0 * 1024.0))
        bytes >= 1024L * 1024L -> "%.1f MB".format(bytes / (1024.0 * 1024.0))
        bytes >= 1024L -> "%.1f KB".format(bytes / 1024.0)
        else -> "$bytes B"
    }
}

private fun formatDownloadSpeed(bytesPerSecond: Long): String =
    when {
        bytesPerSecond >= 1024L * 1024L -> "%.2f MB/s".format(bytesPerSecond / (1024.0 * 1024.0))
        bytesPerSecond >= 1024L -> "%.1f KB/s".format(bytesPerSecond / 1024.0)
        else -> "$bytesPerSecond B/s"
    }

private fun formatEta(seconds: Long): String {
    val hours = seconds / 3600L
    val minutes = (seconds % 3600L) / 60L
    val secs = seconds % 60L
    return when {
        hours > 0 -> "${hours}h ${minutes}m"
        minutes > 0 -> "${minutes}m ${secs}s"
        else -> "${secs}s"
    }
}
