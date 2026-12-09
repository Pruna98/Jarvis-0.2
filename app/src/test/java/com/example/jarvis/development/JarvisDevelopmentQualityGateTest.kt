package com.example.jarvis.development

import org.junit.Assert.*
import org.junit.Test

class JarvisDevelopmentQualityGateTest {
    @Test fun rejectsPathTraversalAndExecutableScripts() {
        val report = JarvisDevelopmentQualityGate.evaluate(listOf(
            PatchCandidate("../outside.kt", "bad"),
            PatchCandidate("app/src/main/assets/install.sh", "echo unsafe")
        ))
        assertEquals(GateStatus.REJECTED, report.checks[0].status)
    }

    @Test fun rejectsEmbeddedSecrets() {
        val report = JarvisDevelopmentQualityGate.evaluate(listOf(
            PatchCandidate("app/src/main/java/Test.kt", "val api_key = \"sk-12345678901234567890\"")
        ))
        assertEquals(GateStatus.REJECTED, report.checks[0].status)
    }

    @Test fun requiresTestsForProductionChanges() {
        val report = JarvisDevelopmentQualityGate.evaluate(listOf(
            PatchCandidate("app/src/main/java/com/example/New.kt", "class New")
        ))
        assertEquals(GateStatus.REVIEW_REQUIRED, report.checks[1].status)
    }

    @Test fun rejectsDuplicatePatchPaths() {
        val report = JarvisDevelopmentQualityGate.evaluate(listOf(
            PatchCandidate("docs/one.md", "first"), PatchCandidate("docs/one.md", "second")
        ))
        assertEquals(GateStatus.REJECTED, report.checks[0].status)
    }

    @Test fun rejectsEvidenceForAnotherCommit() {
        val evidence = BuildEvidence("b".repeat(40), "https://github.com/example/repo/actions/runs/1", true, true)
        val report = JarvisDevelopmentQualityGate.evaluate(
            listOf(PatchCandidate("docs/notes.md", "safe")), evidence, expectedCommitSha = "a".repeat(40)
        )
        assertEquals(GateStatus.REJECTED, report.checks[2].status)
    }

    @Test fun requiresCiEvidenceBeforeReleaseVerification() {
        val report = JarvisDevelopmentQualityGate.evaluate(listOf(
            PatchCandidate("docs/notes.md", "safe")
        ))
        assertEquals(GateStatus.WAITING_FOR_CI, report.checks[2].status)
        assertFalse(report.releaseVerified)
    }

    @Test fun acceptsVerifiedCiEvidence() {
        val evidence = BuildEvidence("a".repeat(40), "https://github.com/example/repo/actions/runs/1", true, true)
        val report = JarvisDevelopmentQualityGate.evaluate(
            listOf(PatchCandidate("docs/notes.md", "safe")), evidence
        )
        assertTrue(report.releaseVerified)
    }
}
