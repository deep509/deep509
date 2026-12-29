package com.deep509.voxpilot.core

import android.Manifest
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.SystemClock
import android.provider.AlarmClock
import android.provider.ContactsContract
import android.provider.MediaStore
import android.provider.Settings
import android.telephony.SmsManager
import android.view.KeyEvent
import androidx.core.content.ContextCompat
import com.deep509.voxpilot.services.VoxAccessibilityService
import java.net.URLEncoder
import java.util.Locale

/**
 * Executes concrete Android device actions: system toggles, intents,
 * contacts/calls/SMS/WhatsApp, alarms/timers, media, universal app launching,
 * and Accessibility screen interaction.
 */
class DeviceController(
    private val context: Context,
    private val appCatalog: AppCatalog
) {

    private var cachedTorchCameraId: String? = null

    fun execute(action: AgentAction): ActionResult {
        return runCatching {
            when (action.type) {
                ActionType.OPEN_APP -> openApp(action.appName.ifBlank { action.target })
                ActionType.FLASHLIGHT -> setFlashlight(action.valueBool ?: true)
                ActionType.VOLUME_SET -> setVolumePercent(action.valueInt ?: 50, action.extra)
                ActionType.VOLUME_ADJUST -> adjustVolume(action.direction, action.extra)
                ActionType.VOLUME_MUTE -> muteVolume(action.valueBool ?: true, action.extra)
                ActionType.BRIGHTNESS_SET -> setBrightnessPercent(action.valueInt ?: 60)
                ActionType.BRIGHTNESS_ADJUST -> adjustBrightness(action.direction)
                ActionType.DND_TOGGLE -> setDnd(action.valueBool ?: true)
                ActionType.OPEN_SETTINGS_PANEL -> openSettingsPanel(action.target.ifBlank { action.appName })
                ActionType.BATTERY_STATUS -> getBatteryStatus()
                ActionType.TAKE_SCREENSHOT -> runA11y("Took a screenshot", "Screenshot requires Accessibility Service.") {
                    it.takeScreenshotAction()
                }
                ActionType.LOCK_SCREEN -> runA11y("Locked the screen", "Lock screen requires Accessibility Service.") {
                    it.lockScreen()
                }

                ActionType.GLOBAL_BACK -> runA11y("Went back") { it.goBack() }
                ActionType.GLOBAL_HOME -> runA11y("Went home") { it.goHome() }
                ActionType.GLOBAL_RECENTS -> runA11y("Opened recent apps") { it.openRecents() }
                ActionType.GLOBAL_NOTIFICATIONS -> runA11y("Opened notifications") { it.openNotifications() }
                ActionType.GLOBAL_QUICK_SETTINGS -> runA11y("Opened quick settings") { it.openQuickSettings() }
                ActionType.GLOBAL_SPLIT_SCREEN -> runA11y("Toggled split screen") { it.toggleSplitScreen() }

                ActionType.CLICK_NODE -> clickNode(action.nodeIndex)
                ActionType.CLICK_TEXT -> clickText(action.target.ifBlank { action.text })
                ActionType.CLICK_ORDINAL -> clickOrdinal(action.valueInt ?: 1, action.target)
                ActionType.IN_APP_SEARCH -> searchInActiveApp(action.text.ifBlank { action.target })
                ActionType.READ_SCREEN -> readScreen()
                ActionType.TAP_COORDS -> tapCoords(action.x, action.y)
                ActionType.TYPE_TEXT -> typeText(action.text, action.nodeIndex)
                ActionType.SCROLL -> scroll(action.direction.ifBlank { "down" })
                ActionType.PRESS_ENTER -> runA11y("Pressed enter") { it.pressEnter() }

                ActionType.CALL_CONTACT -> callContact(action.target)
                ActionType.SEND_SMS -> sendSms(action.target, action.message.ifBlank { action.text })
                ActionType.SEND_WHATSAPP -> openWhatsApp(action.target, action.message.ifBlank { action.text })

                ActionType.SET_ALARM -> setAlarm(action.valueInt, action.extra, action.text)
                ActionType.SET_TIMER -> setTimer(action.valueInt ?: 60, action.text)
                ActionType.SHOW_ALARMS -> showAlarms()
                ActionType.MEDIA_CONTROL -> mediaControl(action.target.ifBlank { action.direction })
                ActionType.PLAY_YOUTUBE -> searchYouTube(action.text.ifBlank { action.target })
                ActionType.WEB_SEARCH -> webSearch(action.text.ifBlank { action.target })
                ActionType.OPEN_URL -> openUrl(action.target.ifBlank { action.text })
                ActionType.OPEN_CAMERA -> openCamera(action.extra)
                ActionType.CREATE_NOTE -> createNote(action.text.ifBlank { action.message })

                ActionType.WAIT -> ActionResult(true, "Waiting for screen...", "", shouldContinueAgentLoop = true)
                ActionType.DONE -> ActionResult(true, action.message.ifBlank { "Done!" })
                ActionType.SPEAK_ONLY -> ActionResult(true, action.message.ifBlank { action.text })
                ActionType.ASK_CLARIFY -> ActionResult(true, action.message.ifBlank { "Could you clarify?" })
            }
        }.getOrElse { err ->
            ActionResult(false, "Failed: ${err.message ?: err.javaClass.simpleName}", "Sorry, I couldn't complete that.")
        }
    }

    private fun openApp(query: String): ActionResult {
        val clean = query.trim()
        if (clean.isBlank()) return ActionResult(false, "No app name specified.")

        val match = appCatalog.find(clean)
        if (match == null) {
            return ActionResult(
                false,
                "Couldn't find an installed app matching \"$clean\".",
                "I couldn't find $clean on this phone."
            )
        }
        val launchIntent = context.packageManager.getLaunchIntentForPackage(match.packageName)
            ?: return ActionResult(false, "${match.label} cannot be launched directly.")
        launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(launchIntent)
        return ActionResult(true, "Opened ${match.label}", "Opening ${match.label}", shouldContinueAgentLoop = true)
    }

    private fun setFlashlight(on: Boolean): ActionResult {
        val cm = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
        val cameraId = cachedTorchCameraId ?: cm.cameraIdList.firstOrNull { id ->
            val chars = cm.getCameraCharacteristics(id)
            chars.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true &&
                chars.get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK
        }?.also { cachedTorchCameraId = it }
            ?: return ActionResult(false, "No rear flashlight found on this device.")
        cm.setTorchMode(cameraId, on)
        val state = if (on) "on" else "off"
        return ActionResult(true, "Flashlight turned $state", "Flashlight is $state.")
    }

    private fun resolveStream(extra: String): Pair<Int, String> {
        return when (extra.lowercase(Locale.ROOT)) {
            "ring", "ringer", "call", "calls" -> AudioManager.STREAM_RING to "ring"
            "alarm", "alarms" -> AudioManager.STREAM_ALARM to "alarm"
            "notification", "notifications" -> AudioManager.STREAM_NOTIFICATION to "notification"
            else -> AudioManager.STREAM_MUSIC to "media"
        }
    }

    private fun setVolumePercent(percent: Int, extra: String): ActionResult {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val (stream, label) = resolveStream(extra)
        val clamped = percent.coerceIn(0, 100)
        val max = am.getStreamMaxVolume(stream)
        val target = ((clamped / 100f) * max).toInt().coerceIn(0, max)
        am.setStreamVolume(stream, target, AudioManager.FLAG_SHOW_UI)
        return ActionResult(true, "Set $label volume to $clamped%", "$label volume set to $clamped percent.")
    }

    private fun adjustVolume(direction: String, extra: String): ActionResult {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val (stream, label) = resolveStream(extra)
        val up = direction.lowercase(Locale.ROOT) in listOf("up", "higher", "increase", "louder", "max", "raise")
        val isExtreme = direction.lowercase(Locale.ROOT) in listOf("max", "min")
        if (isExtreme) {
            val target = if (up) am.getStreamMaxVolume(stream) else 0
            am.setStreamVolume(stream, target, AudioManager.FLAG_SHOW_UI)
            val word = if (up) "maximum" else "minimum"
            return ActionResult(true, "Set $label volume to $word", "$label volume at $word.")
        }
        val dir = if (up) AudioManager.ADJUST_RAISE else AudioManager.ADJUST_LOWER
        repeat(2) {
            am.adjustStreamVolume(stream, dir, AudioManager.FLAG_SHOW_UI)
        }
        val word = if (up) "up" else "down"
        return ActionResult(true, "Turned $label volume $word", "Turned $label volume $word.")
    }

    private fun muteVolume(mute: Boolean, extra: String): ActionResult {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val (stream, label) = resolveStream(extra)
        val flag = if (mute) AudioManager.ADJUST_MUTE else AudioManager.ADJUST_UNMUTE
        am.adjustStreamVolume(stream, flag, AudioManager.FLAG_SHOW_UI)
        val msg = if (mute) "Muted $label volume" else "Unmuted $label volume"
        return ActionResult(true, msg, msg)
    }

    private fun setBrightnessPercent(percent: Int): ActionResult {
        if (!Settings.System.canWrite(context)) {
            val intent = Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS).apply {
                data = Uri.parse("package:${context.packageName}")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            return ActionResult(
                false,
                "Grant 'Modify system settings' permission to adjust brightness directly.",
                "Please allow modify system settings so I can control brightness."
            )
        }
        val clamped = percent.coerceIn(5, 100)
        val value = ((clamped / 100f) * 255).toInt().coerceIn(5, 255)
        Settings.System.putInt(
            context.contentResolver,
            Settings.System.SCREEN_BRIGHTNESS_MODE,
            Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL
        )
        Settings.System.putInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS, value)
        return ActionResult(true, "Set brightness to $clamped%", "Brightness set to $clamped percent.")
    }

    private fun adjustBrightness(direction: String): ActionResult {
        if (!Settings.System.canWrite(context)) {
            return setBrightnessPercent(60)
        }
        val current = Settings.System.getInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS, 128)
        val delta = if (direction.lowercase(Locale.ROOT) in listOf("up", "increase", "brighter", "higher")) 55 else -55
        val next = (current + delta).coerceIn(10, 255)
        val pct = ((next / 255f) * 100).toInt()
        return setBrightnessPercent(pct)
    }

    private fun setDnd(on: Boolean): ActionResult {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (!nm.isNotificationPolicyAccessGranted) {
            val intent = Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            return ActionResult(
                false,
                "Grant Do Not Disturb access to toggle it by voice.",
                "Please grant Do Not Disturb access in settings."
            )
        }
        nm.setInterruptionFilter(
            if (on) NotificationManager.INTERRUPTION_FILTER_PRIORITY
            else NotificationManager.INTERRUPTION_FILTER_ALL
        )
        val msg = if (on) "Do Not Disturb turned on" else "Do Not Disturb turned off"
        return ActionResult(true, msg, msg)
    }

    private fun openSettingsPanel(target: String): ActionResult {
        val t = target.lowercase(Locale.ROOT)
        val action = when {
            "wifi" in t || "wi-fi" in t || "internet" in t -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) Settings.Panel.ACTION_INTERNET_CONNECTIVITY
                else Settings.ACTION_WIFI_SETTINGS
            }
            "bluetooth" in t || "bt" in t -> Settings.ACTION_BLUETOOTH_SETTINGS
            "airplane" in t || "flight" in t -> Settings.ACTION_AIRPLANE_MODE_SETTINGS
            "location" in t || "gps" in t -> Settings.ACTION_LOCATION_SOURCE_SETTINGS
            "display" in t || "brightness" in t || "dark" in t -> Settings.ACTION_DISPLAY_SETTINGS
            "battery" in t || "power" in t -> Intent.ACTION_POWER_USAGE_SUMMARY
            "sound" in t || "volume" in t -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) Settings.Panel.ACTION_VOLUME
                else Settings.ACTION_SOUND_SETTINGS
            }
            "hotspot" in t || "tether" in t || "mobile data" in t -> Settings.ACTION_WIRELESS_SETTINGS
            "accessibility" in t -> Settings.ACTION_ACCESSIBILITY_SETTINGS
            "notification" in t -> Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS
            else -> Settings.ACTION_SETTINGS
        }
        val intent = Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
        val pretty = target.ifBlank { "Settings" }.replaceFirstChar { it.titlecase(Locale.ROOT) }
        return ActionResult(true, "Opened $pretty settings", "Opened $pretty settings.", shouldContinueAgentLoop = true)
    }

    private fun getBatteryStatus(): ActionResult {
        val bm = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = bm?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = bm?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val status = bm?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
            status == BatteryManager.BATTERY_STATUS_FULL
        val pct = if (level >= 0 && scale > 0) (level * 100) / scale else -1
        val summary = if (pct >= 0) {
            "Battery is at $pct%${if (charging) " and charging" else ""}."
        } else {
            "Unable to read battery percentage."
        }
        return ActionResult(pct >= 0, summary, summary)
    }

    private fun clickNode(index: Int?): ActionResult {
        val svc = VoxAccessibilityService.instance
            ?: return ActionResult(false, "Accessibility Service is not enabled.")
        if (index == null) return ActionResult(false, "Missing screen element index.")
        val ok = svc.clickNodeByIndex(index)
        return ActionResult(
            ok = ok,
            summary = if (ok) "Tapped element [$index]" else "Couldn't tap element [$index]",
            speakable = if (ok) "Tapped." else "Couldn't tap that item.",
            shouldContinueAgentLoop = ok
        )
    }

    private fun clickText(label: String): ActionResult {
        val svc = VoxAccessibilityService.instance
            ?: return ActionResult(false, "Accessibility Service is not enabled.")
        val matched = svc.clickNodeByText(label)
        return if (matched != null) {
            ActionResult(true, "Selected \"$matched\"", "Selected $matched.", shouldContinueAgentLoop = true)
        } else {
            ActionResult(false, "Couldn't find \"$label\" on screen.", "I couldn't see $label on the screen.")
        }
    }

    private fun clickOrdinal(ordinal: Int, categoryHint: String): ActionResult {
        val svc = VoxAccessibilityService.instance
            ?: return ActionResult(false, "Accessibility Service is not enabled. Enable it in Setup to control inside apps.")
        val matched = svc.clickOrdinal(ordinal, categoryHint)
        val desc = categoryHint.ifBlank { "item" }
        val ordText = if (ordinal == -1) "last" else "#$ordinal"
        return if (matched != null) {
            ActionResult(
                true,
                "Selected $ordText $desc: \"$matched\"",
                "Selected ${matched.take(45)}.",
                shouldContinueAgentLoop = true
            )
        } else {
            ActionResult(false, "Couldn't find $ordText $desc on screen.", "I couldn't find that $desc on this screen.")
        }
    }

    private fun searchInActiveApp(query: String): ActionResult {
        val svc = VoxAccessibilityService.instance
            ?: return ActionResult(false, "Accessibility Service is not enabled. Enable it in Setup to search inside apps.")
        val ok = svc.searchInActiveApp(query)
        return if (ok) {
            ActionResult(true, "Searched in app for \"$query\"", "Searching for $query.", shouldContinueAgentLoop = true)
        } else {
            ActionResult(false, "Couldn't find a search box in this app.", "I couldn't find a search box here.")
        }
    }

    private fun readScreen(): ActionResult {
        val svc = VoxAccessibilityService.instance
            ?: return ActionResult(false, "Accessibility Service is not enabled.")
        val summary = svc.readScreenSummary()
        return ActionResult(true, summary, summary)
    }

    private fun tapCoords(x: Int?, y: Int?): ActionResult {
        val svc = VoxAccessibilityService.instance
            ?: return ActionResult(false, "Accessibility Service is not enabled.")
        if (x == null || y == null) return ActionResult(false, "Missing tap coordinates.")
        val ok = svc.tapCoordinates(x.toFloat(), y.toFloat())
        return ActionResult(ok, if (ok) "Tapped ($x, $y)" else "Tap failed", "", shouldContinueAgentLoop = ok)
    }

    private fun typeText(text: String, nodeIndex: Int?): ActionResult {
        val svc = VoxAccessibilityService.instance
            ?: return ActionResult(false, "Accessibility Service is not enabled.")
        val ok = svc.typeText(text, nodeIndex)
        return if (ok) {
            ActionResult(true, "Typed \"$text\"", "Typed it.", shouldContinueAgentLoop = true)
        } else {
            ActionResult(false, "No editable text field found on screen.", "I couldn't find a text box to type into.")
        }
    }

    private fun scroll(direction: String): ActionResult {
        val svc = VoxAccessibilityService.instance
            ?: return ActionResult(false, "Accessibility Service is not enabled.")
        val ok = svc.scroll(direction)
        return ActionResult(
            ok,
            if (ok) "Scrolled $direction" else "Could not scroll $direction",
            if (ok) "Scrolled $direction." else "Couldn't scroll.",
            shouldContinueAgentLoop = ok
        )
    }

    private fun callContact(target: String): ActionResult {
        val clean = target.trim()
        if (clean.isBlank()) return ActionResult(false, "No contact or phone number specified.")
        val resolved = resolveContactNumber(clean)
        val phone = resolved?.first ?: clean.filter { it.isDigit() || it == '+' }
        val displayName = resolved?.second ?: clean

        if (phone.isBlank()) {
            return ActionResult(false, "Couldn't find phone number for \"$clean\".", "I couldn't find a number for $clean.")
        }

        val hasCallPerm = ContextCompat.checkSelfPermission(context, Manifest.permission.CALL_PHONE) ==
            PackageManager.PERMISSION_GRANTED
        val intentAction = if (hasCallPerm) Intent.ACTION_CALL else Intent.ACTION_DIAL
        val intent = Intent(intentAction, Uri.fromParts("tel", phone, null)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
        val verb = if (hasCallPerm) "Calling" else "Opening dialer for"
        return ActionResult(true, "$verb $displayName", "$verb $displayName.")
    }

    private fun sendSms(target: String, message: String): ActionResult {
        val resolved = resolveContactNumber(target)
        val phone = resolved?.first ?: target.filter { it.isDigit() || it == '+' }
        val displayName = resolved?.second ?: target
        if (phone.isBlank()) {
            return ActionResult(false, "Couldn't find phone number for \"$target\".", "I couldn't find a number for $target.")
        }

        val hasSmsPerm = ContextCompat.checkSelfPermission(context, Manifest.permission.SEND_SMS) ==
            PackageManager.PERMISSION_GRANTED
        return if (hasSmsPerm && message.isNotBlank()) {
            val smsManager = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                context.getSystemService(SmsManager::class.java)
            } else {
                @Suppress("DEPRECATION")
                SmsManager.getDefault()
            }
            val parts = smsManager.divideMessage(message)
            if (parts.size > 1) {
                smsManager.sendMultipartTextMessage(phone, null, parts, null, null)
            } else {
                smsManager.sendTextMessage(phone, null, message, null, null)
            }
            ActionResult(true, "Sent SMS to $displayName: \"$message\"", "Message sent to $displayName.")
        } else {
            val intent = Intent(Intent.ACTION_SENDTO, Uri.fromParts("smsto", phone, null)).apply {
                putExtra("sms_body", message)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            ActionResult(true, "Opened SMS draft to $displayName", "Opened message draft for $displayName.")
        }
    }

    private fun openWhatsApp(target: String, message: String): ActionResult {
        val resolved = resolveContactNumber(target)
        val rawNumber = resolved?.first ?: target
        val hasPlus = rawNumber.trim().startsWith("+")
        val digits = rawNumber.filter { it.isDigit() }
        val displayName = resolved?.second ?: target
        val encodedMsg = URLEncoder.encode(message, "UTF-8")

        val uri = if (digits.length >= 7) {
            val isIndiaLocale = defaultCountryCode().equals("91")
            val normalizedPhone = if (!hasPlus && digits.length == 10 && isIndiaLocale) {
                "91$digits"
            } else {
                digits
            }
            Uri.parse("https://api.whatsapp.com/send?phone=$normalizedPhone&text=$encodedMsg")
        } else {
            Uri.parse("https://api.whatsapp.com/send?text=$encodedMsg")
        }

        val intent = Intent(Intent.ACTION_VIEW, uri).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val waPkg = listOf("com.whatsapp", "com.whatsapp.w4b").firstOrNull { pkg ->
            runCatching { context.packageManager.getPackageInfo(pkg, 0) }.isSuccess
        }
        if (waPkg != null) intent.setPackage(waPkg)
        context.startActivity(intent)
        return ActionResult(
            true,
            "Opened WhatsApp chat for $displayName",
            "Opened WhatsApp for $displayName.",
            shouldContinueAgentLoop = message.isNotBlank() && digits.length >= 7
        )
    }

    private fun defaultCountryCode(): String {
        val app = context.applicationContext as? com.deep509.voxpilot.VoxPilotApp
        val langTag = app?.preferencesStore?.settings?.value?.languageTag.orEmpty()
        return if (langTag.endsWith("-IN", ignoreCase = true) ||
            Locale.getDefault().country.equals("IN", ignoreCase = true)
        ) {
            "91"
        } else {
            ""
        }
    }

    private fun setAlarm(hour: Int?, minuteExtra: String, label: String): ActionResult {
        val h = (hour ?: 7).coerceIn(0, 23)
        val m = minuteExtra.toIntOrNull()?.coerceIn(0, 59) ?: 0
        val intent = Intent(AlarmClock.ACTION_SET_ALARM).apply {
            putExtra(AlarmClock.EXTRA_HOUR, h)
            putExtra(AlarmClock.EXTRA_MINUTES, m)
            putExtra(AlarmClock.EXTRA_MESSAGE, label.ifBlank { "VoxPilot Alarm" })
            putExtra(AlarmClock.EXTRA_SKIP_UI, true)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
        val timeText = String.format(Locale.US, "%02d:%02d", h, m)
        return ActionResult(true, "Alarm set for $timeText", "Alarm set for $timeText.")
    }

    private fun setTimer(seconds: Int, label: String): ActionResult {
        val clamped = seconds.coerceAtLeast(1)
        val intent = Intent(AlarmClock.ACTION_SET_TIMER).apply {
            putExtra(AlarmClock.EXTRA_LENGTH, clamped)
            putExtra(AlarmClock.EXTRA_MESSAGE, label.ifBlank { "VoxPilot Timer" })
            putExtra(AlarmClock.EXTRA_SKIP_UI, true)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
        val pretty = when {
            clamped >= 3600 -> "${clamped / 3600} hour ${(clamped % 3600) / 60} min"
            clamped >= 60 -> "${clamped / 60} min${if (clamped % 60 > 0) " ${clamped % 60} sec" else ""}"
            else -> "$clamped seconds"
        }
        return ActionResult(true, "Timer set for $pretty", "Timer set for $pretty.")
    }

    private fun showAlarms(): ActionResult {
        val intent = Intent(AlarmClock.ACTION_SHOW_ALARMS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
        return ActionResult(true, "Opened alarms", "Here are your alarms.")
    }

    private fun mediaControl(cmd: String): ActionResult {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val keyCode = when (cmd.lowercase(Locale.ROOT)) {
            "play" -> KeyEvent.KEYCODE_MEDIA_PLAY
            "pause" -> KeyEvent.KEYCODE_MEDIA_PAUSE
            "stop" -> KeyEvent.KEYCODE_MEDIA_STOP
            "next", "skip", "forward" -> KeyEvent.KEYCODE_MEDIA_NEXT
            "previous", "prev", "back" -> KeyEvent.KEYCODE_MEDIA_PREVIOUS
            else -> KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE
        }
        val now = SystemClock.uptimeMillis()
        am.dispatchMediaKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0))
        am.dispatchMediaKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_UP, keyCode, 0))
        return ActionResult(true, "Media: $cmd", "Done.")
    }

    private fun searchYouTube(query: String): ActionResult {
        val encoded = URLEncoder.encode(query, "UTF-8")
        val intent = Intent(
            Intent.ACTION_VIEW,
            Uri.parse("https://www.youtube.com/results?search_query=$encoded")
        ).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            val ytInstalled = runCatching {
                context.packageManager.getPackageInfo("com.google.android.youtube", 0)
            }.isSuccess
            if (ytInstalled) setPackage("com.google.android.youtube")
        }
        context.startActivity(intent)
        return ActionResult(
            true,
            "Searching YouTube for \"$query\"",
            "Searching YouTube for $query.",
            shouldContinueAgentLoop = true
        )
    }

    private fun webSearch(query: String): ActionResult {
        val encoded = URLEncoder.encode(query, "UTF-8")
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/search?q=$encoded")).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
        return ActionResult(true, "Searching Google for \"$query\"", "Searching for $query.")
    }

    private fun openUrl(rawUrl: String): ActionResult {
        val normalized = if (rawUrl.startsWith("http://") || rawUrl.startsWith("https://")) {
            rawUrl
        } else {
            "https://$rawUrl"
        }
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(normalized)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
        return ActionResult(true, "Opened $normalized", "Opening website.")
    }

    private fun openCamera(mode: String): ActionResult {
        val action = if (mode.lowercase(Locale.ROOT).contains("video")) {
            MediaStore.ACTION_VIDEO_CAPTURE
        } else {
            MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA
        }
        val intent = Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
        return ActionResult(true, "Opened camera", "Opening camera.")
    }

    private fun createNote(body: String): ActionResult {
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, body)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(Intent.createChooser(intent, "Save note with").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        return ActionResult(true, "Created note draft", "Choose an app to save your note.")
    }

    private fun runA11y(
        successMsg: String,
        missingMsg: String = "Enable VoxPilot Accessibility Service in Permissions first.",
        block: (VoxAccessibilityService) -> Boolean
    ): ActionResult {
        val svc = VoxAccessibilityService.instance
            ?: return ActionResult(false, missingMsg, missingMsg)
        val ok = block(svc)
        return ActionResult(
            ok = ok,
            summary = if (ok) successMsg else "Action couldn't be performed on this screen.",
            speakable = if (ok) successMsg else "I couldn't do that right now.",
            shouldContinueAgentLoop = ok
        )
    }

    private fun resolveContactNumber(nameOrNumber: String): Pair<String, String>? {
        val digits = nameOrNumber.filter { it.isDigit() || it == '+' }
        if (digits.length >= 6 && nameOrNumber.count { it.isLetter() } == 0) {
            return digits to nameOrNumber
        }
        val hasPerm = ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS) ==
            PackageManager.PERMISSION_GRANTED
        if (!hasPerm) return null

        val uri = ContactsContract.CommonDataKinds.Phone.CONTENT_URI
        val projection = arrayOf(
            ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
            ContactsContract.CommonDataKinds.Phone.NUMBER
        )
        val queryLower = nameOrNumber.trim().lowercase(Locale.ROOT)
        context.contentResolver.query(uri, projection, null, null, null)?.use { cursor ->
            var partialMatch: Pair<String, String>? = null
            while (cursor.moveToNext()) {
                val name = cursor.getString(0)?.trim().orEmpty()
                val num = cursor.getString(1)?.trim().orEmpty()
                if (name.isBlank() || num.isBlank()) continue
                val nLow = name.lowercase(Locale.ROOT)
                if (nLow == queryLower) return num to name
                val nameMatchesQuery = queryLower.length >= 2 && nLow.contains(queryLower)
                val queryContainsName = nLow.length >= 3 && queryLower.length >= nLow.length + 1 &&
                    Regex("\\b${Regex.escape(nLow)}\\b").containsMatchIn(queryLower)
                if (partialMatch == null && (nameMatchesQuery || queryContainsName)) {
                    partialMatch = num to name
                }
            }
            return partialMatch
        }
        return null
    }
}
