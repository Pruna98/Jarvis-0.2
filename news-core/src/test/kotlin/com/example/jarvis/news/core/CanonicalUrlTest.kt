
package com.example.jarvis.news.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class CanonicalUrlTest {
    @Test
    fun normalizesSchemeHostDefaultPortFragmentAndTrackingParameters() {
        val actual = CanonicalUrl.normalize(
            "HTTPS://Example.COM:443/news/item?utm_source=feed&id=7#section"
        )
        assertEquals("https://example.com/news/item?id=7", actual)
    }

    @Test
    fun preservesMeaningfulQueryParameterOrderAndPath() {
        val actual = CanonicalUrl.normalize(
            "https://example.com/a/../news/?b=2&a=1"
        )
        assertEquals("https://example.com/news/?b=2&a=1", actual)
    }

    @Test
    fun rejectsNonHttpSchemes() {
        assertThrows(IllegalArgumentException::class.java) {
            CanonicalUrl.normalize("javascript:alert(1)")
        }
    }

    @Test
    fun rejectsCredentialsInUrl() {
        assertThrows(IllegalArgumentException::class.java) {
            CanonicalUrl.normalize("https://user:password@example.com/news")
        }
    }
}
