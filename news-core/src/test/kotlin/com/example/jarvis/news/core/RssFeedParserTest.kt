package com.example.jarvis.news.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class RssFeedParserTest {
    @Test
    fun parsesRssItemsAndRfc822PublicationDates() {
        val xml = """
            <?xml version="1.0"?>
            <rss version="2.0"><channel>
              <item>
                <guid>story-1</guid>
                <title>Headline</title>
                <link>https://example.org/story/1?utm_source=rss</link>
                <description>Summary text</description>
                <pubDate>Sun, 06 Dec 2026 10:15:00 GMT</pubDate>
              </item>
            </channel></rss>
        """.trimIndent()

        val item = RssFeedParser.parse(xml).single()
        assertEquals("story-1", item.guid)
        assertEquals("Headline", item.title)
        assertEquals("Summary text", item.description)
        assertEquals("https://example.org/story/1?utm_source=rss", item.link)
        assertEquals(Instant.parse("2026-12-06T10:15:00Z"), item.publishedAt)
    }

    @Test
    fun parsesAtomEntriesAndIsoDates() {
        val xml = """
            <feed xmlns="http://www.w3.org/2005/Atom">
              <entry>
                <id>tag:example.org,2026:story-2</id>
                <title>Atom headline</title>
                <link rel="alternate" href="https://example.org/story/2"/>
                <published>2026-12-06T10:00:00Z</published>
                <updated>2026-12-06T11:00:00Z</updated>
                <summary>Atom summary</summary>
              </entry>
            </feed>
        """.trimIndent()

        val item = RssFeedParser.parse(xml).single()
        assertEquals("Atom headline", item.title)
        assertEquals("https://example.org/story/2", item.link)
        assertEquals(Instant.parse("2026-12-06T10:00:00Z"), item.publishedAt)
        assertEquals(Instant.parse("2026-12-06T11:00:00Z"), item.updatedAt)
    }

    @Test
    fun atomUpdatedWithoutPublishedDoesNotBecomePublicationTime() {
        val xml = """
            <feed xmlns="http://www.w3.org/2005/Atom">
              <entry>
                <id>tag:example.org,2020:old-story</id>
                <title>Old story updated today</title>
                <link rel="alternate" href="https://example.org/old-story"/>
                <updated>2026-12-07T10:00:00Z</updated>
              </entry>
            </feed>
        """.trimIndent()

        val item = RssFeedParser.parse(xml).single()
        assertNull(item.publishedAt)
        assertEquals(Instant.parse("2026-12-07T10:00:00Z"), item.updatedAt)
    }

    @Test
    fun skipsEntriesWithoutTitleOrLinkAndKeepsUnknownDatesUnknown() {
        val xml = """
            <rss><channel>
              <item><title>No link</title><pubDate>Sun, 06 Dec 2026 10:15:00 GMT</pubDate></item>
              <item><title>No date</title><link>https://example.org/no-date</link></item>
            </channel></rss>
        """.trimIndent()

        val items = RssFeedParser.parse(xml)
        assertEquals(1, items.size)
        assertNull(items.single().publishedAt)
    }

    @Test
    fun doesNotTreatGenericRssDateAsAuthoritativePublicationTime() {
        val xml = """
            <rss><channel>
              <item>
                <title>Unqualified date</title>
                <link>https://example.org/unqualified-date</link>
                <date>2026-12-06T12:00:00Z</date>
              </item>
            </channel></rss>
        """.trimIndent()

        assertNull(RssFeedParser.parse(xml).single().publishedAt)
    }

    @Test
    fun parsesRdfItemsThatAreSiblingsOfTheChannel() {
        val xml = """
            <rdf:RDF xmlns:rdf="http://www.w3.org/1999/02/22-rdf-syntax-ns#">
              <channel><title>Feed metadata</title></channel>
              <item>
                <title>RDF headline</title>
                <link>https://example.org/rdf-story</link>
                <dc:date xmlns:dc="http://purl.org/dc/elements/1.1/">2026-12-06T12:00:00Z</dc:date>
              </item>
            </rdf:RDF>
        """.trimIndent()

        val item = RssFeedParser.parse(xml).single()
        assertEquals("RDF headline", item.title)
        assertEquals("https://example.org/rdf-story", item.link)
        assertEquals(Instant.parse("2026-12-06T12:00:00Z"), item.publishedAt)
    }

    @Test
    fun rejectsDoctypeAndExternalEntityPayloads() {
        val xml = """
            <?xml version="1.0"?>
            <!DOCTYPE rss [<!ENTITY xxe SYSTEM "file:///etc/passwd">]>
            <rss><channel><item><title>&xxe;</title><link>https://example.org/a</link></item></channel></rss>
        """.trimIndent()

        assertThrows(RssFeedParseException::class.java) {
            RssFeedParser.parse(xml)
        }
    }

    @Test
    fun rejectsUnsupportedRootAndOversizedDocuments() {
        assertThrows(RssFeedParseException::class.java) {
            RssFeedParser.parse("<html/>")
        }
        assertThrows(IllegalArgumentException::class.java) {
            RssFeedParser.parse("x".repeat(RssFeedParser.MAX_XML_BYTES + 1))
        }
    }
}
