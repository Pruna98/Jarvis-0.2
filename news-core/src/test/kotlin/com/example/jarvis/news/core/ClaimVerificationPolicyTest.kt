package com.example.jarvis.news.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ClaimVerificationPolicyTest {
    private val required = setOf(ScopeDimension.TIME, ScopeDimension.GEOGRAPHY)

    private fun evidence(
        id: String,
        origin: String?,
        role: VerificationEvidenceRole = VerificationEvidenceRole.SUPPORTS,
        time: ScopeMatch = ScopeMatch.MATCH,
        geography: ScopeMatch = ScopeMatch.MATCH
    ) = VerificationEvidence(
        evidenceId = id,
        sourceId = "source-$id",
        originGroupId = origin,
        sourceUrl = "https://example.org/$id",
        role = role,
        scope = EvidenceScopeAssessment(
            dimensions = mapOf(
                ScopeDimension.TIME to time,
                ScopeDimension.GEOGRAPHY to geography
            ),
            explanation = "test"
        )
    )

    @Test
    fun verifiesOnlyAfterTwoIndependentOriginGroups() {
        val result = ClaimVerificationPolicy.evaluate(
            listOf(evidence("a", "wire-a"), evidence("b", "publisher-b")),
            required
        )
        assertEquals(ClaimVerificationStatus.VERIFIED, result.status)
        assertEquals(2, result.independentSupportingOriginGroups.size)
    }

    @Test
    fun multipleUrlsFromOneOriginAreNotIndependent() {
        val result = ClaimVerificationPolicy.evaluate(
            listOf(evidence("a", "same-wire"), evidence("b", "same-wire")),
            required
        )
        assertEquals(ClaimVerificationStatus.PARTIALLY_VERIFIED, result.status)
        assertEquals(1, result.independentSupportingOriginGroups.size)
    }

    @Test
    fun contradictionBlocksDefinitiveVerification() {
        val result = ClaimVerificationPolicy.evaluate(
            listOf(
                evidence("a", "wire-a"),
                evidence("b", "publisher-b"),
                evidence("c", "publisher-c", VerificationEvidenceRole.CONTRADICTS)
            ),
            required
        )
        assertEquals(ClaimVerificationStatus.PARTIALLY_VERIFIED, result.status)
        assertTrue(result.contradictingEvidenceIds.contains("c"))
    }

    @Test
    fun oneContradictoryOriginWithoutSupportDoesNotClaimRefutation() {
        val result = ClaimVerificationPolicy.evaluate(
            listOf(evidence("c", "publisher-c", VerificationEvidenceRole.CONTRADICTS)),
            required
        )
        assertEquals(ClaimVerificationStatus.UNVERIFIED, result.status)
        assertEquals(1, result.contradictingEvidenceIds.size)
    }

    @Test
    fun twoIndependentContradictoryOriginsCanMarkClaimContradicted() {
        val result = ClaimVerificationPolicy.evaluate(
            listOf(
                evidence("c", "publisher-c", VerificationEvidenceRole.CONTRADICTS),
                evidence("d", "publisher-d", VerificationEvidenceRole.CONTRADICTS)
            ),
            required
        )
        assertEquals(ClaimVerificationStatus.CONTRADICTED, result.status)
        assertEquals(2, result.independentContradictingOriginGroups.size)
    }

    @Test
    fun unknownOrMismatchedScopeCannotSupportVerification() {
        val result = ClaimVerificationPolicy.evaluate(
            listOf(
                evidence("a", "wire-a", time = ScopeMatch.UNKNOWN),
                evidence("b", "publisher-b", geography = ScopeMatch.MISMATCH)
            ),
            required
        )
        assertEquals(ClaimVerificationStatus.UNVERIFIED, result.status)
    }

    @Test
    fun unknownOriginCannotCountAsIndependentConfirmation() {
        val result = ClaimVerificationPolicy.evaluate(
            listOf(evidence("a", null), evidence("b", "known-origin")),
            required
        )
        assertEquals(ClaimVerificationStatus.PARTIALLY_VERIFIED, result.status)
        assertEquals(1, result.independentSupportingOriginGroups.size)
    }

    @Test
    fun invalidUrlCannotSupportVerification() {
        val bad = evidence("a", "origin-a").copy(sourceUrl = "file:///etc/passwd")
        val result = ClaimVerificationPolicy.evaluate(listOf(bad), required)
        assertEquals(ClaimVerificationStatus.UNVERIFIED, result.status)
    }

    @Test(expected = IllegalArgumentException::class)
    fun emptyRequiredScopeIsRejected() {
        ClaimVerificationPolicy.evaluate(listOf(evidence("a", "origin-a")), emptySet())
    }

    @Test(expected = IllegalArgumentException::class)
    fun duplicateEvidenceIdsAreRejected() {
        val item = evidence("same", "origin-a")
        ClaimVerificationPolicy.evaluate(listOf(item, item), required)
    }
}
