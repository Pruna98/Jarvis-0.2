package com.example.jarvis.news.data

import androidx.room.withTransaction
import com.example.jarvis.news.network.FeedEndpointPolicy
import com.example.jarvis.news.core.ClaimVerificationPolicy
import com.example.jarvis.news.core.ClaimVerificationResult
import com.example.jarvis.news.core.ClaimVerificationStatus
import java.time.Duration

class NewsRepository(
    private val database: NewsIntelligenceDatabase
) {
    private val dao = database.newsDao()

    suspend fun registerSource(source: NewsSourceEntity) {
        require(source.sourceId.isNotBlank())
        require(source.displayName.isNotBlank())
        require(source.allowedHost.isNotBlank())
        require(source.languageTag.isNotBlank())
        // Registration alone never activates a source.
        dao.putSource(source.copy(enabled = false, approvedAt = null))
    }

    suspend fun approveSource(sourceId: String, approvedAt: Long = System.currentTimeMillis()) {
        val existing = dao.getSource(sourceId)
            ?: throw IllegalArgumentException("Unknown news source: $sourceId")
        val approved = existing.copy(enabled = true, approvedAt = approvedAt)
        FeedEndpointPolicy.validate(approved)
        dao.putSource(approved)
    }

    suspend fun disableSource(sourceId: String) {
        val existing = dao.getSource(sourceId) ?: return
        dao.putSource(existing.copy(enabled = false))
    }

    suspend fun getApprovedSources(): List<NewsSourceEntity> =
        dao.getApprovedEnabledSources()

    suspend fun getCheckpoint(sourceId: String): NewsFeedCheckpointEntity? =
        dao.getCheckpoint(sourceId)

    suspend fun getArticleByCanonicalUrl(canonicalUrl: String): NewsArticleEntity? =
        dao.getArticleByCanonicalUrl(canonicalUrl)

    suspend fun getLatestRevision(articleId: String, sourceId: String): NewsArticleRevisionEntity? =
        dao.getLatestRevision(articleId, sourceId)

    suspend fun recordNotModified(checkpoint: NewsFeedCheckpointEntity) =
        dao.replaceCheckpoint(checkpoint)

    suspend fun recordCollectionRun(run: NewsCollectionRunEntity) =
        dao.putCollectionRun(run)

    suspend fun getRecentRuns(limit: Int = 30): List<NewsCollectionRunEntity> =
        dao.getRecentCollectionRuns(limit.coerceIn(1, 200))

    /**
     * A caller may advance a feed checkpoint only through this method.
     * The DB transaction makes article persistence and checkpoint movement atomic.
     */
    suspend fun commitSuccessfulFetch(
        observation: RawFeedObservationEntity,
        articles: List<NewsArticleEntity>,
        revisions: List<NewsArticleRevisionEntity>,
        sightings: List<NewsSourceSightingEntity>,
        checkpoint: NewsFeedCheckpointEntity
    ) {
        require(observation.httpStatus == 200)
        require(observation.responseBytes in 0..(2 * 1024 * 1024))
        require(observation.rawPayload?.size == observation.responseBytes)
        require(observation.responseSha256.matches(Regex("[0-9a-f]{64}")))
        require(checkpoint.lastSuccessfulFetchAt == observation.fetchedAt)
        require(observation.sourceId == checkpoint.sourceId)
        require(observation.observationId == checkpoint.lastObservationId)
        require(revisions.all { revision ->
            revision.observationId == observation.observationId &&
                revision.sourceId == observation.sourceId &&
                articles.any { it.articleId == revision.articleId }
        })
        require(sightings.all { sighting ->
            sighting.observationId == observation.observationId &&
                sighting.sourceId == observation.sourceId &&
                articles.any { it.articleId == sighting.articleId }
        })
        require(articles.map { it.articleId }.distinct().size == articles.size)
        database.withTransaction {
            dao.insertRawObservation(observation)
            dao.upsertArticles(articles)
            dao.insertRevisions(revisions)
            dao.upsertSightings(sightings)
            dao.replaceCheckpoint(checkpoint)
        }
    }

    /**
     * Only a claim already VERIFIED by the dedicated evidence policy may be
     * persisted through this API. Evidence rows are retained indefinitely.
     */
    suspend fun persistVerifiedClaim(
        claim: NewsClaimEntity,
        evidence: List<NewsEvidenceEntity>,
        verification: ClaimVerificationResult
    ) {
        require(verification.policyVersion == ClaimVerificationPolicy.VERSION)
        require(verification.status == ClaimVerificationStatus.VERIFIED)
        require(claim.verificationStatus == ClaimVerificationStatus.VERIFIED.name)
        require(claim.verificationPolicyVersion == verification.policyVersion)
        require(claim.verificationExplanation == verification.explanation)
        require(verification.contradictingEvidenceIds.isEmpty())
        val expectedEvidenceIds = verification.supportingEvidenceIds.toSet()
        require(evidence.isNotEmpty())
        require(evidence.size == expectedEvidenceIds.size)
        require(evidence.map { it.evidenceId }.toSet() == expectedEvidenceIds)
        require(evidence.all { it.claimId == claim.claimId && it.role == "SUPPORTS" && it.scopeAssessmentJson.isNotBlank() })
        database.withTransaction {
            dao.putClaim(claim)
            dao.putEvidence(evidence)
        }
    }

    suspend fun applyRetention(nowMillis: Long = System.currentTimeMillis()): Int {
        val cutoff = nowMillis - NewsRetentionPolicy.rawOriginalRetention.toMillis()
        return dao.clearExpiredRawPayloads(cutoff)
    }

    suspend fun countRetainedOriginals(): Int = dao.countRetainedRawPayloads()
}

object NewsRetentionPolicy {
    /** Original fetched source snapshots are retained for 90 days. */
    val rawOriginalRetention: Duration = Duration.ofDays(90)

    /** Claims, verification records, evidence and analytical outputs have no automatic expiry. */
    const val EVIDENCE_RETENTION_IS_PERMANENT = true
}
