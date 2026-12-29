package com.deep509.voxpilot.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.deep509.voxpilot.core.InstalledApp
import com.deep509.voxpilot.ui.theme.VoxColors

private val COMMAND_EXAMPLES = listOf(
    "Inside ANY App (YouTube, etc.)" to listOf("Select the first video", "Select the second option", "Tap Subscribe", "Skip ad", "Search for Kotlin tutorials", "Read screen"),
    "Device" to listOf("Turn on flashlight", "Volume 70%", "Brightness 50%", "Turn on do not disturb", "Battery level", "Take a screenshot"),
    "Navigation" to listOf("Go home", "Go back", "Scroll down", "Open notifications", "Quick settings", "Recent apps"),
    "Calls & Messaging" to listOf("Call Mom", "WhatsApp Rahul saying I am on the way", "Text Alex saying call me later"),
    "Apps & AI Multi-Step" to listOf("Open Instagram", "Play relaxing music on YouTube", "Set alarm for 7:30 am", "Set timer for 10 minutes", "Open YouTube and then search for Kotlin tutorials")
)

@Composable
fun AppsCapabilitiesScreen(
    apps: List<InstalledApp>,
    onRefresh: () -> Unit,
    onRunCommand: (String) -> Unit
) {
    var query by remember { mutableStateOf("") }
    val filtered = remember(apps, query) {
        if (query.isBlank()) apps
        else {
            val q = query.trim().lowercase()
            apps.filter { it.label.lowercase().contains(q) || it.packageName.lowercase().contains(q) }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(VoxColors.Obsidian)
            .padding(horizontal = 16.dp)
    ) {
        Spacer(Modifier.height(12.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column {
                Text("Apps & Commands", style = MaterialTheme.typography.headlineSmall)
                Text(
                    "${apps.size} launchable apps discovered on this phone",
                    style = MaterialTheme.typography.bodySmall
                )
            }
            IconButton(onClick = onRefresh) {
                Icon(Icons.Rounded.Refresh, contentDescription = "Refresh apps", tint = VoxColors.Cyan)
            }
        }

        Spacer(Modifier.height(10.dp))

        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            placeholder = { Text("Search installed apps...", color = VoxColors.TextMuted) },
            leadingIcon = { Icon(Icons.Rounded.Search, null, tint = VoxColors.TextMuted) },
            singleLine = true,
            shape = RoundedCornerShape(16.dp),
            colors = OutlinedTextFieldDefaults.colors(
                focusedContainerColor = VoxColors.Surface,
                unfocusedContainerColor = VoxColors.Surface,
                focusedBorderColor = VoxColors.Cyan,
                unfocusedBorderColor = VoxColors.Hairline,
                focusedTextColor = VoxColors.TextPrimary,
                unfocusedTextColor = VoxColors.TextPrimary
            ),
            modifier = Modifier.fillMaxWidth()
        )

        Spacer(Modifier.height(10.dp))

        LazyColumn(
            verticalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(bottom = 16.dp)
        ) {
            if (query.isBlank()) {
                item {
                    Text(
                        "Tap any example command to run it",
                        style = MaterialTheme.typography.labelMedium,
                        color = VoxColors.Cyan,
                        modifier = Modifier.padding(top = 4.dp, bottom = 2.dp)
                    )
                }
                items(COMMAND_EXAMPLES) { (category, examples) ->
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = VoxColors.Surface,
                        border = BorderStroke(1.dp, VoxColors.Hairline),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(12.dp)) {
                            Text(category, style = MaterialTheme.typography.titleMedium, fontSize = 14.sp)
                            Spacer(Modifier.height(6.dp))
                            examples.forEach { cmd ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { onRunCommand(cmd) }
                                        .padding(vertical = 5.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        Icons.Rounded.PlayArrow,
                                        null,
                                        tint = VoxColors.Cyan,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    Text("“$cmd”", style = MaterialTheme.typography.bodySmall, color = VoxColors.TextPrimary)
                                }
                            }
                        }
                    }
                }
                item {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "Installed Apps (say “Open <name>”)",
                        style = MaterialTheme.typography.labelMedium,
                        color = VoxColors.Cyan
                    )
                }
            }

            items(filtered, key = { it.packageName }) { app ->
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = VoxColors.Surface,
                    border = BorderStroke(1.dp, VoxColors.Hairline),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onRunCommand("open ${app.label}") }
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Rounded.Apps, null, tint = VoxColors.Violet, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(app.label, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                            Text(app.packageName, style = MaterialTheme.typography.bodySmall, color = VoxColors.TextMuted, maxLines = 1)
                        }
                        Text("Open", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = VoxColors.Cyan)
                    }
                }
            }
        }
    }
}
