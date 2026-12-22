
package com.soorajsg.ultradownloader

import android.app.DownloadManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.webkit.CookieManager
import android.webkit.WebSettings
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

private val Background = Color(0xFF0D0E14)
private val SurfaceDark = Color(0xFF191B26)
private val Purple = Color(0xFF9565F5)
private val Muted = Color(0xFF9295A5)

data class VideoMetadata(
    val title: String,
    val creator: String,
    val thumbnail: Bitmap?
)

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // If the preceding launch crashed, show its saved report before loading
        // Compose or any app feature that might reproduce the same failure.
        val previousCrashReport = java.io.File(filesDir, "ultradownloader_last_crash.txt")
        if (previousCrashReport.exists()) {
            showPreviousCrashReport(previousCrashReport)
            return
        }

        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    primary = Purple,
                    background = Background,
                    surface = SurfaceDark
                )
            ) {
                UltraDownloaderScreen()
            }
        }
    }

    private fun showPreviousCrashReport(reportFile: java.io.File) {
        val report = runCatching { reportFile.readText() }
            .getOrElse { "The crash report could not be read: ${it.message}" }

        fun dp(value: Int): Int =
            (value * resources.displayMetrics.density).toInt()

        val root = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            setPadding(dp(18), dp(22), dp(18), dp(18))
            setBackgroundColor(android.graphics.Color.rgb(13, 14, 20))
        }

        val heading = android.widget.TextView(this).apply {
            text = "UltraDownloader diagnostic report"
            textSize = 20f
            setTextColor(android.graphics.Color.WHITE)
        }
        root.addView(heading)

        val explanation = android.widget.TextView(this).apply {
            text = "The previous launch crashed. Copy or share this report and send it here so the exact cause can be fixed."
            textSize = 14f
            setTextColor(android.graphics.Color.LTGRAY)
            setPadding(0, dp(10), 0, dp(12))
        }
        root.addView(explanation)

        val copyButton = android.widget.Button(this).apply {
            text = "COPY CRASH REPORT"
            setOnClickListener {
                val clipboard = getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager
                clipboard.setPrimaryClip(
                    android.content.ClipData.newPlainText("UltraDownloader crash report", report)
                )
                text = "COPIED"
            }
        }
        root.addView(copyButton)

        val shareButton = android.widget.Button(this).apply {
            text = "SHARE CRASH REPORT"
            setOnClickListener {
                val send = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(android.content.Intent.EXTRA_SUBJECT, "UltraDownloader crash report")
                    putExtra(android.content.Intent.EXTRA_TEXT, report)
                }
                startActivity(android.content.Intent.createChooser(send, "Share crash report"))
            }
        }
        root.addView(shareButton)

        val scroll = android.widget.ScrollView(this)
        val details = android.widget.TextView(this).apply {
            text = report
            textSize = 11f
            typeface = android.graphics.Typeface.MONOSPACE
            setTextColor(android.graphics.Color.WHITE)
            setTextIsSelectable(true)
            setPadding(dp(10), dp(10), dp(10), dp(10))
        }
        scroll.addView(details)
        root.addView(
            scroll,
            android.widget.LinearLayout.LayoutParams(
                android.widget.LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
        )
        setContentView(root)
    }
}


private fun isSupportedYoutubeUrl(value: String): Boolean {
    return try {
        val uri = Uri.parse(value.trim())
        val host = uri.host?.lowercase()?.removePrefix("www.")

        (uri.scheme == "https" || uri.scheme == "http") &&
            (host == "youtube.com" ||
             host == "m.youtube.com" ||
             host == "youtu.be") &&
            !uri.path.isNullOrBlank()

    } catch (e: Exception) {
        false
    }
}

private fun isHttpUrl(value: String): Boolean {
    return try {
        val uri = Uri.parse(value.trim())

        (uri.scheme == "https" || uri.scheme == "http") &&
            !uri.host.isNullOrBlank()

    } catch (e: Exception) {
        false
    }
}

private suspend fun fetchVideoMetadata(
    videoUrl: String
): VideoMetadata = withContext(Dispatchers.IO) {

    val endpoint =
        "https://www.youtube.com/oembed?url=" +
        Uri.encode(videoUrl.trim()) +
        "&format=json"

    val connection =
        URL(endpoint).openConnection() as HttpURLConnection

    connection.connectTimeout = 15000
    connection.readTimeout = 15000
    connection.requestMethod = "GET"

    try {
        val responseCode = connection.responseCode

        if (responseCode != 200) {
            throw Exception(
                "Unable to fetch video information. HTTP $responseCode"
            )
        }

        val response = connection.inputStream
            .bufferedReader()
            .use { it.readText() }

        val json = JSONObject(response)

        val title = json.getString("title")
        val creator = json.getString("author_name")
        val thumbnailUrl = json.optString("thumbnail_url")

        val thumbnail = if (thumbnailUrl.isNotBlank()) {
            try {
                val imageConnection =
                    URL(thumbnailUrl).openConnection()
                        as HttpURLConnection

                imageConnection.connectTimeout = 10000
                imageConnection.readTimeout = 10000

                try {
                    imageConnection.inputStream.use {
                        BitmapFactory.decodeStream(it)
                    }
                } finally {
                    imageConnection.disconnect()
                }

            } catch (e: Exception) {
                null
            }

        } else {
            null
        }

        VideoMetadata(
            title = title,
            creator = creator,
            thumbnail = thumbnail
        )

    } finally {
        connection.disconnect()
    }
}

private suspend fun fetchDirectMediaFormats(
    mediaUrl: String
): FormatInfoResult {
    return DirectMediaFormatProvider()
        .getAvailableFormats(mediaUrl)
}

private fun formatDownloadSpeed(bytesPerSecond: Long): String {
    return when {
        bytesPerSecond >= 1024L * 1024L ->
            "%.2f MB/s".format(bytesPerSecond / (1024.0 * 1024.0))

        else ->
            "%.1f KB/s".format(bytesPerSecond / 1024.0)
    }
}

@Composable
fun UltraDownloaderScreen() {

    var url by remember { mutableStateOf("") }
    var showMediaBrowser by remember { mutableStateOf(false) }

    var metadata by remember {
        mutableStateOf<VideoMetadata?>(null)
    }

    var loading by remember {
        mutableStateOf(false)
    }

    var message by remember {
        mutableStateOf("")
    }

    var formatResult by remember {
        mutableStateOf<FormatInfoResult?>(null)
    }

    var selectedFormat by remember {
        mutableStateOf<MediaFormat?>(null)
    }

    var formatMenuExpanded by remember {
        mutableStateOf(false)
    }

    val scope = rememberCoroutineScope()
    val context = LocalContext.current

    val downloadController = remember(context) {
        DownloadController(context)
    }

    val downloadEngine = remember(context) {
        DownloadEngine(context)
    }

    val appPreferences = remember(context) {
        context.getSharedPreferences("ultradownloader_settings", android.content.Context.MODE_PRIVATE)
    }
    var defaultConnections by remember {
        mutableIntStateOf(appPreferences.getInt("default_connections", 8).coerceIn(1, 32))
    }
    var defaultSpeedLimitKb by remember {
        mutableIntStateOf(appPreferences.getInt("default_speed_limit_kb", 0).coerceIn(0, 102400))
    }

    var selectedPage by remember { mutableStateOf("Home") }
    var browserSettingsReturnPage by remember { mutableStateOf("Settings") }
    var showDownloadSetup by remember { mutableStateOf(false) }

    BackHandler(enabled = showMediaBrowser || selectedPage != "Home") {
        if (showMediaBrowser) {
            showMediaBrowser = false
        } else if (selectedPage == "BrowserSettings") {
            selectedPage = browserSettingsReturnPage
        } else {
            selectedPage = "Home"
        }
    }
    var pendingDownloadUrls by remember { mutableStateOf(emptyList<String>()) }
    var pendingHeadersByUrl by remember {
        mutableStateOf<Map<String, Map<String, String>>>(emptyMap())
    }

    var activeDownloadId by remember {
        mutableStateOf<Long?>(null)
    }

    var downloadProgress by remember {
        mutableStateOf<DownloadProgress?>(null)
    }

    var downloadSpeed by remember {
        mutableLongStateOf(0L)
    }

    // AUTOMATIC DOWNLOAD PROGRESS AND SPEED MONITORING

    LaunchedEffect(activeDownloadId) {

        val downloadId =
            activeDownloadId ?: return@LaunchedEffect

        var previousBytes = -1L
        var previousTime = System.currentTimeMillis()

        downloadSpeed = 0L

        while (true) {

            val progress =
                downloadController.getProgress(downloadId)

            downloadProgress = progress

            if (progress == null) {
                downloadSpeed = 0L
                break
            }

            val currentTime = System.currentTimeMillis()

            if (previousBytes >= 0L) {

                val timeDifference =
                    currentTime - previousTime

                if (timeDifference > 0L) {

                    val bytesDifference =
                        progress.downloadedBytes - previousBytes

                    downloadSpeed =
                        (bytesDifference.coerceAtLeast(0L) * 1000L) /
                        timeDifference
                }
            }

            previousBytes = progress.downloadedBytes
            previousTime = currentTime

            if (
                progress.status == DownloadManager.STATUS_SUCCESSFUL ||
                progress.status == DownloadManager.STATUS_FAILED
            ) {
                downloadSpeed = 0L
                break
            }

            delay(500)
        }
    }

    if (showMediaBrowser) {
        MediaBrowserScreen(
            onClose = { showMediaBrowser = false },
            onDownloadSelected = { detectedUrls, sourcePageUrl ->
                showMediaBrowser = false
                pendingDownloadUrls = detectedUrls
                pendingHeadersByUrl = detectedUrls.associateWith { detectedUrl ->
                    buildMap {
                        val cookies = CookieManager.getInstance().getCookie(detectedUrl)
                        if (!cookies.isNullOrBlank()) put("Cookie", cookies)
                        put("User-Agent", WebSettings.getDefaultUserAgent(context))
                        if (sourcePageUrl.startsWith("https://") ||
                            sourcePageUrl.startsWith("http://")
                        ) {
                            put("Referer", sourcePageUrl)
                        }
                    }
                }
                showDownloadSetup = true
            }
        )
    } else if (selectedPage == "Downloads" || selectedPage == "History") {
        DownloadManagerScreen(
            engine = downloadEngine,
            onBack = { selectedPage = "Home" },
            initialFilter = if (selectedPage == "History") "FINISHED" else "ALL"
        )
    } else if (selectedPage == "Settings") {
        AppSettingsScreen(
            defaultConnections = defaultConnections,
            defaultSpeedLimitKb = defaultSpeedLimitKb,
            outputFolder = downloadEngine.outputDirectory().absolutePath,
            onConnectionsChange = { value ->
                defaultConnections = value
                appPreferences.edit().putInt("default_connections", value).apply()
            },
            onSpeedLimitChange = { value ->
                defaultSpeedLimitKb = value
                appPreferences.edit().putInt("default_speed_limit_kb", value).apply()
            },
            onClearFinished = { downloadEngine.clearFinished() },
            onOpenBrowserSettings = {
                browserSettingsReturnPage = "Settings"
                selectedPage = "BrowserSettings"
            },
            onBack = { selectedPage = "Home" }
        )
    } else if (selectedPage == "BrowserSettings") {
        BrowserAdBlockSettingsScreen(
            onBack = { selectedPage = browserSettingsReturnPage }
        )
    } else if (selectedPage == "More") {
        MoreScreen(
            onOpenSettings = { selectedPage = "Settings" },
            onOpenDownloads = { selectedPage = "Downloads" },
            onOpenHistory = { selectedPage = "History" },
            onOpenBrowserSettings = {
                browserSettingsReturnPage = "More"
                selectedPage = "BrowserSettings"
            },
            onBack = { selectedPage = "Home" }
        )
    } else {
        Surface(
            modifier = Modifier.fillMaxSize().safeDrawingPadding(),
            color = Background
        ) {

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 22.dp)
        ) {

            Spacer(Modifier.height(28.dp))

            // HEADER

            Row(
                verticalAlignment = Alignment.CenterVertically
            ) {

                Icon(
                    Icons.Default.Downloading,
                    contentDescription = null,
                    tint = Purple,
                    modifier = Modifier.size(34.dp)
                )

                Spacer(Modifier.width(10.dp))

                Column {

                    Text(
                        "UltraDownloader",
                        fontSize = 23.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color.White
                    )

                    Text(
                        "YOUR DOWNLOAD MANAGER",
                        fontSize = 9.sp,
                        letterSpacing = 2.sp,
                        color = Muted
                    )
                }

                Spacer(Modifier.weight(1f))

                IconButton(
                    onClick = {
                        selectedPage = "Settings"
                    }
                ) {
                    Icon(
                        Icons.Default.Settings,
                        contentDescription = "Settings",
                        tint = Muted
                    )
                }
            }

            Spacer(Modifier.height(38.dp))

            Text(
                "Download anything.",
                fontSize = 27.sp,
                fontWeight = FontWeight.Bold,
                color = Color.White
            )

            Text(
                "Your media, your way.",
                fontSize = 15.sp,
                color = Muted
            )

            Spacer(Modifier.height(28.dp))

            // MEDIA URL CARD

            Card(
                colors = CardDefaults.cardColors(
                    containerColor = SurfaceDark
                ),
                shape = RoundedCornerShape(18.dp),
                modifier = Modifier.fillMaxWidth()
            ) {

                Column(Modifier.padding(18.dp)) {

                    Text(
                        "MEDIA URL",
                        color = Muted,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 1.sp
                    )

                    Spacer(Modifier.height(12.dp))

                    OutlinedTextField(
                        value = url,
                        onValueChange = {
                            url = it
                            metadata = null
                            formatResult = null
                            selectedFormat = null
                            formatMenuExpanded = false
                            message = ""
                        },
                        modifier = Modifier.fillMaxWidth(),
                        placeholder = {
                            Text("Paste media link here")
                        },
                        leadingIcon = {
                            Icon(
                                Icons.Default.Link,
                                contentDescription = null
                            )
                        },
                        trailingIcon = {
                            if (url.isNotEmpty()) {
                                IconButton(
                                    onClick = {
                                        url = ""
                                        metadata = null
                                        formatResult = null
                                        selectedFormat = null
                                        message = ""
                                    }
                                ) {
                                    Icon(
                                        Icons.Default.Clear,
                                        contentDescription = "Clear URL"
                                    )
                                }
                            }
                        },
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp)
                    )

                    Spacer(Modifier.height(16.dp))

                    // FETCH MEDIA BUTTON

                    Button(
                        onClick = {

                            if (loading) {
                                return@Button
                            }

                            if (!isHttpUrl(url)) {
                                message =
                                    "Please enter a valid HTTP or HTTPS URL."

                                metadata = null
                                formatResult = null
                                selectedFormat = null

                                return@Button
                            }

                            scope.launch {

                                loading = true
                                metadata = null
                                formatResult = null
                                selectedFormat = null
                                message = ""

                                try {

                                    if (isSupportedYoutubeUrl(url)) {

                                        metadata =
                                            fetchVideoMetadata(url)

                                        message =
                                            "Video information fetched successfully. Download formats are not provided by this metadata service."

                                    } else {

                                        val result =
                                            fetchDirectMediaFormats(url)

                                        formatResult = result

                                        if (
                                            result.success &&
                                            result.formats.isNotEmpty()
                                        ) {

                                            selectedFormat =
                                                result.formats.first()

                                            message =
                                                "Media format detected successfully."

                                        } else {

                                            message =
                                                result.errorMessage
                                                    ?: "No supported media format found."
                                        }
                                    }

                                } catch (e: Exception) {

                                    message =
                                        e.message
                                            ?: "Unable to inspect this URL."

                                } finally {
                                    loading = false
                                }
                            }
                        },
                        enabled = !loading,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(52.dp),
                        shape = RoundedCornerShape(12.dp)
                    ) {

                        if (loading) {

                            CircularProgressIndicator(
                                modifier = Modifier.size(22.dp),
                                color = Color.White,
                                strokeWidth = 2.dp
                            )

                            Spacer(Modifier.width(10.dp))
                            Text("Checking media...")

                        } else {

                            Icon(
                                Icons.Default.Search,
                                contentDescription = null
                            )

                            Spacer(Modifier.width(8.dp))

                            Text(
                                "Fetch Media Information",
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }

                    // YOUTUBE VIDEO INFORMATION

                    metadata?.let { video ->

                        Spacer(Modifier.height(20.dp))

                        HorizontalDivider(
                            color = Muted.copy(alpha = 0.3f)
                        )

                        Spacer(Modifier.height(16.dp))

                        Text(
                            "VIDEO INFORMATION",
                            color = Purple,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold
                        )

                        Spacer(Modifier.height(12.dp))

                        video.thumbnail?.let { bitmap ->

                            Image(
                                bitmap = bitmap.asImageBitmap(),
                                contentDescription = "Video thumbnail",
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(180.dp)
                                    .background(
                                        Background,
                                        RoundedCornerShape(12.dp)
                                    )
                            )

                            Spacer(Modifier.height(12.dp))
                        }

                        Text(
                            video.title,
                            color = Color.White,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold
                        )

                        Spacer(Modifier.height(5.dp))

                        Text(
                            "Creator: ${video.creator}",
                            color = Muted,
                            fontSize = 13.sp
                        )

                        Spacer(Modifier.height(12.dp))

                        Text(
                            "Metadata retrieved. Available video resolutions require a separate supported format source.",
                            color = Muted,
                            fontSize = 12.sp
                        )
                    }

                    // AVAILABLE MEDIA FORMATS

                    formatResult?.takeIf {
                        it.success && it.formats.isNotEmpty()
                    }?.let { result ->

                        Spacer(Modifier.height(20.dp))

                        HorizontalDivider(
                            color = Muted.copy(alpha = 0.3f)
                        )

                        Spacer(Modifier.height(16.dp))

                        Text(
                            "AVAILABLE MEDIA FORMAT",
                            color = Purple,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold
                        )

                        Spacer(Modifier.height(12.dp))

                        Box {

                            OutlinedButton(
                                onClick = {
                                    formatMenuExpanded = true
                                },
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(12.dp)
                            ) {

                                Text(
                                    selectedFormat?.let {
                                        "${it.label} - ${it.formattedFileSize}"
                                    } ?: "Select format",
                                    color = Color.White
                                )

                                Spacer(Modifier.weight(1f))

                                Icon(
                                    Icons.Default.ArrowDropDown,
                                    contentDescription = "Select format"
                                )
                            }

                            DropdownMenu(
                                expanded = formatMenuExpanded,
                                onDismissRequest = {
                                    formatMenuExpanded = false
                                }
                            ) {

                                result.formats.forEach { format ->

                                    DropdownMenuItem(
                                        text = {
                                            Text(
                                                "${format.label} - ${format.formattedFileSize}"
                                            )
                                        },
                                        onClick = {
                                            selectedFormat = format
                                            formatMenuExpanded = false
                                        }
                                    )
                                }
                            }
                        }

                        Spacer(Modifier.height(12.dp))

                        Text(
                            "Source: ${result.sourceName}",
                            color = Muted,
                            fontSize = 12.sp
                        )

                        Spacer(Modifier.height(16.dp))

                        // DOWNLOAD NOW BUTTON

                        Button(
                            onClick = {

                                val format = selectedFormat

                                if (format == null) {
                                    message =
                                        "Please select a media format."
                                    return@Button
                                }

                                val downloadUrl = format.downloadUrl
                                if (downloadUrl.isNullOrBlank()) {
                                    message = "Download URL is not available."
                                } else {
                                    pendingDownloadUrls = listOf(downloadUrl)
                                    pendingHeadersByUrl = emptyMap()
                                    showDownloadSetup = true
                                }
                            },
                            enabled = selectedFormat != null,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(50.dp),
                            shape = RoundedCornerShape(12.dp)
                        ) {

                            Icon(
                                Icons.Default.Download,
                                contentDescription = null
                            )

                            Spacer(Modifier.width(8.dp))

                            Text(
                                "Download Now",
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            }

            // STATUS MESSAGE

            if (message.isNotEmpty()) {

                Spacer(Modifier.height(12.dp))

                Text(
                    message,
                    color = if (
                        metadata != null ||
                        formatResult?.success == true
                    ) Color(0xFF65D69A)
                    else Color(0xFFFFB86C),
                    fontSize = 12.sp
                )
            }

            // DOWNLOAD PROGRESS CARD

            if (activeDownloadId != null) {

                downloadProgress?.let { progress ->

                    Spacer(Modifier.height(16.dp))

                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(
                            containerColor = SurfaceDark
                        ),
                        shape = RoundedCornerShape(14.dp)
                    ) {

                        Column(
                            modifier = Modifier.padding(16.dp)
                        ) {

                            Text(
                                "DOWNLOAD PROGRESS",
                                color = Purple,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold
                            )

                            Spacer(Modifier.height(12.dp))

                            LinearProgressIndicator(
                                progress = {
                                    progress.percentage / 100f
                                },
                                modifier = Modifier.fillMaxWidth(),
                                color = Purple,
                                trackColor = Background
                            )

                            Spacer(Modifier.height(8.dp))

                            Text(
                                "${progress.percentage}% completed",
                                color = Color.White,
                                fontWeight = FontWeight.Bold
                            )

                            Text(
                                "${progress.downloadedBytes / 1024} KB / " +
                                    "${if (progress.totalBytes > 0) progress.totalBytes / 1024 else "Unknown"} KB",
                                color = Muted,
                                fontSize = 12.sp
                            )

                            Spacer(Modifier.height(8.dp))

                            Text(
                                "Speed: ${formatDownloadSpeed(downloadSpeed)}",
                                color = Purple,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold
                            )

                            Spacer(Modifier.height(8.dp))

                            if (
                                progress.status ==
                                DownloadManager.STATUS_SUCCESSFUL
                            ) {

                                Text(
                                    "Download completed successfully!",
                                    color = Color(0xFF65D69A),
                                    fontWeight = FontWeight.Bold
                                )
                            }

                            if (
                                progress.status ==
                                DownloadManager.STATUS_FAILED
                            ) {

                                Text(
                                    "Download failed. Please try again.",
                                    color = Color(0xFFFF6B6B),
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(20.dp))

            Button(
                onClick = { showMediaBrowser = true },
                modifier = Modifier.fillMaxWidth().height(50.dp),
                shape = RoundedCornerShape(12.dp)
            ) {
                Icon(Icons.Default.Language, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text("Open Media Browser")
            }


            Spacer(Modifier.height(20.dp))

            AdvancedDownloadsPanel(url = url, engine = downloadEngine)

            Spacer(Modifier.height(24.dp))

            // DOWNLOAD FEATURES

            Text(
                "DOWNLOAD FEATURES",
                color = Muted,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 1.5.sp
            )

            Spacer(Modifier.height(14.dp))

            FeatureCard(
                Icons.Default.Speed,
                "Multi-part downloading",
                "Up to 32 connections where supported"
            )

            Spacer(Modifier.height(10.dp))

            FeatureCard(
                Icons.Default.HighQuality,
                "Direct media file downloads",
                "Formats and quality depend on the supplied URL"
            )

            Spacer(Modifier.height(10.dp))

            FeatureCard(
                Icons.Default.Headphones,
                "Audio & video formats",
                "MP4, MP3 and M4A where supported"
            )

            Spacer(Modifier.height(10.dp))

            FeatureCard(
                Icons.Default.Download,
                "Resumable download tasks",
                "Pause, resume and cancel when byte ranges are supported"
            )

            Spacer(Modifier.height(28.dp))

            HorizontalDivider(color = SurfaceDark)

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .systemGesturesPadding()
                    .padding(vertical = 16.dp),
                horizontalArrangement = Arrangement.SpaceAround
            ) {

                BottomItem(Icons.Default.Home, "Home", selectedPage == "Home") {
                    selectedPage = "Home"
                }
                BottomItem(Icons.Default.Download, "Downloads", selectedPage == "Downloads") {
                    selectedPage = "Downloads"
                }
                BottomItem(Icons.Default.History, "History", selectedPage == "History") {
                    selectedPage = "History"
                }
                BottomItem(Icons.Default.MoreHoriz, "More", selectedPage == "More") {
                    selectedPage = "More"
                }
            }
        }
    }
    }

    if (showDownloadSetup && pendingDownloadUrls.isNotEmpty()) {
        DownloadSetupDialog(
            urls = pendingDownloadUrls,
            headersByUrl = pendingHeadersByUrl,
            engine = downloadEngine,
            initialConnections = defaultConnections,
            initialSpeedLimitKb = defaultSpeedLimitKb,
            onDismiss = {
                showDownloadSetup = false
                pendingDownloadUrls = emptyList()
                pendingHeadersByUrl = emptyMap()
            },
            onStart = { items, parts, speedLimit ->
                var started = 0
                var failed = 0
                items.forEach { item ->
                    try {
                        downloadEngine.enqueue(
                            probe = item.probe,
                            requestedConnections = parts,
                            requestedFileName = item.fileName,
                            headers = item.headers,
                            speedLimitBytesPerSecond = speedLimit
                        )
                        started++
                    } catch (e: Exception) {
                        failed++
                    }
                }
                showDownloadSetup = false
                pendingDownloadUrls = emptyList()
                pendingHeadersByUrl = emptyMap()
                selectedPage = "Downloads"
                message = when {
                    started > 0 && failed == 0 -> "Started $started download(s)."
                    started > 0 -> "Started $started download(s); $failed could not be queued."
                    else -> "Unable to queue the selected downloads."
                }
            }
        )
    }
}

@Composable
fun FeatureCard(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    subtitle: String
) {

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(
                SurfaceDark,
                RoundedCornerShape(14.dp)
            )
            .padding(14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {

        Icon(
            icon,
            contentDescription = null,
            tint = Purple,
            modifier = Modifier.size(25.dp)
        )

        Spacer(Modifier.width(14.dp))

        Column {

            Text(
                title,
                color = Color.White,
                fontWeight = FontWeight.SemiBold,
                fontSize = 13.sp
            )

            Text(
                subtitle,
                color = Muted,
                fontSize = 11.sp
            )
        }
    }
}

@Composable
fun BottomItem(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    selected: Boolean,
    onClick: () -> Unit
) {

    Column(
        modifier = Modifier.clickable(onClick = onClick).padding(horizontal = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {

        Icon(
            icon,
            contentDescription = label,
            tint = if (selected) Purple else Muted
        )

        Text(
            label,
            fontSize = 10.sp,
            color = if (selected) Purple else Muted
        )
    }
}
