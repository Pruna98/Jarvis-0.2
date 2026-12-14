package com.example.jarvis.selfdev

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class SelfDevelopmentCoordinatorTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private class FakeGateway(private val answer: (String) -> String?) : SelfDevelopmentModelGateway {
        var calls = 0
        override suspend fun generate(systemPrompt: String, userPrompt: String): String? {
            calls++
            return answer(userPrompt)
        }
    }

    private class FakeBuildRunner(
        private val testsOk: Boolean,
        private val apk: File?
    ) : BuildRunner {
        override suspend fun runTests(workspaceRoot: File): BuildEvidence =
            if (testsOk) BuildEvidence("fake", true, "ok", testsPassed = 3)
            else BuildEvidence("fake", false, "падение теста", testsFailed = 1)

        override suspend fun buildApk(workspaceRoot: File): BuildEvidence =
            if (apk != null) BuildEvidence("fake", true, "ok", apkFile = apk)
            else BuildEvidence("fake", false, "сборка недоступна")
    }

    private class FakeVerifier(private val artifact: ApkArtifact?) : ApkVerifierGateway {
        override suspend fun verify(apkFile: File, installedVersionCode: Int): ApkArtifact? = artifact
    }

    private fun coordinator(
        local: SelfDevelopmentModelGateway,
        cloud: SelfDevelopmentModelGateway = FakeGateway { null },
        runner: BuildRunner = OnDeviceBuildRunner(),
        verifier: ApkVerifierGateway = FakeVerifier(null),
        root: File = tmp.newFolder("ws"),
        backups: File = tmp.newFolder("backups")
    ): SelfDevelopmentCoordinator = SelfDevelopmentCoordinator(
        localGateway = local,
        cloudGateway = cloud,
        workspaceRoot = root,
        backupsRoot = backups,
        buildRunner = runner,
        apkVerifier = verifier,
        installedVersionCode = 600
    )

    private fun planGateway() = FakeGateway { user ->
        val sources = "\nИсточник: Room docs | Apache-2.0"
        "1. Изучить MainActivity\n2. Добавить экран$sources"
    }

    @Test
    fun analyzeProducesPlanStagesAndSourcesLocally() = runBlocking {
        val local = planGateway()
        val cloud = FakeGateway { null }
        val task = coordinator(local, cloud).analyzeAndPlan("Добавь экран статистики")
        assertEquals(SelfDevelopmentStage.PLAN, task.stage)
        assertEquals(2, task.plan.size)
        assertEquals("Room docs", task.sources.single().title)
        assertEquals(1, local.calls)
        assertEquals(0, cloud.calls)
    }

    @Test
    fun complexTaskWithoutConsentNeverCallsCloud() = runBlocking {
        val local = planGateway()
        val cloud = FakeGateway { "Облачный план" }
        val base = SelfDevelopmentTask(taskText = "перепиши подсистему с нуля", cloudEnabled = true, cloudConsentGiven = false)
        val task = coordinator(local, cloud).analyzeAndPlan("перепиши подсистему с нуля", base)
        assertEquals(SelfDevelopmentStage.PLAN, task.stage)
        assertEquals(0, cloud.calls)
        assertEquals("Облако отключено", base.copy(cloudEnabled = false).cloudBlocker())
        assertEquals("Требуется согласие на отправку", base.cloudBlocker())
    }

    @Test
    fun complexTaskWithConsentUsesCloud() = runBlocking {
        val cloud = FakeGateway { "1. Облачный план" }
        val base = SelfDevelopmentTask(taskText = "перепиши подсистему с нуля", cloudEnabled = true, cloudConsentGiven = true)
        val task = coordinator(planGateway(), cloud).analyzeAndPlan("перепиши подсистему с нуля", base)
        assertEquals(SelfDevelopmentStage.PLAN, task.stage)
        assertEquals(1, cloud.calls)
    }

    @Test
    fun unavailableLocalModelFailsHonnestly() = runBlocking {
        val task = coordinator(FakeGateway { null }).analyzeAndPlan("Добавь кнопку")
        assertEquals(SelfDevelopmentStage.FAILED, task.stage)
        assertTrue(task.lastError!!.contains("Локальная модель"))
    }

    @Test
    fun patchTransactionAppliesBackupsAndRollsBackStaleHash() {
        val root = tmp.newFolder("ws2")
        File(root, "A.kt").writeText("object A {}")
        val tx = PatchTransaction(root, tmp.newFolder("b2"))
        val stale = mapOf("A.kt" to PatchValidator.sha256Hex("другое".toByteArray()))
        val rejected = tx.apply(mapOf("A.kt" to "object A { fun x() {} }"), stale)
        assertFalse(rejected.success)
        assertEquals("object A {}", File(root, "A.kt").readText())

        val fresh = mapOf("A.kt" to tx.sourceHash("A.kt"))
        val applied = tx.apply(mapOf("A.kt" to "object A { fun x() {} }"), fresh)
        assertTrue(applied.success)
        assertEquals("object A { fun x() {} }", File(root, "A.kt").readText())

        val restored = tx.restore(applied.backupId!!)
        assertTrue(restored.success)
        assertEquals("object A {}", File(root, "A.kt").readText())
    }

    @Test
    fun policyRejectsTraversalSecretsAndBinaries() {
        assertEquals("Путь содержит запрещённый сегмент", ProjectPathPolicy.validate("app/../x.kt"))
        assertTrue(ProjectPathPolicy.validate("keystore/release.p12")!!.contains("секреты"))
        assertTrue(ProjectPathPolicy.validate("app/build/output.apk") != null)
        assertTrue(ProjectPathPolicy.validate("assets/icon.png")!!.contains("Бинарные"))
        assertNull(ProjectPathPolicy.validate("app/src/main/java/A.kt"))
    }

    @Test
    fun fullLocalFlowStopsBeforeApplyUntilApprovedAndReadyNeedsBuild() = runBlocking {
        val root = tmp.newFolder("ws3")
        File(root, "A.kt").writeText("object A {}")
        val local = FakeGateway { user ->
            if (user.contains("\nПлан:\n")) """{"files":{"A.kt":"object A { fun run() {} }"}}"""
            else "1. Изменить A.kt"
        }
        val c = coordinator(local, root = root)
        val planned = c.analyzeAndPlan("Добавь run в A")
        assertEquals(SelfDevelopmentStage.PLAN, planned.stage)

        val drafted = c.draft(planned)
        assertEquals(SelfDevelopmentStage.REVIEW, drafted.stage)
        assertTrue(drafted.evidence.independentReviewDone)

        val blocked = c.applyPatch(drafted)
        assertEquals("Сначала согласуй план изменений.", blocked.lastError)
        assertEquals("object A {}", File(root, "A.kt").readText())

        val approved = c.approvePlan(drafted)
        val applied = c.applyPatch(approved)
        assertEquals(SelfDevelopmentStage.TEST, applied.stage)
        assertEquals("object A { fun run() {} }", File(root, "A.kt").readText())

        // On-device сборка недоступна — задача FAILED с диагностикой, не READY.
        val afterBuild = c.runTestsAndBuild(applied)
        assertEquals(SelfDevelopmentStage.FAILED, afterBuild.stage)
        assertTrue(afterBuild.lastError!!.contains("недоступна"))
    }

    @Test
    fun fakeBuildAndVerifiedApkReachReady() = runBlocking {
        val root = tmp.newFolder("ws4")
        File(root, "A.kt").writeText("object A {}")
        val apk = File(tmp.root, "fake.apk").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        val artifact = ApkArtifact(apk.absolutePath, 601, "0.5 (сборка 601)", "abc", "def", true, true)
        val local = FakeGateway { user ->
            if (user.contains("\nПлан:\n")) """{"files":{"A.kt":"object A { fun run() {} }"}}"""
            else "1. Изменить A.kt"
        }
        val c = coordinator(
            local,
            runner = FakeBuildRunner(testsOk = true, apk = apk),
            verifier = FakeVerifier(artifact),
            root = root
        )
        val planned = c.analyzeAndPlan("Добавь run")
        val drafted = c.draft(planned)
        val applied = c.applyPatch(c.approvePlan(drafted))
        val ready = c.runTestsAndBuild(applied)
        assertEquals(SelfDevelopmentStage.READY, ready.stage)
        assertTrue(ready.canInstall == false) // нет подтверждения владельца
        assertEquals("Требуется явное подтверждение владельца", ready.installBlocker())
        assertNull(ready.copy(ownerConfirmed = true).installBlocker())
    }
}
