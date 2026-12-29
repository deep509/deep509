package com.deep509.voxpilot.core

import android.content.Context
import com.deep509.voxpilot.services.FloatingBubbleService
import com.deep509.voxpilot.services.VoiceEngine
import com.deep509.voxpilot.services.VoxAccessibilityService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong

/**
 * Central agent coordinator combining:
 * - PR #1 multi-step continuation after risky-action confirmation
 * - v1.1.0 background IO execution, focus-settle delay after bubble capture,
 *   system voice dialog fallback, and in-app ordinal/search/read-screen actions.
 */
class AgentOrchestrator(
    private val preferencesStore: PreferencesStore,
    private val appCatalog: AppCatalog,
    private val deviceController: DeviceController,
    private val geminiClient: GeminiClient,
    private val voiceEngine: VoiceEngine
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val msgIdGen = AtomicLong(1L)
    private var activeJob: Job? = null

    private val _uiState = MutableStateFlow(AgentUiState())
    val uiState: StateFlow<AgentUiState> = _uiState.asStateFlow()

    init {
        scope.launch {
            VoxAccessibilityService.isConnected.collect { connected ->
                _uiState.update { it.copy(isAccessibilityConnected = connected) }
            }
        }
        scope.launch {
            VoxAccessibilityService.activePackage.collect { pkg ->
                _uiState.update { it.copy(activeAppPackage = pkg) }
            }
        }
        scope.launch {
            FloatingBubbleService.isRunning.collect { running ->
                _uiState.update { it.copy(isBubbleRunning = running) }
            }
        }
        scope.launch {
            preferencesStore.settings.collect { settings ->
                voiceEngine.setLanguage(settings.languageTag)
                _uiState.update { it.copy(maxSteps = settings.maxAgentSteps) }
            }
        }
        scope.launch { refreshAppsAsync() }
    }

    suspend fun refreshAppsAsync(): List<InstalledApp> {
        val apps = withContext(Dispatchers.IO) { appCatalog.refresh() }
        _uiState.update { it.copy(installedAppCount = apps.size) }
        return apps
    }

    fun startVoiceListening(
        hostContext: Context? = null,
        submitDelayMs: Long = 0L,
        onFallbackToDialog: (() -> Unit)? = null,
        onFinished: (() -> Unit)? = null
    ) {
        cancelActiveTask(silent = true)
        val lang = preferencesStore.settings.value.languageTag
        _uiState.update {
            it.copy(
                phase = AgentPhase.LISTENING,
                liveTranscript = "",
                statusBanner = "Listening... speak your command",
                activeStepText = ""
            )
        }
        val onReady = {
            _uiState.update { it.copy(phase = AgentPhase.LISTENING, statusBanner = "Listening...") }
        }
        val onRms: (Float) -> Unit = { rms -> _uiState.update { it.copy(micRmsDb = rms) } }
        val onPartial: (String) -> Unit = { partial ->
            _uiState.update { it.copy(liveTranscript = partial, statusBanner = partial) }
        }
        val onFinal: (String) -> Unit = { text ->
            _uiState.update { it.copy(liveTranscript = text, micRmsDb = 0f) }
            onFinished?.invoke()
            submitCommand(text, initialDelayMs = submitDelayMs)
        }
        val onError: (String, Boolean) -> Unit = { err, canFallback ->
            if (canFallback && onFallbackToDialog != null) {
                onFallbackToDialog()
            } else {
                _uiState.update {
                    it.copy(
                        phase = if (err == "Voice cancelled") AgentPhase.IDLE else AgentPhase.ERROR,
                        statusBanner = err,
                        micRmsDb = 0f
                    )
                }
                onFinished?.invoke()
            }
        }

        if (hostContext != null) {
            voiceEngine.startListening(
                languageTag = lang,
                hostContext = hostContext,
                onReady = onReady,
                onRms = onRms,
                onPartial = onPartial,
                onFinal = onFinal,
                onError = onError
            )
        } else {
            voiceEngine.startListening(
                languageTag = lang,
                onReady = onReady,
                onRms = onRms,
                onPartial = onPartial,
                onFinal = onFinal,
                onError = onError
            )
        }
    }

    fun stopVoiceListening() {
        voiceEngine.stopListening()
    }

    fun submitCommand(rawText: String, initialDelayMs: Long = 0L) {
        val command = rawText.trim()
        if (command.isBlank()) return
        cancelActiveTask(silent = true)

        appendMessage(MessageSender.USER, command)
        val settings = preferencesStore.settings.value

        activeJob = scope.launch {
            _uiState.update {
                it.copy(
                    phase = AgentPhase.THINKING,
                    statusBanner = "Understanding command...",
                    liveTranscript = command,
                    currentStep = 0,
                    maxSteps = settings.maxAgentSteps
                )
            }

            if (initialDelayMs > 0L) delay(initialDelayMs)

            if (settings.mode != AgentMode.AI_ONLY) {
                val offlineAction = OfflineIntentRouter.parse(command)
                if (offlineAction != null) {
                    handleSingleAction(offlineAction, badge = "Instant")
                    return@launch
                }
            }

            if (settings.mode == AgentMode.OFFLINE_ONLY) {
                val msg = "I didn't match an offline command for \"$command\". Try \"select first video\", \"tap Subscribe\", \"search for cats\", or add a Gemini API key in Settings for full AI planning."
                finishWithAgentMessage(msg, isError = false)
                return@launch
            }

            if (settings.apiKey.isBlank()) {
                val msg = "Add your Gemini API key in Settings for multi-step AI tasks. Right now, offline commands work inside any app — try \"select first video\", \"select second option\", \"tap Subscribe\", or \"search for music\"."
                finishWithAgentMessage(msg, isError = false)
                return@launch
            }

            runGeminiAgentLoop(command, settings)
        }
    }

    private suspend fun runGeminiAgentLoop(
        goal: String,
        settings: VoxSettings,
        initialHistory: List<String> = emptyList(),
        startStep: Int = 0
    ) {
        val history = initialHistory.toMutableList()
        val installedSummary = withContext(Dispatchers.IO) { appCatalog.getCompactSummary(limit = 75) }

        for (step in startStep until settings.maxAgentSteps) {
            _uiState.update {
                it.copy(
                    phase = AgentPhase.THINKING,
                    currentStep = step + 1,
                    maxSteps = settings.maxAgentSteps,
                    statusBanner = "AI planning step ${step + 1}/${settings.maxAgentSteps}..."
                )
            }

            val screenSummary = withContext(Dispatchers.IO) { captureCompactScreen() }
            val planResult = geminiClient.planNextAction(
                apiKey = settings.apiKey,
                model = settings.model,
                userGoal = goal,
                screenSummary = screenSummary,
                installedAppsSummary = installedSummary,
                historyLog = history,
                stepIndex = step,
                maxSteps = settings.maxAgentSteps
            )

            val action = planResult.getOrElse { err ->
                finishWithAgentMessage(err.message ?: "Gemini planning failed.", isError = true)
                return
            }

            if (action.type == ActionType.DONE ||
                action.type == ActionType.SPEAK_ONLY ||
                action.type == ActionType.ASK_CLARIFY
            ) {
                val reply = action.message.ifBlank { "Done!" }
                finishWithAgentMessage(reply, isError = false, badge = "AI")
                return
            }

            if (shouldConfirm(action, settings)) {
                val prompt = action.confirmationPrompt.ifBlank {
                    "Confirm action: ${action.type.name.replace('_', ' ').lowercase()}?"
                }
                val pending = PendingConfirmation(
                    id = UUID.randomUUID().toString(),
                    prompt = prompt,
                    action = action,
                    followUpGoal = goal,
                    historyLog = history.toList(),
                    nextStepIndex = step + 1
                )
                _uiState.update {
                    it.copy(
                        phase = AgentPhase.AWAITING_CONFIRMATION,
                        statusBanner = prompt,
                        pendingConfirmation = pending
                    )
                }
                appendMessage(MessageSender.AGENT, prompt, badge = "Confirm")
                if (settings.speakReplies) voiceEngine.speak(prompt)
                return
            }

            val stepLabel = describeAction(action)
            _uiState.update {
                it.copy(
                    phase = AgentPhase.ACTING,
                    activeStepText = stepLabel,
                    statusBanner = stepLabel
                )
            }
            appendMessage(MessageSender.STEP, stepLabel, badge = "Step ${step + 1}")

            val execResult = withContext(Dispatchers.IO) { deviceController.execute(action) }
            history.add("$stepLabel -> ${if (execResult.ok) "OK" else "FAIL"}: ${execResult.summary}")

            if (!execResult.ok && (
                    execResult.summary.contains("permission", ignoreCase = true) ||
                        execResult.summary.contains("Accessibility Service", ignoreCase = true)
                    )
            ) {
                finishWithAgentMessage(execResult.summary, isError = true)
                return
            }

            delay(if (action.type == ActionType.OPEN_APP || action.type == ActionType.SEND_WHATSAPP) 1400L else 750L)
        }

        finishWithAgentMessage("Reached max steps (${settings.maxAgentSteps}). Please check the screen and continue if needed.", isError = false)
    }

    private suspend fun handleSingleAction(action: AgentAction, badge: String) {
        val settings = preferencesStore.settings.value
        if (shouldConfirm(action, settings)) {
            val prompt = action.confirmationPrompt.ifBlank {
                "Confirm: ${describeAction(action)}?"
            }
            val pending = PendingConfirmation(
                id = UUID.randomUUID().toString(),
                prompt = prompt,
                action = action
            )
            _uiState.update {
                it.copy(
                    phase = AgentPhase.AWAITING_CONFIRMATION,
                    statusBanner = prompt,
                    pendingConfirmation = pending
                )
            }
            appendMessage(MessageSender.AGENT, prompt, badge = "Confirm")
            if (settings.speakReplies) voiceEngine.speak(prompt)
            return
        }

        val stepLabel = describeAction(action)
        _uiState.update {
            it.copy(phase = AgentPhase.ACTING, statusBanner = stepLabel, activeStepText = stepLabel)
        }
        val result = withContext(Dispatchers.IO) { deviceController.execute(action) }
        finishWithAgentMessage(result.summary, isError = !result.ok, badge = badge, speakText = result.speakable)
    }

    fun confirmPendingAction() {
        val pending = _uiState.value.pendingConfirmation ?: return
        _uiState.update {
            it.copy(
                pendingConfirmation = null,
                phase = AgentPhase.ACTING,
                activeStepText = describeAction(pending.action),
                statusBanner = describeAction(pending.action)
            )
        }
        val settings = preferencesStore.settings.value
        activeJob = scope.launch {
            val result = withContext(Dispatchers.IO) { deviceController.execute(pending.action) }
            val followUp = pending.followUpGoal
            if (result.ok &&
                !followUp.isNullOrBlank() &&
                result.shouldContinueAgentLoop &&
                settings.apiKey.isNotBlank() &&
                settings.mode != AgentMode.OFFLINE_ONLY &&
                pending.nextStepIndex < settings.maxAgentSteps
            ) {
                val updatedHistory = pending.historyLog + "${describeAction(pending.action)} -> OK: ${result.summary}"
                appendMessage(MessageSender.STEP, result.summary, badge = "Confirmed")
                delay(if (pending.action.type == ActionType.OPEN_APP || pending.action.type == ActionType.SEND_WHATSAPP) 1400L else 750L)
                runGeminiAgentLoop(
                    goal = followUp,
                    settings = settings,
                    initialHistory = updatedHistory,
                    startStep = pending.nextStepIndex
                )
            } else {
                finishWithAgentMessage(result.summary, isError = !result.ok, badge = "Confirmed", speakText = result.speakable)
            }
        }
    }

    fun cancelPendingAction() {
        if (_uiState.value.pendingConfirmation == null) return
        _uiState.update { it.copy(pendingConfirmation = null, phase = AgentPhase.IDLE, statusBanner = "Action cancelled") }
        appendMessage(MessageSender.AGENT, "Cancelled.", badge = "Safety")
    }

    fun cancelActiveTask(silent: Boolean = false) {
        activeJob?.cancel()
        activeJob = null
        voiceEngine.cancelListening()
        voiceEngine.stopSpeaking()
        if (!silent) {
            _uiState.update {
                it.copy(
                    phase = AgentPhase.IDLE,
                    statusBanner = "Stopped",
                    activeStepText = "",
                    pendingConfirmation = null,
                    micRmsDb = 0f
                )
            }
        }
    }

    fun clearHistory() {
        _uiState.update { it.copy(messages = emptyList(), statusBanner = "Ready for your command") }
    }

    private fun captureCompactScreen(): String {
        val svc = VoxAccessibilityService.instance
            ?: return "ACTIVE_APP: (Accessibility Service is OFF — enable it in Setup so I can read & control inside any app.)"
        val (pkg, nodes) = svc.captureScreen()
        return ScreenTreeFormatter.formatForModel(pkg, nodes)
    }

    private fun shouldConfirm(action: AgentAction, settings: VoxSettings): Boolean {
        if (!settings.confirmRiskyActions) return false
        if (action.needsConfirmation) return true
        return action.type in setOf(ActionType.CALL_CONTACT, ActionType.SEND_SMS, ActionType.SEND_WHATSAPP)
    }

    private fun finishWithAgentMessage(
        text: String,
        isError: Boolean,
        badge: String? = null,
        speakText: String = text
    ) {
        appendMessage(if (isError) MessageSender.ERROR else MessageSender.AGENT, text, badge = badge)
        val shouldSpeak = preferencesStore.settings.value.speakReplies && speakText.isNotBlank()
        _uiState.update {
            it.copy(
                phase = if (isError) AgentPhase.ERROR else if (shouldSpeak) AgentPhase.SPEAKING else AgentPhase.IDLE,
                statusBanner = text,
                activeStepText = "",
                micRmsDb = 0f
            )
        }
        if (shouldSpeak) {
            voiceEngine.speak(speakText) {
                _uiState.update { state ->
                    if (state.phase == AgentPhase.SPEAKING) state.copy(phase = AgentPhase.IDLE) else state
                }
            }
        }
    }

    private fun appendMessage(sender: MessageSender, text: String, badge: String? = null) {
        val msg = ChatMessage(
            id = msgIdGen.getAndIncrement(),
            sender = sender,
            text = text,
            badge = badge
        )
        _uiState.update { it.copy(messages = (it.messages + msg).takeLast(60)) }
    }

    private fun describeAction(action: AgentAction): String {
        return when (action.type) {
            ActionType.OPEN_APP -> "Opening ${action.appName.ifBlank { action.target }}"
            ActionType.CLICK_NODE -> "Tapping item [${action.nodeIndex ?: "?"}]"
            ActionType.CLICK_TEXT -> "Selecting \"${action.target}\""
            ActionType.CLICK_ORDINAL -> {
                val ordLabel = if (action.valueInt == -1) "last" else "#${action.valueInt ?: 1}"
                "Selecting $ordLabel ${action.target.ifBlank { "item" }}"
            }
            ActionType.IN_APP_SEARCH -> "Searching in app for \"${action.text}\""
            ActionType.READ_SCREEN -> "Reading current screen"
            ActionType.TAP_COORDS -> "Tapping screen (${action.x},${action.y})"
            ActionType.TYPE_TEXT -> "Typing \"${action.text.take(30)}\""
            ActionType.SCROLL -> "Scrolling ${action.direction.ifBlank { "down" }}"
            ActionType.FLASHLIGHT -> if (action.valueBool == true) "Turning flashlight on" else "Turning flashlight off"
            ActionType.VOLUME_SET -> "Setting volume to ${action.valueInt}%"
            ActionType.BRIGHTNESS_SET -> "Setting brightness to ${action.valueInt}%"
            ActionType.CALL_CONTACT -> "Calling ${action.target}"
            ActionType.SEND_SMS -> "Messaging ${action.target}"
            ActionType.SEND_WHATSAPP -> "Opening WhatsApp for ${action.target}"
            ActionType.SET_ALARM -> "Setting alarm"
            ActionType.SET_TIMER -> "Setting timer"
            ActionType.WEB_SEARCH -> "Searching \"${action.text}\""
            ActionType.PLAY_YOUTUBE -> "Playing \"${action.text}\" on YouTube"
            else -> action.message.ifBlank { action.type.name.replace('_', ' ').lowercase() }
        }
    }
}
