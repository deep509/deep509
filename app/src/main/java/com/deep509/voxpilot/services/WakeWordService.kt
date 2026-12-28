package com.deep509.voxpilot.services

import android.Manifest
import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.deep509.voxpilot.R
import com.deep509.voxpilot.VoxPilotApp
import com.deep509.voxpilot.core.AgentPhase
import com.deep509.voxpilot.core.WakeParseResult
import com.deep509.voxpilot.core.WakePhraseParser
import com.deep509.voxpilot.ui.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Optional hands-free "Hey Vox" wake-word listener running as a microphone foreground service.
 * - Say "Hey Vox turn on flashlight" to execute directly without opening the app or tapping the mic.
 * - Say "Hey Vox" alone, then speak your command within 10 seconds.
 * - Automatically pauses while VoxPilot is actively listening, thinking, acting, or speaking
 *   so it never conflicts with the main SpeechRecognizer or triggers on its own TTS output.
 */
class WakeWordService : Service() {

    private val mainHandler = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private var recognizer: SpeechRecognizer? = null
    private var isServiceActive = false
    private var isPausedForAgent = false
    private var isListeningLoop = false
    private var awaitingCommandUntilMs = 0L
    private var consecutiveErrors = 0

    private val restartRunnable = Runnable {
        if (isServiceActive && !isPausedForAgent) {
            startWakeCycle()
        }
    }

    override fun onCreate() {
        super.onCreate()
        if (!hasMicPermission()) {
            stopSelf()
            return
        }
        val started = startForegroundSafe()
        if (!started) {
            stopSelf()
            return
        }
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            stopSelf()
            return
        }

        isServiceActive = true
        _isRunning.value = true
        observeAgentPhase()
        scheduleRestart(delayMs = 300L)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        isServiceActive = false
        mainHandler.removeCallbacks(restartRunnable)
        destroyRecognizer()
        scope.cancel()
        _isRunning.value = false
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun startForegroundSafe(): Boolean {
        val openIntent = PendingIntent.getActivity(
            this,
            10,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val stopIntent = PendingIntent.getService(
            this,
            11,
            Intent(this, WakeWordService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val notification: Notification = NotificationCompat.Builder(this, VoxPilotApp.WAKE_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_vox)
            .setContentTitle(getString(R.string.wake_notif_title))
            .setContentText(getString(R.string.wake_notif_text))
            .setContentIntent(openIntent)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .addAction(0, "Stop", stopIntent)
            .build()

        val fgsType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
        } else {
            0
        }
        return runCatching {
            ServiceCompat.startForeground(this, NOTIF_ID, notification, fgsType)
            true
        }.getOrDefault(false)
    }

    private fun observeAgentPhase() {
        val app = application as VoxPilotApp
        scope.launch {
            app.orchestrator.uiState.collect { state ->
                val busy = state.phase == AgentPhase.LISTENING ||
                    state.phase == AgentPhase.THINKING ||
                    state.phase == AgentPhase.ACTING ||
                    state.phase == AgentPhase.SPEAKING ||
                    state.phase == AgentPhase.AWAITING_CONFIRMATION

                if (busy && !isPausedForAgent) {
                    isPausedForAgent = true
                    mainHandler.removeCallbacks(restartRunnable)
                    destroyRecognizer()
                } else if (!busy && isPausedForAgent) {
                    isPausedForAgent = false
                    if (isServiceActive) {
                        scheduleRestart(delayMs = 950L)
                    }
                }
            }
        }
    }

    private fun startWakeCycle() {
        if (!isServiceActive || isPausedForAgent || isListeningLoop) return
        if (!hasMicPermission()) {
            stopSelf()
            return
        }

        destroyRecognizer()
        val app = application as VoxPilotApp
        val lang = app.preferencesStore.settings.value.languageTag

        val sr = runCatching { SpeechRecognizer.createSpeechRecognizer(applicationContext) }
            .getOrElse {
                scheduleRestart(delayMs = 3000L)
                return
            }
        recognizer = sr
        isListeningLoop = true
        var cycleEnded = false

        fun finishCycle(delayMs: Long) {
            if (cycleEnded) return
            cycleEnded = true
            isListeningLoop = false
            destroyRecognizer()
            if (isServiceActive && !isPausedForAgent) {
                scheduleRestart(delayMs)
            }
        }

        sr.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {}
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {}
            override fun onPartialResults(partialResults: Bundle?) {}
            override fun onEvent(eventType: Int, params: Bundle?) {}

            override fun onError(error: Int) {
                if (cycleEnded) return
                when (error) {
                    SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> {
                        stopSelf()
                    }
                    SpeechRecognizer.ERROR_NO_MATCH,
                    SpeechRecognizer.ERROR_SPEECH_TIMEOUT,
                    SpeechRecognizer.ERROR_CLIENT -> {
                        consecutiveErrors = 0
                        finishCycle(delayMs = 650L)
                    }
                    else -> {
                        consecutiveErrors = (consecutiveErrors + 1).coerceAtMost(5)
                        val backoff = (1500L * consecutiveErrors).coerceAtMost(7000L)
                        finishCycle(delayMs = backoff)
                    }
                }
            }

            override fun onResults(results: Bundle?) {
                if (cycleEnded) return
                consecutiveErrors = 0
                val transcript = results
                    ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull()
                    ?.trim()
                    .orEmpty()

                val now = System.currentTimeMillis()
                if (now <= awaitingCommandUntilMs && transcript.isNotBlank()) {
                    val cmd = WakePhraseParser.stripOptionalWakePrefix(transcript)
                    if (cmd.isNotBlank()) {
                        awaitingCommandUntilMs = 0L
                        finishCycle(delayMs = 1800L)
                        app.orchestrator.submitCommand(cmd)
                        return
                    }
                }

                when (val parsed = WakePhraseParser.parse(transcript)) {
                    is WakeParseResult.Command -> {
                        awaitingCommandUntilMs = 0L
                        finishCycle(delayMs = 1800L)
                        app.orchestrator.submitCommand(parsed.command)
                    }
                    WakeParseResult.WakeOnly -> {
                        awaitingCommandUntilMs = now + 10_000L
                        cycleEnded = true
                        isListeningLoop = false
                        destroyRecognizer()
                        app.voiceEngine.speak("Yes?") {
                            if (isServiceActive && !isPausedForAgent) {
                                scheduleRestart(delayMs = 250L)
                            }
                        }
                    }
                    WakeParseResult.NoMatch -> {
                        finishCycle(delayMs = 500L)
                    }
                }
            }
        })

        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, lang)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, packageName)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 1200L)
        }
        runCatching { sr.startListening(intent) }.onFailure {
            finishCycle(delayMs = 2500L)
        }
    }

    private fun scheduleRestart(delayMs: Long) {
        mainHandler.removeCallbacks(restartRunnable)
        mainHandler.postDelayed(restartRunnable, delayMs)
    }

    private fun destroyRecognizer() {
        isListeningLoop = false
        runCatching { recognizer?.cancel() }
        runCatching { recognizer?.destroy() }
        recognizer = null
    }

    private fun hasMicPermission(): Boolean {
        return ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
    }

    companion object {
        private const val NOTIF_ID = 4092
        private const val ACTION_STOP = "com.deep509.voxpilot.ACTION_STOP_WAKE_WORD"

        private val _isRunning = MutableStateFlow(false)
        val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()

        fun start(context: Context): Boolean {
            if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) !=
                PackageManager.PERMISSION_GRANTED
            ) {
                return false
            }
            val intent = Intent(context, WakeWordService::class.java)
            return runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
                true
            }.getOrDefault(false)
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, WakeWordService::class.java))
        }
    }
}
