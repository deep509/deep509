package com.deep509.voxpilot.core

import java.util.Locale

/**
 * Fast, zero-latency offline command router.
 * Combines PR #1 prefix & keyword-hijack fixes with v1.1.0 smart in-app control:
 * ordinal video/option selection, YouTube/universal shortcuts, in-app search, and read-screen.
 */
object OfflineIntentRouter {

    private val MULTI_STEP_MARKERS = listOf(
        " and then ", " then ", " after that ", " order ", " book ",
        " reply to ", " summarize ", " explain ", " find me ", " scroll until ",
        " check my ", " and search "
    )

    private val ORDINAL_WORD_PATTERN =
        "(first|1st|second|2nd|third|3rd|fourth|4th|fifth|5th|sixth|6th|last|top|this|\\d+(?:st|nd|rd|th)?)"
    private val ITEM_TYPE_PATTERN =
        "(video|videos|short|shorts|reel|reels|result|results|option|options|item|items|post|posts|chat|chats|song|songs|card|button|link|one)"

    private fun stripPrefixes(input: String): String {
        return input.trim()
            .replace(Regex("^(?:hey\\s+vox|voxpilot|vox|please|can\\s+you)\\s+", RegexOption.IGNORE_CASE), "")
            .replace(Regex("^(?:hey\\s+vox|voxpilot|vox|please|can\\s+you)\\s+", RegexOption.IGNORE_CASE), "")
            .trim()
    }

    fun parse(rawInput: String): AgentAction? {
        val original = stripPrefixes(rawInput.trim().replace(Regex("\\s+"), " "))
        if (original.isBlank()) return null
        val lower = original.lowercase(Locale.ROOT)

        // Complex multi-step requests go straight to Gemini AI planner
        if (MULTI_STEP_MARKERS.any { lower.contains(it) }) return null

        // 0. Screen reading
        if (lower in listOf("read screen", "read the screen", "what is on my screen", "what's on my screen", "whats on my screen", "describe screen")) {
            return AgentAction(ActionType.READ_SCREEN)
        }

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

        // 2. Volume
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
        if (Regex("^(?:(?:turn up|increase|raise)\\s+(?:the\\s+)?(?:media\\s+|ring\\s+|alarm\\s+)?volume|(?:media\\s+|ring\\s+|alarm\\s+)?volume\\s+up|louder)$").matches(lower)) {
            val stream = if (lower.contains("alarm")) "alarm" else if (lower.contains("ring")) "ring" else "media"
            return AgentAction(ActionType.VOLUME_ADJUST, direction = "up", extra = stream)
        }
        if (Regex("^(?:(?:turn down|decrease|lower)\\s+(?:the\\s+)?(?:media\\s+|ring\\s+|alarm\\s+)?volume|(?:media\\s+|ring\\s+|alarm\\s+)?volume\\s+down|quieter)$").matches(lower)) {
            val stream = if (lower.contains("alarm")) "alarm" else if (lower.contains("ring")) "ring" else "media"
            return AgentAction(ActionType.VOLUME_ADJUST, direction = "down", extra = stream)
        }
        if (lower in listOf("max volume", "full volume", "maximum volume", "set max volume")) {
            return AgentAction(ActionType.VOLUME_ADJUST, direction = "max")
        }

        // 3. Brightness
        Regex("(set\\s+)?brightness\\s+(to\\s+)?(\\d{1,3})\\s*%?").matchEntire(lower)?.let { m ->
            val pct = m.groupValues[3].toIntOrNull()?.coerceIn(5, 100) ?: 60
            return AgentAction(ActionType.BRIGHTNESS_SET, valueInt = pct)
        }
        if (Regex("^(?:increase brightness|brightness up|brighter|turn up brightness)$").matches(lower)) {
            return AgentAction(ActionType.BRIGHTNESS_ADJUST, direction = "up")
        }
        if (Regex("^(?:decrease brightness|brightness down|dim screen|darker|turn down brightness)$").matches(lower)) {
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
        if (lower in listOf("screenshot", "screen shot", "take screenshot", "take a screenshot", "capture screen")) {
            return AgentAction(ActionType.TAKE_SCREENSHOT)
        }
        if (lower in listOf("lock screen", "lock phone", "lock my phone")) {
            return AgentAction(ActionType.LOCK_SCREEN)
        }

        // 6. Global Navigation
        when (lower) {
            "go back", "back" -> return AgentAction(ActionType.GLOBAL_BACK)
            "go home", "home", "home screen" -> return AgentAction(ActionType.GLOBAL_HOME)
            "recent apps", "recents", "show recent apps" -> return AgentAction(ActionType.GLOBAL_RECENTS)
            "open notifications", "show notifications", "notifications" -> return AgentAction(ActionType.GLOBAL_NOTIFICATIONS)
            "quick settings", "open quick settings", "pull down settings" -> return AgentAction(ActionType.GLOBAL_QUICK_SETTINGS)
            "split screen" -> return AgentAction(ActionType.GLOBAL_SPLIT_SCREEN)
        }

        // 7. Settings panels (anchored so "open wifi analyzer" launches the app instead!)
        val settingsTopics = listOf("wifi", "wi-fi", "bluetooth", "airplane mode", "flight mode", "location", "gps", "hotspot", "mobile data", "dark mode", "display", "sound", "accessibility")
        Regex("^(?:open|show|go to|toggle|turn on|turn off|enable|disable)?\\s*(?:the\\s+)?(${settingsTopics.joinToString("|")})(?:\\s+settings|\\s+panel)?$").matchEntire(lower)?.let { m ->
            return AgentAction(ActionType.OPEN_SETTINGS_PANEL, target = m.groupValues[1].trim())
        }

        // 8. Smart ordinal selection inside ANY app ("select the video", "select second video", "choose option 3")
        Regex("^(?:select|choose|pick|tap|click|press|open|play)\\s+(?:on\\s+)?(?:the\\s+)?$ORDINAL_WORD_PATTERN\\s+$ITEM_TYPE_PATTERN$").matchEntire(lower)?.let { m ->
            val ord = ScreenTreeFormatter.parseOrdinal(m.groupValues[1]) ?: 1
            val hint = m.groupValues[2]
            return AgentAction(ActionType.CLICK_ORDINAL, valueInt = ord, target = hint)
        }
        Regex("^(?:select|choose|pick|tap|click|open)\\s+(?:the\\s+)?$ITEM_TYPE_PATTERN\\s+(?:number\\s+)?(\\d+)$").matchEntire(lower)?.let { m ->
            val hint = m.groupValues[1]
            val num = m.groupValues[2].toIntOrNull() ?: 1
            return AgentAction(ActionType.CLICK_ORDINAL, valueInt = num, target = hint)
        }
        Regex("^(?:select|choose|pick|play|open)\\s+(?:the|this)\\s+$ITEM_TYPE_PATTERN$").matchEntire(lower)?.let { m ->
            return AgentAction(ActionType.CLICK_ORDINAL, valueInt = 1, target = m.groupValues[1])
        }

        // 9. Common YouTube & universal in-app button shortcuts
        when (lower) {
            "skip ad", "skip the ad", "skip ads" -> return AgentAction(ActionType.CLICK_TEXT, target = "skip")
            "subscribe", "hit subscribe" -> return AgentAction(ActionType.CLICK_TEXT, target = "subscribe")
            "like", "like video", "like this video" -> return AgentAction(ActionType.CLICK_TEXT, target = "like")
            "dislike", "dislike video" -> return AgentAction(ActionType.CLICK_TEXT, target = "dislike")
            "comments", "open comments", "show comments" -> return AgentAction(ActionType.CLICK_TEXT, target = "comments")
            "fullscreen", "full screen", "enter full screen" -> return AgentAction(ActionType.CLICK_TEXT, target = "full screen")
            "share", "share this", "share video" -> return AgentAction(ActionType.CLICK_TEXT, target = "share")
        }

        // 10. Scroll, press enter, tap/select/choose by text, type text
        if (Regex("^scroll\\s+(down|up|left|right)$").matches(lower)) {
            return AgentAction(ActionType.SCROLL, direction = lower.removePrefix("scroll ").trim())
        }
        if (lower in listOf("press enter", "hit enter", "submit")) {
            return AgentAction(ActionType.PRESS_ENTER)
        }
        Regex("^(?:tap|click|press|hit|select|choose|pick)\\s+(?:on\\s+)?(?:the\\s+)?(.+?)(?:\\s+(?:button|option|tab|icon))?$").matchEntire(lower)?.let { m ->
            val target = m.groupValues[1].trim()
            if (target.isNotBlank() && target != "enter") {
                return AgentAction(ActionType.CLICK_TEXT, target = target)
            }
        }
        Regex("^type\\s+(.+)$", RegexOption.IGNORE_CASE).matchEntire(original)?.let { m ->
            return AgentAction(ActionType.TYPE_TEXT, text = m.groupValues[1].trim())
        }

        // 11. Communication (Call, SMS, WhatsApp)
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
            .matchEntire(original)?.let { m ->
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
            .matchEntire(original)?.let { m ->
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

        // 12. Alarms & Timers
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
        if (lower in listOf("show alarms", "open alarms")) return AgentAction(ActionType.SHOW_ALARMS)

        // 13. Media controls
        when (lower) {
            "play", "play music", "resume", "resume music" -> return AgentAction(ActionType.MEDIA_CONTROL, target = "play")
            "pause", "pause music", "stop music" -> return AgentAction(ActionType.MEDIA_CONTROL, target = "pause")
            "next song", "skip song", "next track", "skip" -> return AgentAction(ActionType.MEDIA_CONTROL, target = "next")
            "previous song", "prev song", "previous track" -> return AgentAction(ActionType.MEDIA_CONTROL, target = "previous")
        }

        // 14. YouTube search, in-app search, Google search & Camera
        Regex("^play\\s+(.+?)\\s+on\\s+youtube$").matchEntire(lower)?.let { m ->
            return AgentAction(ActionType.PLAY_YOUTUBE, text = m.groupValues[1].trim())
        }
        Regex("^(?:search youtube for|youtube search)\\s+(.+)$").matchEntire(lower)?.let { m ->
            return AgentAction(ActionType.PLAY_YOUTUBE, text = m.groupValues[1].trim())
        }
        Regex("^(?:search google for|google)\\s+(.+)$").matchEntire(lower)?.let { m ->
            return AgentAction(ActionType.WEB_SEARCH, text = m.groupValues[1].trim())
        }
        Regex("^(?:search inside app for|search here for|search for)\\s+(.+)$").matchEntire(lower)?.let { m ->
            return AgentAction(ActionType.IN_APP_SEARCH, text = m.groupValues[1].trim())
        }
        Regex("^search\\s+(.+)$").matchEntire(lower)?.let { m ->
            return AgentAction(ActionType.WEB_SEARCH, text = m.groupValues[1].trim())
        }
        if (lower in listOf("open camera", "take a photo", "camera")) {
            return AgentAction(ActionType.OPEN_CAMERA)
        }
        if (lower in listOf("record video", "open video camera")) {
            return AgentAction(ActionType.OPEN_CAMERA, extra = "video")
        }

        // 15. Universal App Launch ("open <any app name>", "launch <app>", "start <app>")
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
}
