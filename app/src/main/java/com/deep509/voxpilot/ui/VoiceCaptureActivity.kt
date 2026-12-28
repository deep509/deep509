package com.deep509.voxpilot.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.core.content.ContextCompat
import com.deep509.voxpilot.VoxPilotApp

/**
 * Zero-UI translucent trampoline activity launched when the user taps the floating bubble.
 * Android 12–15 allows SpeechRecognizer reliably from a brief foreground activity without
 * requiring the user to leave the app they are currently controlling.
 */
class VoiceCaptureActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val hasMic = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        if (!hasMic) {
            startActivity(android.content.Intent(this, MainActivity::class.java))
            finish()
            return
        }

        val app = application as VoxPilotApp
        app.orchestrator.startVoiceListening {
            finish()
            @Suppress("DEPRECATION")
            overridePendingTransition(0, 0)
        }
    }

    override fun onPause() {
        super.onPause()
        // Keep transparent capture alive briefly only while recognizer runs; if dismissed finish
    }
}
