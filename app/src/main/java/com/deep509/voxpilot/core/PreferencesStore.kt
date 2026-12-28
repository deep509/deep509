package com.deep509.voxpilot.core

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Persists VoxPilot settings and encrypts the Gemini API key using
 * Android Keystore AES-256-GCM (no deprecated security-crypto dependency).
 */
class PreferencesStore(context: Context) {

    private val prefs: SharedPreferences =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _settings = MutableStateFlow(load())
    val settings: StateFlow<VoxSettings> = _settings.asStateFlow()

    fun load(): VoxSettings {
        val encryptedKey = prefs.getString(KEY_API_KEY_ENC, null)
        val apiKey = if (!encryptedKey.isNullOrBlank()) {
            decrypt(encryptedKey).orEmpty()
        } else {
            prefs.getString(KEY_API_KEY_LEGACY, "").orEmpty()
        }
        val modeName = prefs.getString(KEY_MODE, AgentMode.HYBRID.name) ?: AgentMode.HYBRID.name
        val mode = runCatching { AgentMode.valueOf(modeName) }.getOrDefault(AgentMode.HYBRID)
        return VoxSettings(
            apiKey = apiKey.trim(),
            model = prefs.getString(KEY_MODEL, VoxSettings.DEFAULT_MODEL) ?: VoxSettings.DEFAULT_MODEL,
            mode = mode,
            speakReplies = prefs.getBoolean(KEY_SPEAK_REPLIES, true),
            confirmRiskyActions = prefs.getBoolean(KEY_CONFIRM_RISKY, true),
            maxAgentSteps = prefs.getInt(KEY_MAX_STEPS, 8).coerceIn(2, 15),
            languageTag = prefs.getString(KEY_LANG, "en-IN") ?: "en-IN",
            autoReturnToBubble = prefs.getBoolean(KEY_AUTO_BUBBLE, true)
        )
    }

    fun update(transform: (VoxSettings) -> VoxSettings) {
        val next = transform(_settings.value)
        save(next)
    }

    fun save(value: VoxSettings) {
        val editor = prefs.edit()
        val trimmedKey = value.apiKey.trim()
        val previousKey = _settings.value.apiKey.trim()
        if (trimmedKey != previousKey || (!prefs.contains(KEY_API_KEY_ENC) && !prefs.contains(KEY_API_KEY_LEGACY) && trimmedKey.isNotBlank())) {
            if (trimmedKey.isBlank()) {
                editor.remove(KEY_API_KEY_ENC).remove(KEY_API_KEY_LEGACY)
            } else {
                val enc = encrypt(trimmedKey)
                if (enc != null) {
                    editor.putString(KEY_API_KEY_ENC, enc).remove(KEY_API_KEY_LEGACY)
                } else {
                    // Rare fallback if Keystore is unavailable on custom ROM
                    editor.putString(KEY_API_KEY_LEGACY, trimmedKey)
                }
            }
        }
        editor.putString(KEY_MODEL, value.model)
            .putString(KEY_MODE, value.mode.name)
            .putBoolean(KEY_SPEAK_REPLIES, value.speakReplies)
            .putBoolean(KEY_CONFIRM_RISKY, value.confirmRiskyActions)
            .putInt(KEY_MAX_STEPS, value.maxAgentSteps.coerceIn(2, 15))
            .putString(KEY_LANG, value.languageTag)
            .putBoolean(KEY_AUTO_BUBBLE, value.autoReturnToBubble)
            .apply()
        _settings.value = value.copy(apiKey = trimmedKey)
    }

    private fun getOrCreateKey(): SecretKey {
        val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val existing = ks.getEntry(KEYSTORE_ALIAS, null) as? KeyStore.SecretKeyEntry
        if (existing != null) return existing.secretKey

        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            KEYSTORE_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        gen.init(spec)
        return gen.generateKey()
    }

    private fun encrypt(plain: String): String? = runCatching {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        val iv = cipher.iv
        val cipherBytes = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
        val combined = ByteArray(1 + iv.size + cipherBytes.size)
        combined[0] = iv.size.toByte()
        System.arraycopy(iv, 0, combined, 1, iv.size)
        System.arraycopy(cipherBytes, 0, combined, 1 + iv.size, cipherBytes.size)
        Base64.encodeToString(combined, Base64.NO_WRAP)
    }.getOrNull()

    private fun decrypt(encoded: String): String? = runCatching {
        val combined = Base64.decode(encoded, Base64.NO_WRAP)
        val ivLen = combined[0].toInt() and 0xFF
        val iv = combined.copyOfRange(1, 1 + ivLen)
        val cipherBytes = combined.copyOfRange(1 + ivLen, combined.size)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(128, iv))
        String(cipher.doFinal(cipherBytes), Charsets.UTF_8)
    }.getOrNull()

    companion object {
        private const val PREFS_NAME = "voxpilot_settings"
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val KEYSTORE_ALIAS = "voxpilot_api_key_aes"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"

        private const val KEY_API_KEY_ENC = "api_key_enc"
        private const val KEY_API_KEY_LEGACY = "api_key_legacy"
        private const val KEY_MODEL = "model"
        private const val KEY_MODE = "mode"
        private const val KEY_SPEAK_REPLIES = "speak_replies"
        private const val KEY_CONFIRM_RISKY = "confirm_risky"
        private const val KEY_MAX_STEPS = "max_steps"
        private const val KEY_LANG = "language_tag"
        private const val KEY_AUTO_BUBBLE = "auto_bubble"
    }
}
