package com.deep509.voxpilot.core

import org.junit.Assert.assertEquals
import org.junit.Test

class WakePhraseParserTest {

    @Test
    fun parsesOneShotWakeCommands() {
        assertEquals(
            WakeParseResult.Command("turn on flashlight"),
            WakePhraseParser.parse("Hey Vox turn on flashlight")
        )
        assertEquals(
            WakeParseResult.Command("open YouTube"),
            WakePhraseParser.parse("okay vox, open YouTube!")
        )
        assertEquals(
            WakeParseResult.Command("set timer for 5 minutes"),
            WakePhraseParser.parse("voxpilot set timer for 5 minutes")
        )
        assertEquals(
            WakeParseResult.Command("battery level"),
            WakePhraseParser.parse("uh hi vox pilot battery level")
        )
    }

    @Test
    fun detectsWakeOnlyAndIgnoresUnrelatedSpeech() {
        assertEquals(WakeParseResult.WakeOnly, WakePhraseParser.parse("Hey Vox"))
        assertEquals(WakeParseResult.WakeOnly, WakePhraseParser.parse("voxpilot!"))
        assertEquals(WakeParseResult.NoMatch, WakePhraseParser.parse("turn on flashlight"))
        assertEquals(WakeParseResult.NoMatch, WakePhraseParser.parse("hello how are you"))
        assertEquals(WakeParseResult.NoMatch, WakePhraseParser.parse("   "))
    }

    @Test
    fun stripsOptionalWakePrefixDuringFollowUp() {
        assertEquals("open Chrome", WakePhraseParser.stripOptionalWakePrefix("Hey Vox open Chrome"))
        assertEquals("open Chrome", WakePhraseParser.stripOptionalWakePrefix("open Chrome"))
        assertEquals("", WakePhraseParser.stripOptionalWakePrefix("Hey Vox"))
    }
}
