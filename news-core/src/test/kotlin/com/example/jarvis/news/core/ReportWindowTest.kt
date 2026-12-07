
package com.example.jarvis.news.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Duration
import java.time.Instant
import java.time.LocalDate

class ReportWindowTest {
    @Test
    fun moscowReportWindowEndsAtSixAndCoversPrevious24Hours() {
        val window = ReportWindow.forMoscowReportDate(LocalDate.parse("2026-12-07"))

        assertEquals(
            Instant.parse("2026-12-07T03:00:00Z"),
            window.endExclusive
        )
        assertEquals(
            Instant.parse("2026-12-06T03:00:00Z"),
            window.startInclusive
        )
        assertEquals(
            Duration.ofHours(24),
            Duration.between(window.startInclusive, window.endExclusive)
        )
    }

    @Test
    fun reportWindowUsesInclusiveStartAndExclusiveEnd() {
        val window = ReportWindow.previous24Hours(Instant.parse("2026-12-07T03:00:00Z"))

        assertTrue(window.contains(window.startInclusive))
        assertFalse(window.contains(window.endExclusive))
    }
}
