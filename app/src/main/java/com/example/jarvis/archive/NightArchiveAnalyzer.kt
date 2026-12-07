package com.example.jarvis.archive

import android.content.Context
import com.example.jarvis.ai.LocalModelEngine
import com.example.jarvis.database.ArchiveEntryEntity
import com.example.jarvis.database.JarvisRepository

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
            val fingerprint = NightAnalysisFingerprint.forEntries(batch)
            // Preserve deduplication for batches completed by versions before the Room registry.
            if (legacyFingerprint(batch) in completed) {
                skipped++
                return true
            }
            val leaseToken = repository.claimNightAnalysisBatch(fingerprint)
            if (leaseToken == null) {
                skipped++
                return true
            }
            batchNumber++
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
                repository.failNightAnalysisBatch(fingerprint, leaseToken)
                repository.recordAuditEvent(
                    taskId = analysisTaskId,
                    eventType = "NIGHT_ANALYSIS_BATCH_FAILED",
                    actor = "Gemma-local",
                    detail = "Не удалось обработать пакет $batchNumber; пакет оставлен для повторной попытки.",
                    success = false
                )
                return false
            }
            try {
                repository.completeNightAnalysisBatch(
                    fingerprint = fingerprint,
                    leaseToken = leaseToken,
                    title = "$ANALYSIS_PREFIX пакет $batchNumber",
                    content = "Источники: ${batch.joinToString { it.id.toString() }}\n\n$result"
                )
            } catch (error: Exception) {
                repository.failNightAnalysisBatch(fingerprint, leaseToken)
                throw error
            }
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

        // Separate analysis of Jarvis's own actions and task outcomes.
        // Its result is stored independently from summaries of recorded conversations.
        val recentScenarios = repository.getRecentScenarioExperiences(100)
        val recentEvents = repository.getRecentAuditEvents(300).filterNot { it.eventType.startsWith("NIGHT_ANALYSIS") }
        if (recentScenarios.isNotEmpty() || recentEvents.isNotEmpty()) {
            val actionSource = buildString {
                recentScenarios.forEach { item ->
                    appendLine("Сценарий #${item.id}: ${item.goal}")
                    appendLine("Успех: ${item.successful}; оценка: ${item.userRating}")
                    appendLine("Результат: ${item.summary}")
                    if (item.resultNote.isNotBlank()) appendLine("Примечание: ${item.resultNote}")
                }
                recentEvents.forEach { event ->
                    appendLine("Событие #${event.id}: ${event.eventType}; успешно: ${event.success}")
                    appendLine(event.detail)
                }
            }.take(24_000)
            val legacyActionSource = buildString {
                recentScenarios.forEach { item ->
                    appendLine("Сценарий #\${item.id}: \${item.goal}")
                    appendLine("Успех: \${item.successful}; оценка: \${item.userRating}")
                    appendLine("Результат: \${item.summary}")
                    if (item.resultNote.isNotBlank()) appendLine("Примечание: ${item.resultNote}")
                }
                recentEvents.forEach { event ->
                    appendLine("Событие #\${event.id}: \${event.eventType}; успешно: \${event.success}")
                    appendLine(event.detail)
                }
            }.take(24_000)
            val legacyActionFingerprint = java.security.MessageDigest.getInstance("SHA-256")
                .digest(legacyActionSource.toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(it) }
            val actionKey = "actions-v2:" + NightAnalysisFingerprint.forText("jarvis-night-actions-v2", actionSource)
            val actionCompleted = preferences.getStringSet(KEY_ACTION_COMPLETED, emptySet()).orEmpty()
            val actionLeaseToken = if ("action-analysis:$legacyActionFingerprint" !in actionCompleted) {
                repository.claimNightAnalysisBatch(actionKey)
            } else null
            if (actionLeaseToken != null) {
                val actionPrompt = """
                    Выполни ночной анализ собственных действий Джарвиса по локальному журналу.
                    Найди повторяющиеся ошибки, успешные решения, незавершённые задачи,
                    узкие места и конкретные улучшения поведения или навыков.
                    Раздели результат на: «Наблюдения», «Предложения», «Решения для рассмотрения».
                    Не выдавай предложение за уже принятое решение. Не выполняй действия,
                    не меняй настройки и не запрашивай разрешения самостоятельно.
                    Не придумывай факты; ссылайся на номера сценариев и событий.
                    Используй только предоставленные локальные данные. Ответ на русском.
                    
                    ЛОКАЛЬНЫЕ ДАННЫЕ:
                    $actionSource
                """.trimIndent()
                val actionResult = try {
                    localModel.generate(actionPrompt)?.trim()?.takeIf { it.isNotBlank() }
                } catch (_: Exception) { null }
                if (actionResult != null) {
                    try {
                        repository.completeNightAnalysisBatch(
                            fingerprint = actionKey,
                            leaseToken = actionLeaseToken,
                            title = "Ночной анализ действий",
                            content = "Источники сценариев: ${recentScenarios.joinToString { it.id.toString() }}\n" +
                                "Источники событий: ${recentEvents.joinToString { it.id.toString() }}\n\n$actionResult"
                        )
                    } catch (error: Exception) {
                        repository.failNightAnalysisBatch(actionKey, actionLeaseToken)
                        throw error
                    }
                } else {
                    repository.failNightAnalysisBatch(actionKey, actionLeaseToken)
                    repository.recordAuditEvent(
                        taskId = analysisTaskId,
                        eventType = "NIGHT_ACTION_ANALYSIS_FAILED",
                        actor = "Gemma-local",
                        detail = "Не удалось сформировать отдельный анализ действий; он будет повторён при следующем запуске.",
                        success = false
                    )
                }
            }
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

    private fun legacyFingerprint(entries: List<ArchiveEntryEntity>): String {
        val raw = entries.joinToString("|") {
            "${it.id}:${it.createdAt}:${it.category}:${it.important}:" +
                "${it.title.hashCode()}:${it.contactName.orEmpty().hashCode()}:${it.content.hashCode()}"
        }
        return java.security.MessageDigest.getInstance("SHA-256")
            .digest(raw.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
    }

    companion object {
        private const val KEY_COMPLETED = "completed_batches"
        private const val KEY_ACTION_COMPLETED = "completed_action_fingerprints"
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
