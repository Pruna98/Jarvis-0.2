
package com.example.jarvis.news.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class FactAdmissionGateTest {
    private fun claim(
        status: VerificationStatus = VerificationStatus.VERIFIED,
        evidenceIds: List<String> = listOf("evidence-1")
    ) = ClaimRecord(
        id = "claim-1",
        eventId = "event-1",
        normalizedText = "The documented action occurred",
        verificationStatus = status,
        evidenceIds = evidenceIds
    )

    private fun evidence(
        role: EvidenceRole = EvidenceRole.SUPPORTS,
        scopeMatches: Boolean = true,
        claimId: String = "claim-1"
    ) = EvidenceRecord(
        id = "evidence-1",
        claimId = claimId,
        sourceId = "source-1",
        sourceUrl = "https://source.example/document",
        role = role,
        scopeMatches = scopeMatches,
        originGroupId = "origin-1"
    )

    @Test
    fun admitsVerifiedClaimWithRelevantSupportingEvidence() {
        val result = FactAdmissionGate.evaluate(claim(), listOf(evidence()))

        assertEquals(AdmissionStatus.ADMITTED, result.status)
        assertNotNull(result.admittedClaim)
    }

    @Test
    fun blocksAttributedStatementEvenWhenItHasEvidence() {
        val result = FactAdmissionGate.evaluate(
            claim(VerificationStatus.ATTRIBUTED_CLAIM),
            listOf(evidence())
        )

        assertEquals(AdmissionStatus.BLOCKED, result.status)
        assertNull(result.admittedClaim)
    }

    @Test
    fun blocksRelevantContradictingEvidence() {
        val result = FactAdmissionGate.evaluate(
            claim(),
            listOf(
                evidence(),
                evidence(role = EvidenceRole.CONTRADICTS)
            )
        )

        assertEquals(AdmissionStatus.BLOCKED, result.status)
    }

    @Test
    fun blocksEvidenceThatDoesNotMatchClaimScope() {
        val result = FactAdmissionGate.evaluate(
            claim(),
            listOf(evidence(scopeMatches = false))
        )

        assertEquals(AdmissionStatus.BLOCKED, result.status)
    }

    @Test
    fun blocksMissingEvidenceReference() {
        val result = FactAdmissionGate.evaluate(
            claim(evidenceIds = listOf("missing")),
            listOf(evidence())
        )

        assertEquals(AdmissionStatus.BLOCKED, result.status)
    }

    @Test
    fun blocksEvidenceLinkedToAnotherClaim() {
        val result = FactAdmissionGate.evaluate(
            claim(),
            listOf(evidence(claimId = "different-claim"))
        )

        assertEquals(AdmissionStatus.BLOCKED, result.status)
    }

    @Test
    fun blocksInvalidSourceUrl() {
        val invalid = evidence().copy(sourceUrl = "file:///private/document")
        val result = FactAdmissionGate.evaluate(claim(), listOf(invalid))

        assertEquals(AdmissionStatus.BLOCKED, result.status)
    }
}
