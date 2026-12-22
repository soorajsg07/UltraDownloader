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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Divider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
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
import kotlinx.coroutines.delay
import java.text.DateFormat
import java.util.Date

@Composable
fun BrowserAdBlockSettingsScreen(
    onBack: () -> Unit
) {
    val context = LocalContext.current
    var enabled by remember { mutableStateOf(BrowserAdBlockManager.isEnabled(context)) }
    var filterStatuses by remember { mutableStateOf(BrowserAdBlockManager.filterStatuses(context)) }
    var allowedDomains by remember { mutableStateOf(BrowserAdBlockManager.allowedDomains(context)) }
    var domainInput by remember { mutableStateOf("") }
    var message by remember { mutableStateOf("") }
    var updating by remember { mutableStateOf(false) }

    LaunchedEffect(context) {
        while (true) {
            enabled = BrowserAdBlockManager.isEnabled(context)
            filterStatuses = BrowserAdBlockManager.filterStatuses(context)
            allowedDomains = BrowserAdBlockManager.allowedDomains(context)
            updating = filterStatuses.any {
                it.state == "ENQUEUED" || it.state == "DOWNLOADING" || it.state == "INSTALLING"
            }
            delay(1000)
        }
    }

    Surface(
        modifier = Modifier.fillMaxSize().background(Color(0xFF0D0E14)),
        color = Color(0xFF0D0E14)
    ) {
        Column(Modifier.fillMaxSize().padding(horizontal = 18.dp, vertical = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) {
                    Icon(Icons.Default.ArrowBack, contentDescription = "Back", tint = Color.White)
                }
                Column(Modifier.weight(1f)) {
                    Text("Browser Settings", color = Color.White, fontSize = 21.sp, fontWeight = FontWeight.Bold)
                    Text("Ad blocking and site exceptions", color = Color(0xFF9295A5), fontSize = 11.sp)
                }
            }

            Spacer(Modifier.height(14.dp))

            LazyColumn(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(11.dp)
            ) {
                item {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(containerColor = Color(0xFF191B26)),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Column(Modifier.padding(15.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Default.Shield, contentDescription = null, tint = Color(0xFF9565F5))
                                Spacer(Modifier.width(10.dp))
                                Column(Modifier.weight(1f)) {
                                    Text("Ad blocker", color = Color.White, fontWeight = FontWeight.SemiBold)
                                    Text(
                                        if (enabled) "Active in UltraDownloader's built-in browser"
                                        else "Disabled. Enable to download and apply filter lists.",
                                        color = Color(0xFF9295A5),
                                        fontSize = 11.sp
                                    )
                                }
                                Switch(
                                    checked = enabled,
                                    onCheckedChange = { value ->
                                        enabled = value
                                        message = if (value) {
                                            "Enabling ad blocking. Filter lists will download if needed."
                                        } else {
                                            "Ad blocking disabled."
                                        }
                                        BrowserAdBlockManager.setEnabled(context, value)
                                    }
                                )
                            }
                            Spacer(Modifier.height(8.dp))
                            Text(
                                "Filters apply only to pages opened inside UltraDownloader. They do not block ads in other apps.",
                                color = Color(0xFF9295A5),
                                fontSize = 11.sp
                            )
                        }
                    }
                }

                item {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("FILTER LISTS", color = Color(0xFF9565F5), fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.weight(1f))
                        if (updating) {
                            Text("Updating…", color = Color(0xFFFFB86C), fontSize = 10.sp)
                        }
                    }
                }

                items(filterStatuses, key = { it.id }) { status ->
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(containerColor = Color(0xFF191B26)),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Column(Modifier.padding(14.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(status.name, color = Color.White, fontWeight = FontWeight.SemiBold)
                                    Text(status.description, color = Color(0xFF9295A5), fontSize = 11.sp)
                                }
                                Switch(
                                    checked = status.enabled,
                                    enabled = enabled && status.downloaded,
                                    onCheckedChange = { checked ->
                                        BrowserAdBlockManager.setFilterEnabled(context, status.url, checked)
                                    }
                                )
                            }

                            Spacer(Modifier.height(5.dp))
                            val stateLabel = when (status.state) {
                                "ENQUEUED" -> "Queued for download"
                                "DOWNLOADING" -> "Downloading filter list…"
                                "INSTALLING" -> "Installing rules…"
                                "SUCCESS" -> "Updated"
                                "FAILED" -> "Update failed"
                                "CANCELLED" -> "Cancelled"
                                else -> if (status.downloaded) "Ready" else "Not downloaded yet"
                            }
                            Text(
                                if (status.downloaded) "$stateLabel • ${status.rulesCount} rules"
                                else stateLabel,
                                color = when (status.state) {
                                    "FAILED" -> Color(0xFFFF8A80)
                                    "SUCCESS" -> Color(0xFF65D69A)
                                    "DOWNLOADING", "INSTALLING", "ENQUEUED" -> Color(0xFFFFB86C)
                                    else -> Color(0xFF9295A5)
                                },
                                fontSize = 10.sp
                            )
                            if (status.updatedAt > 0L) {
                                Text(
                                    "Last updated: ${DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(status.updatedAt))}",
                                    color = Color(0xFF9295A5),
                                    fontSize = 10.sp
                                )
                            }
                        }
                    }
                }

                item {
                    Button(
                        onClick = {
                            BrowserAdBlockManager.updateFilters(context)
                            message = "Filter list updates queued."
                        },
                        modifier = Modifier.fillMaxWidth(),
                        enabled = enabled && !updating
                    ) {
                        Icon(Icons.Default.Refresh, contentDescription = null)
                        Spacer(Modifier.width(7.dp))
                        Text("UPDATE SELECTED FILTERS")
                    }
                }

                item {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(containerColor = Color(0xFF191B26)),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Column(Modifier.padding(15.dp)) {
                            Text("ALLOWLIST", color = Color(0xFF9565F5), fontSize = 11.sp, fontWeight = FontWeight.Bold)
                            Spacer(Modifier.height(5.dp))
                            Text(
                                "Sites on this list will be excluded from ad filtering. Enter a domain such as example.com.",
                                color = Color(0xFF9295A5),
                                fontSize = 11.sp
                            )
                            Spacer(Modifier.height(10.dp))
                            OutlinedTextField(
                                value = domainInput,
                                onValueChange = { domainInput = it },
                                modifier = Modifier.fillMaxWidth(),
                                singleLine = true,
                                label = { Text("Website domain") },
                                placeholder = { Text("example.com") },
                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                                keyboardActions = KeyboardActions(onDone = {
                                    val ok = BrowserAdBlockManager.addAllowedDomain(context, domainInput)
                                    message = if (ok) "Website added to allowlist." else "Enter a valid domain name."
                                    if (ok) domainInput = ""
                                    allowedDomains = BrowserAdBlockManager.allowedDomains(context)
                                })
                            )
                            Spacer(Modifier.height(7.dp))
                            Button(
                                onClick = {
                                    val ok = BrowserAdBlockManager.addAllowedDomain(context, domainInput)
                                    message = if (ok) "Website added to allowlist." else "Enter a valid domain name."
                                    if (ok) domainInput = ""
                                    allowedDomains = BrowserAdBlockManager.allowedDomains(context)
                                },
                                modifier = Modifier.fillMaxWidth(),
                                enabled = domainInput.isNotBlank()
                            ) {
                                Text("ADD WEBSITE")
                            }

                            if (allowedDomains.isNotEmpty()) {
                                Spacer(Modifier.height(10.dp))
                                Divider(color = Color(0xFF353744))
                                allowedDomains.forEach { domain ->
                                    Row(
                                        modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(domain, color = Color.White, modifier = Modifier.weight(1f), fontSize = 12.sp)
                                        IconButton(onClick = {
                                            BrowserAdBlockManager.removeAllowedDomain(context, domain)
                                            allowedDomains = BrowserAdBlockManager.allowedDomains(context)
                                            message = "$domain removed from allowlist."
                                        }) {
                                            Icon(Icons.Default.Delete, contentDescription = "Remove $domain", tint = Color(0xFFFF8A80))
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                item {
                    Text(
                        "EasyList and EasyPrivacy are maintained by their community authors. IndianList is an affiliated regional list. Filter updates require an internet connection and can use mobile data.",
                        color = Color(0xFF9295A5),
                        fontSize = 10.sp
                    )
                }
            }

            if (message.isNotBlank()) {
                Spacer(Modifier.height(6.dp))
                Text(message, color = Color(0xFFFFB86C), fontSize = 11.sp)
            }
        }
    }
}
