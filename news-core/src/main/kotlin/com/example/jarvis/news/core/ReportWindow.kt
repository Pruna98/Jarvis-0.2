
package com.example.jarvis.news.core

import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

data class ReportWindow(
    val startInclusive: Instant,
    val endExclusive: Instant
) {
    init {
        require(startInclusive.isBefore(endExclusive)) {
            "Report window start must be before its end"
        }
    }

    fun contains(publishedAt: Instant): Boolean {
        return !publishedAt.isBefore(startInclusive) &&
            publishedAt.isBefore(endExclusive)
    }

    companion object {
        private val MOSCOW_ZONE: ZoneId = ZoneId.of("Europe/Moscow")
        private val REPORT_TIME: LocalTime = LocalTime.of(6, 0)
        private val WINDOW_DURATION: Duration = Duration.ofHours(24)

        fun previous24Hours(endExclusive: Instant): ReportWindow {
            return ReportWindow(
                startInclusive = endExclusive.minus(WINDOW_DURATION),
                endExclusive = endExclusive
            )
        }

        fun forMoscowReportDate(reportDate: LocalDate): ReportWindow {
            val end = reportDate
                .atTime(REPORT_TIME)
                .atZone(MOSCOW_ZONE)
                .toInstant()
            return previous24Hours(end)
        }
    }
}
