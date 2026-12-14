package com.example.jarvis.ai

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * API-ключи хранятся зашифрованными ключом Android Keystore.
 * В SharedPreferences остаются только зашифрованные значения.
 */
class ModelSettingsStore(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences(
        "jarvis_model_settings",
        Context.MODE_PRIVATE
    )
    private val secrets = AndroidSecretBox()

    data class Snapshot(
        val paidEnabled: Boolean,
        val apiKey: String,
        val geminiEnabled: Boolean,
        val geminiApiKey: String,
        val groqEnabled: Boolean,
        val groqApiKey: String,
        val openAiKeyStatus: String,
        val geminiKeyStatus: String,
        val groqKeyStatus: String
    )

    init {
        migratePlaintextSecret(KEY_API_KEY)
        migratePlaintextSecret(KEY_GEMINI_API_KEY)
        migratePlaintextSecret(KEY_GROQ_API_KEY)
        migratePlaintextSecret(KEY_GITHUB_TOKEN)
    }

    /** GitHub-токен (§7 паспорта): тот же Keystore-бокс, модели никогда не передаётся. */
    fun githubToken(): String = readSecret(KEY_GITHUB_TOKEN)

    fun setGithubToken(token: String) {
        if (token.isBlank()) preferences.edit().remove(KEY_GITHUB_TOKEN).apply()
        else preferences.edit().putString(KEY_GITHUB_TOKEN, secrets.encrypt(token)).apply()
    }

    fun githubTokenStatus(): String = secretStatus(KEY_GITHUB_TOKEN)

    fun snapshot(): Snapshot = Snapshot(
        paidEnabled = preferences.getBoolean(KEY_PAID_ENABLED, false),
        apiKey = readSecret(KEY_API_KEY),
        geminiEnabled = preferences.getBoolean(KEY_GEMINI_ENABLED, false),
        geminiApiKey = readSecret(KEY_GEMINI_API_KEY),
        groqEnabled = preferences.getBoolean(KEY_GROQ_ENABLED, false),
        groqApiKey = readSecret(KEY_GROQ_API_KEY),
        openAiKeyStatus = secretStatus(KEY_API_KEY),
        geminiKeyStatus = secretStatus(KEY_GEMINI_API_KEY),
        groqKeyStatus = secretStatus(KEY_GROQ_API_KEY)
    )

    fun setPaidEnabled(enabled: Boolean) {
        preferences.edit().putBoolean(KEY_PAID_ENABLED, enabled && readSecret(KEY_API_KEY).isNotBlank()).apply()
    }

    fun setApiKey(value: String) = writeSecret(KEY_API_KEY, value)

    fun setGeminiEnabled(enabled: Boolean) {
        preferences.edit().putBoolean(KEY_GEMINI_ENABLED, enabled && readSecret(KEY_GEMINI_API_KEY).isNotBlank()).apply()
    }

    fun setGeminiApiKey(value: String) {
        writeSecret(KEY_GEMINI_API_KEY, value)
        preferences.edit().putBoolean(KEY_GEMINI_ENABLED, value.isNotBlank()).apply()
    }

    fun setGroqEnabled(enabled: Boolean) {
        preferences.edit().putBoolean(KEY_GROQ_ENABLED, enabled && readSecret(KEY_GROQ_API_KEY).isNotBlank()).apply()
    }

    fun setGroqApiKey(value: String) {
        writeSecret(KEY_GROQ_API_KEY, value)
        preferences.edit().putBoolean(KEY_GROQ_ENABLED, value.isNotBlank()).apply()
    }

    private fun readSecret(key: String): String {
        val encrypted = preferences.getString(key, "").orEmpty()
        if (encrypted.isBlank()) return ""
        return try { secrets.decrypt(encrypted) } catch (_: Exception) { "" }
    }

    /**
     * Диагностирует только состояние секрета. Сам ключ никогда не возвращается
     * в статус, журнал или диагностический отчёт.
     */
    private fun secretStatus(key: String): String {
        val encrypted = preferences.getString(key, "").orEmpty()
        if (encrypted.isBlank()) return "не сохранён"
        return try {
            if (secrets.decrypt(encrypted).isNotBlank()) "сохранён, расшифровка успешна"
            else "запись существует, значение пустое"
        } catch (_: Exception) {
            "запись существует, ошибка расшифровки Android Keystore"
        }
    }

    private fun writeSecret(key: String, value: String) {
        val normalized = value.trim()
        preferences.edit().putString(key, if (normalized.isBlank()) "" else secrets.encrypt(normalized)).apply()
    }

    private fun migratePlaintextSecret(key: String) {
        val current = preferences.getString(key, "").orEmpty()
        if (current.isBlank() || current.startsWith(ENCRYPTED_PREFIX)) return
        try {
            preferences.edit().putString(key, secrets.encrypt(current)).apply()
        } catch (_: Exception) {
            preferences.edit().remove(key).apply()
        }
    }

    private class AndroidSecretBox {
        private val alias = "jarvis_api_keys_v1"

        private fun key(): SecretKey {
            val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            val existing = store.getKey(alias, null) as? SecretKey
            if (existing != null) return existing
            val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
            generator.init(
                KeyGenParameterSpec.Builder(
                    alias,
                    KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
                )
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setRandomizedEncryptionRequired(true)
                    .build()
            )
            return generator.generateKey()
        }

        fun encrypt(value: String): String {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, key())
            val encrypted = cipher.doFinal(value.toByteArray(Charsets.UTF_8))
            val packed = cipher.iv + encrypted
            return ENCRYPTED_PREFIX + Base64.encodeToString(packed, Base64.NO_WRAP)
        }

        fun decrypt(value: String): String {
            require(value.startsWith(ENCRYPTED_PREFIX))
            val packed = Base64.decode(value.removePrefix(ENCRYPTED_PREFIX), Base64.NO_WRAP)
            require(packed.size > 12)
            val iv = packed.copyOfRange(0, 12)
            val encrypted = packed.copyOfRange(12, packed.size)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, iv))
            return String(cipher.doFinal(encrypted), Charsets.UTF_8)
        }
    }

    companion object {
        private const val ENCRYPTED_PREFIX = "keystore:v1:"
        private const val KEY_PAID_ENABLED = "paid_enabled"
        private const val KEY_API_KEY = "openai_api_key"
        private const val KEY_GEMINI_ENABLED = "gemini_enabled"
        private const val KEY_GEMINI_API_KEY = "gemini_api_key"
        private const val KEY_GROQ_ENABLED = "groq_enabled"
        private const val KEY_GROQ_API_KEY = "groq_api_key"
        private const val KEY_GITHUB_TOKEN = "github_token"
    }
}
