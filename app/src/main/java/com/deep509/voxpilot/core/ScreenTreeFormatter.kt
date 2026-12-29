package com.deep509.voxpilot.core

import java.util.Locale

/**
 * Formats screen UI snapshots into compact text for Gemini and resolves
 * spoken/AI text targets and ordinal selections ("select the first video",
 * "choose the second option", "tap Subscribe") inside ANY app.
 */
object ScreenTreeFormatter {

    private val NAV_CHROME_LABELS = setOf(
        "back", "navigate up", "close", "dismiss", "cancel", "home", "shorts",
        "subscriptions", "library", "you", "cast", "notifications", "search",
        "more options", "account", "menu", "create", "add", "settings", "mic",
        "voice search", "explore", "inbox", "profile", "reels", "shop"
    )

    private val CARD_HINT_KEYWORDS = setOf(
        "video", "videos", "result", "results", "post", "posts", "reel", "reels",
        "short", "shorts", "chat", "chats", "song", "songs", "track", "episode",
        "movie", "item", "product", "card", "story", "article", "news"
    )

    fun formatForModel(
        packageName: String,
        nodes: List<ScreenNodeSnapshot>,
        maxElements: Int = 85
    ): String {
        val sb = StringBuilder()
        sb.appendLine("ACTIVE_APP: ${packageName.ifBlank { "unknown" }}")
        if (nodes.isEmpty()) {
            sb.appendLine("UI_ELEMENTS: (none readable — screen may be transitioning or protected)")
            return sb.toString()
        }
        sb.appendLine("UI_ELEMENTS (index | role | label | flags | center):")
        nodes.take(maxElements).forEach { node ->
            val role = node.className.substringAfterLast('.').ifBlank { "View" }
            val flags = buildList {
                if (node.clickable) add("click")
                if (node.editable) add("edit")
                if (node.scrollable) add("scroll")
                if (node.checked != null) add(if (node.checked) "checked" else "unchecked")
            }.joinToString(",")
            val label = node.displayLabel()
            val extraId = node.resourceId.substringAfterLast('/').take(24)
            sb.append("[${node.index}] $role | \"$label\"")
            if (extraId.isNotBlank() && !label.equals(extraId, ignoreCase = true)) {
                sb.append(" id=$extraId")
            }
            if (flags.isNotBlank()) sb.append(" [$flags]")
            sb.appendLine(" @(${node.centerX},${node.centerY})")
        }
        return sb.toString()
    }

    /**
     * Parses spoken ordinal words ("first", "2nd", "three", "last") to a 1-based index
     * (or -1 for "last").
     */
    fun parseOrdinal(text: String): Int? {
        val t = text.lowercase(Locale.ROOT).trim()
        return when {
            t in listOf("first", "1st", "one", "top", "this") -> 1
            t in listOf("second", "2nd", "two") -> 2
            t in listOf("third", "3rd", "three") -> 3
            t in listOf("fourth", "4th", "four") -> 4
            t in listOf("fifth", "5th", "five") -> 5
            t in listOf("sixth", "6th", "six") -> 6
            t in listOf("last", "bottom") -> -1
            else -> Regex("(\\d+)(?:st|nd|rd|th)?").matchEntire(t)?.groupValues?.get(1)?.toIntOrNull()
        }
    }

    /**
     * Selects the Nth clickable video/card/option/item on screen (1-based; -1 = last).
     * Filters out top/bottom navigation chrome when user asks for content like "video" or "result".
     */
    fun findOrdinalTarget(
        nodes: List<ScreenNodeSnapshot>,
        ordinal: Int,
        categoryHint: String = ""
    ): ScreenNodeSnapshot? {
        val hint = categoryHint.lowercase(Locale.ROOT).trim()
        val clickable = nodes.filter { it.clickable && !it.editable }
        if (clickable.isEmpty()) return null

        val wantsContentCard = hint in CARD_HINT_KEYWORDS
        val wantsVideo = hint.startsWith("video") || hint.startsWith("short") || hint.startsWith("reel")

        val pool = if (wantsContentCard) {
            val contentCandidates = clickable.filter { node ->
                val norm = AppMatcher.normalize(node.displayLabel())
                val looksLikeNav = norm in NAV_CHROME_LABELS || norm.length < 4
                val looksLikeVideo = !wantsVideo ||
                    norm.length >= 12 ||
                    node.resourceId.contains("thumbnail", ignoreCase = true) ||
                    node.resourceId.contains("video", ignoreCase = true) ||
                    node.resourceId.contains("result", ignoreCase = true) ||
                    node.contentDesc.contains("minute", ignoreCase = true) ||
                    node.contentDesc.contains("views", ignoreCase = true) ||
                    node.contentDesc.contains("ago", ignoreCase = true) ||
                    node.contentDesc.contains("play", ignoreCase = true)
                !looksLikeNav && looksLikeVideo
            }
            contentCandidates.ifEmpty {
                clickable.filter { AppMatcher.normalize(it.displayLabel()) !in NAV_CHROME_LABELS }
            }.ifEmpty { clickable }
        } else {
            // "option", "button", "item", etc. — exclude tiny empty icons when labeled ones exist
            clickable.filter { it.displayLabel().length >= 2 }.ifEmpty { clickable }
        }

        // Order top-to-bottom, left-to-right for natural visual numbering
        val ordered = pool.sortedWith(compareBy<ScreenNodeSnapshot> { it.centerY / 60 }.thenBy { it.centerX })
        return if (ordinal == -1) {
            ordered.lastOrNull()
        } else {
            ordered.getOrNull((ordinal - 1).coerceIn(0, ordered.lastIndex))
        }
    }

    /**
     * Finds the best UI element matching a spoken label (e.g., "click Send", "select Subscribe").
     */
    fun findBestNodeByText(query: String, nodes: List<ScreenNodeSnapshot>): ScreenNodeSnapshot? {
        val norm = AppMatcher.normalize(query)
        if (norm.isBlank() || nodes.isEmpty()) return null

        var best: ScreenNodeSnapshot? = null
        var bestScore = 0
        for (node in nodes) {
            val t = AppMatcher.normalize(node.text)
            val d = AppMatcher.normalize(node.contentDesc)
            val idTail = AppMatcher.normalize(node.resourceId.substringAfterLast('/'))

            val rawScore = maxOf(
                scoreField(norm, t),
                scoreField(norm, d),
                if (idTail.isNotBlank()) scoreField(norm, idTail) - 10 else 0
            )
            if (rawScore <= 0) continue
            val bonus = (if (node.clickable) 12 else 0) + (if (node.editable) 4 else 0)
            val total = rawScore + bonus
            if (total > bestScore) {
                bestScore = total
                best = node
            }
        }
        return if (bestScore >= 50) best else null
    }

    fun findSearchNode(nodes: List<ScreenNodeSnapshot>): ScreenNodeSnapshot? {
        // 1. Prefer visible editable search box
        nodes.firstOrNull { node ->
            node.editable && (
                node.text.contains("search", ignoreCase = true) ||
                    node.contentDesc.contains("search", ignoreCase = true) ||
                    node.resourceId.contains("search", ignoreCase = true)
                )
        }?.let { return it }

        // 2. Otherwise clickable Search icon/bar button
        return nodes.firstOrNull { node ->
            node.clickable && (
                node.contentDesc.contains("search", ignoreCase = true) ||
                    node.text.equals("search", ignoreCase = true) ||
                    node.resourceId.contains("search_button", ignoreCase = true) ||
                    node.resourceId.contains("menu_item_search", ignoreCase = true) ||
                    node.resourceId.contains("search_box", ignoreCase = true)
                )
        }
    }

    fun summarizeForSpeech(packageName: String, nodes: List<ScreenNodeSnapshot>, maxItems: Int = 6): String {
        val labels = nodes
            .filter { it.clickable || it.text.length >= 4 }
            .map { it.displayLabel() }
            .filter { it.length >= 3 && !it.equals("View", ignoreCase = true) }
            .distinct()
            .take(maxItems)
        if (labels.isEmpty()) {
            return "I couldn't read any text items on this screen."
        }
        val appShort = packageName.substringAfterLast('.').ifBlank { "this app" }
        return "On $appShort, I see: ${labels.joinToString(", ")}."
    }

    private fun scoreField(query: String, field: String): Int {
        if (field.isBlank()) return 0
        return when {
            field == query -> 100
            field.startsWith("$query ") -> 88
            field.contains(query) -> 76
            query.length >= 4 && query.contains(field) && field.length >= 3 -> 55
            else -> 0
        }
    }
}
