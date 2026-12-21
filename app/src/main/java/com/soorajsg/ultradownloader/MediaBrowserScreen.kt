package com.soorajsg.ultradownloader

import android.annotation.SuppressLint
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
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.weight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowForward
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.runtime.onDispose

private data class DetectedMediaLink(
    val url: String,
    val type: String
)

private fun classifyMediaLink(rawUrl: String, acceptHeader: String = "", mediaElementHint: String = ""): String? {
    val value = rawUrl.trim()
    val lower = value.lowercase()
    if (lower.startsWith("blob:")) return "Browser-managed media (blob)"
    if (lower.startsWith("data:")) return null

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
    onUseMediaLink: (String) -> Unit
) {
    val background = Color(0xFF0D0E14)
    val surface = Color(0xFF191B26)
    val purple = Color(0xFF9565F5)
    val muted = Color(0xFF9295A5)
    val handler = remember { Handler(Looper.getMainLooper()) }
    val detectedLinks = remember { mutableStateListOf<DetectedMediaLink>() }

    var address by remember { mutableStateOf("https://") }
    var pageTitle by remember { mutableStateOf("Open a website and play media") }
    var webView by remember { mutableStateOf<WebView?>(null) }
    var pageLoading by remember { mutableStateOf(false) }

    val addDetected: (String, String) -> Unit = { raw, hint ->
        val type = classifyMediaLink(raw, mediaElementHint = hint)
        if (type != null && raw.length <= 8192) {
            val item = DetectedMediaLink(raw, type)
            if (detectedLinks.none { it.url == item.url }) {
                if (detectedLinks.size >= 60) detectedLinks.removeAt(0)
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
          function report(u) {
            try {
              if (u && window.UltraMediaBridge) {
                window.UltraMediaBridge.reportMediaUrl(String(u), arguments[1] || '');
              }
            } catch (e) {}
          }
          function scan() {
            try {
              document.querySelectorAll('video,audio,source').forEach(function(el) {
                var tag = (el.tagName || '').toUpperCase();
                report(el.currentSrc || el.src, tag);
                if (el.src) report(el.src, tag);
                if (el.getAttribute && el.getAttribute('src')) report(el.getAttribute('src'), tag);
              });
              performance.getEntriesByType('resource').forEach(function(entry) {
                report(entry.name);
              });
            } catch (e) {}
          }
          if (!window.__ultraMediaScanInstalled) {
            window.__ultraMediaScanInstalled = true;
            document.addEventListener('play', scan, true);
            document.addEventListener('loadedmetadata', scan, true);
            setInterval(scan, 2500);
          }
          scan();
        })();
    """.trimIndent()

    fun navigateToAddress() {
        val raw = address.trim()
        val target = when {
            raw.startsWith("https://", true) || raw.startsWith("http://", true) -> raw
            raw.contains(" ") -> "https://www.google.com/search?q=" + android.net.Uri.encode(raw)
            else -> "https://$raw"
        }
        address = target
        webView?.loadUrl(target)
    }

    Column(
        modifier = Modifier.fillMaxSize().background(background).padding(12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(Modifier.weight(1f)) {
                Text("MEDIA BROWSER", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                Text("Browse and detect media links", color = muted, fontSize = 11.sp)
            }
            IconButton(onClick = onClose) {
                Icon(Icons.Default.Close, contentDescription = "Close browser", tint = Color.White)
            }
        }

        Spacer(Modifier.height(8.dp))

        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = address,
                onValueChange = { address = it },
                modifier = Modifier.weight(1f),
                singleLine = true,
                label = { Text("Website address") },
                shape = RoundedCornerShape(12.dp)
            )
            IconButton(onClick = { navigateToAddress() }) {
                Icon(Icons.Default.Search, contentDescription = "Go", tint = purple)
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            IconButton(
                onClick = { if (webView?.canGoBack() == true) webView?.goBack() },
                enabled = webView?.canGoBack() == true
            ) { Icon(Icons.Default.ArrowBack, contentDescription = "Back", tint = muted) }
            IconButton(
                onClick = { if (webView?.canGoForward() == true) webView?.goForward() },
                enabled = webView?.canGoForward() == true
            ) { Icon(Icons.Default.ArrowForward, contentDescription = "Forward", tint = muted) }
            IconButton(onClick = { webView?.reload() }) {
                Icon(Icons.Default.Refresh, contentDescription = "Reload", tint = muted)
            }
            Text(
                if (pageLoading) "Loading…" else pageTitle,
                modifier = Modifier.align(Alignment.CenterVertically).weight(1f),
                color = muted,
                fontSize = 11.sp,
                maxLines = 1
            )
        }

        AndroidView(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            factory = { context ->
                WebView(context).apply {
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    settings.mediaPlaybackRequiresUserGesture = true
                    settings.allowFileAccess = false
                    settings.allowContentAccess = false
                    settings.javaScriptCanOpenWindowsAutomatically = false
                    settings.setSupportMultipleWindows(false)
                    addJavascriptInterface(bridge, "UltraMediaBridge")
                    webChromeClient = object : WebChromeClient() {
                        override fun onProgressChanged(view: WebView?, newProgress: Int) {
                            pageLoading = newProgress < 100
                            if (view?.title?.isNotBlank() == true) pageTitle = view.title!!
                        }
                    }
                    webViewClient = object : WebViewClient() {
                        override fun shouldInterceptRequest(
                            view: WebView?,
                            request: WebResourceRequest?
                        ): WebResourceResponse? {
                            val url = request?.url?.toString()
                            val accept = request?.requestHeaders?.get("Accept").orEmpty()
                            if (url != null && classifyMediaLink(url, accept) != null) {
                                handler.post { addDetected(url, "") }
                            }
                            return super.shouldInterceptRequest(view, request)
                        }

                        override fun onPageFinished(view: WebView?, url: String?) {
                            super.onPageFinished(view, url)
                            if (!url.isNullOrBlank()) address = url
                            if (!view?.title.isNullOrBlank()) pageTitle = view?.title ?: pageTitle
                            view?.evaluateJavascript(scanScript, null)
                        }
                    }
                    loadUrl("about:blank")
                }
            },
            update = { webView = it }
        )

        Spacer(Modifier.height(8.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                "DETECTED MEDIA LINKS (${detectedLinks.size})",
                color = purple,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold
            )
            Spacer(Modifier.weight(1f))
            Text(
                "Play a video to scan",
                color = muted,
                fontSize = 10.sp
            )
        }

        LazyColumn(
            modifier = Modifier.fillMaxWidth().height(190.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            items(detectedLinks, key = { it.url }) { item ->
                Card(
                    colors = CardDefaults.cardColors(containerColor = surface),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(Modifier.padding(10.dp)) {
                        Text(item.type, color = purple, fontWeight = FontWeight.SemiBold, fontSize = 11.sp)
                        Text(
                            item.url,
                            color = Color.White,
                            fontSize = 10.sp,
                            maxLines = 2
                        )
                        if (
                            item.type.contains("blob") ||
                            item.type.contains("segment") ||
                            item.type.contains("playlist") ||
                            item.type.contains("manifest")
                        ) {
                            Text(
                                when {
                                    item.type.contains("blob") -> "Browser-managed stream; not directly downloadable as a file."
                                    item.type.contains("segment") -> "A stream fragment, not the complete video."
                                    else -> "Playlist/manifest detected. HLS/DASH downloading is not implemented yet."
                                },
                                color = muted,
                                fontSize = 10.sp
                            )
                        } else {
                            Button(
                                onClick = { onUseMediaLink(item.url) },
                                modifier = Modifier.padding(top = 4.dp)
                            ) {
                                Icon(Icons.Default.Download, contentDescription = null)
                                Text("Use this link")
                            }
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
