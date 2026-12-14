package com.example.jarvis.selfdev

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SelfDevelopmentStageTest {

    private val readyApk = ApkArtifact(
        path = "updates/jarvis-601.apk",
        versionCode = 601,
        versionName = "0.5 (сборка 601)",
        sha256 = "abc",
        signerSha256 = "def",
        signatureMatchesInstalled = true,
        verified = true
    )

    @Test
    fun fullHappyPathWalksEveryStageInOrder() {
        var task = SelfDevelopmentTask(taskText = "Добавь поддержку нового инструмента")
        val order = SelfDevelopmentTask.orderedStages.drop(1)
        for (stage in order) {
            val result = task.advance(stage)
            assertNull("переход в $stage должен быть разрешён, получено: $result", result)
            task = task.withStage(stage)
        }
        assertEquals(SelfDevelopmentStage.VERIFY, task.stage)
        assertEquals(
            "Переход к готовности требует успешных проверок",
            task.advance(SelfDevelopmentStage.READY, SelfDevelopmentEvidence(checksPassed = false))
        )
        assertEquals(
            "Переход к готовности требует проверенного APK",
            task.advance(SelfDevelopmentStage.READY, SelfDevelopmentEvidence(checksPassed = true, apkVerified = true))
        )
        val withApk = task.copy(apk = readyApk)
        assertNull(withApk.advance(SelfDevelopmentStage.READY, SelfDevelopmentEvidence(checksPassed = true, apkVerified = true)))
    }

    @Test
    fun skipsAndBackwardsAreRejected() {
        val task = SelfDevelopmentTask(taskText = "задача")
        assertEquals("Нельзя перескочить этап", task.advance(SelfDevelopmentStage.BUILD, SelfDevelopmentEvidence()))
        val applied = task.withStage(SelfDevelopmentStage.APPLY)
        assertEquals("Возврат к предыдущему этапу запрещён", applied.advance(SelfDevelopmentStage.DRAFT, SelfDevelopmentEvidence()))
    }

    @Test
    fun terminalStagesAcceptNoFurtherWork() {
        val failed = SelfDevelopmentTask(taskText = "задача", stage = SelfDevelopmentStage.FAILED)
        assertTrue(failed.isTerminal)
        assertEquals("Задача уже завершена", failed.advance(SelfDevelopmentStage.ANALYZE, SelfDevelopmentEvidence()))
        val cancelled = SelfDevelopmentTask(taskText = "задача", stage = SelfDevelopmentStage.CANCELLED)
        assertTrue(cancelled.isTerminal)
    }

    @Test
    fun anyRunningStageCanFailOrBeCancelled() {
        val draft = SelfDevelopmentTask(taskText = "задача", stage = SelfDevelopmentStage.DRAFT)
        assertNull(draft.advance(SelfDevelopmentStage.FAILED, SelfDevelopmentEvidence()))
        assertNull(draft.advance(SelfDevelopmentStage.CANCELLED, SelfDevelopmentEvidence()))
        val ready = SelfDevelopmentTask(taskText = "задача", stage = SelfDevelopmentStage.READY)
        assertTrue(ready.isTerminal)
        assertEquals("Задача уже завершена", ready.advance(SelfDevelopmentStage.ANALYZE, SelfDevelopmentEvidence()))
    }

    @Test
    fun installRequiresVerifiedApkAndOwnerConfirmation() {
        val verified = SelfDevelopmentTask(
            taskText = "задача",
            stage = SelfDevelopmentStage.READY,
            apk = ApkArtifact(
                path = "updates/jarvis-601.apk",
                versionCode = 601,
                versionName = "0.5 (сборка 601)",
                sha256 = "abc",
                signerSha256 = "def",
                signatureMatchesInstalled = true,
                verified = true
            ),
            ownerConfirmed = false
        )
        assertFalse(verified.canInstall)
        assertEquals("Требуется явное подтверждение владельца", verified.installBlocker())
        assertTrue(verified.copy(ownerConfirmed = true).installBlocker() == null)

        val unverified = verified.copy(apk = verified.apk!!.copy(verified = false), ownerConfirmed = true)
        assertEquals("APK не прошёл проверку", unverified.installBlocker())
        assertFalse(unverified.canInstall)

        val wrongSigner = verified.copy(apk = verified.apk!!.copy(signatureMatchesInstalled = false), ownerConfirmed = true)
        assertEquals("Подпись не совпадает с установленной версией", wrongSigner.installBlocker())

        val sameVersion = verified.copy(apk = verified.apk!!.copy(versionCode = 600), ownerConfirmed = true)
        assertEquals("Версия должна быть выше установленной", sameVersion.installBlocker())
    }

    @Test
    fun resumeSkipsCompletedTransitionAndKeepsStage() {
        val interrupted = SelfDevelopmentTask(
            taskText = "задача",
            stage = SelfDevelopmentStage.TEST,
            taskId = "task-42"
        )
        val resumed = interrupted.resume()
        assertEquals(SelfDevelopmentStage.TEST, resumed.stage)
        assertEquals("task-42", resumed.taskId)
        assertEquals("TEST", interrupted.stageLabel)
    }

    @Test
    fun cloudIsOffByDefaultAndRequiresExplicitConsent() {
        val task = SelfDevelopmentTask(taskText = "перепиши подсистему с нуля")
        assertFalse(task.cloudEnabled)
        assertFalse(task.cloudConsentGiven)
        assertTrue(task.requiresCloudEscalation())
        assertEquals("Облако отключено", task.cloudBlocker())
        val consented = task.copy(cloudEnabled = true, cloudConsentGiven = true)
        assertNull(consented.cloudBlocker())
        assertEquals("Требуется согласие на отправку", task.copy(cloudEnabled = true).cloudBlocker())
        val simple = SelfDevelopmentTask(taskText = "добавь кнопку")
        assertFalse(simple.requiresCloudEscalation())
    }
}
