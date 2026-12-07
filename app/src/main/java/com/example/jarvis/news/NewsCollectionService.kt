package com.example.jarvis.news

import com.example.jarvis.news.core.CanonicalUrl
import com.example.jarvis.news.core.ContentFingerprint
import com.example.jarvis.news.core.ReportWindow
import com.example.jarvis.news.core.RssFeedParser
import com.example.jarvis.news.data.NewsArticleEntity
import com.example.jarvis.news.data.NewsArticleRevisionEntity
import com.example.jarvis.news.data.NewsCollectionRunEntity
import com.example.jarvis.news.data.NewsFeedCheckpointEntity
import com.example.jarvis.news.data.NewsRepository
import com.example.jarvis.news.data.NewsSourceEntity
import com.example.jarvis.news.data.NewsSourceSightingEntity
import com.example.jarvis.news.data.RawFeedObservationEntity
import com.example.jarvis.news.network.SafeFeedHttpClient
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.time.Clock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class NewsCollectionResult(
    val runId: String,
    val expectedSources: Int,
    val successfulSources: Int,
    val failedSources: Int,
    val newPublications: Int,
    val materialUpdates: Int,
    val rejectedItems: Int,
    val status: String
)

/**
 * Executes one explicitly bounded report window.
 *
 * It collects only approved source-registry entries. Each successful source
 * fetch is committed atomically with its checkpoint; failed sources leave
 * their checkpoints unchanged. Publication and update discovery are separate.
 */
class NewsCollectionService(
    private val repository: NewsRepository,
    private val httpClient: SafeFeedHttpClient,
    private val clock: Clock = Clock.systemUTC()
) {
    suspend fun collect(window: ReportWindow, runId: String): NewsCollectionResult {
        require(runId.isNotBlank())
        val startedAt = clock.millis()
        repository.applyRetention(startedAt)
        val sources = repository.getApprovedSources()
        repository.recordCollectionRun(
            NewsCollectionRunEntity(
                runId = runId,
                windowStart = window.startInclusive.toEpochMilli(),
                windowEnd = window.endExclusive.toEpochMilli(),
                startedAt = startedAt,
                status = "RUNNING",
                expectedSources = sources.size
            )
        )

        var successful = 0
        var failed = 0
        var publications = 0
        var updates = 0
        var rejected = 0
        val failures = mutableListOf<String>()

        for (source in sources) {
            try {
                val checkpoint = repository.getCheckpoint(source.sourceId)
                val response = withContext(Dispatchers.IO) { httpClient.fetch(source, checkpoint) }
                val fetchedAt = clock.millis()

                if (response.statusCode == 304) {
                    val previous = checkpoint
                        ?: throw IllegalStateException("Received HTTP 304 without a prior committed checkpoint")
                    repository.recordNotModified(
                        previous.copy(
                            etag = response.etag ?: previous.etag,
                            lastModified = response.lastModified ?: previous.lastModified,
                            lastSuccessfulFetchAt = fetchedAt
                        )
                    )
                    successful++
                    continue
                }

                val parsed = RssFeedParser.parse(
                    String(response.body, StandardCharsets.UTF_8)
                )
                val observationId = sha256(
                    "${source.sourceId}\n$fetchedAt\n${sha256(response.body)}"
                )
                val articles = linkedMapOf<String, NewsArticleEntity>()
                val revisions = linkedMapOf<String, NewsArticleRevisionEntity>()
                val sightings = linkedMapOf<String, NewsSourceSightingEntity>()
                val seenUrls = mutableSetOf<String>()
                var sourcePublications = 0
                var sourceUpdates = 0

                for (item in parsed) {
                    val canonicalUrl = try {
                        CanonicalUrl.normalize(item.link)
                    } catch (_: IllegalArgumentException) {
                        rejected++
                        continue
                    }
                    if (!seenUrls.add(canonicalUrl)) {
                        rejected++
                        continue
                    }

                    val articleId = sha256(canonicalUrl)
                    val title = item.title.take(MAX_TITLE_CHARS)
                    val description = item.description?.take(MAX_DESCRIPTION_CHARS)
                    val fingerprint = ContentFingerprint.sha256(
                        title + "\n" + description.orEmpty()
                    )
                    val publishedAt = item.publishedAt?.toEpochMilli()
                    val updatedAt = item.updatedAt?.toEpochMilli()
                    val previousArticle = repository.getArticleByCanonicalUrl(canonicalUrl)
                    val previousRevision = repository.getLatestRevision(articleId, source.sourceId)
                    val isNewPublication = item.publishedAt != null && window.contains(item.publishedAt)
                    val isMaterialUpdate = previousRevision != null &&
                        previousRevision.contentSha256 != fingerprint &&
                        item.updatedAt != null &&
                        window.contains(item.updatedAt)

                    if (isNewPublication) sourcePublications++
                    if (isMaterialUpdate) sourceUpdates++

                    articles[articleId] = NewsArticleEntity(
                        articleId = articleId,
                        canonicalUrl = canonicalUrl,
                        firstSeenAt = minOf(previousArticle?.firstSeenAt ?: fetchedAt, fetchedAt),
                        publishedAt = publishedAt ?: previousArticle?.publishedAt,
                        eventTime = previousArticle?.eventTime,
                        lastUpdatedAt = listOfNotNull(previousArticle?.lastUpdatedAt, updatedAt).maxOrNull(),
                        languageTag = itemLanguageFallback(source)
                    )

                    val sameRevision = previousRevision?.contentSha256 == fingerprint
                    if (!sameRevision) {
                        val revisionId = sha256(
                            "${source.sourceId}\n$articleId\n$fingerprint\n${updatedAt ?: publishedAt ?: 0L}"
                        )
                        revisions[revisionId] = NewsArticleRevisionEntity(
                            revisionId = revisionId,
                            articleId = articleId,
                            sourceId = source.sourceId,
                            observationId = observationId,
                            title = title,
                            description = description,
                            contentSha256 = fingerprint,
                            publishedAt = publishedAt,
                            updatedAt = updatedAt,
                            observedAt = fetchedAt
                        )
                    }

                    val sightingId = sha256("${source.sourceId}\n$articleId\n$observationId")
                    sightings[sightingId] = NewsSourceSightingEntity(
                        sightingId = sightingId,
                        articleId = articleId,
                        sourceId = source.sourceId,
                        observationId = observationId,
                        originalUrl = item.link.take(MAX_URL_CHARS),
                        originGroupId = source.originGroupId,
                        seenAt = fetchedAt
                    )
                }

                val responseHash = sha256(response.body)
                val checkpointAfterFetch = NewsFeedCheckpointEntity(
                    sourceId = source.sourceId,
                    etag = response.etag,
                    lastModified = response.lastModified,
                    cursor = checkpoint?.cursor,
                    lastSuccessfulFetchAt = fetchedAt,
                    lastObservationId = observationId
                )
                repository.commitSuccessfulFetch(
                    observation = RawFeedObservationEntity(
                        observationId = observationId,
                        sourceId = source.sourceId,
                        fetchedAt = fetchedAt,
                        httpStatus = response.statusCode,
                        contentType = response.contentType,
                        responseSha256 = responseHash,
                        responseBytes = response.body.size,
                        etag = response.etag,
                        lastModified = response.lastModified,
                        rawPayload = response.body
                    ),
                    articles = articles.values.toList(),
                    revisions = revisions.values.toList(),
                    sightings = sightings.values.toList(),
                    checkpoint = checkpointAfterFetch
                )
                publications += sourcePublications
                updates += sourceUpdates
                successful++
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                failed++
                failures += "${source.sourceId}: ${error.message ?: error.javaClass.simpleName}"
            }
        }

        val status = when {
            sources.isEmpty() -> "NO_APPROVED_SOURCES"
            failed == 0 -> "COMPLETED"
            successful == 0 -> "FAILED"
            else -> "PARTIAL"
        }
        val manifest = buildManifest(sources.size, successful, failures, rejected, publications, updates)
        repository.recordCollectionRun(
            NewsCollectionRunEntity(
                runId = runId,
                windowStart = window.startInclusive.toEpochMilli(),
                windowEnd = window.endExclusive.toEpochMilli(),
                startedAt = startedAt,
                finishedAt = clock.millis(),
                status = status,
                expectedSources = sources.size,
                successfulSources = successful,
                failedSources = failed,
                acceptedArticles = publications + updates,
                rejectedRecords = rejected,
                coverageManifestJson = manifest
            )
        )
        return NewsCollectionResult(
            runId = runId,
            expectedSources = sources.size,
            successfulSources = successful,
            failedSources = failed,
            newPublications = publications,
            materialUpdates = updates,
            rejectedItems = rejected,
            status = status
        )
    }

    private fun itemLanguageFallback(source: NewsSourceEntity): String =
        source.languageTag.takeIf { it.isNotBlank() } ?: "und"

    private fun buildManifest(expected: Int, successful: Int, failures: List<String>, rejected: Int, publications: Int, updates: Int): String {
        val safeFailures = failures.joinToString(",") { "\" ${jsonEscape(it)}\"" }
        return """{"expectedSources":$expected,"successfulSources":$successful,"failedSources":${failures.size},"rejectedRecords":$rejected,"newPublications":$publications,"materialUpdates":$updates,"failures":[$safeFailures]}"""
    }

    private fun jsonEscape(value: String): String = buildString {
        value.forEach { char ->
            when (char) {
                '\\' -> append("\\\\")
                '"' -> append("\\\"")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> if (char.code < 0x20) append(' ') else append(char)
            }
        }
    }

    private fun sha256(value: String): String =
        sha256(value.toByteArray(StandardCharsets.UTF_8))

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256")
            .digest(bytes)
            .joinToString("") { "%02x".format(it) }

    companion object {
        private const val MAX_TITLE_CHARS = 10_000
        private const val MAX_DESCRIPTION_CHARS = 40_000
        private const val MAX_URL_CHARS = 4_096
    }
}
