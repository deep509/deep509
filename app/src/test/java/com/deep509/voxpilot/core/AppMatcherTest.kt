package com.deep509.voxpilot.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AppMatcherTest {

    private val sampleApps = listOf(
        InstalledApp("YouTube", "com.google.android.youtube", "youtube"),
        InstalledApp("YouTube Music", "com.google.android.apps.youtube.music", "youtube music"),
        InstalledApp("WhatsApp", "com.whatsapp", "whatsapp"),
        InstalledApp("Instagram", "com.instagram.android", "instagram"),
        InstalledApp("Google Pay", "com.google.android.apps.nbu.paisa.user", "google pay"),
        InstalledApp("PhonePe", "com.phonepe.app", "phonepe"),
        InstalledApp("Settings", "com.android.settings", "settings"),
        InstalledApp("Chrome", "com.android.chrome", "chrome")
    )

    @Test
    fun matchesExactAndAliases() {
        assertEquals("com.google.android.youtube", AppMatcher.findBestMatch("yt", sampleApps)?.packageName)
        assertEquals("com.whatsapp", AppMatcher.findBestMatch("wa", sampleApps)?.packageName)
        assertEquals("com.instagram.android", AppMatcher.findBestMatch("insta", sampleApps)?.packageName)
        assertEquals("com.google.android.apps.nbu.paisa.user", AppMatcher.findBestMatch("gpay", sampleApps)?.packageName)
        assertEquals("com.android.chrome", AppMatcher.findBestMatch("browser", sampleApps)?.packageName)
    }

    @Test
    fun matchesFuzzyAndStrippedSuffix() {
        assertEquals("com.whatsapp", AppMatcher.findBestMatch("the whatsapp app", sampleApps)?.packageName)
        assertEquals("com.instagram.android", AppMatcher.findBestMatch("instagrm", sampleApps)?.packageName)
        assertEquals("com.phonepe.app", AppMatcher.findBestMatch("phone pe", sampleApps)?.packageName)
    }

    @Test
    fun returnsNullForUnknownApp() {
        assertNull(AppMatcher.findBestMatch("totallyunknownxyz999", sampleApps))
    }
}
