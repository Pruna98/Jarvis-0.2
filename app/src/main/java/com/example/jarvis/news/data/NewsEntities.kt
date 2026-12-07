package com.example.jarvis.news.data

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * News Intelligence has its own database and deliberately has no foreign keys
 * or DAO access to Jarvis's personal archive.
 */
@Entity(
    tableName = "news_sources",
    indices = [Index(value = ["enabled", "approvedAt"])]
)
data class NewsSourceEntity(
    @PrimaryKey val sourceId: String,
    val displayName: String,
    val feedUrl: String,
    val allowedHost: String,
    val languageTag: String,
    val regionCode: String,
    val topicTagsCsv: String = "",
    val originGroupId: String? = null,
    val enabled: Boolean = false,
    /** Null means the endpoint has not passed the source approval process. */
    val approvedAt: Long? = null,
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "raw_feed_observations",
    foreignKeys = [ForeignKey(
        entity = NewsSourceEntity::class,
        parentColumns = ["sourceId"],
        childColumns = ["sourceId"],
        onDelete = ForeignKey.RESTRICT
    )],
    indices = [Index(value = ["sourceId", "fetchedAt"]), Index(value = ["fetchedAt"])]
)
data class RawFeedObservationEntity(
    @PrimaryKey val observationId: String,
    val sourceId: String,
    val fetchedAt: Long,
    val httpStatus: Int,
    val contentType: String,
    val responseSha256: String,
    val responseBytes: Int,
    val etag: String? = null,
    val lastModified: String? = null,
    /** Original response bytes; payload is cleared after the configured 90-day period. */
    val rawPayload: ByteArray? = null
)

@Entity(
    tableName = "news_articles",
    indices = [Index(value = ["canonicalUrl"], unique = true), Index(value = ["publishedAt"])]
)
data class NewsArticleEntity(
    @PrimaryKey val articleId: String,
    val canonicalUrl: String,
    val firstSeenAt: Long,
    val publishedAt: Long?,
    val eventTime: Long? = null,
    val lastUpdatedAt: Long? = null,
    val languageTag: String? = null
)

@Entity(
    tableName = "news_article_revisions",
    foreignKeys = [
        ForeignKey(entity = NewsArticleEntity::class, parentColumns = ["articleId"], childColumns = ["articleId"], onDelete = ForeignKey.RESTRICT),
        ForeignKey(entity = NewsSourceEntity::class, parentColumns = ["sourceId"], childColumns = ["sourceId"], onDelete = ForeignKey.RESTRICT),
        ForeignKey(entity = RawFeedObservationEntity::class, parentColumns = ["observationId"], childColumns = ["observationId"], onDelete = ForeignKey.RESTRICT)
    ],
    indices = [
        Index(value = ["articleId", "observedAt"]),
        Index(value = ["sourceId", "observedAt"]),
        Index(value = ["observationId"])
    ]
)
data class NewsArticleRevisionEntity(
    @PrimaryKey val revisionId: String,
    val articleId: String,
    val sourceId: String,
    val observationId: String,
    val title: String,
    val description: String?,
    val contentSha256: String,
    val publishedAt: Long?,
    val updatedAt: Long?,
    val observedAt: Long
)

@Entity(
    tableName = "news_source_sightings",
    foreignKeys = [
        ForeignKey(entity = NewsArticleEntity::class, parentColumns = ["articleId"], childColumns = ["articleId"], onDelete = ForeignKey.RESTRICT),
        ForeignKey(entity = NewsSourceEntity::class, parentColumns = ["sourceId"], childColumns = ["sourceId"], onDelete = ForeignKey.RESTRICT),
        ForeignKey(entity = RawFeedObservationEntity::class, parentColumns = ["observationId"], childColumns = ["observationId"], onDelete = ForeignKey.RESTRICT)
    ],
    indices = [
        Index(value = ["articleId", "sourceId"]),
        Index(value = ["sourceId", "seenAt"]),
        Index(value = ["observationId"])
    ]
)
data class NewsSourceSightingEntity(
    @PrimaryKey val sightingId: String,
    val articleId: String,
    val sourceId: String,
    val observationId: String,
    val originalUrl: String,
    val originGroupId: String?,
    val seenAt: Long
)

@Entity(
    tableName = "news_feed_checkpoints",
    foreignKeys = [ForeignKey(entity = NewsSourceEntity::class, parentColumns = ["sourceId"], childColumns = ["sourceId"], onDelete = ForeignKey.RESTRICT)]
)
data class NewsFeedCheckpointEntity(
    @PrimaryKey val sourceId: String,
    val etag: String? = null,
    val lastModified: String? = null,
    val cursor: String? = null,
    val lastSuccessfulFetchAt: Long,
    val lastObservationId: String
)

@Entity(
    tableName = "news_collection_runs",
    indices = [Index(value = ["windowStart", "windowEnd"]), Index(value = ["startedAt"])]
)
data class NewsCollectionRunEntity(
    @PrimaryKey val runId: String,
    val windowStart: Long,
    val windowEnd: Long,
    val startedAt: Long,
    val finishedAt: Long? = null,
    val status: String,
    val expectedSources: Int = 0,
    val successfulSources: Int = 0,
    val failedSources: Int = 0,
    val acceptedArticles: Int = 0,
    val rejectedRecords: Int = 0,
    val coverageManifestJson: String = "{}"
)

@Entity(
    tableName = "news_claims",
    indices = [Index(value = ["eventId"]), Index(value = ["verificationStatus"])]
)
data class NewsClaimEntity(
    @PrimaryKey val claimId: String,
    val eventId: String,
    val normalizedText: String,
    val verificationStatus: String,
    val verificationPolicyVersion: String,
    val verificationExplanation: String,
    val createdAt: Long
)

@Entity(
    tableName = "news_evidence",
    foreignKeys = [
        ForeignKey(entity = NewsClaimEntity::class, parentColumns = ["claimId"], childColumns = ["claimId"], onDelete = ForeignKey.RESTRICT),
        ForeignKey(entity = NewsSourceSightingEntity::class, parentColumns = ["sightingId"], childColumns = ["sourceSightingId"], onDelete = ForeignKey.RESTRICT)
    ],
    indices = [Index(value = ["claimId"]), Index(value = ["sourceSightingId"])]
)
data class NewsEvidenceEntity(
    @PrimaryKey val evidenceId: String,
    val claimId: String,
    val sourceSightingId: String,
    val role: String,
    /** Serialized dimension-by-dimension scope assessment, never a single Boolean. */
    val scopeAssessmentJson: String,
    val excerpt: String?,
    val excerptSha256: String?,
    val createdAt: Long
)
