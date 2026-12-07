package com.example.jarvis.news.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction

@Dao
interface NewsDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putSource(source: NewsSourceEntity)

    @Query("SELECT * FROM news_sources WHERE enabled = 1 AND approvedAt IS NOT NULL ORDER BY sourceId")
    suspend fun getApprovedEnabledSources(): List<NewsSourceEntity>

    @Query("SELECT * FROM news_sources WHERE sourceId = :sourceId LIMIT 1")
    suspend fun getSource(sourceId: String): NewsSourceEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertRawObservation(observation: RawFeedObservationEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertArticles(articles: List<NewsArticleEntity>)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertRevisions(revisions: List<NewsArticleRevisionEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSightings(sightings: List<NewsSourceSightingEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun replaceCheckpoint(checkpoint: NewsFeedCheckpointEntity)

    @Transaction
    suspend fun recordNotModified(checkpoint: NewsFeedCheckpointEntity) {
        replaceCheckpoint(checkpoint)
    }

    @Query("SELECT * FROM news_feed_checkpoints WHERE sourceId = :sourceId LIMIT 1")
    suspend fun getCheckpoint(sourceId: String): NewsFeedCheckpointEntity?

    @Query("SELECT * FROM news_articles WHERE canonicalUrl = :canonicalUrl LIMIT 1")
    suspend fun getArticleByCanonicalUrl(canonicalUrl: String): NewsArticleEntity?

    @Query("SELECT * FROM news_article_revisions WHERE articleId = :articleId AND sourceId = :sourceId ORDER BY observedAt DESC LIMIT 1")
    suspend fun getLatestRevision(articleId: String, sourceId: String): NewsArticleRevisionEntity?

    @Query("SELECT * FROM news_article_revisions WHERE articleId = :articleId AND sourceId = :sourceId AND contentSha256 = :contentSha256 LIMIT 1")
    suspend fun getRevisionByFingerprint(articleId: String, sourceId: String, contentSha256: String): NewsArticleRevisionEntity?

    @Query("SELECT COUNT(*) FROM news_articles")
    suspend fun countArticles(): Int

    @Query("SELECT COUNT(*) FROM news_article_revisions")
    suspend fun countRevisions(): Int

    @Query("SELECT COUNT(*) FROM news_source_sightings")
    suspend fun countSightings(): Int

    /**
     * The checkpoint is advanced in the same SQLite transaction as every
     * observation, article, revision and source sighting from that fetch.
     * If any insert fails, Room rolls back the complete transaction.
     */
    @Transaction
    suspend fun commitSuccessfulFetch(
        observation: RawFeedObservationEntity,
        articles: List<NewsArticleEntity>,
        revisions: List<NewsArticleRevisionEntity>,
        sightings: List<NewsSourceSightingEntity>,
        checkpoint: NewsFeedCheckpointEntity
    ) {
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
        insertRawObservation(observation)
        upsertArticles(articles)
        insertRevisions(revisions)
        upsertSightings(sightings)
        replaceCheckpoint(checkpoint)
    }

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putCollectionRun(run: NewsCollectionRunEntity)

    @Query("SELECT * FROM news_collection_runs WHERE runId = :runId LIMIT 1")
    suspend fun getCollectionRun(runId: String): NewsCollectionRunEntity?

    @Query("SELECT * FROM news_collection_runs ORDER BY startedAt DESC LIMIT :limit")
    suspend fun getRecentCollectionRuns(limit: Int = 30): List<NewsCollectionRunEntity>

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun putClaim(claim: NewsClaimEntity)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun putEvidence(evidence: List<NewsEvidenceEntity>)

    @Transaction
    suspend fun persistVerifiedClaim(claim: NewsClaimEntity, evidence: List<NewsEvidenceEntity>) {
        require(claim.verificationStatus == "VERIFIED")
        require(evidence.isNotEmpty())
        require(evidence.all { it.claimId == claim.claimId })
        putClaim(claim)
        putEvidence(evidence)
    }

    @Query("SELECT * FROM news_claims WHERE claimId = :claimId LIMIT 1")
    suspend fun getClaim(claimId: String): NewsClaimEntity?

    @Query("SELECT * FROM news_evidence WHERE claimId = :claimId ORDER BY createdAt")
    suspend fun getEvidenceForClaim(claimId: String): List<NewsEvidenceEntity>

    /** Keep source metadata and evidence permanently; clear only raw payload bytes after 90 days. */
    @Query("UPDATE raw_feed_observations SET rawPayload = NULL WHERE fetchedAt < :cutoff AND rawPayload IS NOT NULL")
    suspend fun clearExpiredRawPayloads(cutoff: Long): Int

    @Query("SELECT COUNT(*) FROM raw_feed_observations WHERE rawPayload IS NOT NULL")
    suspend fun countRetainedRawPayloads(): Int
}
