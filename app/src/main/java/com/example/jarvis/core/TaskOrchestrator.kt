package com.example.jarvis.core

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope

data class CoordinatorSubtask(
    val id: String,
    val description: String,
    val dependsOn: List<String> = emptyList()
)

data class SubtaskExecutionResult(
    val id: String,
    val status: Status,
    val output: String? = null,
    val error: String? = null
) {
    enum class Status { COMPLETED, FAILED, BLOCKED }
}

/**
 * Executes a dependency graph in waves. Tasks in the same ready wave run
 * concurrently. A failed prerequisite blocks only its descendants; unrelated
 * branches continue. Cycles and unknown dependencies are rejected.
 */
object TaskOrchestrator {
    suspend fun execute(
        tasks: List<CoordinatorSubtask>,
        worker: suspend (CoordinatorSubtask) -> String
    ): List<SubtaskExecutionResult> = coroutineScope {
        require(tasks.isNotEmpty()) { "Список подзадач пуст." }
        require(tasks.map { it.id }.distinct().size == tasks.size) { "Идентификаторы подзадач должны быть уникальны." }
        val byId = tasks.associateBy { it.id }
        tasks.forEach { task ->
            require(task.dependsOn.distinct().size == task.dependsOn.size) { "Повторная зависимость в ${task.id}." }
            require(task.dependsOn.none { it == task.id }) { "Подзадача не может зависеть от самой себя: ${task.id}." }
            require(task.dependsOn.all { it in byId }) { "Неизвестная зависимость в ${task.id}." }
        }

        val results = linkedMapOf<String, SubtaskExecutionResult>()
        val pending = tasks.map { it.id }.toMutableSet()
        while (pending.isNotEmpty()) {
            val blocked = pending.filter { id ->
                byId.getValue(id).dependsOn.any { dependency ->
                    results[dependency]?.status in setOf(SubtaskExecutionResult.Status.FAILED, SubtaskExecutionResult.Status.BLOCKED)
                }
            }
            blocked.forEach { id ->
                results[id] = SubtaskExecutionResult(id, SubtaskExecutionResult.Status.BLOCKED, error = "Не выполнена зависимая подзадача.")
                pending.remove(id)
            }

            val ready = pending.filter { id ->
                byId.getValue(id).dependsOn.all { results[it]?.status == SubtaskExecutionResult.Status.COMPLETED }
            }
            if (ready.isEmpty()) {
                if (pending.isNotEmpty()) throw IllegalArgumentException("Обнаружен цикл зависимостей между подзадачами.")
                break
            }

            val waveResults = ready.map { id ->
                async {
                    val task = byId.getValue(id)
                    try {
                        SubtaskExecutionResult(id, SubtaskExecutionResult.Status.COMPLETED, output = worker(task))
                    } catch (error: Exception) {
                        SubtaskExecutionResult(id, SubtaskExecutionResult.Status.FAILED, error = error.message ?: error.javaClass.simpleName)
                    }
                }
            }.awaitAll()
            waveResults.forEach { result ->
                results[result.id] = result
                pending.remove(result.id)
            }
        }
        tasks.map { results.getValue(it.id) }
    }
}
