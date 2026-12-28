package com.deep509.voxpilot.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SensitiveAppGuardTest {

    @Test
    fun blocksIndianAndGlobalBankingUpiAndSecurityApps() {
        val blocked = listOf(
            "com.google.android.apps.nbu.paisa.user", // Google Pay
            "com.phonepe.app",
            "net.one97.paytm",
            "in.org.npci.upiapp", // BHIM
            "com.dreamplug.androidapp", // CRED
            "com.sbi.lotusintouch", // YONO SBI
            "com.snapwork.hdfc",
            "com.csam.icici.bank.imobile",
            "com.axis.mobile",
            "com.msf.kbank.mobile", // Kotak
            "com.zerodha.kite3",
            "com.nextbillion.groww",
            "com.google.android.apps.authenticator2",
            "com.x8bit.bitwarden",
            "com.onepassword.android",
            "com.paypal.android.p2pmobile",
            "com.example.mybank.app",
            "in.somebank.netbanking"
        )
        blocked.forEach { pkg ->
            assertTrue("Expected blocked: $pkg", SensitiveAppGuard.isSensitivePackage(pkg))
        }
    }

    @Test
    fun allowsRegularApps() {
        val allowed = listOf(
            "com.google.android.youtube",
            "com.whatsapp",
            "com.instagram.android",
            "com.android.chrome",
            "com.spotify.music",
            "in.swiggy.android",
            "com.application.zomato",
            "com.android.settings",
            "com.google.android.apps.maps",
            "com.android.calculator2",
            "com.example.display.playback",
            "com.example.incredible.notes",
            "com.example.wordbank"
        )
        allowed.forEach { pkg ->
            assertFalse("Expected allowed: $pkg", SensitiveAppGuard.isSensitivePackage(pkg))
        }
    }

    @Test
    fun redactsOtpAndCardNumbersWithoutBreakingNormalText() {
        assertEquals(
            "Your OTP is [REDACTED]. Do not share it.",
            SensitiveAppGuard.redactSensitiveText("Your OTP is 482910. Do not share it.")
        )
        assertEquals(
            "Verification code: [REDACTED]",
            SensitiveAppGuard.redactSensitiveText("Verification code: 9912")
        )
        assertEquals(
            "Card ending [REDACTED_CARD]",
            SensitiveAppGuard.redactSensitiveText("Card ending 4111 2222 3333 4444")
        )
        assertEquals(
            "Card [REDACTED_CARD] saved",
            SensitiveAppGuard.redactSensitiveText("Card 4111-2222-3333-4444 saved")
        )
        assertEquals(
            "Meeting at 10:30 AM in Step 2 for 5 minutes",
            SensitiveAppGuard.redactSensitiveText("Meeting at 10:30 AM in Step 2 for 5 minutes")
        )
        assertEquals(
            "Call 9876543210",
            SensitiveAppGuard.redactSensitiveText("Call 9876543210")
        )
    }
}
