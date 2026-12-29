package com.deep509.voxpilot.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.speech.RecognizerIntent
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import com.deep509.voxpilot.VoxPilotApp
import com.deep509.voxpilot.core.CrashLogger

/**
 * Zero-UI translucent capture activity launched from the floating bubble.
 *
 * CRITICAL: Dismisses itself BEFORE executing the command (with a short settle delay)
 * so the app underneath (YouTube, WhatsApp, Settings, etc.) regains window focus
 * before VoxAccessibilityService reads the screen!
 * Also falls back automatically to Android's system voice dialog if inline SpeechRecognizer
 * fails on the user's device.
 */
class VoiceCaptureActivity : ComponentActivity() {

    private var dispatched = false

    private val dialogVoiceLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val text = result.data
            ?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
            ?.firstOrNull()
            ?.trim()
        finishQuietly()
        if (!text.isNullOrBlank() && !dispatched) {
            dispatched = true
            (application as VoxPilotApp).orchestrator.submitCommand(text, initialDelayMs = 450L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val hasMic = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        if (!hasMic) {
            runCatching { startActivity(Intent(this, MainActivity::class.java)) }
            finishQuietly()
            return
        }

        val app = application as VoxPilotApp
        app.orchestrator.startVoiceListening(
            hostContext = this,
            submitDelayMs = 450L,
            onFallbackToDialog = { launchSystemVoiceDialog(app.preferencesStore.settings.value.languageTag) },
            onFinished = { finishQuietly() }
        )
    }

    private fun launchSystemVoiceDialog(languageTag: String) {
        if (isFinishing || isDestroyed) return
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, languageTag)
            putExtra(RecognizerIntent.EXTRA_PROMPT, "Speak a command for VoxPilot")
        }
        runCatching {
            dialogVoiceLauncher.launch(intent)
        }.onFailure { err ->
            CrashLogger.logNonFatal(this, "VoiceCaptureActivity.dialog", err)
            finishQuietly()
        }
    }

    private fun finishQuietly() {
        if (!isFinishing && !isDestroyed) {
            finish()
            @Suppress("DEPRECATION")
            overridePendingTransition(0, 0)
        }
    }
}
