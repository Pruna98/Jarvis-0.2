
package com.example.jarvis.news.core

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Instant

class ArticleDeduplicatorTest {
    private fun article(
        id: String,
        sourceId: String,
        url: String,
        hash: String
    ) = ArticleRecord(
        id = id,
        sourceId = sourceId,
        originalUrl = url,
        canonicalUrl = url,
        title = "Headline",
        contentSha256 = hash,
        publishedAt = Instant.parse("2026-12-07T01:00:00Z"),
        fetchedAt = Instant.parse("2026-12-07T01:05:00Z")
    )

    @Test
    fun sameCanonicalUrlIsSamePublication() {
        val incoming = article("new", "source-a", "https://a.test/story", "hash-2")
        val existing = listOf(article("old", "source-a", "https://a.test/story", "hash-1"))

        val result = ArticleDeduplicator.classify(incoming, existing)

        assertEquals(ArticleMatchKind.SAME_PUBLICATION, result.kind)
        assertEquals(listOf("old"), result.matchedArticleIds)
    }

    @Test
    fun identicalContentFromDifferentSourcesIsOnlySyndicationCandidate() {
        val incoming = article("new", "source-b", "https://b.test/story", "same-hash")
        val existing = listOf(article("old", "source-a", "https://a.test/story", "same-hash"))

        val result = ArticleDeduplicator.classify(incoming, existing)

        assertEquals(ArticleMatchKind.SYNDICATED_COPY_CANDIDATE, result.kind)
        assertEquals(listOf("old"), result.matchedArticleIds)
    }

    @Test
    fun identicalContentFromSameSourceIsSameSourceContent() {
        val incoming = article("new", "source-a", "https://a.test/new-url", "same-hash")
        val existing = listOf(article("old", "source-a", "https://a.test/old-url", "same-hash"))

        val result = ArticleDeduplicator.classify(incoming, existing)

        assertEquals(ArticleMatchKind.SAME_SOURCE_CONTENT, result.kind)
    }

    @Test
    fun differentContentAndUrlRemainSeparateArticles() {
        val incoming = article("new", "source-b", "https://b.test/story", "hash-b")
        val existing = listOf(article("old", "source-a", "https://a.test/story", "hash-a"))

        val result = ArticleDeduplicator.classify(incoming, existing)

        assertEquals(ArticleMatchKind.NEW_ARTICLE, result.kind)
        assertEquals(emptyList<String>(), result.matchedArticleIds)
    }
}
