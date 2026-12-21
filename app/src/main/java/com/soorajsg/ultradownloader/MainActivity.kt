
package com.soorajsg.ultradownloader

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val Background = Color(0xFF0D0E14)
private val SurfaceDark = Color(0xFF191B26)
private val Purple = Color(0xFF9565F5)
private val Muted = Color(0xFF9295A5)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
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
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun UltraDownloaderScreen() {
    var url by remember { mutableStateOf("") }
    var fetched by remember { mutableStateOf(false) }
    var resolution by remember { mutableStateOf("") }
    var expanded by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }

    val resolutions = listOf(
        "2160p (4K)",
        "1440p (2K)",
        "1080p (Full HD)",
        "720p (HD)",
        "480p",
        "360p"
    )

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = Background
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 22.dp)
        ) {
            Spacer(Modifier.height(28.dp))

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
                IconButton(onClick = {
                    message = "Settings coming soon"
                }) {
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

            Card(
                colors = CardDefaults.cardColors(
                    containerColor = SurfaceDark
                ),
                shape = RoundedCornerShape(18.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(Modifier.padding(18.dp)) {
                    Text(
                        "VIDEO URL",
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
                            fetched = false
                            resolution = ""
                        },
                        modifier = Modifier.fillMaxWidth(),
                        placeholder = {
                            Text("Paste video link here")
                        },
                        leadingIcon = {
                            Icon(
                                Icons.Default.Link,
                                contentDescription = null
                            )
                        },
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp)
                    )

                    Spacer(Modifier.height(16.dp))

                    Button(
                        onClick = {
                            message = if (url.isBlank()) {
                                "Please enter a video URL"
                            } else {
                                "Video information engine is not connected yet"
                            }
                            fetched = false
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(52.dp),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Icon(
                            Icons.Default.Search,
                            contentDescription = null
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            "Fetch Video Information",
                            fontWeight = FontWeight.Bold
                        )
                    }

                    if (fetched) {
                        Spacer(Modifier.height(18.dp))

                        Text(
                            "SELECT RESOLUTION",
                            color = Muted,
                            fontSize = 11.sp
                        )

                        ExposedDropdownMenuBox(
                            expanded = expanded,
                            onExpandedChange = {
                                expanded = !expanded
                            }
                        ) {
                            OutlinedTextField(
                                value = resolution,
                                onValueChange = {},
                                readOnly = true,
                                modifier = Modifier
                                    .menuAnchor()
                                    .fillMaxWidth(),
                                trailingIcon = {
                                    ExposedDropdownMenuDefaults.TrailingIcon(
                                        expanded = expanded
                                    )
                                }
                            )

                            ExposedDropdownMenu(
                                expanded = expanded,
                                onDismissRequest = {
                                    expanded = false
                                }
                            ) {
                                resolutions.forEach { item ->
                                    DropdownMenuItem(
                                        text = { Text(item) },
                                        onClick = {
                                            resolution = item
                                            expanded = false
                                        }
                                    )
                                }
                            }
                        }
                    }
                }
            }

            if (message.isNotEmpty()) {
                Spacer(Modifier.height(12.dp))
                Text(
                    message,
                    color = Color(0xFFFFB86C),
                    fontSize = 12.sp
                )
            }

            Spacer(Modifier.height(28.dp))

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
                "High-quality media",
                "Up to 4K where available"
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
                "Smart download manager",
                "Pause, resume and manage downloads"
            )

            Spacer(Modifier.weight(1f))

            HorizontalDivider(color = SurfaceDark)

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 16.dp),
                horizontalArrangement = Arrangement.SpaceAround
            ) {
                BottomItem(Icons.Default.Home, "Home", true)
                BottomItem(Icons.Default.Download, "Downloads", false)
                BottomItem(Icons.Default.History, "History", false)
                BottomItem(Icons.Default.MoreHoriz, "More", false)
            }
        }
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
    selected: Boolean
) {
    Column(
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
