package com.deep509.voxpilot

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.os.Build
import com.deep509.voxpilot.core.AgentOrchestrator
import com.deep509.voxpilot.core.AppCatalog
import com.deep509.voxpilot.core.DeviceController
import com.deep509.voxpilot.core.GeminiClient
import com.deep509.voxpilot.core.PreferencesStore
import com.deep509.voxpilot.services.VoiceEngine

/**
 * Application-scoped dependency container so MainActivity, VoiceCaptureActivity,
 * FloatingBubbleService, and VoxAccessibilityService all share the exact same live agent state.
 */
class VoxPilotApp : Application() {

    lateinit var preferencesStore: PreferencesStore
        private set
    lateinit var appCatalog: AppCatalog
        private set
    lateinit var deviceController: DeviceController
        private set
    lateinit var geminiClient: GeminiClient
        private set
    lateinit var voiceEngine: VoiceEngine
        private set
    lateinit var orchestrator: AgentOrchestrator
        private set

    override fun onCreate() {
        super.onCreate()
        createNotificationChannels()

        preferencesStore = PreferencesStore(this)
        appCatalog = AppCatalog(this)
        deviceController = DeviceController(this, appCatalog)
        geminiClient = GeminiClient()
        voiceEngine = VoiceEngine(this)
        orchestrator = AgentOrchestrator(
            preferencesStore = preferencesStore,
            appCatalog = appCatalog,
            deviceController = deviceController,
            geminiClient = geminiClient,
            voiceEngine = voiceEngine
        )
    }

    private fun createNotificationChannels() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java)
            val channel = NotificationChannel(
                BUBBLE_CHANNEL_ID,
                getString(R.string.bubble_channel_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = getString(R.string.bubble_channel_desc)
                setShowBadge(false)
            }
            nm.createNotificationChannel(channel)

            val wakeChannel = NotificationChannel(
                WAKE_CHANNEL_ID,
                getString(R.string.wake_channel_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = getString(R.string.wake_channel_desc)
                setShowBadge(false)
            }
            nm.createNotificationChannel(wakeChannel)
        }
    }

    companion object {
        const val BUBBLE_CHANNEL_ID = "voxpilot_bubble_channel"
        const val WAKE_CHANNEL_ID = "voxpilot_wake_channel"
    }
}
