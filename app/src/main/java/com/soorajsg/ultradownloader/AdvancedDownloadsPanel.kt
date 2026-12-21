package com.soorajsg.ultradownloader

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun AdvancedDownloadsPanel(url: String) {
    val context = LocalContext.current
    val engine = remember(context) { DownloadEngine(context) }
    val scope = rememberCoroutineScope()

    var probe by remember { mutableStateOf<DownloadProbe?>(null) }
    var checking by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    var connectionCount by remember { mutableFloatStateOf(8f) }
    var tasks by remember { mutableStateOf(engine.listTasks()) }

    LaunchedEffect(engine) {
        while (true) {
            tasks = engine.listTasks()
            delay(750)
        }
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = Color(0xFF191B26)),
        shape = RoundedCornerShape(18.dp)
    ) {
        Column(Modifier.padding(16.dp)) {
            Text(
                "ADVANCED DOWNLOAD ENGINE",
                color = Color(0xFF9565F5),
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold
            )
            Spacer(Modifier.height(6.dp))
            Text(
                "Segmented HTTP downloads with pause and resume when the server supports byte ranges.",
                color = Color(0xFF9295A5),
                fontSize = 12.sp
            )
            Spacer(Modifier.height(14.dp))

            Button(
                onClick = {
                    if (url.isBlank() || checking) return@Button
                    scope.launch {
                        checking = true
                        message = ""
                        probe = null
                        try {
                            probe = withContext(Dispatchers.IO) { engine.inspect(url) }
                        } catch (e: Exception) {
                            message = e.message ?: "Unable to inspect this link."
                        } finally {
                            checking = false
                        }
                    }
                },
                enabled = url.isNotBlank() && !checking,
                modifier = Modifier.fillMaxWidth()
            ) {
                if (checking) Text("Checking server…") else Text("Check advanced download support")
            }

            probe?.let { info ->
                Spacer(Modifier.height(12.dp))
                Text("File: ${info.fileName}", color = Color.White, fontSize = 13.sp)
                Text(
                    "Size: ${formatAdvancedBytes(info.totalBytes)}",
                    color = Color(0xFF9295A5),
                    fontSize = 12.sp
                )
                Text(
                    "Byte ranges: ${if (info.acceptsRanges) "Supported" else "Not supported"}",
                    color = if (info.acceptsRanges) Color(0xFF65D69A) else Color(0xFFFFB86C),
                    fontSize = 12.sp
                )

                if (info.acceptsRanges && info.totalBytes > 0L) {
                    Spacer(Modifier.height(10.dp))
                    Text(
                        "Connections: ${connectionCount.toInt()}",
                        color = Color.White,
                        fontWeight = FontWeight.SemiBold
                    )
                    Slider(
                        value = connectionCount,
                        onValueChange = { connectionCount = it },
                        valueRange = 1f..32f,
                        steps = 30
                    )
                    Button(
                        onClick = {
                            try {
                                val taskId = engine.enqueue(info, connectionCount.toInt())
                                message = "Advanced download started. Task: ${taskId.take(8)}"
                            } catch (e: Exception) {
                                message = e.message ?: "Could not start advanced download."
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Start segmented download")
                    }
                } else {
                    Text(
                        "This link cannot use segmented downloading. Try the standard Download Now option when a direct file URL is detected.",
                        color = Color(0xFFFFB86C),
                        fontSize = 12.sp
                    )
                }
            }

            if (message.isNotBlank()) {
                Spacer(Modifier.height(8.dp))
                Text(message, color = Color(0xFF9295A5), fontSize = 12.sp)
            }

            if (tasks.isNotEmpty()) {
                Spacer(Modifier.height(16.dp))
                Text(
                    "DOWNLOAD TASKS",
                    color = Color(0xFF9565F5),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold
                )
                Spacer(Modifier.height(8.dp))
                tasks.forEach { task ->
                    Card(
                        modifier = Modifier.fillMaxWidth().padding(top = 7.dp),
                        colors = CardDefaults.cardColors(containerColor = Color(0xFF10121A)),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Column(Modifier.padding(12.dp)) {
                            Text(task.fileName, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                            Text(
                                "${task.state.name} • ${task.connections} connections",
                                color = Color(0xFF9295A5),
                                fontSize = 11.sp
                            )
                            Spacer(Modifier.height(7.dp))
                            LinearProgressIndicator(
                                progress = { task.progress / 100f },
                                modifier = Modifier.fillMaxWidth(),
                                color = Color(0xFF9565F5),
                                trackColor = Color(0xFF292C39)
                            )
                            Text(
                                "${task.progress}% • ${formatAdvancedBytes(task.downloadedBytes)} / ${formatAdvancedBytes(task.totalBytes)}",
                                color = Color(0xFF9295A5),
                                fontSize = 11.sp
                            )
                            task.error?.let {
                                Text(it, color = Color(0xFFFF8A80), fontSize = 11.sp)
                            }
                            if (task.state == TaskState.COMPLETED) {
                                Text(
                                    "Saved to: ${engine.outputDirectory().absolutePath}",
                                    color = Color(0xFF65D69A),
                                    fontSize = 10.sp
                                )
                            }
                            if (task.state == TaskState.RUNNING || task.state == TaskState.PAUSED || task.state == TaskState.FAILED) {
                                Spacer(Modifier.height(7.dp))
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    if (task.state == TaskState.RUNNING) {
                                        OutlinedButton(onClick = { engine.pause(task.id) }) {
                                            androidx.compose.material3.Icon(Icons.Default.Pause, contentDescription = null)
                                            Text("Pause")
                                        }
                                    } else {
                                        OutlinedButton(onClick = { engine.resume(task.id) }) {
                                            androidx.compose.material3.Icon(Icons.Default.PlayArrow, contentDescription = null)
                                            Text("Resume")
                                        }
                                    }
                                    OutlinedButton(
                                        onClick = { engine.cancel(task.id) },
                                        colors = ButtonDefaults.outlinedButtonColors(contentColor = Color(0xFFFF8A80))
                                    ) {
                                        androidx.compose.material3.Icon(Icons.Default.Stop, contentDescription = null)
                                        Text("Cancel")
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun formatAdvancedBytes(bytes: Long): String {
    if (bytes < 0L) return "Unknown"
    return when {
        bytes >= 1024L * 1024L * 1024L -> "%.2f GB".format(bytes / (1024.0 * 1024.0 * 1024.0))
        bytes >= 1024L * 1024L -> "%.1f MB".format(bytes / (1024.0 * 1024.0))
        bytes >= 1024L -> "%.1f KB".format(bytes / 1024.0)
        else -> "$bytes B"
    }
}
