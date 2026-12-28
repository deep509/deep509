package com.deep509.voxpilot.core

/**
 * Formats screen UI snapshots into compact text for Gemini and resolves
 * spoken/AI text targets back to screen node indices.
 */
object ScreenTreeFormatter {

    fun formatForModel(
        packageName: String,
        nodes: List<ScreenNodeSnapshot>,
        maxElements: Int = 70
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
     * Finds the best UI element matching a spoken label (e.g., "click Send", "tap Search").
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
