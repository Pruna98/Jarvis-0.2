package com.example.jarvis.ai

import android.content.Context

/**
 * Настройки явного подключения к GPT.
 * По умолчанию облачный режим выключен; ключ хранится только локально на устройстве.
 */
class ModelSettingsStore(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences(
        "jarvis_model_settings",
        Context.MODE_PRIVATE
    )

    data class Snapshot(
        val paidEnabled: Boolean,
        val apiKey: String
    )

    fun snapshot(): Snapshot = Snapshot(
        paidEnabled = preferences.getBoolean(KEY_PAID_ENABLED, false),
        apiKey = preferences.getString(KEY_API_KEY, "").orEmpty()
    )

    fun setPaidEnabled(enabled: Boolean) {
        preferences.edit().putBoolean(KEY_PAID_ENABLED, enabled).apply()
    }

    fun setApiKey(value: String) {
        preferences.edit().putString(KEY_API_KEY, value.trim()).apply()
    }

    companion object {
        private const val KEY_PAID_ENABLED = "paid_enabled"
        private const val KEY_API_KEY = "openai_api_key"
    }
}
