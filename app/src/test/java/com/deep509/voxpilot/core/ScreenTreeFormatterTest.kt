package com.deep509.voxpilot.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ScreenTreeFormatterTest {

    private val nodes = listOf(
        ScreenNodeSnapshot(0, "", "Search", "com.app:id/search_btn", "android.widget.ImageButton", true, false, false, null, 980, 140),
        ScreenNodeSnapshot(1, "Type a message", "", "com.whatsapp:id/entry", "android.widget.EditText", true, true, false, null, 450, 1980),
        ScreenNodeSnapshot(2, "", "Send", "com.whatsapp:id/send", "android.widget.ImageButton", true, false, false, null, 990, 1980)
    )

    @Test
    fun formatsCompactIndexedOutput() {
        val formatted = ScreenTreeFormatter.formatForModel("com.whatsapp", nodes)
        assertTrue(formatted.contains("ACTIVE_APP: com.whatsapp"))
        assertTrue(formatted.contains("[1] EditText | \"Type a message\""))
        assertTrue(formatted.contains("click,edit"))
        assertTrue(formatted.contains("[2] ImageButton | \"Send\""))
    }

    @Test
    fun findsBestClickableNodeByTextOrDesc() {
        assertEquals(2, ScreenTreeFormatter.findBestNodeByText("send", nodes)?.index)
        assertEquals(0, ScreenTreeFormatter.findBestNodeByText("Search", nodes)?.index)
    }

    @Test
    fun selectsOrdinalVideoIgnoringTopNavChrome() {
        val youtubeNodes = listOf(
            ScreenNodeSnapshot(0, "", "Search", "com.google.android.youtube:id/menu_item_search", "android.widget.ImageView", true, false, false, null, 900, 120),
            ScreenNodeSnapshot(1, "", "Cast", "com.google.android.youtube:id/cast", "android.widget.ImageView", true, false, false, null, 780, 120),
            ScreenNodeSnapshot(2, "Learn Kotlin in 10 Minutes • 500K views • 2 days ago", "", "com.google.android.youtube:id/video_card", "android.view.ViewGroup", true, false, false, null, 540, 620),
            ScreenNodeSnapshot(3, "Best Android AI Agent Tutorial • 120K views • 1 week ago", "", "com.google.android.youtube:id/video_card", "android.view.ViewGroup", true, false, false, null, 540, 1280)
        )
        assertEquals(2, ScreenTreeFormatter.findOrdinalTarget(youtubeNodes, 1, "video")?.index)
        assertEquals(3, ScreenTreeFormatter.findOrdinalTarget(youtubeNodes, 2, "video")?.index)
        assertEquals(0, ScreenTreeFormatter.findSearchNode(youtubeNodes)?.index)
        assertEquals(2, ScreenTreeFormatter.parseOrdinal("second"))
        assertEquals(-1, ScreenTreeFormatter.parseOrdinal("last"))
    }
}
