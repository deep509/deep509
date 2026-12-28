package com.deep509.voxpilot.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.deep509.voxpilot.ui.theme.VoxColors

data class PermissionItem(
    val title: String,
    val description: String,
    val granted: Boolean,
    val required: Boolean = false,
    val onGrant: () -> Unit
)

@Composable
fun PermissionsScreen(
    items: List<PermissionItem>,
    isAccessibilityConnected: Boolean = true,
    onOpenAppInfo: () -> Unit = {}
) {
    val grantedCount = items.count { it.granted }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(VoxColors.Obsidian)
            .padding(horizontal = 16.dp)
    ) {
        Spacer(Modifier.height(12.dp))
        Text("Permissions Setup", style = MaterialTheme.typography.headlineSmall)
        Text(
            "$grantedCount of ${items.size} enabled • Grant these once for full voice control",
            style = MaterialTheme.typography.bodySmall
        )
        Spacer(Modifier.height(12.dp))

        LazyColumn(
            verticalArrangement = Arrangement.spacedBy(10.dp),
            contentPadding = PaddingValues(bottom = 18.dp)
        ) {
            if (!isAccessibilityConnected) {
                item {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = VoxColors.Amber.copy(alpha = 0.12f),
                        border = BorderStroke(1.dp, VoxColors.Amber.copy(alpha = 0.45f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(14.dp)) {
                            Text(
                                text = "Accessibility blocked or turning off?",
                                style = MaterialTheme.typography.titleMedium,
                                fontSize = 14.sp,
                                color = VoxColors.Amber
                            )
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = "On Android 13–15, sideloaded apps show \"Restricted setting\" until unlocked once:\n" +
                                    "1. Tap Open App Info below.\n" +
                                    "2. Tap ⋮ (top right) → Allow restricted settings.\n" +
                                    "3. Come back and enable Accessibility Service.\n" +
                                    "Also set Battery to Unrestricted so Android doesn't turn it off.",
                                style = MaterialTheme.typography.bodySmall
                            )
                            Spacer(Modifier.height(10.dp))
                            Button(
                                onClick = onOpenAppInfo,
                                shape = RoundedCornerShape(12.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = VoxColors.Amber),
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)
                            ) {
                                Text(
                                    "Open App Info",
                                    color = VoxColors.Obsidian,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }
                }
            }

            items(items) { item ->
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = VoxColors.Surface,
                    border = BorderStroke(
                        1.dp,
                        if (item.granted) VoxColors.Emerald.copy(alpha = 0.45f)
                        else if (item.required) VoxColors.Cyan.copy(alpha = 0.35f)
                        else VoxColors.Hairline
                    ),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = if (item.granted) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked,
                            contentDescription = null,
                            tint = if (item.granted) VoxColors.Emerald else VoxColors.TextMuted,
                            modifier = Modifier.size(24.dp)
                        )
                        Spacer(Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(item.title, style = MaterialTheme.typography.titleMedium, fontSize = 14.sp)
                                if (item.required && !item.granted) {
                                    Spacer(Modifier.width(6.dp))
                                    Text(
                                        "CORE",
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = VoxColors.Cyan
                                    )
                                }
                            }
                            Spacer(Modifier.height(2.dp))
                            Text(item.description, style = MaterialTheme.typography.bodySmall)
                        }
                        if (!item.granted) {
                            Spacer(Modifier.width(8.dp))
                            Button(
                                onClick = item.onGrant,
                                shape = RoundedCornerShape(12.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = VoxColors.Cyan),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                            ) {
                                Text("Enable", color = VoxColors.Obsidian, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }
        }
    }
}
