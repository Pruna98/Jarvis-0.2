
package com.example.jarvis.news.core

import java.net.URI

object FactAdmissionGate {
    fun evaluate(
        claim: ClaimRecord,
        availableEvidence: Collection<EvidenceRecord>
    ): AdmissionDecision {
        if (claim.verificationStatus != VerificationStatus.VERIFIED) {
            return blocked("Claim status is not VERIFIED")
        }

        if (claim.evidenceIds.isEmpty()) {
            return blocked("No evidence is linked to the claim")
        }

        if (claim.evidenceIds.distinct().size != claim.evidenceIds.size) {
            return blocked("Claim contains duplicate evidence identifiers")
        }

        if (availableEvidence.map { it.id }.distinct().size != availableEvidence.size) {
            return blocked("Evidence input contains duplicate identifiers")
        }

        val evidenceById = availableEvidence.associateBy { it.id }
        val missingIds = claim.evidenceIds.filterNot { evidenceById.containsKey(it) }
        if (missingIds.isNotEmpty()) {
            return blocked("One or more linked evidence records are missing")
        }

        val claimEvidence = availableEvidence.filter { it.claimId == claim.id }
        val linkedEvidence = claim.evidenceIds.map { evidenceById.getValue(it) }

        if (linkedEvidence.any { it.claimId != claim.id }) {
            return blocked("Evidence is linked to a different claim")
        }

        if (claimEvidence.any {
                it.role == EvidenceRole.CONTRADICTS && it.scopeMatches
            }) {
            return blocked("Relevant contradicting evidence is present")
        }

        val supportingEvidence = linkedEvidence.filter {
            it.role == EvidenceRole.SUPPORTS &&
                it.scopeMatches &&
                it.sourceId.isNotBlank() &&
                isHttpUrl(it.sourceUrl)
        }

        if (supportingEvidence.isEmpty()) {
            return blocked("No scope-matching supporting evidence with a valid source URL")
        }

        return AdmissionDecision(
            status = AdmissionStatus.ADMITTED,
            reason = "Verified claim has linked, scope-matching supporting evidence and no known relevant contradiction",
            admittedClaim = AdmittedClaim(claim, supportingEvidence)
        )
    }

    private fun isHttpUrl(value: String): Boolean {
        return try {
            val uri = URI(value)
            (uri.scheme.equals("http", ignoreCase = true) ||
                uri.scheme.equals("https", ignoreCase = true)) &&
                !uri.host.isNullOrBlank() &&
                uri.rawUserInfo == null
        } catch (_: Exception) {
            false
        }
    }

    private fun blocked(reason: String) = AdmissionDecision(
        status = AdmissionStatus.BLOCKED,
        reason = reason
    )
}
