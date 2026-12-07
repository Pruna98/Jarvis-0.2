package com.example.jarvis.news.core

import java.net.URI
import java.time.Instant

fun interface FeedFetcher {
    fun fetch(feedUrl: String): String
}

data class RssIngestionResult(
    val articles: List<ArticleRecord>,
    val excludedOutsideWindow: Int,
    val excludedWithoutPublicationDate: Int,
    val excludedInvalidLinks: Int,
    val duplicateCanonicalUrls: Int
)

/**
 * Transforms one already-fetched RSS/Atom document into deterministic article records.
 * Network policy, retries, persistence and scheduling remain the caller's responsibility.
 */
class RssIngestionAdapter(
    private val fetcher: FeedFetcher
) {
    fun ingest(
        source: NewsSource,
        feedUrl: String,
        window: ReportWindow,
        fetchedAt: Instant
    ): RssIngestionResult {
        require(source.id.isNotBlank()) { "Source ID must not be blank" }
        require(source.displayName.isNotBlank()) { "Source display name must not be blank" }
        validateFeedUrl(feedUrl)

        val xml = fetcher.fetch(feedUrl)
        val parsed = RssFeedParser.parse(xml)
        val accepted = mutableListOf<ArticleRecord>()
        var outsideWindow = 0
        var withoutDate = 0
        var invalidLinks = 0
        var duplicates = 0
        val seenCanonicalUrls = mutableSetOf<String>()

        parsed.forEach { item ->
            val publishedAt = item.publishedAt
            if (publishedAt == null) {
                withoutDate++
                return@forEach
            }
            if (!window.contains(publishedAt)) {
                outsideWindow++
                return@forEach
            }

            val canonicalUrl = try {
                CanonicalUrl.normalize(item.link)
            } catch (_: IllegalArgumentException) {
                invalidLinks++
                return@forEach
            }
            if (!seenCanonicalUrls.add(canonicalUrl)) {
                duplicates++
                return@forEach
            }

            val content = buildString {
                append(item.title)
                append('\n')
                append(item.description.orEmpty())
            }
            val articleId = ContentFingerprint.sha256("${source.id}\n$canonicalUrl")
            accepted += ArticleRecord(
                id = articleId,
                sourceId = source.id,
                originalUrl = item.link,
                canonicalUrl = canonicalUrl,
                title = item.title,
                contentSha256 = ContentFingerprint.sha256(content),
                publishedAt = publishedAt,
                fetchedAt = fetchedAt,
                updatedAt = item.updatedAt
            )
        }

        return RssIngestionResult(
            articles = accepted.sortedWith(
                compareByDescending<ArticleRecord> { it.publishedAt }
                    .thenBy { it.canonicalUrl }
            ),
            excludedOutsideWindow = outsideWindow,
            excludedWithoutPublicationDate = withoutDate,
            excludedInvalidLinks = invalidLinks,
            duplicateCanonicalUrls = duplicates
        )
    }

    private fun validateFeedUrl(feedUrl: String) {
        val uri = try {
            URI(feedUrl)
        } catch (exception: Exception) {
            throw IllegalArgumentException("Invalid feed URL", exception)
        }
        val scheme = uri.scheme?.lowercase()
        require(scheme == "http" || scheme == "https") {
            "Feed URL must use HTTP or HTTPS"
        }
        require(uri.host != null && uri.rawUserInfo == null) {
            "Feed URL must have a host and must not contain credentials"
        }
    }
}
