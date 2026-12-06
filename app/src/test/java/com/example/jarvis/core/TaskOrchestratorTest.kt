package com.example.jarvis.core

import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

class TaskOrchestratorTest {

    @Test
    fun independentTasksRunConcurrently() = runBlocking {
        val active = AtomicInteger(0)
        val maximum = AtomicInteger(0)
        val results = TaskOrchestrator.execute(
            listOf(
                CoordinatorSubtask("one", "Первая независимая задача"),
                CoordinatorSubtask("two", "Вторая независимая задача")
            )
        ) { task, _ ->
            val now = active.incrementAndGet()
            maximum.updateAndGet { previous -> maxOf(previous, now) }
            try {
                delay(100)
                task.id
            } finally {
                active.decrementAndGet()
            }
        }

        assertEquals(2, results.count { it.status == SubtaskExecutionResult.Status.COMPLETED })
        assertTrue("Independent tasks were not concurrent", maximum.get() >= 2)
    }

    @Test
    fun dependentTaskStartsOnlyAfterItsPrerequisite() = runBlocking {
        var prerequisiteCompleted = false
        val results = TaskOrchestrator.execute(
            listOf(
                CoordinatorSubtask("prepare", "Подготовить данные"),
                CoordinatorSubtask("finish", "Завершить работу", listOf("prepare"))
            )
        ) { task, _ ->
            if (task.id == "prepare") {
                delay(30)
                prerequisiteCompleted = true
                "prepared"
            } else {
                assertTrue(prerequisiteCompleted)
                "finished"
            }
        }

        assertEquals(
            listOf(SubtaskExecutionResult.Status.COMPLETED, SubtaskExecutionResult.Status.COMPLETED),
            results.map { it.status }
        )
    }

    @Test
    fun failedBranchDoesNotStopIndependentBranchAndBlocksDescendants() = runBlocking {
        val invoked = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
        val results = TaskOrchestrator.execute(
            listOf(
                CoordinatorSubtask("broken", "Падающая ветвь"),
                CoordinatorSubtask("dependent", "Зависимая задача", listOf("broken")),
                CoordinatorSubtask("independent", "Независимая задача")
            ),
            maxAttempts = 1
        ) { task, _ ->
            invoked += task.id
            if (task.id == "broken") error("expected failure")
            task.id
        }

        assertEquals(setOf("broken", "independent"), invoked)
        assertEquals(SubtaskExecutionResult.Status.FAILED, results[0].status)
        assertEquals(SubtaskExecutionResult.Status.BLOCKED, results[1].status)
        assertEquals(SubtaskExecutionResult.Status.COMPLETED, results[2].status)
    }

    @Test
    fun retriesFailedTaskWithinConfiguredLimit() = runBlocking {
        var attempts = 0
        val result = TaskOrchestrator.execute(
            listOf(CoordinatorSubtask("retry", "Повторяемая задача")),
            maxAttempts = 2
        ) { _, attempt ->
            attempts++
            if (attempt == 1) error("temporary failure")
            "success"
        }.single()

        assertEquals(2, attempts)
        assertEquals(2, result.attempts)
        assertEquals(SubtaskExecutionResult.Status.COMPLETED, result.status)
        assertEquals("success", result.output)
    }


    @Test
    fun supportsThreeAttemptsForLocalAndTwoCloudFallbacks() = runBlocking {
        val attemptedModels = mutableListOf<Int>()
        val result = TaskOrchestrator.execute(
            listOf(CoordinatorSubtask("fallback", "Резервная цепочка")),
            maxAttempts = 3
        ) { _, attempt ->
            attemptedModels += attempt
            if (attempt < 3) error("provider unavailable")
            "completed by third provider"
        }.single()

        assertEquals(listOf(1, 2, 3), attemptedModels)
        assertEquals(3, result.attempts)
        assertEquals(SubtaskExecutionResult.Status.COMPLETED, result.status)
        assertEquals("completed by third provider", result.output)
    }

    @Test
    fun reportsConfiguredAttemptCountWhenAllThreeAttemptsFail() = runBlocking {
        val attemptedModels = mutableListOf<Int>()
        val result = TaskOrchestrator.execute(
            listOf(CoordinatorSubtask("exhausted", "Исчерпать резервную цепочку")),
            maxAttempts = 3
        ) { _, attempt ->
            attemptedModels += attempt
            error("provider unavailable")
        }.single()

        assertEquals(listOf(1, 2, 3), attemptedModels)
        assertEquals(3, result.attempts)
        assertEquals(SubtaskExecutionResult.Status.FAILED, result.status)
        assertEquals("provider unavailable", result.error)
    }

    @Test
    fun rejectsUnknownDependenciesAndCycles() = runBlocking {
        try {
            TaskOrchestrator.execute(
                listOf(CoordinatorSubtask("a", "A", listOf("missing")))
            ) { _, _ -> "unexpected" }
            fail("Unknown dependency should be rejected")
        } catch (_: IllegalArgumentException) {
            // Expected.
        }

        try {
            TaskOrchestrator.execute(
                listOf(
                    CoordinatorSubtask("a", "A", listOf("b")),
                    CoordinatorSubtask("b", "B", listOf("a"))
                )
            ) { _, _ -> "unexpected" }
            fail("Cycle should be rejected")
        } catch (_: IllegalArgumentException) {
            // Expected.
        }
    }

    @Test
    fun emptyPlanIsANoOp() = runBlocking {
        val results = TaskOrchestrator.execute(emptyList()) { _, _ -> "unexpected" }
        assertTrue(results.isEmpty())
    }
}
