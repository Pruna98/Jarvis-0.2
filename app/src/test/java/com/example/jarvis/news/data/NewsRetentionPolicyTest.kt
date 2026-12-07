package com.example.jarvis.news.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Duration

class NewsRetentionPolicyTest {
    @Test
    fun rawOriginalsAreRetainedForExactlyNinetyDays() {
        assertEquals(Duration.ofDays(90), NewsRetentionPolicy.rawOriginalRetention)
    }

    @Test
    fun evidenceHasNoAutomaticExpiry() {
        assertTrue(NewsRetentionPolicy.EVIDENCE_RETENTION_IS_PERMANENT)
    }
}
