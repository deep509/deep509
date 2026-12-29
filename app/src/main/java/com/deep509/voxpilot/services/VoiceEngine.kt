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
import com.deep509.voxpilot.core.CrashLogger
import java.util.Locale
import java.util.UUID

/**
 * Unified Speech-to-Text + Text-to-Speech engine wrapping Android's built-in
 * SpeechRecognizer and TextToSpeech APIs with defensive error handling so
 * debloated or custom-ROM devices never crash.
 */
class VoiceEngine(private val context: Context) {

    private val mainHandler = Handler(Looper.getMainLooper())
    private var recognizer: SpeechRecognizer? = null
    private var tts: TextToSpeech? = null
    private var ttsReady: Boolean = false
    private var currentLangTag: String = "en-IN"

    init {
        initTts()
    }

    private fun initTts() {
        runCatching {
            tts = TextToSpeech(context.applicationContext) { status ->
                ttsReady = (status == TextToSpeech.SUCCESS)
                if (ttsReady) {
                    runCatching { applyTtsLanguage(currentLangTag) }
                }
            }
        }.onFailure { err ->
            CrashLogger.logNonFatal(context, "VoiceEngine.initTts", err)
        }
    }

    fun setLanguage(languageTag: String) {
        currentLangTag = languageTag
        if (ttsReady) runCatching { applyTtsLanguage(languageTag) }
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
        hostContext: Context = context.applicationContext,
        onReady: () -> Unit,
        onRms: (Float) -> Unit,
        onPartial: (String) -> Unit,
        onFinal: (String) -> Unit,
        onError: (String, Boolean) -> Unit
    ) {
        mainHandler.post {
            stopSpeakingInternal()
            destroyRecognizerInternal()

            val available = runCatching { SpeechRecognizer.isRecognitionAvailable(hostContext) }.getOrDefault(false)
            if (!available) {
                onError("Inline speech service unavailable.", true)
                return@post
            }

            try {
                val sr = SpeechRecognizer.createSpeechRecognizer(hostContext)
                recognizer = sr

                sr.setRecognitionListener(object : RecognitionListener {
                    override fun onReadyForSpeech(params: Bundle?) = onReady()
                    override fun onBeginningOfSpeech() {}
                    override fun onRmsChanged(rmsdB: Float) = onRms(rmsdB.coerceAtLeast(0f))
                    override fun onBufferReceived(buffer: ByteArray?) {}
                    override fun onEndOfSpeech() {}

                    override fun onError(error: Int) {
                        val (message, canFallback) = when (error) {
                            SpeechRecognizer.ERROR_AUDIO -> "Audio recording error" to true
                            SpeechRecognizer.ERROR_CLIENT -> "Voice cancelled" to false
                            SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Microphone permission required" to false
                            SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "Network error while listening" to false
                            SpeechRecognizer.ERROR_NO_MATCH -> "Didn't catch that. Try again." to false
                            SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "Mic is busy, please retry" to true
                            SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "No speech detected" to false
                            else -> "Speech error ($error)" to true
                        }
                        onError(message, canFallback)
                    }

                    override fun onResults(results: Bundle?) {
                        val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        val best = matches?.firstOrNull()?.trim().orEmpty()
                        if (best.isBlank()) {
                            onError("Didn't catch that. Try again.", false)
                        } else {
                            onFinal(best)
                        }
                    }

                    override fun onPartialResults(partialResults: Bundle?) {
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
                sr.startListening(intent)
            } catch (t: Throwable) {
                CrashLogger.logNonFatal(context, "VoiceEngine.startListening", t)
                destroyRecognizerInternal()
                onError("Mic service failed: ${t.message ?: t.javaClass.simpleName}", true)
            }
        }
    }

    fun stopListening() {
        mainHandler.post {
            runCatching { recognizer?.stopListening() }
        }
    }

    fun cancelListening() {
        mainHandler.post {
            destroyRecognizerInternal()
        }
    }

    fun speak(text: String, onDone: (() -> Unit)? = null) {
        val clean = text.trim()
        if (clean.isBlank() || !ttsReady) {
            onDone?.invoke()
            return
        }
        val utteranceId = UUID.randomUUID().toString()
        runCatching {
            tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(id: String?) {}
                override fun onDone(id: String?) {
                    if (id == utteranceId) mainHandler.post { onDone?.invoke() }
                }

                @Deprecated("Deprecated in Java")
                override fun onError(id: String?) {
                    if (id == utteranceId) mainHandler.post { onDone?.invoke() }
                }
            })
            mainHandler.post {
                runCatching { tts?.speak(clean, TextToSpeech.QUEUE_FLUSH, null, utteranceId) }
                    .onFailure { onDone?.invoke() }
            }
        }.onFailure {
            onDone?.invoke()
        }
    }

    fun stopSpeaking() {
        mainHandler.post { stopSpeakingInternal() }
    }

    fun release() {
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
    }

    private fun destroyRecognizerInternal() {
        runCatching { recognizer?.cancel() }
        runCatching { recognizer?.destroy() }
        recognizer = null
    }
}
