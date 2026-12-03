package com.example.jarvis.ai

import android.content.Context

/**
 * Локальные настройки маршрутизации LLM. По умолчанию используются только бесплатные модели.
 */
class ModelSettingsStore(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences(
        "jarvis_model_settings",
        Context.MODE_PRIVATE
    )

    enum class Mode { AUTO, FIXED }

    data class Snapshot(
        val mode: Mode,
        val fixedModel: String,
        val paidEnabled: Boolean
    )

    fun snapshot(): Snapshot = Snapshot(
        mode = if (preferences.getString(KEY_MODE, MODE_AUTO) == MODE_FIXED) Mode.FIXED else Mode.AUTO,
        fixedModel = preferences.getString(KEY_FIXED_MODEL, DEFAULT_MODEL) ?: DEFAULT_MODEL,
        paidEnabled = preferences.getBoolean(KEY_PAID_ENABLED, false)
    )

    fun setMode(mode: Mode) {
        preferences.edit().putString(KEY_MODE, if (mode == Mode.FIXED) MODE_FIXED else MODE_AUTO).apply()
    }

    fun setFixedModel(model: String) {
        if (FREE_MODELS.any { it.id == model }) {
            preferences.edit().putString(KEY_FIXED_MODEL, model).apply()
        }
    }

    fun setPaidEnabled(enabled: Boolean) {
        preferences.edit().putBoolean(KEY_PAID_ENABLED, enabled).apply()
    }

    companion object {
        const val MODE_AUTO = "auto"
        const val MODE_FIXED = "fixed"

        data class FreeModel(val id: String, val title: String, val description: String)

        val FREE_MODELS = listOf(
            FreeModel(
                "google/gemma-4-26b-a4b-it:free",
                "Gemma 4 26B A4B",
                "Компактная MoE-модель; хороший кандидат для быстрых задач"
            ),
            FreeModel(
                "baidu/ernie-5.5-flash-preview:free",
                "ERNIE 5.5 Flash Preview",
                "Модель с акцентом на скорость ответа"
            ),
            FreeModel(
                "nvidia/nemotron-3-ultra-550b-a55b:free",
                "NVIDIA Nemotron 3 Ultra",
                "Крупная модель для сложного анализа"
            )
        )

        const val DEFAULT_MODEL = "google/gemma-4-26b-a4b-it:free"
        private const val KEY_MODE = "mode"
        private const val KEY_FIXED_MODEL = "fixed_model"
        private const val KEY_PAID_ENABLED = "paid_enabled"
    }
}
