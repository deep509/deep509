package com.deep509.voxpilot.core

import java.util.Locale

/**
 * Fast, zero-latency offline command router.
 * Handles clear single-step mobile commands immediately without network or API cost,
 * and returns null for complex/multi-step/conversational requests so Gemini AI plans them.
 */
object OfflineIntentRouter {

    private val WAKE_PREFIX_REGEX = Regex("^(?:(?:hey\\s+vox|voxpilot|vox|please)\\s+)+", RegexOption.IGNORE_CASE)

    private val MULTI_STEP_MARKERS = listOf(
        " and then ", " then ", " after that ", " and search ", " and play ", " and open ",
        " order ", " book ", " reply to ", " read the ", " summarize ", " explain ",
        " find me ", " play the first ", " scroll until ", " check my ",
        " what is on my screen", " what's on my screen"
    )

    private val SETTINGS_TOPICS = listOf(
        "wifi", "wi-fi", "bluetooth", "airplane mode", "flight mode",
        "location", "gps", "hotspot", "mobile data", "dark mode",
        "display settings", "sound settings", "accessibility"
    )

    fun parse(rawInput: String): AgentAction? {
        val normalizedSpace = rawInput.trim().replace(Regex("\\s+"), " ")
        if (normalizedSpace.isBlank()) return null

        val cleanText = normalizedSpace.replace(WAKE_PREFIX_REGEX, "").trim()
        if (cleanText.isBlank()) return null
        val lower = cleanText.lowercase(Locale.ROOT)

        // Complex multi-step requests go straight to Gemini AI planner
        if (MULTI_STEP_MARKERS.any { lower.contains(it) }) return null

        // 1. Flashlight
        if (Regex("(turn on|switch on|enable|start)\\s+(the\\s+)?(flashlight|torch|light)").matches(lower) ||
            lower == "flashlight on" || lower == "torch on"
        ) {
            return AgentAction(ActionType.FLASHLIGHT, valueBool = true)
        }
        if (Regex("(turn off|switch off|disable|stop)\\s+(the\\s+)?(flashlight|torch|light)").matches(lower) ||
            lower == "flashlight off" || lower == "torch off"
        ) {
            return AgentAction(ActionType.FLASHLIGHT, valueBool = false)
        }

        // 2. Volume (anchored so unrelated commands like "play louder music" don't get hijacked)
        Regex("(set\\s+)?(media\\s+|ring\\s+|ringer\\s+|alarm\\s+|notification\\s+)?volume\\s+(to\\s+)?(\\d{1,3})\\s*%?").matchEntire(lower)?.let { m ->
            val stream = m.groupValues[2].trim()
            val pct = m.groupValues[4].toIntOrNull()?.coerceIn(0, 100) ?: 50
            return AgentAction(ActionType.VOLUME_SET, valueInt = pct, extra = stream)
        }
        if (Regex("(mute|silence)(\\s+(the\\s+)?(phone|volume|media|sound|ringer))?").matches(lower)) {
            val stream = if (lower.contains("media")) "media" else "ring"
            return AgentAction(ActionType.VOLUME_MUTE, valueBool = true, extra = stream)
        }
        if (Regex("unmute(\\s+(the\\s+)?(phone|volume|media|sound|ringer))?").matches(lower)) {
            val stream = if (lower.contains("media")) "media" else "ring"
            return AgentAction(ActionType.VOLUME_MUTE, valueBool = false, extra = stream)
        }
        if (Regex("^(?:(?:turn|set|make)\\s+)?(?:up\\s+)?(?:the\\s+)?(?:(?:media|ring|ringer|alarm)\\s+)?(?:volume\\s+up|increase\\s+(?:the\\s+)?volume|turn\\s+up\\s+(?:the\\s+)?volume|raise\\s+(?:the\\s+)?volume|louder)$").matches(lower) ||
            Regex("^(?:increase|raise|turn up)\\s+(?:the\\s+)?(media|ring|ringer|alarm)\\s+volume$").matches(lower)
        ) {
            val stream = if (lower.contains("alarm")) "alarm" else if (lower.contains("ring")) "ring" else "media"
            return AgentAction(ActionType.VOLUME_ADJUST, direction = "up", extra = stream)
        }
        if (Regex("^(?:(?:turn|set|make)\\s+)?(?:down\\s+)?(?:the\\s+)?(?:(?:media|ring|ringer|alarm)\\s+)?(?:volume\\s+down|decrease\\s+(?:the\\s+)?volume|turn\\s+down\\s+(?:the\\s+)?volume|lower\\s+(?:the\\s+)?volume|quieter)$").matches(lower) ||
            Regex("^(?:decrease|lower|turn down)\\s+(?:the\\s+)?(media|ring|ringer|alarm)\\s+volume$").matches(lower)
        ) {
            val stream = if (lower.contains("alarm")) "alarm" else if (lower.contains("ring")) "ring" else "media"
            return AgentAction(ActionType.VOLUME_ADJUST, direction = "down", extra = stream)
        }
        if (Regex("^(?:set\\s+)?(?:max|full|maximum)\\s+volume$").matches(lower)) {
            return AgentAction(ActionType.VOLUME_ADJUST, direction = "max")
        }

        // 3. Brightness (anchored so app/search commands aren't hijacked)
        Regex("(set\\s+)?brightness\\s+(to\\s+)?(\\d{1,3})\\s*%?").matchEntire(lower)?.let { m ->
            val pct = m.groupValues[3].toIntOrNull()?.coerceIn(5, 100) ?: 60
            return AgentAction(ActionType.BRIGHTNESS_SET, valueInt = pct)
        }
        if (Regex("^(?:increase\\s+(?:the\\s+)?brightness|brightness\\s+up|turn\\s+up\\s+(?:the\\s+)?brightness|make\\s+(?:the\\s+)?screen\\s+brighter|brighter)$").matches(lower)) {
            return AgentAction(ActionType.BRIGHTNESS_ADJUST, direction = "up")
        }
        if (Regex("^(?:decrease\\s+(?:the\\s+)?brightness|brightness\\s+down|turn\\s+down\\s+(?:the\\s+)?brightness|dim\\s+(?:the\\s+)?screen|make\\s+(?:the\\s+)?screen\\s+darker|darker)$").matches(lower)) {
            return AgentAction(ActionType.BRIGHTNESS_ADJUST, direction = "down")
        }

        // 4. Do Not Disturb
        if (Regex("(turn on|enable)\\s+(do not disturb|dnd)").matches(lower) || lower == "dnd on") {
            return AgentAction(ActionType.DND_TOGGLE, valueBool = true)
        }
        if (Regex("(turn off|disable)\\s+(do not disturb|dnd)").matches(lower) || lower == "dnd off") {
            return AgentAction(ActionType.DND_TOGGLE, valueBool = false)
        }

        // 5. Battery, Screenshot, Lock
        if (lower.contains("battery") && (lower.contains("level") || lower.contains("status") || lower.contains("percent") || lower.contains("how much") || lower == "battery")) {
            return AgentAction(ActionType.BATTERY_STATUS)
        }
        if (Regex("^(?:take\\s+(?:a\\s+)?|capture\\s+)?(?:screenshot|screen\\s*shot)$").matches(lower)) {
            return AgentAction(ActionType.TAKE_SCREENSHOT)
        }
        if (lower == "lock screen" || lower == "lock phone" || lower == "lock my phone") {
            return AgentAction(ActionType.LOCK_SCREEN)
        }

        // 6. Global Navigation
        if (lower == "go back" || lower == "back") return AgentAction(ActionType.GLOBAL_BACK)
        if (lower == "go home" || lower == "home" || lower == "home screen") return AgentAction(ActionType.GLOBAL_HOME)
        if (lower == "recent apps" || lower == "recents" || lower == "show recent apps") return AgentAction(ActionType.GLOBAL_RECENTS)
        if (lower == "open notifications" || lower == "show notifications" || lower == "notifications") return AgentAction(ActionType.GLOBAL_NOTIFICATIONS)
        if (lower == "quick settings" || lower == "open quick settings" || lower == "pull down settings") return AgentAction(ActionType.GLOBAL_QUICK_SETTINGS)
        if (lower == "split screen") return AgentAction(ActionType.GLOBAL_SPLIT_SCREEN)

        // 7. Screen interaction (scroll, tap, type, enter)
        if (Regex("^scroll\\s+(down|up|left|right)$").matches(lower)) {
            return AgentAction(ActionType.SCROLL, direction = lower.removePrefix("scroll ").trim())
        }
        if (lower == "press enter" || lower == "hit enter" || lower == "submit") {
            return AgentAction(ActionType.PRESS_ENTER)
        }
        Regex("^(tap|click|press|hit)\\s+(on\\s+)?(.+)$").matchEntire(lower)?.let { m ->
            val target = m.groupValues[3].trim()
            if (target.isNotBlank() && target != "enter") {
                return AgentAction(ActionType.CLICK_TEXT, target = target)
            }
        }
        Regex("^type\\s+(.+)$", RegexOption.IGNORE_CASE).matchEntire(cleanText)?.let { m ->
            return AgentAction(ActionType.TYPE_TEXT, text = m.groupValues[1].trim())
        }

        // 8. Communication (Call, SMS, WhatsApp) — checked BEFORE settings topics
        Regex("^(?:call|dial|phone|ring)\\s+(.+)$").matchEntire(lower)?.let { m ->
            val target = m.groupValues[1].trim()
            return AgentAction(
                type = ActionType.CALL_CONTACT,
                target = target,
                needsConfirmation = true,
                confirmationPrompt = "Call $target?"
            )
        }
        Regex("^(?:whatsapp|send whatsapp(?: message)? to)\\s+([\\w\\s+]+?)\\s+(?:saying|message|that|:)\\s*(.+)$", RegexOption.IGNORE_CASE)
            .matchEntire(cleanText)?.let { m ->
                val target = m.groupValues[1].trim()
                val body = m.groupValues[2].trim()
                return AgentAction(
                    type = ActionType.SEND_WHATSAPP,
                    target = target,
                    message = body,
                    needsConfirmation = true,
                    confirmationPrompt = "Send WhatsApp message to $target: \"$body\"?"
                )
            }
        Regex("^(?:send sms|text|message)\\s+([\\w\\s+]+?)\\s+(?:saying|that|:)\\s*(.+)$", RegexOption.IGNORE_CASE)
            .matchEntire(cleanText)?.let { m ->
                val target = m.groupValues[1].trim()
                val body = m.groupValues[2].trim()
                return AgentAction(
                    type = ActionType.SEND_SMS,
                    target = target,
                    message = body,
                    needsConfirmation = true,
                    confirmationPrompt = "Send SMS to $target: \"$body\"?"
                )
            }

        // 9. Alarms & Timers
        Regex("(?:set\\s+(?:an\\s+)?)?alarm\\s+(?:for|at)\\s+(\\d{1,2})(?::(\\d{2}))?\\s*(am|pm|a\\.m\\.|p\\.m\\.)?").matchEntire(lower)?.let { m ->
            var hour = m.groupValues[1].toIntOrNull() ?: 7
            val minute = m.groupValues[2].toIntOrNull() ?: 0
            val ampm = m.groupValues[3]
            if (ampm.startsWith("p") && hour in 1..11) hour += 12
            if (ampm.startsWith("a") && hour == 12) hour = 0
            return AgentAction(ActionType.SET_ALARM, valueInt = hour, extra = minute.toString())
        }
        Regex("(?:set\\s+(?:a\\s+)?)?timer\\s+(?:for\\s+)?(\\d+)\\s*(second|seconds|sec|minute|minutes|min|hour|hours|hr)").matchEntire(lower)?.let { m ->
            val num = m.groupValues[1].toIntOrNull() ?: 1
            val unit = m.groupValues[2]
            val secs = when {
                unit.startsWith("h") -> num * 3600
                unit.startsWith("m") -> num * 60
                else -> num
            }
            return AgentAction(ActionType.SET_TIMER, valueInt = secs)
        }
        if (lower == "show alarms" || lower == "open alarms") return AgentAction(ActionType.SHOW_ALARMS)

        // 10. Media controls
        when (lower) {
            "play", "play music", "resume", "resume music" -> return AgentAction(ActionType.MEDIA_CONTROL, target = "play")
            "pause", "pause music", "stop music" -> return AgentAction(ActionType.MEDIA_CONTROL, target = "pause")
            "next song", "skip song", "next track", "skip" -> return AgentAction(ActionType.MEDIA_CONTROL, target = "next")
            "previous song", "prev song", "previous track" -> return AgentAction(ActionType.MEDIA_CONTROL, target = "previous")
        }

        // 11. YouTube & Google Search & Camera
        Regex("^play\\s+(.+?)\\s+on\\s+youtube$").matchEntire(lower)?.let { m ->
            return AgentAction(ActionType.PLAY_YOUTUBE, text = m.groupValues[1].trim())
        }
        Regex("^(?:search youtube for|youtube search)\\s+(.+)$").matchEntire(lower)?.let { m ->
            return AgentAction(ActionType.PLAY_YOUTUBE, text = m.groupValues[1].trim())
        }
        Regex("^(?:search google for|search for|google|search)\\s+(.+)$").matchEntire(lower)?.let { m ->
            return AgentAction(ActionType.WEB_SEARCH, text = m.groupValues[1].trim())
        }
        if (lower == "open camera" || lower == "take a photo" || lower == "camera") {
            return AgentAction(ActionType.OPEN_CAMERA)
        }
        if (lower == "record video" || lower == "open video camera") {
            return AgentAction(ActionType.OPEN_CAMERA, extra = "video")
        }

        // 12. Settings panels (exact topic, explicit open/show/toggle/turn on/off, never hijacking "open wifi analyzer")
        matchSettingsTopic(lower)?.let { topic ->
            return AgentAction(ActionType.OPEN_SETTINGS_PANEL, target = topic)
        }

        // 13. Universal App Launch ("open <any app name>", "launch <app>", "start <app>")
        Regex("^(?:open|launch|start)\\s+(.+)$").matchEntire(lower)?.let { m ->
            val target = m.groupValues[1].trim()
            if (target == "settings") return AgentAction(ActionType.OPEN_SETTINGS_PANEL, target = "settings")
            if (target == "camera") return AgentAction(ActionType.OPEN_CAMERA)
            if (target.isNotBlank()) {
                return AgentAction(ActionType.OPEN_APP, appName = target)
            }
        }

        return null
    }

    private fun matchSettingsTopic(lower: String): String? {
        for (topic in SETTINGS_TOPICS) {
            val escaped = Regex.escape(topic)
            val settingsRegex = Regex(
                "^(?:(?:open|show|go to|toggle|turn on|turn off|switch on|switch off|enable|disable)\\s+(?:the\\s+)?)?$escaped(?:\\s+(?:settings|panel))?$"
            )
            if (settingsRegex.matches(lower)) {
                return topic
            }
        }
        return null
    }
}
