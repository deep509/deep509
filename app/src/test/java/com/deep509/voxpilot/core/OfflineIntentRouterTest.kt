package com.deep509.voxpilot.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OfflineIntentRouterTest {

    @Test
    fun parsesFlashlightCommands() {
        val on = OfflineIntentRouter.parse("Turn on flashlight")
        assertEquals(ActionType.FLASHLIGHT, on?.type)
        assertEquals(true, on?.valueBool)

        val off = OfflineIntentRouter.parse("hey vox torch off")
        assertEquals(ActionType.FLASHLIGHT, off?.type)
        assertEquals(false, off?.valueBool)
    }

    @Test
    fun parsesVolumeAndBrightness() {
        val vol = OfflineIntentRouter.parse("Set media volume to 75%")
        assertEquals(ActionType.VOLUME_SET, vol?.type)
        assertEquals(75, vol?.valueInt)
        assertEquals("media", vol?.extra)

        val volUp = OfflineIntentRouter.parse("volume up")
        assertEquals(ActionType.VOLUME_ADJUST, volUp?.type)
        assertEquals("up", volUp?.direction)

        val br = OfflineIntentRouter.parse("brightness 40%")
        assertEquals(ActionType.BRIGHTNESS_SET, br?.type)
        assertEquals(40, br?.valueInt)
    }

    @Test
    fun parsesAlarmsAndTimers() {
        val alarm = OfflineIntentRouter.parse("set alarm for 7:30 pm")
        assertEquals(ActionType.SET_ALARM, alarm?.type)
        assertEquals(19, alarm?.valueInt)
        assertEquals("30", alarm?.extra)

        val timer = OfflineIntentRouter.parse("set a timer for 10 minutes")
        assertEquals(ActionType.SET_TIMER, timer?.type)
        assertEquals(600, timer?.valueInt)
    }

    @Test
    fun parsesCommunicationWithConfirmation() {
        val call = OfflineIntentRouter.parse("call Mom")
        assertEquals(ActionType.CALL_CONTACT, call?.type)
        assertEquals("mom", call?.target)
        assertTrue(call?.needsConfirmation == true)

        val wa = OfflineIntentRouter.parse("WhatsApp Rahul saying I am reaching in 5 mins")
        assertNotNull(wa)
        assertEquals(ActionType.SEND_WHATSAPP, wa?.type)
        assertEquals("Rahul", wa?.target)
        assertEquals("I am reaching in 5 mins", wa?.message)
        assertTrue(wa?.needsConfirmation == true)

        val sms = OfflineIntentRouter.parse("Text Alex saying call me back")
        assertEquals(ActionType.SEND_SMS, sms?.type)
        assertEquals("Alex", sms?.target)
        assertEquals("call me back", sms?.message)
    }

    @Test
    fun parsesOpenAnyAppAndNavigation() {
        val openApp = OfflineIntentRouter.parse("Open Swiggy")
        assertEquals(ActionType.OPEN_APP, openApp?.type)
        assertEquals("swiggy", openApp?.appName)

        assertEquals(ActionType.GLOBAL_BACK, OfflineIntentRouter.parse("go back")?.type)
        assertEquals(ActionType.GLOBAL_HOME, OfflineIntentRouter.parse("home screen")?.type)
        assertEquals(ActionType.TAKE_SCREENSHOT, OfflineIntentRouter.parse("take a screenshot")?.type)
        assertEquals(ActionType.SCROLL, OfflineIntentRouter.parse("scroll down")?.type)
        assertEquals(ActionType.CLICK_TEXT, OfflineIntentRouter.parse("tap Send")?.type)
        assertEquals("hello world", OfflineIntentRouter.parse("type hello world")?.text)
    }

    @Test
    fun parsesMediaAndYouTubeAndSearch() {
        val yt = OfflineIntentRouter.parse("play lofi beats on youtube")
        assertEquals(ActionType.PLAY_YOUTUBE, yt?.type)
        assertEquals("lofi beats", yt?.text)

        val search = OfflineIntentRouter.parse("search weather in Kolkata")
        assertEquals(ActionType.WEB_SEARCH, search?.type)
        assertEquals("weather in kolkata", search?.text)

        assertEquals("next", OfflineIntentRouter.parse("next song")?.target)
    }

    @Test
    fun parsesSmartInAppSelectionAndSearch() {
        val v1 = OfflineIntentRouter.parse("select the video")
        assertEquals(ActionType.CLICK_ORDINAL, v1?.type)
        assertEquals(1, v1?.valueInt)
        assertEquals("video", v1?.target)

        val v2 = OfflineIntentRouter.parse("select the second video")
        assertEquals(ActionType.CLICK_ORDINAL, v2?.type)
        assertEquals(2, v2?.valueInt)

        val opt = OfflineIntentRouter.parse("choose option 3")
        assertEquals(ActionType.CLICK_ORDINAL, opt?.type)
        assertEquals(3, opt?.valueInt)
        assertEquals("option", opt?.target)

        assertEquals("skip", OfflineIntentRouter.parse("skip ad")?.target)
        assertEquals("subscribe", OfflineIntentRouter.parse("subscribe")?.target)
        assertEquals(ActionType.IN_APP_SEARCH, OfflineIntentRouter.parse("search for funny cats")?.type)
        assertEquals("funny cats", OfflineIntentRouter.parse("search for funny cats")?.text)
        assertEquals(ActionType.READ_SCREEN, OfflineIntentRouter.parse("what's on my screen")?.type)
        assertEquals(ActionType.CLICK_TEXT, OfflineIntentRouter.parse("select Downloads option")?.type)
        assertEquals("downloads", OfflineIntentRouter.parse("select Downloads option")?.target)
    }

    @Test
    fun handlesCaseInsensitivePrefixesAndNoHijacking() {
        val typed = OfflineIntentRouter.parse("Hey Vox type Hello World")
        assertEquals(ActionType.TYPE_TEXT, typed?.type)
        assertEquals("Hello World", typed?.text)

        val wa = OfflineIntentRouter.parse("Please WhatsApp Mom saying I am home")
        assertEquals(ActionType.SEND_WHATSAPP, wa?.type)
        assertEquals("Mom", wa?.target)
        assertEquals("I am home", wa?.message)

        val wifiApp = OfflineIntentRouter.parse("open wifi analyzer")
        assertEquals(ActionType.OPEN_APP, wifiApp?.type)
        assertEquals("wifi analyzer", wifiApp?.appName)

        val wifiSettings = OfflineIntentRouter.parse("open wifi settings")
        assertEquals(ActionType.OPEN_SETTINGS_PANEL, wifiSettings?.type)
        assertEquals("wifi", wifiSettings?.target)

        val louderSearch = OfflineIntentRouter.parse("search louder music")
        assertEquals(ActionType.WEB_SEARCH, louderSearch?.type)
        assertEquals("louder music", louderSearch?.text)
    }

    @Test
    fun multiStepCommandsFallThroughToGemini() {
        assertNull(OfflineIntentRouter.parse("Open YouTube and then search for Android Compose"))
        assertNull(OfflineIntentRouter.parse("Open YouTube and search for Kotlin tutorials"))
        assertNull(OfflineIntentRouter.parse("Find me the cheapest flight to Delhi"))
        assertNull(OfflineIntentRouter.parse("Summarize this page for me"))
    }
}
