package com.deep509.voxpilot.ui.screens

import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.ui.platform.LocalContext
import com.deep509.voxpilot.core.AgentMode
import com.deep509.voxpilot.core.CrashLogger
import com.deep509.voxpilot.core.GeminiClient
import com.deep509.voxpilot.core.VoxSettings
import com.deep509.voxpilot.ui.theme.VoxColors
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

@Composable
fun SettingsScreen(
    settings: VoxSettings,
    geminiClient: GeminiClient,
    onUpdateSettings: ((VoxSettings) -> VoxSettings) -> Unit
) {
    val context = LocalContext.current
    var crashLog by remember { mutableStateOf(CrashLogger.readLastCrash(context)) }
    var apiKeyDraft by remember(settings.apiKey) { mutableStateOf(settings.apiKey) }
    var showKey by remember { mutableStateOf(false) }
    var testStatus by remember { mutableStateOf<Pair<Boolean, String>?>(null) }
    var testing by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(VoxColors.Obsidian)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("Settings", style = MaterialTheme.typography.headlineSmall)

        // Gemini API Key Card
        SectionCard(title = "Gemini AI Key (Encrypted on Device)") {
            Text(
                "Stored with Android Keystore AES-256-GCM. Get a free key from Google AI Studio.",
                style = MaterialTheme.typography.bodySmall
            )
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = apiKeyDraft,
                onValueChange = { apiKeyDraft = it },
                placeholder = { Text("AIza...", color = VoxColors.TextMuted) },
                singleLine = true,
                visualTransformation = if (showKey) VisualTransformation.None else PasswordVisualTransformation(),
                trailingIcon = {
                    IconButton(onClick = { showKey = !showKey }) {
                        Icon(
                            if (showKey) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                            contentDescription = "Toggle visibility",
                            tint = VoxColors.TextSecondary
                        )
                    }
                },
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = VoxColors.Obsidian,
                    unfocusedContainerColor = VoxColors.Obsidian,
                    focusedBorderColor = VoxColors.Cyan,
                    unfocusedBorderColor = VoxColors.Hairline,
                    focusedTextColor = VoxColors.TextPrimary,
                    unfocusedTextColor = VoxColors.TextPrimary
                ),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = {
                        onUpdateSettings { it.copy(apiKey = apiKeyDraft.trim()) }
                        testStatus = true to "Saved securely."
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = VoxColors.Cyan),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Save Key", color = VoxColors.Obsidian, fontWeight = FontWeight.Bold)
                }
                OutlinedButton(
                    onClick = {
                        val keyToTest = apiKeyDraft.trim()
                        testing = true
                        testStatus = null
                        scope.launch {
                            val res = geminiClient.testConnection(keyToTest, settings.model)
                            testing = false
                            res.fold(
                                onSuccess = {
                                    onUpdateSettings { s -> s.copy(apiKey = keyToTest) }
                                    testStatus = true to "OK: $it (saved)"
                                },
                                onFailure = {
                                    testStatus = false to (it.message ?: "Connection failed")
                                }
                            )
                        }
                    },
                    enabled = !testing,
                    border = BorderStroke(1.dp, VoxColors.Hairline),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Text(if (testing) "Testing..." else "Test Key", color = VoxColors.TextPrimary)
                }
            }
            testStatus?.let { (ok, msg) ->
                Spacer(Modifier.height(6.dp))
                Text(
                    text = msg,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (ok) VoxColors.Emerald else VoxColors.Rose
                )
            }
        }

        // Agent Mode
        SectionCard(title = "Agent Mode") {
            listOf(
                AgentMode.HYBRID to "Hybrid (Instant offline + Gemini AI fallback)",
                AgentMode.AI_ONLY to "Gemini AI only (Always uses AI reasoning)",
                AgentMode.OFFLINE_ONLY to "Offline only (Fast local commands, zero API)"
            ).forEach { (mode, label) ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onUpdateSettings { it.copy(mode = mode) } }
                        .padding(vertical = 3.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    RadioButton(
                        selected = settings.mode == mode,
                        onClick = { onUpdateSettings { it.copy(mode = mode) } },
                        colors = RadioButtonDefaults.colors(selectedColor = VoxColors.Cyan)
                    )
                    Text(label, style = MaterialTheme.typography.bodySmall, color = VoxColors.TextPrimary)
                }
            }
        }

        // Model Picker
        SectionCard(title = "Gemini Model") {
            VoxSettings.AVAILABLE_MODELS.forEach { (id, label) ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onUpdateSettings { it.copy(model = id) } }
                        .padding(vertical = 3.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    RadioButton(
                        selected = settings.model == id,
                        onClick = { onUpdateSettings { it.copy(model = id) } },
                        colors = RadioButtonDefaults.colors(selectedColor = VoxColors.Cyan)
                    )
                    Text(label, style = MaterialTheme.typography.bodySmall, color = VoxColors.TextPrimary)
                }
            }
        }

        // Voice & Safety Controls
        SectionCard(title = "Voice & Safety") {
            ToggleRow(
                title = "Speak replies aloud",
                subtitle = "Read agent responses using Text-to-Speech",
                checked = settings.speakReplies,
                onChange = { v -> onUpdateSettings { it.copy(speakReplies = v) } }
            )
            Spacer(Modifier.height(6.dp))
            ToggleRow(
                title = "Confirm risky actions",
                subtitle = "Ask before making calls, sending SMS, or WhatsApp messages",
                checked = settings.confirmRiskyActions,
                onChange = { v -> onUpdateSettings { it.copy(confirmRiskyActions = v) } }
            )
            Spacer(Modifier.height(10.dp))
            var maxStepsDraft by remember(settings.maxAgentSteps) {
                mutableStateOf(settings.maxAgentSteps.toFloat())
            }
            Text(
                "Max autonomous screen steps: ${maxStepsDraft.roundToInt()}",
                style = MaterialTheme.typography.bodyMedium,
                fontSize = 13.sp
            )
            Slider(
                value = maxStepsDraft,
                onValueChange = { v -> maxStepsDraft = v },
                onValueChangeFinished = {
                    onUpdateSettings { it.copy(maxAgentSteps = maxStepsDraft.roundToInt()) }
                },
                valueRange = 2f..15f,
                steps = 12,
                colors = SliderDefaults.colors(thumbColor = VoxColors.Cyan, activeTrackColor = VoxColors.Cyan)
            )
        }

        // Language Picker
        SectionCard(title = "Voice Recognition Language") {
            VoxSettings.AVAILABLE_LANGUAGES.forEach { (tag, name) ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onUpdateSettings { it.copy(languageTag = tag) } }
                        .padding(vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    RadioButton(
                        selected = settings.languageTag == tag,
                        onClick = { onUpdateSettings { it.copy(languageTag = tag) } },
                        colors = RadioButtonDefaults.colors(selectedColor = VoxColors.Cyan)
                    )
                    Text("$name ($tag)", style = MaterialTheme.typography.bodySmall, color = VoxColors.TextPrimary)
                }
            }
        }

        // Diagnostics / Crash Log Card (helps pinpoint any OEM-specific issue without adb)
        SectionCard(title = "Diagnostics / Crash Log") {
            val currentLog = crashLog
            if (currentLog.isNullOrBlank()) {
                Text(
                    "No crashes recorded. VoxPilot v1.1.0 is healthy.",
                    style = MaterialTheme.typography.bodySmall,
                    color = VoxColors.Emerald
                )
            } else {
                Text(
                    text = currentLog.take(700),
                    style = MaterialTheme.typography.bodySmall,
                    color = VoxColors.Rose
                )
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = {
                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            cm.setPrimaryClip(ClipData.newPlainText("VoxPilot Crash Log", currentLog))
                            Toast.makeText(context, "Crash log copied", Toast.LENGTH_SHORT).show()
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = VoxColors.Cyan),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Copy Log", color = VoxColors.Obsidian, fontWeight = FontWeight.Bold)
                    }
                    OutlinedButton(
                        onClick = {
                            CrashLogger.clear(context)
                            crashLog = null
                        },
                        border = BorderStroke(1.dp, VoxColors.Hairline),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Clear", color = VoxColors.TextPrimary)
                    }
                }
            }
        }
        Spacer(Modifier.height(10.dp))
    }
}

@Composable
private fun SectionCard(title: String, content: @Composable () -> Unit) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = VoxColors.Surface,
        border = BorderStroke(1.dp, VoxColors.Hairline),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontSize = 14.sp, color = VoxColors.Cyan)
            Spacer(Modifier.height(6.dp))
            content()
        }
    }
}

@Composable
private fun ToggleRow(title: String, subtitle: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
            Text(subtitle, style = MaterialTheme.typography.bodySmall)
        }
        Spacer(Modifier.width(8.dp))
        Switch(
            checked = checked,
            onCheckedChange = onChange,
            colors = SwitchDefaults.colors(checkedTrackColor = VoxColors.Cyan)
        )
    }
}
