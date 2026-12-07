package com.example.jarvis.news.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class RssIngestionAdapterTest {
    private val xml = """
        <rss><channel>
          <item><title>Inside window</title><link>https://example.org/a?utm_source=x</link><pubDate>Sun, 06 Dec 2026 10:00:00 GMT</pubDate></item>
          <item><title>Duplicate URL</title><link>https://example.org/a</link><pubDate>Sun, 06 Dec 2026 11:00:00 GMT</pubDate></item>
          <item><title>Outside window</title><link>https://example.org/old</link><pubDate>Sat, 05 Dec 2026 01:00:00 GMT</pubDate></item>
          <item><title>Unknown date</title><link>https://example.org/unknown</link></item>
          <item><title>Bad scheme</title><link>javascript:alert(1)</link><pubDate>Sun, 06 Dec 2026 12:00:00 GMT</pubDate></item>
        </channel></rss>
    """.trimIndent()

    @Test
    fun ingestsOnlyDatedItemsInsideWindowAndCountsExclusions() {
        val result = RssIngestionAdapter(FeedFetcher { xml }).ingest(
            source = NewsSource("wire-a", "Wire A", "origin-a"),
            feedUrl = "https://example.org/feed.xml",
            window = ReportWindow(
                Instant.parse("2026-12-06T03:00:00Z"),
                Instant.parse("2026-12-07T03:00:00Z")
            ),
            fetchedAt = Instant.parse("2026-12-07T02:00:00Z")
        )

        assertEquals(1, result.articles.size)
        assertEquals("Inside window", result.articles.single().title)
        assertEquals("https://example.org/a", result.articles.single().canonicalUrl)
        assertEquals(Instant.parse("2026-12-06T10:00:00Z"), result.articles.single().publishedAt)
        assertEquals(null, result.articles.single().updatedAt)
        assertEquals(1, result.excludedOutsideWindow)
        assertEquals(1, result.excludedWithoutPublicationDate)
        assertEquals(1, result.excludedInvalidLinks)
        assertEquals(1, result.duplicateCanonicalUrls)
    }

    @Test
    fun stableArticleIdAndFingerprintAreDeterministic() {
        val adapter = RssIngestionAdapter(FeedFetcher { xml })
        val source = NewsSource("wire-a", "Wire A")
        val window = ReportWindow(
            Instant.parse("2026-12-06T03:00:00Z"),
            Instant.parse("2026-12-07T03:00:00Z")
        )
        val fetchedAt = Instant.parse("2026-12-07T02:00:00Z")

        val first = adapter.ingest(source, "https://example.org/feed", window, fetchedAt)
        val second = adapter.ingest(source, "https://example.org/feed", window, fetchedAt)
        assertEquals(first.articles.single().id, second.articles.single().id)
        assertEquals(first.articles.single().contentSha256, second.articles.single().contentSha256)
        assertTrue(first.articles.single().id.isNotBlank())
    }


    @Test
    fun preservesAtomPublishedAndUpdatedTimestampsInArticleRecord() {
        val atom = """
            <feed xmlns="http://www.w3.org/2005/Atom">
              <entry>
                <id>tag:example.org,2020:old-story</id>
                <title>Old story updated today</title>
                <link rel="alternate" href="https://example.org/old-story"/>
                <published>2020-01-02T10:00:00Z</published>
                <updated>2026-12-07T10:00:00Z</updated>
              </entry>
            </feed>
        """.trimIndent()

        val result = RssIngestionAdapter(FeedFetcher { atom }).ingest(
            source = NewsSource("wire-atom", "Atom Wire"),
            feedUrl = "https://example.org/feed.atom",
            window = ReportWindow(
                Instant.parse("2019-01-01T00:00:00Z"),
                Instant.parse("2027-01-01T00:00:00Z")
            ),
            fetchedAt = Instant.parse("2026-12-07T11:00:00Z")
        )

        val article = result.articles.single()
        assertEquals(Instant.parse("2020-01-02T10:00:00Z"), article.publishedAt)
        assertEquals(Instant.parse("2026-12-07T10:00:00Z"), article.updatedAt)
    }

    @Test
    fun rejectsNonHttpFeedUrlsBeforeFetching() {
        var fetched = false
        val adapter = RssIngestionAdapter(FeedFetcher {
            fetched = true
            xml
        })

        assertThrows(IllegalArgumentException::class.java) {
            adapter.ingest(
                NewsSource("wire-a", "Wire A"),
                "file:///tmp/feed.xml",
                ReportWindow.previous24Hours(Instant.parse("2026-12-07T03:00:00Z")),
                Instant.parse("2026-12-07T02:00:00Z")
            )
        }
        assertEquals(false, fetched)
    }
}
