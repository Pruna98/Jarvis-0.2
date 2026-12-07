
package com.example.jarvis.news.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class ContentFingerprintTest {
    @Test
    fun matchesKnownSha256Vector() {
        assertEquals(
            "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
            ContentFingerprint.sha256("abc")
        )
    }

    @Test
    fun normalizesLineEndingsBeforeHashing() {
        assertEquals(
            ContentFingerprint.sha256("alpha\nbeta"),
            ContentFingerprint.sha256("alpha\r\nbeta")
        )
        assertEquals(
            ContentFingerprint.sha256("alpha\nbeta"),
            ContentFingerprint.sha256("alpha\rbeta")
        )
    }

    @Test
    fun doesNotTrimOrCollapseMeaningfulWhitespace() {
        assertNotEquals(
            ContentFingerprint.sha256("headline"),
            ContentFingerprint.sha256(" headline")
        )
    }
}
