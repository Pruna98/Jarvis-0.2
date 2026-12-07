package com.example.jarvis.news.network

import com.example.jarvis.news.data.NewsSourceEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress

class FeedEndpointPolicyTest {
    private fun source(
        url: String = "https://feeds.example.org/world.xml",
        allowedHost: String = "feeds.example.org",
        enabled: Boolean = true,
        approvedAt: Long? = 1L
    ) = NewsSourceEntity(
        sourceId = "test-source",
        displayName = "Test source",
        feedUrl = url,
        allowedHost = allowedHost,
        languageTag = "en",
        regionCode = "GLOBAL",
        enabled = enabled,
        approvedAt = approvedAt
    )

    @Test
    fun acceptsOnlyApprovedHttpsHostAndPort() {
        val result = FeedEndpointPolicy.validate(source())
        assertEquals("feeds.example.org", result.host)
        assertEquals(443, result.port)
    }

    @Test
    fun rejectsUnapprovedHostAndRedirectStyleHostSubstitution() {
        assertThrows(FeedPolicyException::class.java) {
            FeedEndpointPolicy.validate(source(url = "https://evil.example/world.xml"))
        }
        assertThrows(FeedPolicyException::class.java) {
            FeedEndpointPolicy.validate(source(url = "https://feeds.example.org.evil.test/world.xml"))
        }
    }

    @Test
    fun rejectsHttpCredentialsFragmentsAndNonStandardPorts() {
        listOf(
            "http://feeds.example.org/world.xml",
            "https://user:pass@feeds.example.org/world.xml",
            "https://feeds.example.org:8443/world.xml",
            "https://feeds.example.org/world.xml#fragment",
            "https://feeds.example.org/world.xml?token=secret"
        ).forEach { url ->
            assertThrows(FeedPolicyException::class.java) {
                FeedEndpointPolicy.validate(source(url = url))
            }
        }
    }

    @Test
    fun rejectsUnapprovedOrDisabledSources() {
        assertThrows(FeedPolicyException::class.java) {
            FeedEndpointPolicy.validate(source(enabled = false))
        }
        assertThrows(FeedPolicyException::class.java) {
            FeedEndpointPolicy.validate(source(approvedAt = null))
        }
    }

    @Test
    fun rejectsPrivateLoopbackLinkLocalAndDocumentationIpv4() {
        listOf("10.0.0.1", "127.0.0.1", "169.254.1.1", "192.168.1.2", "203.0.113.8")
            .forEach { ip ->
                assertFalse(ip, PublicAddressPolicy.isPublic(InetAddress.getByName(ip)))
            }
    }

    @Test
    fun acceptsPublicIpv4() {
        assertTrue(PublicAddressPolicy.isPublic(InetAddress.getByName("8.8.8.8")))
    }

    @Test
    fun rejectsMixedDnsAnswersRatherThanSelectingThePublicOne() {
        assertThrows(FeedPolicyException::class.java) {
            PublicAddressPolicy.requireAllPublic(
                listOf(
                    InetAddress.getByName("8.8.8.8"),
                    InetAddress.getByName("127.0.0.1")
                )
            )
        }
    }

    @Test
    fun rejectsIpv6LoopbackAndDocumentationRanges() {
        assertFalse(PublicAddressPolicy.isPublic(InetAddress.getByName("::1")))
        assertFalse(PublicAddressPolicy.isPublic(InetAddress.getByName("2001:db8::1")))
        assertFalse(PublicAddressPolicy.isPublic(InetAddress.getByName("3fff::1")))
        assertFalse(PublicAddressPolicy.isPublic(InetAddress.getByName("2002::1")))
    }

    @Test
    fun rejectsEmptyDnsAnswers() {
        assertThrows(FeedPolicyException::class.java) {
            PublicAddressPolicy.requireAllPublic(emptyList())
        }
    }
}
