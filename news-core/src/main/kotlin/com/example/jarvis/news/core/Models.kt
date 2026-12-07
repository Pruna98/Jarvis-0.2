
package com.example.jarvis.news.core

import java.time.Instant

data class NewsSource(
    val id: String,
    val displayName: String,
    val declaredOriginGroupId: String? = null
)

data class ArticleRecord(
    val id: String,
    val sourceId: String,
    val originalUrl: String,
    val canonicalUrl: String,
    val title: String,
    val contentSha256: String,
    val publishedAt: Instant?,
    val fetchedAt: Instant,
    val language: String? = null,
    val eventTime: Instant? = null,
    val updatedAt: Instant? = null
)

enum class VerificationStatus {
    VERIFIED,
    PARTIALLY_VERIFIED,
    ATTRIBUTED_CLAIM,
    CONTRADICTED,
    UNVERIFIED,
    REFUTED
}

enum class EvidenceRole {
    SUPPORTS,
    CONTRADICTS,
    CONTEXT_ONLY
}

enum class AdmissionStatus {
    ADMITTED,
    BLOCKED
}

data class ClaimRecord(
    val id: String,
    val eventId: String,
    val normalizedText: String,
    val verificationStatus: VerificationStatus,
    val evidenceIds: List<String>
)

data class EvidenceRecord(
    val id: String,
    val claimId: String,
    val sourceId: String,
    val sourceUrl: String,
    val role: EvidenceRole,
    val scopeMatches: Boolean,
    val originGroupId: String? = null,
    val excerptSha256: String? = null
)

class AdmittedClaim internal constructor(
    val claim: ClaimRecord,
    val supportingEvidence: List<EvidenceRecord>
)

data class AdmissionDecision(
    val status: AdmissionStatus,
    val reason: String,
    val admittedClaim: AdmittedClaim? = null
)
