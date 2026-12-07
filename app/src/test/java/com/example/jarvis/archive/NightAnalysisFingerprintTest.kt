package com.example.jarvis.archive

import com.example.jarvis.database.ArchiveEntryEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class NightAnalysisFingerprintTest {
    private fun entry(
        title: String = "title",
        content: String = "content",
        contactName: String? = null
    ) = ArchiveEntryEntity(
        id = 7L,
        category = "DAY",
        contactName = contactName,
        title = title,
        content = content,
        createdAt = 1234L,
        important = false,
        audioFilePath = null
    )

    @Test
    fun identicalBatchesHaveIdenticalFingerprints() {
        assertEquals(
            NightAnalysisFingerprint.forEntries(listOf(entry())),
            NightAnalysisFingerprint.forEntries(listOf(entry()))
        )
    }

    @Test
    fun changingContentChangesFingerprint() {
        assertNotEquals(
            NightAnalysisFingerprint.forEntries(listOf(entry(content = "first"))),
            NightAnalysisFingerprint.forEntries(listOf(entry(content = "second")))
        )
    }

    @Test
    fun changingNullableContactChangesFingerprint() {
        assertNotEquals(
            NightAnalysisFingerprint.forEntries(listOf(entry(contactName = null))),
            NightAnalysisFingerprint.forEntries(listOf(entry(contactName = "null")))
        )
    }

    @Test
    fun delimiterLikeContentCannotCreateAmbiguousEncoding() {
        val left = listOf(entry(title = "a|b", content = "c"))
        val right = listOf(entry(title = "a", content = "b|c"))
        assertNotEquals(
            NightAnalysisFingerprint.forEntries(left),
            NightAnalysisFingerprint.forEntries(right)
        )
    }

    @Test
    fun actionTextFingerprintIncludesNamespace() {
        assertNotEquals(
            NightAnalysisFingerprint.forText("actions", "same"),
            NightAnalysisFingerprint.forText("archive", "same")
        )
    }
}
