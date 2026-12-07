package com.example.jarvis.core

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeout

data class CoordinatorSubtask(
    val id: String,
    val description: String,
    val dependsOn: List<String> = emptyList()
)

data class SubtaskExecutionResult(
    val id: String,
    val status: Status,
    val output: String? = null,
    val error: String? = null,
    val attempts: Int = 0
) {
    enum class Status { COMPLETED, FAILED, BLOCKED }
}

/**
 * Executes a dependency graph in waves. Tasks in the same ready wave run
 * concurrently. A failed prerequisite blocks only its descendants; unrelated
 * branches continue. Each task gets bounded retries and a per-attempt timeout.
 */
object TaskOrchestrator {
    suspend fun execute(
        tasks: List<CoordinatorSubtask>,
        maxAttempts: Int = 2,
        attemptTimeoutMillis: Long = 60_000,
        worker: suspend (CoordinatorSubtask, attempt: Int) -> String
    ): List<SubtaskExecutionResult> = coroutineScope {
        if (tasks.isEmpty()) return@coroutineScope emptyList()
        require(maxAttempts in 1..5) { "Число попыток должно быть от 1 до 5." }
        require(attemptTimeoutMillis in 1_000..300_000) { "Тайм-аут попытки должен быть от 1 до 300 секунд." }
        require(tasks.all { it.id.matches(Regex("[A-Za-z0-9_-]{1,40}")) }) {
            "Идентификаторы подзадач должны содержать 1–40 латинских букв, цифр, '_' или '-'."
        }
        require(tasks.all { it.description.isNotBlank() && it.description.length <= 2_000 }) {
            "Описание подзадачи пустое или превышает 2000 символов."
        }
        require(tasks.map { it.id }.distinct().size == tasks.size) {
            "Идентификаторы подзадач должны быть уникальны."
        }

        val byId = tasks.associateBy { it.id }
        tasks.forEach { task ->
            require(task.dependsOn.distinct().size == task.dependsOn.size) {
                "Повторная зависимость в ${task.id}."
            }
            require(task.dependsOn.none { it == task.id }) {
                "Подзадача не может зависеть от самой себя: ${task.id}."
            }
            require(task.dependsOn.all { it in byId }) {
                "Неизвестная зависимость в ${task.id}."
            }
        }

        val results = linkedMapOf<String, SubtaskExecutionResult>()
        val pending = tasks.map { it.id }.toMutableSet()
        while (pending.isNotEmpty()) {
            val blocked = pending.filter { id ->
                byId.getValue(id).dependsOn.any { dependency ->
                    results[dependency]?.status in setOf(
                        SubtaskExecutionResult.Status.FAILED,
                        SubtaskExecutionResult.Status.BLOCKED
                    )
                }
            }
            blocked.forEach { id ->
                results[id] = SubtaskExecutionResult(
                    id,
                    SubtaskExecutionResult.Status.BLOCKED,
                    error = "Не выполнена зависимая подзадача."
                )
                pending.remove(id)
            }

            val ready = pending.filter { id ->
                byId.getValue(id).dependsOn.all {
                    results[it]?.status == SubtaskExecutionResult.Status.COMPLETED
                }
            }
            if (ready.isEmpty()) {
                if (pending.isNotEmpty()) {
                    throw IllegalArgumentException("Обнаружен цикл зависимостей между подзадачами.")
                }
                break
            }

            val waveResults = ready.map { id ->
                async {
                    val task = byId.getValue(id)
                    var lastError: String? = null
                    for (attempt in 1..maxAttempts) {
                        try {
                            val output = withTimeout(attemptTimeoutMillis) {
                                worker(task, attempt)
                            }
                            if (output.isBlank()) {
                                throw IllegalStateException("Модель вернула пустой результат.")
                            }
                            return@async SubtaskExecutionResult(
                                id,
                                SubtaskExecutionResult.Status.COMPLETED,
                                output = output,
                                attempts = attempt
                            )
                        } catch (timeout: TimeoutCancellationException) {
                            lastError = "Истекло время выполнения попытки."
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (error: Exception) {
                            lastError = error.message ?: error.javaClass.simpleName
                        }
                    }
                    SubtaskExecutionResult(
                        id,
                        SubtaskExecutionResult.Status.FAILED,
                        error = lastError ?: "Неизвестная ошибка.",
                        attempts = maxAttempts
                    )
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
