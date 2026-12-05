package com.example.jarvis.archive

import android.content.Context
import com.example.jarvis.ai.LocalModelEngine
import com.example.jarvis.database.ArchiveEntryEntity
import com.example.jarvis.database.JarvisRepository
import java.security.MessageDigest

/**
 * Пакетный ночной анализ всего локального архива.
 * Использует только локальную модель; облачные API здесь недоступны.
 * Успешные пакеты отмечаются контрольными суммами, поэтому повторный запуск
 * после остановки процесса продолжает работу, не создавая копии выводов.
 */
class NightArchiveAnalyzer(
    context: Context,
    private val repository: JarvisRepository,
    private val localModel: LocalModelEngine
) {
    private val preferences = context.applicationContext.getSharedPreferences(
        "jarvis_night_analysis",
        Context.MODE_PRIVATE
    )

    suspend fun run(): NightAnalysisResult {
        val analysisTaskId = "night-analysis-${System.currentTimeMillis()}"
        repository.recordAuditEvent(
            taskId = analysisTaskId,
            eventType = "NIGHT_ANALYSIS_STARTED",
            actor = "Jarvis",
            detail = "Запущен пакетный локальный анализ архива. Облачные модели не используются."
        )
        if (!localModel.isReady()) {
            repository.recordAuditEvent(
                taskId = "night-analysis-${System.currentTimeMillis()}",
                eventType = "NIGHT_ANALYSIS_WAITING",
                actor = "Jarvis",
                detail = "Ночной анализ отложен: локальная модель Gemma не установлена или недоступна.",
                success = false
            )
            return NightAnalysisResult(0, 0, "Локальная модель недоступна.")
        }

        val categories = listOf("DAY", "NIGHT", "CALL", "NOTE")
        val all = categories.flatMap { repository.getArchiveByCategory(it, Int.MAX_VALUE) }
            .filterNot { it.title.startsWith(ANALYSIS_PREFIX) }
            .distinctBy { it.id }
            .sortedBy { it.createdAt }
        val completed = preferences.getStringSet(KEY_COMPLETED, emptySet()).orEmpty().toMutableSet()
        var analyzed = 0
        var skipped = 0

        all.chunked(BATCH_SIZE).forEachIndexed { index, batch ->
            val fingerprint = fingerprint(batch)
            if (fingerprint in completed) {
                skipped++
                return@forEachIndexed
            }

            val sourceText = batch.joinToString("\n\n") { entry ->
                """
                [Источник: ${entry.category}; id=${entry.id}; время=${entry.createdAt}; важно=${entry.important}]
                Заголовок: ${entry.title}
                Контакт: ${entry.contactName ?: "не указан"}
                Содержание: ${entry.content.take(MAX_ENTRY_CHARS)}
                """.trimIndent()
            }
            val prompt = """
                Ты выполняешь локальный ночной аналитический разбор архива пользователя.
                Это пакет ${index + 1}; источники ниже — фактические записи архива.
                Найди только то, что действительно следует из источников:
                1. Незавершённые задачи, обещания и договорённости пользователя.
                2. Повторяющиеся проблемы, события и закономерности.
                3. Важные детали, которые могли быть упущены.
                4. Сведения о контактах и взаимодействиях — только наблюдаемые факты.
                5. Противоречия и пробелы, требующие уточнения.
                Отделяй подтверждённые факты от гипотез. Не ставь психологических диагнозов,
                не приписывай людям мотивы и не делай выводов без доказательств.
                Для каждого вывода укажи точные id источников. Если выводов нет, так и скажи.
                Не создавай напоминания и не выполняй действий. Не отправляй данные в облако.
                Верни краткий структурированный анализ на русском языке.

                ИСТОЧНИКИ:
                $sourceText
            """.trimIndent()

            val result = try {
                localModel.generate(prompt)?.trim()?.takeIf { it.isNotBlank() }
            } catch (_: Exception) {
                null
            }
            if (result == null) {
                repository.recordAuditEvent(
                    taskId = "night-analysis-${System.currentTimeMillis()}",
                    eventType = "NIGHT_ANALYSIS_BATCH_FAILED",
                    actor = "Gemma-local",
                    detail = "Не удалось обработать пакет ${index + 1}; пакет оставлен для повторной попытки.",
                    success = false
                )
                return NightAnalysisResult(analyzed, skipped, "Пакет ${index + 1} не обработан; продолжение возможно при следующем запуске.")
            }

            repository.addArchiveEntry(
                category = "NIGHT",
                title = "$ANALYSIS_PREFIX пакет ${index + 1}",
                content = "Источники: ${batch.joinToString { it.id.toString() }}\n\n$result",
                createdAt = System.currentTimeMillis()
            )
            completed += fingerprint
            preferences.edit().putStringSet(KEY_COMPLETED, completed).apply()
            analyzed++
        }

        repository.recordAuditEvent(
            taskId = "night-analysis-${System.currentTimeMillis()}",
            eventType = "NIGHT_ANALYSIS_COMPLETED",
            actor = "Jarvis",
            detail = "Ночной анализ завершён. Новых пакетов: $analyzed; ранее обработано: $skipped; записей источников: ${all.size}.",
            success = true
        )
        return NightAnalysisResult(analyzed, skipped, "Анализ завершён.")
    }

    private fun fingerprint(entries: List<ArchiveEntryEntity>): String {
        val raw = entries.joinToString("|") {
            "${it.id}:${it.createdAt}:${it.category}:${it.important}:" +
                "${it.title.hashCode()}:${it.contactName.orEmpty().hashCode()}:${it.content.hashCode()}"
        }
        return MessageDigest.getInstance("SHA-256")
            .digest(raw.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
    }

    companion object {
        private const val KEY_COMPLETED = "completed_batches"
        private const val ANALYSIS_PREFIX = "Ночной анализ"
        private const val BATCH_SIZE = 8
        private const val MAX_ENTRY_CHARS = 1800
    }
}

data class NightAnalysisResult(
    val analyzedBatches: Int,
    val skippedBatches: Int,
    val message: String
)
