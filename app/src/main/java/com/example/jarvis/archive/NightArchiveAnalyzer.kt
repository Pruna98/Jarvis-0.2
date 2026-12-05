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
        val completed = preferences.getStringSet(KEY_COMPLETED, emptySet()).orEmpty().toMutableSet()
        var analyzed = 0
        var skipped = 0
        var sourceCount = 0
        val batchBuffer = ArrayList<ArchiveEntryEntity>(BATCH_SIZE)
        var batchNumber = 0

        suspend fun processBatch(batch: List<ArchiveEntryEntity>): Boolean {
            if (batch.isEmpty()) return true
            val fingerprint = fingerprint(batch)
            if (fingerprint in completed) {
                skipped++
                return true
            }
            batchNumber++
            val sourceText = batch.joinToString("\\n\\n") { entry ->
                """
                [Источник: ${entry.category}; id=${entry.id}; время=${entry.createdAt}; важно=${entry.important}]
                Заголовок: ${entry.title}
                Контакт: ${entry.contactName ?: "не указан"}
                Содержание: ${entry.content.take(MAX_ENTRY_CHARS)}
                """.trimIndent()
            }
            val prompt = """
                Ты выполняешь локальный ночной аналитический разбор архива пользователя.
                Это пакет $batchNumber; источники ниже — фактические записи архива.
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
            } catch (_: Exception) { null }
            if (result == null) {
                repository.recordAuditEvent(
                    taskId = analysisTaskId,
                    eventType = "NIGHT_ANALYSIS_BATCH_FAILED",
                    actor = "Gemma-local",
                    detail = "Не удалось обработать пакет $batchNumber; пакет оставлен для повторной попытки.",
                    success = false
                )
                return false
            }
            repository.addArchiveEntry(
                category = "NIGHT",
                title = "$ANALYSIS_PREFIX пакет $batchNumber",
                content = "Источники: ${batch.joinToString { it.id.toString() }}\\n\\n$result",
                createdAt = System.currentTimeMillis()
            )
            completed += fingerprint
            preferences.edit().putStringSet(KEY_COMPLETED, completed).apply()
            analyzed++
            return true
        }

        suspend fun acceptEntries(entries: List<ArchiveEntryEntity>): Boolean {
            entries.asSequence()
                .filterNot { it.title.startsWith(ANALYSIS_PREFIX) }
                .forEach { entry ->
                    batchBuffer += entry
                    sourceCount++
                    if (batchBuffer.size == BATCH_SIZE) {
                        val snapshot = batchBuffer.toList()
                        batchBuffer.clear()
                        if (!processBatch(snapshot)) return false
                    }
                }
            return true
        }

        // Активные записи читаются страницами по id, а долговременный архив —
        // по одному зашифрованному сегменту. В памяти находится только текущая страница и пакет.
        val segmentKeys = repository.getArchiveAnalysisSegmentKeys()
        for (category in categories) {
            var afterId = 0L
            while (true) {
                val page = repository.getArchiveAnalysisPage(category, afterId, PAGE_SIZE)
                if (page.isEmpty()) break
                afterId = page.last().id
                if (!acceptEntries(page)) {
                    return NightAnalysisResult(analyzed, skipped, "Пакет $batchNumber не обработан; продолжение возможно при следующем запуске.")
                }
            }
            for (segmentKey in segmentKeys) {
                val segmentEntries = repository.getArchiveAnalysisSegment(segmentKey, category)
                if (!acceptEntries(segmentEntries)) {
                    return NightAnalysisResult(analyzed, skipped, "Пакет $batchNumber не обработан; продолжение возможно при следующем запуске.")
                }
            }
        }
        if (batchBuffer.isNotEmpty() && !processBatch(batchBuffer.toList())) {
            return NightAnalysisResult(analyzed, skipped, "Последний пакет не обработан; продолжение возможно при следующем запуске.")
        }

        repository.recordAuditEvent(
            taskId = "night-analysis-${System.currentTimeMillis()}",
            eventType = "NIGHT_ANALYSIS_COMPLETED",
            actor = "Jarvis",
            detail = "Ночной анализ завершён. Новых пакетов: $analyzed; ранее обработано: $skipped; записей источников: $sourceCount.",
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
        private const val PAGE_SIZE = 100
        private const val MAX_ENTRY_CHARS = 1800
    }
}

data class NightAnalysisResult(
    val analyzedBatches: Int,
    val skippedBatches: Int,
    val message: String
)
