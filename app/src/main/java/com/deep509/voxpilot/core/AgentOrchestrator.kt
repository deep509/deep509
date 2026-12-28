package com.deep509.voxpilot.core

import com.deep509.voxpilot.services.FloatingBubbleService
import com.deep509.voxpilot.services.VoiceEngine
import com.deep509.voxpilot.services.VoxAccessibilityService
import com.deep509.voxpilot.services.WakeWordService
import kotlinx.coroutines.CoroutineDispatcher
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
 * Central agent coordinator:
 *  Voice/Text -> OfflineIntentRouter (instant) OR Gemini autonomous multi-step loop
 *  -> Risky action confirmation -> DeviceController / VoxAccessibilityService -> TTS reply
 */
class AgentOrchestrator(
    private val preferencesStore: PreferencesStore,
    private val appCatalog: AppCatalog,
    private val deviceController: DeviceController,
    private val geminiClient: GeminiClient,
    private val voiceEngine: VoiceEngine,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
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
            WakeWordService.isRunning.collect { running ->
                _uiState.update { it.copy(isWakeWordRunning = running) }
            }
        }
        scope.launch {
            preferencesStore.settings.collect { settings ->
                voiceEngine.setLanguage(settings.languageTag)
                _uiState.update { it.copy(maxSteps = settings.maxAgentSteps) }
            }
        }
        scope.launch {
            refreshAppsAsync()
        }
    }

    fun refreshApps(): List<InstalledApp> {
        val apps = appCatalog.refresh()
        _uiState.update { it.copy(installedAppCount = apps.size) }
        return apps
    }

    private suspend fun refreshAppsAsync(): List<InstalledApp> {
        val apps = withContext(ioDispatcher) { appCatalog.refresh() }
        _uiState.update { it.copy(installedAppCount = apps.size) }
        return apps
    }

    fun startVoiceListening(onFinished: (() -> Unit)? = null) {
        cancelActiveTask(silent = true)
        val lang = preferencesStore.settings.value.languageTag
        _uiState.update {
            it.copy(
                phase = AgentPhase.LISTENING,
                liveTranscript = "",
                statusBanner = "Listening... speak your command",
                activeStepText = "",
                pendingConfirmation = null
            )
        }
        voiceEngine.startListening(
            languageTag = lang,
            onReady = {
                _uiState.update { it.copy(phase = AgentPhase.LISTENING, statusBanner = "Listening...") }
            },
            onRms = { rms ->
                _uiState.update { it.copy(micRmsDb = rms) }
            },
            onPartial = { partial ->
                _uiState.update { it.copy(liveTranscript = partial, statusBanner = partial) }
            },
            onFinal = { text ->
                _uiState.update { it.copy(liveTranscript = text, micRmsDb = 0f) }
                onFinished?.invoke()
                submitCommand(text)
            },
            onError = { err ->
                _uiState.update {
                    it.copy(
                        phase = if (err == "Voice cancelled") AgentPhase.IDLE else AgentPhase.ERROR,
                        statusBanner = err,
                        micRmsDb = 0f
                    )
                }
                onFinished?.invoke()
            }
        )
    }

    fun stopVoiceListening() {
        voiceEngine.stopListening()
    }

    fun submitCommand(rawText: String) {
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
                    maxSteps = settings.maxAgentSteps,
                    pendingConfirmation = null
                )
            }

            // 1. Offline-first fast path when in HYBRID or OFFLINE_ONLY mode
            if (settings.mode != AgentMode.AI_ONLY) {
                val offlineAction = OfflineIntentRouter.parse(command)
                if (offlineAction != null) {
                    handleSingleAction(offlineAction, badge = "Instant")
                    return@launch
                }
            }

            // 2. If offline-only mode or no API key, explain gracefully
            if (settings.mode == AgentMode.OFFLINE_ONLY) {
                val msg = "I didn't match an offline command for \"$command\". Switch to Hybrid mode and add a Gemini API key in Settings for full AI screen control."
                finishWithAgentMessage(msg, isError = false)
                return@launch
            }

            if (settings.apiKey.isBlank()) {
                val msg = "Add your Gemini API key in Settings to unlock AI reasoning & multi-step control across any app. Offline commands like \"turn on flashlight\" or \"open YouTube\" work right now."
                finishWithAgentMessage(msg, isError = false)
                return@launch
            }

            // 3. Autonomous multi-step Gemini agent loop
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
        val installedSummary = withContext(ioDispatcher) { appCatalog.getCompactSummary(limit = 75) }

        for (step in startStep until settings.maxAgentSteps) {
            _uiState.update {
                it.copy(
                    phase = AgentPhase.THINKING,
                    currentStep = step + 1,
                    maxSteps = settings.maxAgentSteps,
                    statusBanner = "AI planning step ${step + 1}/${settings.maxAgentSteps}..."
                )
            }

            val activeSvc = VoxAccessibilityService.instance
            if (activeSvc != null && activeSvc.isCurrentScreenProtected()) {
                finishWithAgentMessage(
                    SensitiveAppGuard.BLOCKED_MESSAGE,
                    isError = false,
                    badge = "Privacy",
                    speakText = "Privacy Guard paused control for your safety."
                )
                return
            }

            val screenSummary = withContext(ioDispatcher) { captureCompactScreen() }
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

            // Terminal or clarification actions
            if (action.type == ActionType.DONE ||
                action.type == ActionType.SPEAK_ONLY ||
                action.type == ActionType.ASK_CLARIFY
            ) {
                val reply = action.message.ifBlank { "Done!" }
                finishWithAgentMessage(reply, isError = false, badge = "AI")
                return
            }

            // Ask confirmation before risky actions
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

            val execResult = withContext(ioDispatcher) { deviceController.execute(action) }
            history.add("$stepLabel -> ${if (execResult.ok) "OK" else "FAIL"}: ${execResult.summary}")

            if (!execResult.ok) {
                // Let AI recover once if Accessibility failed, unless it's a permission problem
                if (execResult.summary.contains("permission", ignoreCase = true) ||
                    execResult.summary.contains("Accessibility Service", ignoreCase = true)
                ) {
                    finishWithAgentMessage(execResult.summary, isError = true)
                    return
                }
            }

            // Small pause so Android UI settles before capturing the next screen snapshot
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

        _uiState.update {
            it.copy(phase = AgentPhase.ACTING, statusBanner = describeAction(action), activeStepText = describeAction(action))
        }
        val result = withContext(ioDispatcher) { deviceController.execute(action) }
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
            val result = withContext(ioDispatcher) { deviceController.execute(pending.action) }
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
            ?: return "ACTIVE_APP: (Accessibility Service is OFF — you can still use direct Android intents like OPEN_APP, CALL_CONTACT, SET_ALARM, FLASHLIGHT, VOLUME_SET, WEB_SEARCH, etc.)"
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
            ActionType.CLICK_TEXT -> "Tapping \"${action.target}\""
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
