package com.example.jarvis.archive

import android.content.Context

/**
 * Persisted day/night state. The state survives process death and device restart.
 * A transition does not itself start audio capture or a long-running analysis task.
 */
class JarvisDayNightStore(context: Context) {
    private val preferences = context.getSharedPreferences("jarvis_day_night", Context.MODE_PRIVATE)

    fun getMode(): String = preferences.getString(KEY_MODE, "День") ?: "День"

    fun setMode(mode: String) {
        require(mode == "День" || mode == "Ночь")
        preferences.edit()
            .putString(KEY_MODE, mode)
            .putLong(KEY_CHANGED_AT, System.currentTimeMillis())
            .apply()
    }

    fun getLastChangedAt(): Long = preferences.getLong(KEY_CHANGED_AT, 0L)

    companion object {
        private const val KEY_MODE = "mode"
        private const val KEY_CHANGED_AT = "changed_at"
    }
}
