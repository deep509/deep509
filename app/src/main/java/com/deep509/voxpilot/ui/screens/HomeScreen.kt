package com.deep509.voxpilot.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.BubbleChart
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Hearing
import androidx.compose.material.icons.rounded.Send
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.deep509.voxpilot.core.AgentMode
import com.deep509.voxpilot.core.AgentPhase
import com.deep509.voxpilot.core.AgentUiState
import com.deep509.voxpilot.core.ChatMessage
import com.deep509.voxpilot.core.MessageSender
import com.deep509.voxpilot.core.VoxSettings
import com.deep509.voxpilot.ui.components.VoiceOrb
import com.deep509.voxpilot.ui.theme.VoxColors

private val QUICK_COMMANDS = listOf(
    "Turn on flashlight",
    "Battery level",
    "Open YouTube",
    "Set timer for 5 minutes",
    "Volume 60%",
    "Open Wi-Fi settings",
    "Open notifications"
)

@Composable
fun HomeScreen(
    state: AgentUiState,
    settings: VoxSettings,
    onOrbClick: () -> Unit,
    onStopClick: () -> Unit,
    onSubmitText: (String) -> Unit,
    onToggleBubble: () -> Unit,
    onToggleWakeWord: () -> Unit = {},
    onConfirmAction: () -> Unit,
    onCancelAction: () -> Unit,
    onClearHistory: () -> Unit,
    onOpenPermissions: () -> Unit
) {
    var draftCommand by remember { mutableStateOf("") }
    val listState = rememberLazyListState()

    LaunchedEffect(state.messages.size) {
        if (state.messages.isNotEmpty()) {
            listState.animateScrollToItem(state.messages.lastIndex)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(VoxColors.Obsidian)
            .padding(horizontal = 16.dp)
    ) {
        Spacer(Modifier.height(12.dp))

        // Top Bar
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "VoxPilot",
                    style = MaterialTheme.typography.headlineSmall
                )
                Text(
                    text = when {
                        settings.mode == AgentMode.OFFLINE_ONLY -> "Offline mode • ${state.installedAppCount} apps"
                        settings.apiKey.isBlank() -> "Hybrid (Offline ready) • Add AI key in Settings"
                        else -> "AI Ready (${settings.model}) • ${state.installedAppCount} apps"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = if (settings.apiKey.isNotBlank()) VoxColors.Cyan else VoxColors.TextSecondary
                )
            }
            if (state.messages.isNotEmpty()) {
                IconButton(onClick = onClearHistory) {
                    Icon(
                        Icons.Rounded.DeleteOutline,
                        contentDescription = "Clear history",
                        tint = VoxColors.TextMuted
                    )
                }
            }
        }

        Spacer(Modifier.height(8.dp))

        // Quick-access trigger toggles: Floating Bubble & Hands-Free Wake Word
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = if (state.isBubbleRunning) VoxColors.Cyan.copy(alpha = 0.18f) else VoxColors.SurfaceElevated,
                border = BorderStroke(
                    1.dp,
                    if (state.isBubbleRunning) VoxColors.Cyan else VoxColors.Hairline
                ),
                modifier = Modifier.clickable(onClick = onToggleBubble)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Rounded.BubbleChart,
                        contentDescription = null,
                        tint = if (state.isBubbleRunning) VoxColors.Cyan else VoxColors.TextSecondary,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(5.dp))
                    Text(
                        text = if (state.isBubbleRunning) "Bubble ON" else "Bubble",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (state.isBubbleRunning) VoxColors.Cyan else VoxColors.TextSecondary
                    )
                }
            }
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = if (state.isWakeWordRunning) VoxColors.Emerald.copy(alpha = 0.18f) else VoxColors.SurfaceElevated,
                border = BorderStroke(
                    1.dp,
                    if (state.isWakeWordRunning) VoxColors.Emerald else VoxColors.Hairline
                ),
                modifier = Modifier.clickable(onClick = onToggleWakeWord)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Hearing,
                        contentDescription = null,
                        tint = if (state.isWakeWordRunning) VoxColors.Emerald else VoxColors.TextSecondary,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(5.dp))
                    Text(
                        text = if (state.isWakeWordRunning) "Hey Vox ON" else "Hey Vox",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (state.isWakeWordRunning) VoxColors.Emerald else VoxColors.TextSecondary
                    )
                }
            }
        }

        // Accessibility warning pill if not enabled
        if (!state.isAccessibilityConnected) {
            Spacer(Modifier.height(10.dp))
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = VoxColors.Amber.copy(alpha = 0.12f),
                border = BorderStroke(1.dp, VoxColors.Amber.copy(alpha = 0.4f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onOpenPermissions)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        Icons.Rounded.Warning,
                        contentDescription = null,
                        tint = VoxColors.Amber,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "Enable Accessibility Service to tap, type & control inside every app →",
                        style = MaterialTheme.typography.bodySmall,
                        color = Color(0xFFFDE68A)
                    )
                }
            }
        }

        // Central Orb + Live Status
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            VoiceOrb(
                phase = state.phase,
                micRmsDb = state.micRmsDb,
                onClick = onOrbClick,
                size = 98.dp
            )
            Text(
                text = state.statusBanner,
                style = MaterialTheme.typography.bodyMedium,
                color = when (state.phase) {
                    AgentPhase.ERROR -> VoxColors.Rose
                    AgentPhase.LISTENING -> VoxColors.Cyan
                    AgentPhase.ACTING -> VoxColors.Emerald
                    AgentPhase.AWAITING_CONFIRMATION -> VoxColors.Amber
                    else -> VoxColors.TextSecondary
                },
                textAlign = TextAlign.Center,
                maxLines = 2,
                modifier = Modifier.padding(horizontal = 12.dp)
            )

            AnimatedVisibility(visible = state.phase == AgentPhase.THINKING || state.phase == AgentPhase.ACTING) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    if (state.currentStep > 0) {
                        LinearProgressIndicator(
                            progress = { state.currentStep.toFloat() / state.maxSteps.coerceAtLeast(1) },
                            modifier = Modifier
                                .fillMaxWidth(0.7f)
                                .height(4.dp)
                                .clip(CircleShape),
                            color = VoxColors.Cyan,
                            trackColor = VoxColors.SurfaceElevated
                        )
                        Spacer(Modifier.height(6.dp))
                    }
                    OutlinedButton(
                        onClick = onStopClick,
                        shape = RoundedCornerShape(20.dp),
                        border = BorderStroke(1.dp, VoxColors.Rose.copy(alpha = 0.6f)),
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp)
                    ) {
                        Icon(Icons.Rounded.Stop, null, tint = VoxColors.Rose, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Stop Agent", color = VoxColors.Rose, fontSize = 12.sp)
                    }
                }
            }
        }

        // Risky action confirmation card
        AnimatedVisibility(visible = state.pendingConfirmation != null) {
            state.pendingConfirmation?.let { pending ->
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 6.dp),
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = VoxColors.Amber.copy(alpha = 0.14f)),
                    border = BorderStroke(1.dp, VoxColors.Amber.copy(alpha = 0.55f))
                ) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        Text(
                            text = "Confirm Action",
                            style = MaterialTheme.typography.labelMedium,
                            color = VoxColors.Amber
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(text = pending.prompt, style = MaterialTheme.typography.bodyMedium)
                        Spacer(Modifier.height(10.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Button(
                                onClick = onConfirmAction,
                                colors = ButtonDefaults.buttonColors(containerColor = VoxColors.Emerald),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("Confirm", color = VoxColors.Obsidian, fontWeight = FontWeight.Bold)
                            }
                            OutlinedButton(
                                onClick = onCancelAction,
                                shape = RoundedCornerShape(12.dp),
                                border = BorderStroke(1.dp, VoxColors.Hairline),
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("Cancel", color = VoxColors.TextPrimary)
                            }
                        }
                    }
                }
            }
        }

        // Conversation / Action Log Feed
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
        ) {
            if (state.messages.isEmpty()) {
                Column(
                    modifier = Modifier.align(Alignment.Center),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Icon(
                        Icons.Rounded.AutoAwesome,
                        contentDescription = null,
                        tint = VoxColors.Violet.copy(alpha = 0.6f),
                        modifier = Modifier.size(30.dp)
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = "Tap the orb & say anything",
                        style = MaterialTheme.typography.titleMedium,
                        color = VoxColors.TextPrimary
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "“Open WhatsApp and message Mom”\n“Turn on flashlight” • “Play lo-fi on YouTube”",
                        style = MaterialTheme.typography.bodySmall,
                        textAlign = TextAlign.Center
                    )
                }
            } else {
                LazyColumn(
                    state = listState,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    contentPadding = PaddingValues(vertical = 8.dp)
                ) {
                    items(state.messages, key = { it.id }) { msg ->
                        ChatBubble(msg)
                    }
                }
            }
        }

        // Quick-command chips
        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(vertical = 6.dp)
        ) {
            items(QUICK_COMMANDS) { cmd ->
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = VoxColors.Surface,
                    border = BorderStroke(1.dp, VoxColors.Hairline),
                    modifier = Modifier.clickable { onSubmitText(cmd) }
                ) {
                    Text(
                        text = cmd,
                        style = MaterialTheme.typography.bodySmall,
                        color = VoxColors.TextPrimary,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
                    )
                }
            }
        }

        // Manual text command input bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .imePadding()
                .padding(bottom = 10.dp, top = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedTextField(
                value = draftCommand,
                onValueChange = { draftCommand = it },
                placeholder = { Text("Type a command...", color = VoxColors.TextMuted) },
                singleLine = true,
                shape = RoundedCornerShape(24.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = VoxColors.Surface,
                    unfocusedContainerColor = VoxColors.Surface,
                    focusedBorderColor = VoxColors.Cyan,
                    unfocusedBorderColor = VoxColors.Hairline,
                    focusedTextColor = VoxColors.TextPrimary,
                    unfocusedTextColor = VoxColors.TextPrimary
                ),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(
                    onSend = {
                        if (draftCommand.isNotBlank()) {
                            onSubmitText(draftCommand)
                            draftCommand = ""
                        }
                    }
                ),
                modifier = Modifier.weight(1f)
            )
            Spacer(Modifier.width(8.dp))
            IconButton(
                onClick = {
                    if (draftCommand.isNotBlank()) {
                        onSubmitText(draftCommand)
                        draftCommand = ""
                    }
                },
                modifier = Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .background(VoxColors.Cyan)
            ) {
                Icon(Icons.Rounded.Send, contentDescription = "Send command", tint = VoxColors.Obsidian)
            }
        }
    }
}

@Composable
private fun ChatBubble(message: ChatMessage) {
    val isUser = message.sender == MessageSender.USER
    val isStep = message.sender == MessageSender.STEP
    val isError = message.sender == MessageSender.ERROR

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (isUser) Arrangement.End else Arrangement.Start
    ) {
        Surface(
            shape = RoundedCornerShape(
                topStart = 16.dp,
                topEnd = 16.dp,
                bottomStart = if (isUser) 16.dp else 4.dp,
                bottomEnd = if (isUser) 4.dp else 16.dp
            ),
            color = when {
                isUser -> VoxColors.Indigo.copy(alpha = 0.28f)
                isError -> VoxColors.Rose.copy(alpha = 0.16f)
                isStep -> VoxColors.Emerald.copy(alpha = 0.12f)
                else -> VoxColors.Surface
            },
            border = BorderStroke(
                1.dp,
                when {
                    isUser -> VoxColors.Indigo.copy(alpha = 0.5f)
                    isError -> VoxColors.Rose.copy(alpha = 0.5f)
                    isStep -> VoxColors.Emerald.copy(alpha = 0.35f)
                    else -> VoxColors.Hairline
                }
            ),
            modifier = Modifier.fillMaxWidth(if (isStep) 0.9f else 0.84f)
        ) {
            Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp)) {
                message.badge?.let { badge ->
                    Text(
                        text = badge.uppercase(),
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        color = when {
                            isStep -> VoxColors.Emerald
                            isError -> VoxColors.Rose
                            else -> VoxColors.Cyan
                        },
                        letterSpacing = 0.6.sp
                    )
                    Spacer(Modifier.height(2.dp))
                }
                Text(
                    text = message.text,
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (isError) Color(0xFFFCA5A5) else VoxColors.TextPrimary
                )
            }
        }
    }
}
