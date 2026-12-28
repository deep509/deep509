package com.deep509.voxpilot.core

import java.util.Locale

/**
 * Privacy guard rules keeping VoxPilot away from banking, UPI, wallet, trading,
 * password-manager, and 2FA apps, and redacting sensitive values (OTPs/card numbers)
 * before any screen snapshot can reach a cloud model.
 */
object SensitiveAppGuard {

    const val BLOCKED_MESSAGE =
        "Privacy Guard blocked screen access inside a banking, payment, or security app."

    private val EXACT_BLOCKED_PACKAGES: Set<String> = setOf(
        // Indian UPI & payments
        "com.google.android.apps.nbu.paisa.user",
        "com.phonepe.app",
        "net.one97.paytm",
        "in.org.npci.upiapp",
        "com.dreamplug.androidapp",
        "com.mobikwik_new",
        "com.freecharge.android",
        "com.postpe.app",
        "com.naviapp",
        "com.bharatpe.merchant",
        "com.bharatpe.app",
        "com.sbi.upi",
        "com.hdfcbank.payzapp",
        "com.icicibank.pockets",
        // Indian banking & investing
        "com.sbi.lotusintouch",
        "com.sbi.sbifreedomplus",
        "com.snapwork.hdfc",
        "com.csam.icici.bank.imobile",
        "com.axis.mobile",
        "com.msf.kbank.mobile",
        "com.pnb.one",
        "com.bankofbaroda.mconnect",
        "com.canarabank.mobility",
        "com.unionbank.ecommerce.mobile.android",
        "com.indusind.mobile",
        "com.yesbank.yesmobile",
        "com.idfcbank.mobilebanking",
        "com.federalbank.fedmobile",
        "com.rblbank.mobank",
        "com.hsbc.hsbcindia",
        "com.dbs.in.digitalbank",
        "com.indmoney.app",
        "com.nextbillion.groww",
        "com.zerodha.kite3",
        "com.zerodha.coin",
        "com.upstox.pro",
        "com.msf.angelmobile",
        // Global wallets & banks
        "com.google.android.apps.walletnfcrel",
        "com.paypal.android.p2pmobile",
        "com.venmo",
        "com.squareup.cash",
        "com.revolut.revolut",
        "com.wise.android",
        "com.chase.sig.android",
        "com.bankofamerica.cashpro",
        "com.wf.wellsfargomobile",
        "com.citibank.mobile",
        // 2FA & password managers
        "com.google.android.apps.authenticator2",
        "com.azure.authenticator",
        "com.authy.authy",
        "com.x8bit.bitwarden",
        "com.onepassword.android",
        "com.agilebits.onepassword",
        "com.lastpass.lpandroid",
        "com.dashlane",
        "keepass2android.keepass2android",
        "proton.android.pass",
        "com.nordpass.android.app.password.manager"
    )

    private val SENSITIVE_PACKAGE_TOKENS: Set<String> = setOf(
        "bank", "banks", "banking", "netbanking", "mobilebanking", "mbank",
        "yono", "sbi", "hdfc", "hdfcbank", "icici", "icicibank",
        "axisbank", "kotakbank", "citibank", "baroda", "canarabank",
        "yesbank", "idfc", "idfcbank", "indusind", "rblbank", "hsbc",
        "zerodha", "groww", "upstox", "paytm", "phonepe", "bhim",
        "upi", "upiapp", "npci", "paisa", "payzapp", "wallet",
        "authenticator", "authy", "bitwarden", "1password", "onepassword",
        "lastpass", "dashlane", "keepass", "nordpass", "protonpass",
        "passwordmanager"
    )

    private val NON_FINANCIAL_BANK_TOKENS: Set<String> = setOf(
        "wordbank", "soundbank", "questionbank", "powerbank",
        "bloodbank", "databank", "testbank", "memorybank", "foodbank"
    )

    private val OTP_CONTEXT_REGEX = Regex(
        """(?i)\b(otp|one[- ]time(?: password)?|verification code|security code|passcode|mpin|pin|cvv|cvc)\b([^\d]{0,18})\b(\d{3,8})\b"""
    )

    private val CARD_NUMBER_REGEX = Regex(
        """\b(?:\d{4}[ -]){3}\d{1,7}\b|\b\d{13,19}\b"""
    )

    fun isSensitivePackage(packageName: String?): Boolean {
        val pkg = packageName?.trim()?.lowercase(Locale.ROOT).orEmpty()
        if (pkg.isBlank()) return false
        if (pkg in EXACT_BLOCKED_PACKAGES) return true

        val tokens = pkg.split('.', '_', '-')
        return tokens.any { token ->
            token in SENSITIVE_PACKAGE_TOKENS ||
                (token.endsWith("bank") && token !in NON_FINANCIAL_BANK_TOKENS) ||
                token.contains("netbank") ||
                token.contains("mobank")
        }
    }

    /**
     * Redacts OTP-like codes near sensitive labels and payment card number patterns
     * from UI text before it can be formatted for Gemini.
     */
    fun redactSensitiveText(text: String): String {
        if (text.isBlank()) return text
        val withoutOtp = OTP_CONTEXT_REGEX.replace(text) { match ->
            "${match.groupValues[1]}${match.groupValues[2]}[REDACTED]"
        }
        return CARD_NUMBER_REGEX.replace(withoutOtp) { match ->
            val digitsOnly = match.value.filter { it.isDigit() }
            if (digitsOnly.length in 13..19) "[REDACTED_CARD]" else match.value
        }
    }
}
