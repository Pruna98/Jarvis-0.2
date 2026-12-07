package com.example.jarvis.news.core

import java.net.URI

enum class ScopeDimension {
    TIME,
    GEOGRAPHY,
    POPULATION,
    QUANTITY,
    UNIT,
    DENOMINATOR,
    METHOD,
    ATTRIBUTION,
    DEFINITION
}

enum class ScopeMatch {
    MATCH,
    MISMATCH,
    UNKNOWN,
    NOT_APPLICABLE
}

enum class VerificationEvidenceRole {
    SUPPORTS,
    CONTRADICTS,
    CONTEXT_ONLY
}

enum class ClaimVerificationStatus {
    VERIFIED,
    PARTIALLY_VERIFIED,
    CONTRADICTED,
    UNVERIFIED
}

data class EvidenceScopeAssessment(
    val dimensions: Map<ScopeDimension, ScopeMatch>,
    val explanation: String
) {
    fun isAdmissibleFor(requiredDimensions: Set<ScopeDimension>): Boolean =
        requiredDimensions.all { dimension ->
            when (dimensions[dimension] ?: ScopeMatch.UNKNOWN) {
                ScopeMatch.MATCH, ScopeMatch.NOT_APPLICABLE -> true
                ScopeMatch.MISMATCH, ScopeMatch.UNKNOWN -> false
            }
        }
}

data class VerificationEvidence(
    val evidenceId: String,
    val sourceId: String,
    val originGroupId: String?,
    val sourceUrl: String,
    val role: VerificationEvidenceRole,
    val scope: EvidenceScopeAssessment
)

data class ClaimVerificationResult(
    val status: ClaimVerificationStatus,
    val supportingEvidenceIds: List<String>,
    val contradictingEvidenceIds: List<String>,
    val independentSupportingOriginGroups: Set<String>,
    val independentContradictingOriginGroups: Set<String>,
    val explanation: String,
    val policyVersion: String
)

/**
 * Deterministic admission policy. It does not extract claims or decide whether
 * evidence text is true; it enforces scope, provenance and independence rules
 * after a separate evidence assessment has been produced.
 */
object ClaimVerificationPolicy {
    const val VERSION = "claim-verification-v1"
    const val DEFAULT_MIN_INDEPENDENT_ORIGINS = 2

    fun evaluate(
        evidence: Collection<VerificationEvidence>,
        requiredDimensions: Set<ScopeDimension>,
        minimumIndependentOrigins: Int = DEFAULT_MIN_INDEPENDENT_ORIGINS
    ): ClaimVerificationResult {
        require(requiredDimensions.isNotEmpty()) { "At least one claim-scope dimension must be evaluated" }
        require(minimumIndependentOrigins >= 2) {
            "At least two independent origin groups are required for VERIFIED"
        }
        require(evidence.map { it.evidenceId }.distinct().size == evidence.size) {
            "Evidence identifiers must be unique"
        }

        val admissible = evidence.filter { candidate ->
            candidate.evidenceId.isNotBlank() &&
                candidate.sourceId.isNotBlank() &&
                isValidSourceUrl(candidate.sourceUrl) &&
                candidate.scope.isAdmissibleFor(requiredDimensions)
        }
        val supporting = admissible.filter { it.role == VerificationEvidenceRole.SUPPORTS }
        val contradicting = admissible.filter { it.role == VerificationEvidenceRole.CONTRADICTS }
        val originGroups = supporting.mapNotNull { it.originGroupId?.trim()?.takeIf { group -> group.isNotEmpty() } }.toSet()
        val contradictingOriginGroups = contradicting.mapNotNull { it.originGroupId?.trim()?.takeIf { group -> group.isNotEmpty() } }.toSet()

        val status = when {
            contradicting.isNotEmpty() && supporting.isNotEmpty() -> ClaimVerificationStatus.PARTIALLY_VERIFIED
            contradictingOriginGroups.size >= minimumIndependentOrigins -> ClaimVerificationStatus.CONTRADICTED
            contradicting.isNotEmpty() -> ClaimVerificationStatus.UNVERIFIED
            originGroups.size >= minimumIndependentOrigins -> ClaimVerificationStatus.VERIFIED
            supporting.isNotEmpty() -> ClaimVerificationStatus.PARTIALLY_VERIFIED
            else -> ClaimVerificationStatus.UNVERIFIED
        }

        val explanation = when (status) {
            ClaimVerificationStatus.VERIFIED ->
                "Required scope dimensions match and support comes from ${originGroups.size} independent origin groups with no admissible contradiction."
            ClaimVerificationStatus.PARTIALLY_VERIFIED ->
                if (contradicting.isNotEmpty()) {
                    "Supporting and contradicting evidence coexist; a definitive status is blocked."
                } else {
                    "Supporting evidence exists, but the independent-origin threshold is not met."
                }
            ClaimVerificationStatus.CONTRADICTED ->
                "Admissible contradictory evidence comes from at least two independent origin groups and no admissible support exists."
            ClaimVerificationStatus.UNVERIFIED ->
                if (contradicting.isNotEmpty()) "Contradictory evidence exists, but it does not meet the independent-origin threshold for a definitive contradiction."
                else "No admissible scope-matching supporting evidence is available."
        }

        return ClaimVerificationResult(
            status = status,
            supportingEvidenceIds = supporting.map { it.evidenceId },
            contradictingEvidenceIds = contradicting.map { it.evidenceId },
            independentSupportingOriginGroups = originGroups,
            independentContradictingOriginGroups = contradictingOriginGroups,
            explanation = explanation,
            policyVersion = VERSION
        )
    }

    private fun isValidSourceUrl(value: String): Boolean = try {
        val uri = URI(value)
        (uri.scheme.equals("https", true) || uri.scheme.equals("http", true)) &&
            !uri.host.isNullOrBlank() &&
            uri.rawUserInfo == null
    } catch (_: Exception) {
        false
    }
}
