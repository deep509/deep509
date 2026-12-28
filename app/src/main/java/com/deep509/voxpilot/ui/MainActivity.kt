package com.deep509.voxpilot.ui

import android.Manifest
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.deep509.voxpilot.VoxPilotApp
import com.deep509.voxpilot.core.AgentPhase
import com.deep509.voxpilot.services.FloatingBubbleService
import com.deep509.voxpilot.services.VoxAccessibilityService
import com.deep509.voxpilot.services.WakeWordService
import com.deep509.voxpilot.ui.screens.AppsCapabilitiesScreen
import com.deep509.voxpilot.ui.screens.HomeScreen
import com.deep509.voxpilot.ui.screens.PermissionItem
import com.deep509.voxpilot.ui.screens.PermissionsScreen
import com.deep509.voxpilot.ui.screens.SettingsScreen
import com.deep509.voxpilot.ui.theme.VoxColors
import com.deep509.voxpilot.ui.theme.VoxPilotTheme

class MainActivity : ComponentActivity() {

    private var onPermissionUpdated: (() -> Unit)? = null

    private val runtimePermLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        onPermissionUpdated?.invoke()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val app = application as VoxPilotApp

        setContent {
            VoxPilotTheme {
                VoxPilotRoot(
                    app = app,
                    requestPermissions = { perms -> runtimePermLauncher.launch(perms) },
                    registerRefreshCallback = { cb -> onPermissionUpdated = cb },
                    initialVoiceTrigger = intent?.action == Intent.ACTION_VOICE_COMMAND
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.action == Intent.ACTION_VOICE_COMMAND) {
            val app = application as VoxPilotApp
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                app.orchestrator.startVoiceListening()
            }
        }
    }
}

@Composable
private fun VoxPilotRoot(
    app: VoxPilotApp,
    requestPermissions: (Array<String>) -> Unit,
    registerRefreshCallback: (() -> Unit) -> Unit,
    initialVoiceTrigger: Boolean
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val uiState by app.orchestrator.uiState.collectAsState()
    val settings by app.preferencesStore.settings.collectAsState()

    var selectedTab by remember { mutableIntStateOf(0) }
    var permTick by remember { mutableIntStateOf(0) }
    var installedApps by remember { mutableStateOf(app.appCatalog.getAll()) }
    var voiceTriggerPending by remember { mutableStateOf(initialVoiceTrigger) }
    val currentPhase by androidx.compose.runtime.rememberUpdatedState(uiState.phase)

    val refreshPerms: () -> Unit = { permTick++ }
    DisposableEffect(lifecycleOwner) {
        registerRefreshCallback(refreshPerms)
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                refreshPerms()
                if (voiceTriggerPending &&
                    ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED &&
                    currentPhase == AgentPhase.IDLE
                ) {
                    voiceTriggerPending = false
                    app.orchestrator.startVoiceListening()
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val permissionsList = remember(permTick, uiState.isAccessibilityConnected) {
        buildPermissionChecklist(context, uiState.isAccessibilityConnected, requestPermissions)
    }

    Scaffold(
        containerColor = VoxColors.Obsidian,
        bottomBar = {
            NavigationBar(containerColor = VoxColors.Surface) {
                val tabs = listOf(
                    Triple("Agent", Icons.Rounded.Mic, 0),
                    Triple("Apps", Icons.Rounded.Apps, 1),
                    Triple("Setup", Icons.Rounded.Security, 2),
                    Triple("Settings", Icons.Rounded.Settings, 3)
                )
                tabs.forEach { (label, icon, idx) ->
                    NavigationBarItem(
                        selected = selectedTab == idx,
                        onClick = { selectedTab = idx },
                        icon = { Icon(icon, contentDescription = label) },
                        label = { Text(label) },
                        colors = NavigationBarItemDefaults.colors(
                            selectedIconColor = VoxColors.Obsidian,
                            selectedTextColor = VoxColors.Cyan,
                            indicatorColor = VoxColors.Cyan,
                            unselectedIconColor = VoxColors.TextSecondary,
                            unselectedTextColor = VoxColors.TextMuted
                        )
                    )
                }
            }
        }
    ) { innerPadding ->
        Box(modifier = Modifier.padding(innerPadding)) {
            when (selectedTab) {
                0 -> HomeScreen(
                    state = uiState,
                    settings = settings,
                    onOrbClick = {
                        when (uiState.phase) {
                            AgentPhase.LISTENING -> app.orchestrator.stopVoiceListening()
                            AgentPhase.THINKING, AgentPhase.ACTING -> app.orchestrator.cancelActiveTask()
                            else -> {
                                val hasMic = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
                                if (hasMic) {
                                    app.orchestrator.startVoiceListening()
                                } else {
                                    requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO))
                                }
                            }
                        }
                    },
                    onStopClick = { app.orchestrator.cancelActiveTask() },
                    onSubmitText = { cmd -> app.orchestrator.submitCommand(cmd) },
                    onToggleBubble = {
                        if (uiState.isBubbleRunning) {
                            FloatingBubbleService.stop(context)
                        } else if (Settings.canDrawOverlays(context)) {
                            FloatingBubbleService.start(context)
                        } else {
                            context.startActivity(
                                Intent(
                                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                    Uri.parse("package:${context.packageName}")
                                )
                            )
                        }
                    },
                    onConfirmAction = { app.orchestrator.confirmPendingAction() },
                    onCancelAction = { app.orchestrator.cancelPendingAction() },
                    onClearHistory = { app.orchestrator.clearHistory() },
                    onOpenPermissions = { selectedTab = 2 }
                )

                1 -> AppsCapabilitiesScreen(
                    apps = installedApps,
                    onRefresh = { installedApps = app.orchestrator.refreshApps() },
                    onRunCommand = { cmd ->
                        selectedTab = 0
                        app.orchestrator.submitCommand(cmd)
                    }
                )

                2 -> PermissionsScreen(items = permissionsList)

                3 -> SettingsScreen(
                    settings = settings,
                    geminiClient = app.geminiClient,
                    onUpdateSettings = { transform -> app.preferencesStore.update(transform) }
                )
            }
        }
    }
}

private fun buildPermissionChecklist(
    context: Context,
    a11yConnected: Boolean,
    requestPermissions: (Array<String>) -> Unit
): List<PermissionItem> {
    val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    fun hasPerm(p: String) = ContextCompat.checkSelfPermission(context, p) == PackageManager.PERMISSION_GRANTED

    return buildList {
        add(
            PermissionItem(
                title = "Microphone",
                description = "Required to hear your voice commands.",
                granted = hasPerm(Manifest.permission.RECORD_AUDIO),
                required = true,
                onGrant = { requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO)) }
            )
        )
        add(
            PermissionItem(
                title = "Accessibility Service",
                description = "Lets VoxPilot read screens, tap buttons, type text, scroll, and control any app.",
                granted = a11yConnected || VoxAccessibilityService.instance != null,
                required = true,
                onGrant = { context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
            )
        )
        add(
            PermissionItem(
                title = "Floating Overlay Bubble",
                description = "Shows the draggable mic bubble over every app.",
                granted = Settings.canDrawOverlays(context),
                required = true,
                onGrant = {
                    context.startActivity(
                        Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${context.packageName}"))
                    )
                }
            )
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            add(
                PermissionItem(
                    title = "Notifications",
                    description = "Keeps the floating bubble service alive reliably.",
                    granted = hasPerm(Manifest.permission.POST_NOTIFICATIONS),
                    onGrant = { requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS)) }
                )
            )
        }
        add(
            PermissionItem(
                title = "Phone Calls & Contacts",
                description = "Call contacts directly by voice name.",
                granted = hasPerm(Manifest.permission.CALL_PHONE) && hasPerm(Manifest.permission.READ_CONTACTS),
                onGrant = {
                    requestPermissions(arrayOf(Manifest.permission.CALL_PHONE, Manifest.permission.READ_CONTACTS))
                }
            )
        )
        add(
            PermissionItem(
                title = "Send SMS",
                description = "Send text messages directly after confirmation.",
                granted = hasPerm(Manifest.permission.SEND_SMS),
                onGrant = { requestPermissions(arrayOf(Manifest.permission.SEND_SMS)) }
            )
        )
        add(
            PermissionItem(
                title = "Modify System Settings",
                description = "Adjust screen brightness levels directly.",
                granted = Settings.System.canWrite(context),
                onGrant = {
                    context.startActivity(
                        Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:${context.packageName}"))
                    )
                }
            )
        )
        add(
            PermissionItem(
                title = "Do Not Disturb Access",
                description = "Toggle Do Not Disturb mode on or off by voice.",
                granted = nm.isNotificationPolicyAccessGranted,
                onGrant = { context.startActivity(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)) }
            )
        )
        val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        add(
            PermissionItem(
                title = "Unrestricted Battery",
                description = "Prevents Android/OEM savers from stopping Accessibility, bubble, or Hey Vox.",
                granted = pm.isIgnoringBatteryOptimizations(context.packageName),
                onGrant = {
                    val intent = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
                    runCatching { context.startActivity(intent) }.onFailure {
                        context.startActivity(
                            Intent(
                                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                Uri.parse("package:${context.packageName}")
                            )
                        )
                    }
                }
            )
        )
    }
}
