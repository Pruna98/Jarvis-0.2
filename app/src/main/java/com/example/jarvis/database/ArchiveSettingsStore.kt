package com.example.jarvis.database

import android.content.Context

/**
 * Единственная настройка периода активного архива для всего архива.
 * По истечении периода записи сжимаются и переносятся в долговременный слой,
 * а не удаляются.
 */
class ArchiveSettingsStore(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences(
        "jarvis_archive_settings",
        Context.MODE_PRIVATE
    )

    enum class ActivePeriod(val days: Int?, val title: String) {
        WEEK(7, "Неделя"),
        MONTH(30, "Месяц"),
        THREE_MONTHS(90, "Три месяца"),
        SIX_MONTHS(180, "Шесть месяцев"),
        PERMANENT(null, "Без ограничения")
    }

    fun getActivePeriod(): ActivePeriod =
        runCatching {
            ActivePeriod.valueOf(preferences.getString(KEY_ACTIVE_PERIOD, ActivePeriod.SIX_MONTHS.name)!!)
        }.getOrDefault(ActivePeriod.SIX_MONTHS)

    fun setActivePeriod(period: ActivePeriod) {
        preferences.edit().putString(KEY_ACTIVE_PERIOD, period.name).apply()
    }

    fun getCompressionCutoff(now: Long = System.currentTimeMillis()): Long? {
        val days = getActivePeriod().days ?: return null
        return now - days * DAY_MILLIS
    }

    companion object {
        private const val KEY_ACTIVE_PERIOD = "active_period"
        private const val DAY_MILLIS = 86_400_000L
    }
}
