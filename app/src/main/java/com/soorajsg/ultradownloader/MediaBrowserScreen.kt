package com.soorajsg.ultradownloader

import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowForward
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Sort
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

private data class DetectedMediaLink(
    val url: String,
    val type: String
) {
    val fileName: String
        get() = Uri.parse(url).lastPathSegment
            ?.substringBefore("?")
            ?.takeIf { it.isNotBlank() }
            ?: url.substringBefore("?").takeLast(70)

    val canDownload: Boolean
        get() = type != "Browser-managed media (blob)" &&
            type != "Streaming media segment" &&
            type != "HLS playlist" &&
            type != "DASH manifest" &&
            (url.startsWith("https://", true) || url.startsWith("http://", true))
}

private fun classifyMediaLink(
    rawUrl: String,
    acceptHeader: String = "",
    mediaElementHint: String = ""
): String? {
    val value = rawUrl.trim()
    val lower = value.lowercase()
    if (lower.startsWith("blob:")) return "Browser-managed media (blob)"
    if (lower.startsWith("data:")) return null

    val parsed = runCatching { Uri.parse(value) }.getOrNull() ?: return null
    if (parsed.scheme != "https" && parsed.scheme != "http") return null

    val path = lower.substringBefore("?").substringBefore("#")
    return when {
        path.endsWith(".m3u8") -> "HLS playlist"
        path.endsWith(".mpd") -> "DASH manifest"
        path.endsWith(".mp4") || path.endsWith(".m4v") ||
            path.endsWith(".webm") || path.endsWith(".mov") ||
            path.endsWith(".mkv") || path.endsWith(".flv") ||
            path.endsWith(".avi") || path.endsWith(".3gp") -> "Video file"
        path.endsWith(".mp3") || path.endsWith(".m4a") ||
            path.endsWith(".aac") || path.endsWith(".wav") ||
            path.endsWith(".ogg") || path.endsWith(".flac") ||
            path.endsWith(".opus") || path.endsWith(".oga") -> "Audio file"
        path.endsWith(".ts") || path.endsWith(".m4s") ||
            path.endsWith(".cmfv") || path.endsWith(".cmfa") -> "Streaming media segment"
        lower.contains("videoplayback") -> "Video stream"
        mediaElementHint.equals("VIDEO", true) -> "Video resource"
        mediaElementHint.equals("AUDIO", true) -> "Audio resource"
        acceptHeader.contains("video/", true) -> "Video resource"
        acceptHeader.contains("audio/", true) -> "Audio resource"
        else -> null
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun MediaBrowserScreen(
    onClose: () -> Unit,
    onDownloadSelected: (List<String>) -> Unit
) {
    val context = LocalContext.current
    val handler = remember { Handler(Looper.getMainLooper()) }
    val detectedLinks = remember { mutableStateListOf<DetectedMediaLink>() }
    val selectedUrls = remember { mutableStateListOf<String>() }

    val background = Color(0xFF0D0E14)
    val toolbar = Color(0xFF34363B)
    val dialogSurface = Color(0xFF414348)
    val purple = Color(0xFF9565F5)
    val muted = Color(0xFFB8BAC2)
    val teal = Color(0xFF80CBC4)

    var address by remember { mutableStateOf("") }
    var pageTitle by remember { mutableStateOf("Google") }
    var webView by remember { mutableStateOf<WebView?>(null) }
    var pageLoading by remember { mutableStateOf(false) }
    var showDetectedDialog by remember { mutableStateOf(false) }
    var moreMenuExpanded by remember { mutableStateOf(false) }
    var tabMenuExpanded by remember { mutableStateOf(false) }
    var sortNewestFirst by remember { mutableStateOf(true) }

    val addDetected: (String, String) -> Unit = { raw, hint ->
        val type = classifyMediaLink(raw, mediaElementHint = hint)
        if (type != null && raw.length <= 8192) {
            val item = DetectedMediaLink(raw, type)
            if (detectedLinks.none { it.url == item.url }) {
                if (detectedLinks.size >= 100) {
                    val removed = detectedLinks.removeAt(detectedLinks.lastIndex)
                    selectedUrls.remove(removed.url)
                }
                detectedLinks.add(0, item)
            }
        }
    }

    val bridge = remember {
        object {
            @JavascriptInterface
            fun reportMediaUrl(value: String, mediaTag: String) {
                handler.post { addDetected(value, mediaTag) }
            }
        }
    }

    val scanScript = """
        (function() {
          function report(u, tag) {
            try {
              if (u && window.UltraMediaBridge) {
                window.UltraMediaBridge.reportMediaUrl(String(u), String(tag || ''));
              }
            } catch (e) {}
          }
          function scan() {
            try {
              document.querySelectorAll('video,audio,source').forEach(function(el) {
                var tag = (el.tagName || '').toUpperCase();
                report(el.currentSrc || el.src, tag);
                if (el.src) report(el.src, tag);
                if (el.getAttribute && el.getAttribute('src')) {
                  report(el.getAttribute('src'), tag);
                }
              });
              document.querySelectorAll('a[download]').forEach(function(el) {
                report(el.href, 'DOWNLOAD');
              });
              performance.getEntriesByType('resource').forEach(function(entry) {
                report(entry.name, '');
              });
            } catch (e) {}
          }
          if (!window.__ultraMediaScanInstalled) {
            window.__ultraMediaScanInstalled = true;
            document.addEventListener('play', scan, true);
            document.addEventListener('loadedmetadata', scan, true);
            setInterval(scan, 2000);
          }
          scan();
        })();
    """.trimIndent()

    fun navigateToAddress() {
        val raw = address.trim()
        if (raw.isBlank()) return
        val target = when {
            raw.startsWith("https://", true) || raw.startsWith("http://", true) -> raw
            raw.contains(" ") || !raw.contains(".") ->
                "https://www.google.com/search?q=" + Uri.encode(raw)
            else -> "https://$raw"
        }
        address = target
        webView?.loadUrl(target)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(background)
    ) {
        // Browser toolbar: tab count, address/search, refresh, detected downloads and menu.
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(toolbar)
                .padding(horizontal = 8.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box {
                Box(
                    modifier = Modifier
                        .size(width = 34.dp, height = 40.dp)
                        .clickable { tabMenuExpanded = true },
                    contentAlignment = Alignment.Center
                ) {
                    Text("1", color = Color.White, fontSize = 17.sp)
                }
                DropdownMenu(
                    expanded = tabMenuExpanded,
                    onDismissRequest = { tabMenuExpanded = false }
                ) {
                    DropdownMenuItem(
                        text = { Text("1 open tab") },
                        onClick = { tabMenuExpanded = false }
                    )
                    DropdownMenuItem(
                        text = { Text("Close browser") },
                        onClick = {
                            tabMenuExpanded = false
                            onClose()
                        }
                    )
                }
            }

            Spacer(Modifier.width(4.dp))

            OutlinedTextField(
                value = address,
                onValueChange = { address = it },
                modifier = Modifier.weight(1f),
                singleLine = true,
                placeholder = { Text("Search or enter website", fontSize = 14.sp) },
                shape = RoundedCornerShape(28.dp),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                keyboardActions = KeyboardActions(onGo = { navigateToAddress() })
            )

            IconButton(
                onClick = {
                    if (address.isBlank()) {
                        webView?.loadUrl("https://www.google.com")
                    } else {
                        webView?.reload()
                    }
                }
            ) {
                Icon(Icons.Default.Refresh, contentDescription = "Refresh", tint = Color.White)
            }

            Box {
                IconButton(onClick = { showDetectedDialog = true }) {
                    Icon(Icons.Default.Download, contentDescription = "Detected downloads", tint = Color.White)
                }
                if (detectedLinks.isNotEmpty()) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(top = 2.dp, end = 2.dp)
                            .size(19.dp)
                            .background(Color(0xFFE53935), CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            if (detectedLinks.size > 99) "99+" else detectedLinks.size.toString(),
                            color = Color.White,
                            fontSize = 9.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }

            Box {
                IconButton(onClick = { moreMenuExpanded = true }) {
                    Icon(Icons.Default.MoreVert, contentDescription = "Browser menu", tint = Color.White)
                }
                DropdownMenu(
                    expanded = moreMenuExpanded,
                    onDismissRequest = { moreMenuExpanded = false }
                ) {
                    DropdownMenuItem(
                        text = { Text("Home") },
                        onClick = {
                            moreMenuExpanded = false
                            address = ""
                            webView?.loadUrl("https://www.google.com")
                        }
                    )
                    DropdownMenuItem(
                        text = { Text("Clear detected links") },
                        onClick = {
                            moreMenuExpanded = false
                            detectedLinks.clear()
                            selectedUrls.clear()
                        }
                    )
                    DropdownMenuItem(
                        text = { Text("Close browser") },
                        onClick = {
                            moreMenuExpanded = false
                            onClose()
                        }
                    )
                }
            }
        }

        // Main website area.
        AndroidView(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            factory = { ctx ->
                WebView(ctx).apply {
                    setBackgroundColor(android.graphics.Color.BLACK)
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    settings.mediaPlaybackRequiresUserGesture = false
                    settings.allowFileAccess = false
                    settings.allowContentAccess = false
                    settings.javaScriptCanOpenWindowsAutomatically = false
                    settings.setSupportMultipleWindows(false)
                    addJavascriptInterface(bridge, "UltraMediaBridge")

                    webChromeClient = object : WebChromeClient() {
                        override fun onProgressChanged(view: WebView?, newProgress: Int) {
                            pageLoading = newProgress < 100
                            if (!view?.title.isNullOrBlank()) pageTitle = view?.title ?: pageTitle
                        }
                    }

                    webViewClient = object : WebViewClient() {
                        override fun shouldInterceptRequest(
                            view: WebView?,
                            request: WebResourceRequest?
                        ): WebResourceResponse? {
                            val requestedUrl = request?.url?.toString()
                            val accept = request?.requestHeaders?.get("Accept").orEmpty()
                            if (requestedUrl != null &&
                                classifyMediaLink(requestedUrl, accept) != null
                            ) {
                                handler.post { addDetected(requestedUrl, "") }
                            }
                            return super.shouldInterceptRequest(view, request)
                        }

                        override fun onPageStarted(view: WebView?, url: String?, favicon: android.graphics.Bitmap?) {
                            super.onPageStarted(view, url, favicon)
                            pageLoading = true
                            if (!url.isNullOrBlank() && url != "about:blank") address = url
                        }

                        override fun onPageFinished(view: WebView?, url: String?) {
                            super.onPageFinished(view, url)
                            pageLoading = false
                            if (!url.isNullOrBlank() && url != "about:blank") address = url
                            if (!view?.title.isNullOrBlank()) pageTitle = view?.title ?: pageTitle
                            view?.evaluateJavascript(scanScript, null)
                        }
                    }

                    loadUrl("https://www.google.com")
                }
            },
            update = { webView = it }
        )

        // Compact status line; the complete detected-file list opens from the toolbar icon.
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(background)
                .padding(horizontal = 14.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                if (pageLoading) "Loading…" else pageTitle,
                color = muted,
                fontSize = 11.sp,
                modifier = Modifier.weight(1f),
                maxLines = 1
            )
            Text(
                "Detected: ${detectedLinks.size}",
                color = if (detectedLinks.isEmpty()) muted else teal,
                fontSize = 11.sp
            )
        }
    }

    if (showDetectedDialog) {
        val downloadable = detectedLinks.filter { it.canDownload }
        val allSelected = downloadable.isNotEmpty() &&
            downloadable.all { selectedUrls.contains(it.url) }
        val selectedDownloadUrls = detectedLinks
            .filter { it.canDownload && selectedUrls.contains(it.url) }
            .map { it.url }

        Dialog(
            onDismissRequest = { showDetectedDialog = false },
            properties = DialogProperties(usePlatformDefaultWidth = false)
        ) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth(0.94f)
                    .fillMaxHeight(0.88f),
                color = dialogSurface,
                shape = RoundedCornerShape(4.dp)
            ) {
                Column(Modifier.fillMaxSize().padding(12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "File(s) detected!",
                            color = Color.White,
                            fontSize = 20.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.weight(1f)
                        )
                        Icon(Icons.Default.FilterList, contentDescription = "Filter files", tint = Color.White)
                    }

                    Spacer(Modifier.height(8.dp))

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "Select any file to download",
                            color = Color(0xFFE0E0E0),
                            modifier = Modifier.weight(1f),
                            fontSize = 13.sp
                        )
                        TextButton(onClick = { selectedUrls.clear() }) {
                            Text("RESET", color = Color(0xFF80CBC4))
                        }
                    }

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(
                            checked = allSelected,
                            onCheckedChange = { checked ->
                                selectedUrls.clear()
                                if (checked) selectedUrls.addAll(downloadable.map { it.url })
                            }
                        )
                        Text("Select files to download", color = Color.White, fontSize = 13.sp, modifier = Modifier.weight(1f))
                        Text(
                            "Select all",
                            color = if (downloadable.isEmpty()) Color.Gray else muted,
                            fontSize = 11.sp
                        )
                    }

                    Text(
                        "Preview a media link before downloading. Some streaming playlists, fragments and protected streams are not standalone files.",
                        color = Color(0xFFFFAB80),
                        fontSize = 11.sp
                    )

                    Spacer(Modifier.height(8.dp))

                    LazyColumn(
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        items(detectedLinks.toList(), key = { it.url }) { item ->
                            var itemMenuExpanded by remember(item.url) { mutableStateOf(false) }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        if (item.canDownload) {
                                            if (selectedUrls.contains(item.url)) selectedUrls.remove(item.url)
                                            else selectedUrls.add(item.url)
                                        }
                                    }
                                    .padding(vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Checkbox(
                                    checked = selectedUrls.contains(item.url),
                                    enabled = item.canDownload,
                                    onCheckedChange = { checked ->
                                        if (checked && !selectedUrls.contains(item.url)) selectedUrls.add(item.url)
                                        if (!checked) selectedUrls.remove(item.url)
                                    }
                                )
                                Column(Modifier.weight(1f)) {
                                    Text(item.type, color = Color(0xFFBDBDBD), fontSize = 10.sp)
                                    Text(
                                        item.fileName,
                                        color = Color.White,
                                        fontWeight = FontWeight.SemiBold,
                                        fontSize = 13.sp,
                                        maxLines = 1
                                    )
                                    Text(
                                        item.url,
                                        color = Color(0xFFBDBDBD),
                                        fontSize = 10.sp,
                                        maxLines = 2
                                    )
                                    if (!item.canDownload) {
                                        Text(
                                            "Detected, but not a standalone downloadable file",
                                            color = Color(0xFFFFAB80),
                                            fontSize = 10.sp
                                        )
                                    }
                                }
                                Box {
                                    IconButton(onClick = { itemMenuExpanded = true }) {
                                        Icon(Icons.Default.MoreVert, contentDescription = "File options", tint = Color.White)
                                    }
                                    DropdownMenu(
                                        expanded = itemMenuExpanded,
                                        onDismissRequest = { itemMenuExpanded = false }
                                    ) {
                                        DropdownMenuItem(
                                            text = { Text("Preview / open") },
                                            onClick = {
                                                itemMenuExpanded = false
                                                webView?.loadUrl(item.url)
                                                showDetectedDialog = false
                                            }
                                        )
                                        DropdownMenuItem(
                                            text = { Text("Copy link") },
                                            onClick = {
                                                itemMenuExpanded = false
                                                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                                clipboard.setPrimaryClip(ClipData.newPlainText("Media link", item.url))
                                            },
                                            leadingIcon = {
                                                Icon(Icons.Default.ContentCopy, contentDescription = null)
                                            }
                                        )
                                        if (item.canDownload) {
                                            DropdownMenuItem(
                                                text = { Text("Download this file") },
                                                onClick = {
                                                    itemMenuExpanded = false
                                                    showDetectedDialog = false
                                                    onDownloadSelected(listOf(item.url))
                                                },
                                                leadingIcon = {
                                                    Icon(Icons.Default.Download, contentDescription = null)
                                                }
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        TextButton(
                            onClick = {
                                detectedLinks.clear()
                                selectedUrls.clear()
                            }
                        ) { Text("CLEAR ALL", color = teal, fontSize = 11.sp) }

                        TextButton(
                            onClick = {
                                sortNewestFirst = !sortNewestFirst
                                val sorted = if (sortNewestFirst) {
                                    detectedLinks.sortedByDescending { it.type }
                                } else {
                                    detectedLinks.sortedBy { it.type }
                                }
                                detectedLinks.clear()
                                detectedLinks.addAll(sorted)
                            }
                        ) {
                            Icon(Icons.Default.Sort, contentDescription = null, tint = teal)
                            Text("SORT", color = teal, fontSize = 11.sp)
                        }

                        Button(
                            onClick = {
                                showDetectedDialog = false
                                onDownloadSelected(selectedDownloadUrls)
                            },
                            enabled = selectedDownloadUrls.isNotEmpty()
                        ) {
                            Text("DOWNLOAD ${selectedDownloadUrls.size}", fontSize = 11.sp)
                        }

                        TextButton(onClick = { showDetectedDialog = false }) {
                            Text("CLOSE", color = teal, fontSize = 11.sp)
                        }
                    }
                }
            }
        }
    }

    DisposableEffect(webView) {
        onDispose {
            webView?.stopLoading()
            webView?.removeJavascriptInterface("UltraMediaBridge")
            webView?.destroy()
        }
    }
}
