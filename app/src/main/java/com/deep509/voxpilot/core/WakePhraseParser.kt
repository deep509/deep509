package com.deep509.voxpilot.core

import java.util.Locale

/**
 * Result of parsing an utterance heard by the hands-free wake-word service.
 */
sealed class WakeParseResult {
    /** Utterance did not contain a wake phrase (ignore silently). */
    data object NoMatch : WakeParseResult()

    /** Utterance was only the wake phrase (e.g. "Hey Vox") — await next command. */
    data object WakeOnly : WakeParseResult()

    /** Wake phrase followed by a command (e.g. "Hey Vox turn on flashlight"). */
    data class Command(val command: String) : WakeParseResult()
}

/**
 * Pure Kotlin parser for hands-free "Hey Vox" / "VoxPilot" trigger utterances.
 */
object WakePhraseParser {

    private val WAKE_PHRASES = listOf(
        "hey vox pilot",
        "hey voxpilot",
        "ok vox pilot",
        "okay vox pilot",
        "ok voxpilot",
        "okay voxpilot",
        "hi vox pilot",
        "hi voxpilot",
        "hey vox",
        "ok vox",
        "okay vox",
        "hi vox",
        "vox pilot",
        "voxpilot"
    )

    // Matches wake phrase anywhere near the start (allowing minor filler words like "uh" or punctuation)
    private val WAKE_REGEX = Regex(
        pattern = """^(?:uh\s+|um\s+)?(?:${WAKE_PHRASES.joinToString("|") { Regex.escape(it) }})[\s,.:;!?-]*(.*)$""",
        option = RegexOption.IGNORE_CASE
    )

    fun parse(rawTranscript: String): WakeParseResult {
        val cleaned = rawTranscript.trim().replace(Regex("\\s+"), " ")
        if (cleaned.isBlank()) return WakeParseResult.NoMatch

        val match = WAKE_REGEX.matchEntire(cleaned) ?: return WakeParseResult.NoMatch
        val remainder = match.groupValues[1].trim().trim(',', '.', '!', '?', ':', ';', '-')
        return if (remainder.isBlank()) {
            WakeParseResult.WakeOnly
        } else {
            WakeParseResult.Command(remainder)
        }
    }

    /**
     * Quick check used while the service is in the brief "awaiting follow-up" window
     * after the user said just "Hey Vox".
     */
    fun stripOptionalWakePrefix(rawTranscript: String): String {
        val cleaned = rawTranscript.trim().replace(Regex("\\s+"), " ")
        if (cleaned.isBlank()) return ""
        val parsed = parse(cleaned)
        return when (parsed) {
            is WakeParseResult.Command -> parsed.command
            WakeParseResult.WakeOnly -> ""
            WakeParseResult.NoMatch -> cleaned
        }
    }
}
