package com.deep509.voxpilot.services

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * Unified Speech-to-Text + Text-to-Speech engine wrapping Android's built-in
 * SpeechRecognizer and TextToSpeech APIs (always runs recognizer callbacks on main thread).
 */
class VoiceEngine(private val context: Context) {

    private val mainHandler = Handler(Looper.getMainLooper())
    private var recognizer: SpeechRecognizer? = null
    private val listenSessionId = AtomicInteger(0)
    private var tts: TextToSpeech? = null
    @Volatile
    private var ttsReady: Boolean = false
    @Volatile
    private var currentLangTag: String = "en-IN"
    private val ttsCallbacks = ConcurrentHashMap<String, () -> Unit>()

    init {
        initTts()
    }

    private fun initTts() {
        tts = TextToSpeech(context.applicationContext) { status ->
            val ready = (status == TextToSpeech.SUCCESS)
            if (ready) {
                tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(id: String?) {}
                    override fun onDone(id: String?) = completeTtsCallback(id)

                    @Deprecated("Deprecated in Java")
                    override fun onError(id: String?) = completeTtsCallback(id)

                    override fun onError(utteranceId: String?, errorCode: Int) = completeTtsCallback(utteranceId)
                })
                applyTtsLanguage(currentLangTag)
            }
            ttsReady = ready
        }
    }

    private fun completeTtsCallback(utteranceId: String?) {
        if (utteranceId == null) return
        val cb = ttsCallbacks.remove(utteranceId) ?: return
        mainHandler.post(cb)
    }

    private fun drainPendingTtsCallbacks() {
        val pending = ttsCallbacks.values.toList()
        ttsCallbacks.clear()
        pending.forEach { mainHandler.post(it) }
    }

    fun setLanguage(languageTag: String) {
        currentLangTag = languageTag
        if (ttsReady) {
            mainHandler.post { applyTtsLanguage(languageTag) }
        }
    }

    private fun applyTtsLanguage(tag: String) {
        val locale = Locale.forLanguageTag(tag)
        val result = tts?.setLanguage(locale)
        if (result == TextToSpeech.LANG_MISSING_DATA || result == TextToSpeech.LANG_NOT_SUPPORTED) {
            tts?.setLanguage(Locale.ENGLISH)
        }
        tts?.setSpeechRate(1.03f)
    }

    fun startListening(
        languageTag: String,
        onReady: () -> Unit,
        onRms: (Float) -> Unit,
        onPartial: (String) -> Unit,
        onFinal: (String) -> Unit,
        onError: (String) -> Unit
    ) {
        val sessionId = listenSessionId.incrementAndGet()
        mainHandler.post {
            if (sessionId != listenSessionId.get()) return@post
            stopSpeakingInternal()
            destroyRecognizerInternal()

            if (!SpeechRecognizer.isRecognitionAvailable(context)) {
                onError("Speech recognition service is not available on this device.")
                return@post
            }

            val sr = runCatching { SpeechRecognizer.createSpeechRecognizer(context.applicationContext) }
                .getOrElse {
                    onError("Unable to initialize speech recognizer.")
                    return@post
                }
            recognizer = sr
            var sessionEnded = false

            fun isCurrent(): Boolean = !sessionEnded && sessionId == listenSessionId.get()

            sr.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {
                    if (isCurrent()) onReady()
                }

                override fun onBeginningOfSpeech() {}

                override fun onRmsChanged(rmsdB: Float) {
                    if (isCurrent()) onRms(rmsdB.coerceAtLeast(0f))
                }

                override fun onBufferReceived(buffer: ByteArray?) {}
                override fun onEndOfSpeech() {}

                override fun onError(error: Int) {
                    if (!isCurrent()) return
                    sessionEnded = true
                    destroyRecognizerInternal()
                    val message = when (error) {
                        SpeechRecognizer.ERROR_AUDIO -> "Audio recording error"
                        SpeechRecognizer.ERROR_CLIENT -> "Voice cancelled"
                        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Microphone permission required"
                        SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "Network error while listening"
                        SpeechRecognizer.ERROR_NO_MATCH -> "Didn't catch that. Try again."
                        SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "Mic is busy, please retry"
                        SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "No speech detected"
                        else -> "Speech error ($error)"
                    }
                    onError(message)
                }

                override fun onResults(results: Bundle?) {
                    if (!isCurrent()) return
                    sessionEnded = true
                    destroyRecognizerInternal()
                    val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    val best = matches?.firstOrNull()?.trim().orEmpty()
                    if (best.isBlank()) {
                        onError("Didn't catch that. Try again.")
                    } else {
                        onFinal(best)
                    }
                }

                override fun onPartialResults(partialResults: Bundle?) {
                    if (!isCurrent()) return
                    val partial = partialResults
                        ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull()
                        ?.trim()
                        .orEmpty()
                    if (partial.isNotBlank()) onPartial(partial)
                }

                override fun onEvent(eventType: Int, params: Bundle?) {}
            })

            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, languageTag)
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
                putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.packageName)
            }
            runCatching { sr.startListening(intent) }.onFailure { err ->
                if (isCurrent()) {
                    sessionEnded = true
                    destroyRecognizerInternal()
                    onError(err.message?.takeIf { it.isNotBlank() } ?: "Couldn't start microphone.")
                }
            }
        }
    }

    fun stopListening() {
        mainHandler.post {
            runCatching { recognizer?.stopListening() }
        }
    }

    fun cancelListening() {
        listenSessionId.incrementAndGet()
        mainHandler.post {
            destroyRecognizerInternal()
        }
    }

    fun speak(text: String, onDone: (() -> Unit)? = null) {
        val clean = text.trim()
        if (clean.isBlank() || !ttsReady) {
            onDone?.let { mainHandler.post(it) }
            return
        }
        val utteranceId = UUID.randomUUID().toString()
        mainHandler.post {
            // Flush supersedes any queued utterance, so invoke/release stale callbacks first
            drainPendingTtsCallbacks()
            if (onDone != null) {
                ttsCallbacks[utteranceId] = onDone
            }
            val status = runCatching {
                tts?.speak(clean, TextToSpeech.QUEUE_FLUSH, null, utteranceId)
            }.getOrDefault(TextToSpeech.ERROR)
            if (status == TextToSpeech.ERROR) {
                ttsCallbacks.remove(utteranceId)?.invoke()
            }
        }
    }

    fun stopSpeaking() {
        mainHandler.post { stopSpeakingInternal() }
    }

    fun release() {
        listenSessionId.incrementAndGet()
        mainHandler.post {
            destroyRecognizerInternal()
            stopSpeakingInternal()
            runCatching { tts?.shutdown() }
            tts = null
            ttsReady = false
        }
    }

    private fun stopSpeakingInternal() {
        runCatching { tts?.stop() }
        drainPendingTtsCallbacks()
    }

    private fun destroyRecognizerInternal() {
        runCatching { recognizer?.cancel() }
        runCatching { recognizer?.destroy() }
        recognizer = null
    }
}
