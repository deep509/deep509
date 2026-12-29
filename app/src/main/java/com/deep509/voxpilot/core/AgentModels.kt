package com.deep509.voxpilot.core

/**
 * High-level runtime state of the voice agent, observed by both
 * MainActivity and the floating overlay bubble.
 */
enum class AgentMode {
    HYBRID,
    AI_ONLY,
    OFFLINE_ONLY
}

enum class AgentPhase {
    IDLE,
    LISTENING,
    THINKING,
    ACTING,
    SPEAKING,
    AWAITING_CONFIRMATION,
    ERROR
}

data class InstalledApp(
    val label: String,
    val packageName: String,
    val normalizedLabel: String
)

/**
 * Compact representation of an interactive/readable UI element on the active screen.
 * Designed to stay tiny in Gemini prompts while keeping exact tap targets.
 */
data class ScreenNodeSnapshot(
    val index: Int,
    val text: String,
    val contentDesc: String,
    val resourceId: String,
    val className: String,
    val clickable: Boolean,
    val editable: Boolean,
    val scrollable: Boolean,
    val checked: Boolean?,
    val centerX: Int,
    val centerY: Int
) {
    fun displayLabel(): String {
        val raw = when {
            text.isNotBlank() -> text
            contentDesc.isNotBlank() -> contentDesc
            resourceId.isNotBlank() -> resourceId.substringAfterLast('/')
            else -> className.substringAfterLast('.')
        }
        return raw.replace("\n", " ").trim().take(80)
    }
}

/**
 * Single action the agent can execute on the phone (from either the offline router or Gemini).
 */
data class AgentAction(
    val type: ActionType,
    val appName: String = "",
    val target: String = "",
    val text: String = "",
    val direction: String = "",
    val valueInt: Int? = null,
    val valueBool: Boolean? = null,
    val x: Int? = null,
    val y: Int? = null,
    val nodeIndex: Int? = null,
    val message: String = "",
    val extra: String = "",
    val needsConfirmation: Boolean = false,
    val confirmationPrompt: String = ""
)

enum class ActionType {
    // Device & System
    OPEN_APP,
    FLASHLIGHT,
    VOLUME_SET,
    VOLUME_ADJUST,
    VOLUME_MUTE,
    BRIGHTNESS_SET,
    BRIGHTNESS_ADJUST,
    DND_TOGGLE,
    OPEN_SETTINGS_PANEL,
    BATTERY_STATUS,
    TAKE_SCREENSHOT,
    LOCK_SCREEN,

    // Global Navigation
    GLOBAL_BACK,
    GLOBAL_HOME,
    GLOBAL_RECENTS,
    GLOBAL_NOTIFICATIONS,
    GLOBAL_QUICK_SETTINGS,
    GLOBAL_SPLIT_SCREEN,

    // Screen Interaction (Accessibility)
    CLICK_NODE,
    CLICK_TEXT,
    CLICK_ORDINAL,
    IN_APP_SEARCH,
    READ_SCREEN,
    TAP_COORDS,
    TYPE_TEXT,
    SCROLL,
    PRESS_ENTER,

    // Communication
    CALL_CONTACT,
    SEND_SMS,
    SEND_WHATSAPP,

    // Productivity & Media
    SET_ALARM,
    SET_TIMER,
    SHOW_ALARMS,
    MEDIA_CONTROL,
    PLAY_YOUTUBE,
    WEB_SEARCH,
    OPEN_URL,
    OPEN_CAMERA,
    CREATE_NOTE,

    // Control flow
    WAIT,
    DONE,
    SPEAK_ONLY,
    ASK_CLARIFY
}

data class PendingConfirmation(
    val id: String,
    val prompt: String,
    val action: AgentAction,
    val followUpGoal: String? = null,
    val historyLog: List<String> = emptyList(),
    val nextStepIndex: Int = 0
)

data class ActionResult(
    val ok: Boolean,
    val summary: String,
    val speakable: String = summary,
    val shouldContinueAgentLoop: Boolean = false
)

enum class MessageSender {
    USER,
    AGENT,
    STEP,
    ERROR
}

data class ChatMessage(
    val id: Long,
    val sender: MessageSender,
    val text: String,
    val timestampMs: Long = System.currentTimeMillis(),
    val badge: String? = null
)

data class AgentUiState(
    val phase: AgentPhase = AgentPhase.IDLE,
    val liveTranscript: String = "",
    val statusBanner: String = "Ready for your command",
    val activeStepText: String = "",
    val currentStep: Int = 0,
    val maxSteps: Int = 8,
    val micRmsDb: Float = 0f,
    val isBubbleRunning: Boolean = false,
    val isAccessibilityConnected: Boolean = false,
    val activeAppPackage: String = "",
    val pendingConfirmation: PendingConfirmation? = null,
    val messages: List<ChatMessage> = emptyList(),
    val installedAppCount: Int = 0
)

data class VoxSettings(
    val apiKey: String = "",
    val model: String = DEFAULT_MODEL,
    val mode: AgentMode = AgentMode.HYBRID,
    val speakReplies: Boolean = true,
    val confirmRiskyActions: Boolean = true,
    val maxAgentSteps: Int = 8,
    val languageTag: String = "en-IN",
    val autoReturnToBubble: Boolean = true
) {
    companion object {
        const val DEFAULT_MODEL = "gemini-helium"
        val AVAILABLE_MODELS = listOf(
            "gemini-helium" to "Gemini Helium (Recommended, fast)",
            "gemini-3.5-flash-lite" to "Gemini 3.5 Flash-Lite (Ultra-fast, lowest cost)",
            "gemini-4-neon" to "Gemini 4 Neon (Strongest reasoning)"
        )
        val AVAILABLE_LANGUAGES = listOf(
            "en-IN" to "English (India)",
            "en-US" to "English (US)",
            "hi-IN" to "Hindi",
            "bn-IN" to "Bengali",
            "ta-IN" to "Tamil",
            "te-IN" to "Telugu",
            "mr-IN" to "Marathi"
        )
    }
}
