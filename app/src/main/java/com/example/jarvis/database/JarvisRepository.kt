package com.example.jarvis.database

import com.example.jarvis.core.CoordinatorAuthority
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.UUID

class JarvisRepository(
    private val dao: JarvisDao,
    private val coordinator: CoordinatorAuthority
) {
    private val archiveMigrationMutex = Mutex()
    @Volatile private var archiveEncryptionReady = false

    suspend fun ensureArchiveEncryption() {
        if (archiveEncryptionReady) return
        archiveMigrationMutex.withLock {
            if (archiveEncryptionReady) return
            var afterId = 0L
            while (true) {
                val batch = dao.getArchiveMigrationBatch(afterId, 100)
                if (batch.isEmpty()) break
                for (row in batch) {
                    val encrypted = encryptEntry(row)
                    if (encrypted != row) dao.replaceArchiveEntry(encrypted)
                    afterId = row.id
                }
            }
            for (segment in dao.getArchiveSegments()) {
                val encrypted = coordinator.encryptArchiveBytes(segment.compressedPayload)
                if (!encrypted.contentEquals(segment.compressedPayload)) {
                    dao.updateArchiveSegmentPayload(segment.segmentKey, encrypted)
                }
            }
            archiveEncryptionReady = true
        }
    }

    private fun encryptEntry(entry: ArchiveEntryEntity): ArchiveEntryEntity = entry.copy(
        contactName = coordinator.encryptArchiveText(entry.contactName),
        title = coordinator.encryptArchiveText(entry.title) ?: entry.title,
        content = coordinator.encryptArchiveText(entry.content) ?: entry.content,
        audioFilePath = coordinator.encryptArchiveText(entry.audioFilePath)
    )

    private fun decryptEntry(entry: ArchiveEntryEntity): ArchiveEntryEntity = entry.copy(
        contactName = coordinator.decryptArchiveText(entry.contactName),
        title = coordinator.decryptArchiveText(entry.title) ?: entry.title,
        content = coordinator.decryptArchiveText(entry.content) ?: entry.content,
        audioFilePath = coordinator.decryptArchiveText(entry.audioFilePath)
    )
    fun observeInteractions(limit: Int = 200): Flow<List<InteractionEntity>> = dao.observeInteractions(limit)

    suspend fun recordAuditEvent(taskId: String, eventType: String, actor: String, detail: String, success: Boolean? = null): Long =
        dao.insertAuditEvent(AuditEventEntity(taskId = taskId.take(80), eventType = eventType.take(80), actor = actor.take(80), detail = AuditSanitizer.sanitize(detail).take(4000), success = success))

    suspend fun getRecentAuditEvents(limit: Int = 500): List<AuditEventEntity> = dao.getRecentAuditEvents(limit.coerceIn(1, 2000))

    suspend fun getAuditEventsForTask(taskId: String): List<AuditEventEntity> = dao.getAuditEventsForTask(taskId.take(80))
    suspend fun rememberInteraction(role: String, content: String): Long {
        // Keep conversation history useful while preventing common credentials from
        // being persisted in clear text. The audit trail stores metadata only.
        val safeContent = AuditSanitizer.sanitize(content)
        val id = dao.insertInteraction(
            InteractionEntity(role = role.take(40), content = safeContent)
        )
        dao.insertAuditEvent(
            AuditEventEntity(
                taskId = "interaction-$id",
                eventType = "interaction_saved",
                actor = role.take(40),
                detail = "Сохранён текстовый фрагмент диалога: ${safeContent.length} символов; содержимое не дублируется в аудите.",
                success = true
            )
        )
        return id
    }
    suspend fun getRecentInteractions(limit: Int = 30): List<InteractionEntity> = dao.getRecentInteractions(limit)
    suspend fun clearInteractions() = dao.clearInteractions()


    suspend fun claimNightAnalysisBatch(fingerprint: String): String? {
        val now = System.currentTimeMillis()
        val leaseToken = UUID.randomUUID().toString()
        val claimed = dao.claimNightAnalysisBatch(
            fingerprint = fingerprint,
            now = now,
            leaseUntil = now + 60L * 60L * 1000L,
            leaseToken = leaseToken
        )
        return leaseToken.takeIf { claimed }
    }

    suspend fun completeNightAnalysisBatch(
        fingerprint: String,
        title: String,
        content: String,
        leaseToken: String,
        createdAt: Long = System.currentTimeMillis()
    ): Long {
        ensureArchiveEncryption()
        val entry = encryptEntry(
            ArchiveEntryEntity(
                category = "NIGHT",
                title = title.trim(),
                content = content,
                createdAt = createdAt
            )
        )
        return dao.completeNightAnalysisBatch(fingerprint, entry, System.currentTimeMillis(), leaseToken)
    }

    suspend fun failNightAnalysisBatch(fingerprint: String, leaseToken: String) {
        dao.markNightAnalysisBatchFailed(fingerprint, System.currentTimeMillis(), leaseToken)
    }

    suspend fun addArchiveEntry(
        category: String,
        title: String,
        content: String,
        contactName: String? = null,
        important: Boolean = false,
        audioFilePath: String? = null,
        createdAt: Long = System.currentTimeMillis()
    ): Long {
        require(category in setOf("DAY", "NIGHT", "CALL", "NOTE")) { "Неизвестная категория архива" }
        require(title.length <= 200 && content.length <= 100_000) { "Запись архива слишком большая" }
        ensureArchiveEncryption()
        return dao.insertArchiveEntry(
            encryptEntry(ArchiveEntryEntity(
                category = category,
                contactName = contactName?.take(200),
                title = title.trim(),
                content = content,
                createdAt = createdAt,
                important = important,
                audioFilePath = audioFilePath
            ))
        )
    }

    fun observeArchive(limit: Int = 500): Flow<List<ArchiveEntryEntity>> = dao.observeArchive(limit).map { rows -> rows.map(::decryptEntry) }

    suspend fun getArchiveAnalysisPage(category: String, afterId: Long, limit: Int = 100): List<ArchiveEntryEntity> {
        ensureArchiveEncryption()
        return dao.getArchiveAnalysisPage(category, afterId, limit).map(::decryptEntry)
    }

    suspend fun getArchiveAnalysisSegmentKeys(): List<String> {
        ensureArchiveEncryption()
        return dao.getArchiveSegmentKeys()
    }

    suspend fun getArchiveAnalysisSegment(segmentKey: String, category: String): List<ArchiveEntryEntity> {
        ensureArchiveEncryption()
        val segment = dao.getArchiveSegment(segmentKey) ?: return emptyList()
        return decodeArchiveEntries(gunzip(coordinator.decryptArchiveBytes(segment.compressedPayload)))
            .filter { it.category == category }
    }

    suspend fun getArchiveByCategory(category: String, limit: Int = 500): List<ArchiveEntryEntity> {
        ensureArchiveEncryption()
        return (dao.getArchiveByCategory(category, limit).map(::decryptEntry) + readCompressedArchive().filter { it.category == category })
            .sortedByDescending { it.createdAt }.take(limit)
    }

    suspend fun getImportantArchive(limit: Int = 500): List<ArchiveEntryEntity> {
        ensureArchiveEncryption()
        return (dao.getImportantArchive(limit).map(::decryptEntry) + readCompressedArchive().filter { it.important })
            .sortedByDescending { it.createdAt }.take(limit)
    }

    suspend fun getArchiveByDateRange(from: Long, to: Long, limit: Int = 500): List<ArchiveEntryEntity> {
        ensureArchiveEncryption()
        return (dao.getArchiveByDateRange(from, to, limit).map(::decryptEntry) + readCompressedArchive().filter { it.createdAt in from..to })
            .sortedByDescending { it.createdAt }.take(limit)
    }

    suspend fun searchArchive(query: String, limit: Int = 200): List<ArchiveEntryEntity> {
        ensureArchiveEncryption()
        val term = query.trim()
        if (term.isBlank()) return emptyList()
        val active = dao.getArchiveEntriesForSearch(100_000).map(::decryptEntry).filter {
            it.title.contains(term, true) || it.content.contains(term, true) ||
                it.contactName?.contains(term, true) == true
        }
        val archived = readCompressedArchive().filter {
            it.title.contains(term, true) || it.content.contains(term, true) ||
                it.contactName?.contains(term, true) == true
        }
        return (active + archived).distinctBy { it.id }.sortedByDescending { it.createdAt }.take(limit)
    }

    suspend fun setArchiveImportant(id: Long, important: Boolean) {
        ensureArchiveEncryption()
        dao.setArchiveImportant(id, important)
        // Archived rows live inside immutable compressed segments. Rewrite only the
        // segment containing this id, preserving every other entry and its metadata.
        for (segment in dao.getArchiveSegments()) {
            val entries = try {
                decodeArchiveEntries(gunzip(coordinator.decryptArchiveBytes(segment.compressedPayload)))
            } catch (_: Exception) {
                continue
            }
            val index = entries.indexOfFirst { it.id == id }
            if (index < 0) continue
            val updated = entries.toMutableList()
            updated[index] = updated[index].copy(important = important)
            val payload = encodeArchiveEntries(updated)
            val compressed = gzip(payload)
            dao.insertArchiveSegment(
                segment.copy(
                    compressedPayload = coordinator.encryptArchiveBytes(compressed),
                    originalBytes = payload.size.toLong(),
                    compressedBytes = compressed.size.toLong()
                )
            )
            return
        }
    }

    suspend fun deleteArchiveEntry(id: Long) = dao.deleteArchiveEntry(id)

    /**
     * Переносит старые записи в долговременный GZIP-архив.
     * Сначала сохраняется сжатый сегмент, и только после успешной записи удаляются
     * исходные строки из активной таблицы. Поэтому сбой не приводит к потере данных.
     */
    suspend fun compactArchive(cutoff: Long, batchSize: Int = 200): Int {
        ensureArchiveEncryption()
        require(batchSize in 1..1000)
        var moved = 0
        while (true) {
            val entries = dao.getArchiveEntriesForCompaction(cutoff, batchSize)
            if (entries.isEmpty()) break
            val payload = encodeArchiveEntries(entries.map(::decryptEntry))
            val first = entries.minBy { it.createdAt }
            val last = entries.maxBy { it.createdAt }
            val segmentKey = "entries-${entries.minOf { it.id }}-${entries.maxOf { it.id }}"
            val originalBytes = payload.size.toLong()
            val compressed = gzip(payload)
            dao.insertArchiveSegment(
                ArchiveSegmentEntity(
                    segmentKey = segmentKey,
                    fromTimestamp = first.createdAt,
                    toTimestamp = last.createdAt,
                    entryCount = entries.size,
                    compressedPayload = coordinator.encryptArchiveBytes(compressed),
                    originalBytes = originalBytes,
                    compressedBytes = compressed.size.toLong()
                )
            )
            dao.deleteArchiveEntriesByIds(entries.map { it.id })
            moved += entries.size
        }
        return moved
    }

    suspend fun getCompressedArchiveStats(): Pair<Int, Long> {
        val segments = dao.getArchiveSegments()
        return segments.size to segments.sumOf { it.compressedBytes }
    }

    private suspend fun readCompressedArchive(): List<ArchiveEntryEntity> =
        dao.getArchiveSegments().flatMap { segment ->
            decodeArchiveEntries(gunzip(coordinator.decryptArchiveBytes(segment.compressedPayload)))
        }

    private fun encodeArchiveEntries(entries: List<ArchiveEntryEntity>): ByteArray {
        val array = org.json.JSONArray()
        entries.forEach { entry ->
            array.put(
                org.json.JSONObject()
                    .put("id", entry.id)
                    .put("category", entry.category)
                    .put("contactName", entry.contactName)
                    .put("title", entry.title)
                    .put("content", entry.content)
                    .put("createdAt", entry.createdAt)
                    .put("important", entry.important)
                    .put("audioFilePath", entry.audioFilePath)
            )
        }
        return array.toString().toByteArray(Charsets.UTF_8)
    }

    private fun decodeArchiveEntries(bytes: ByteArray): List<ArchiveEntryEntity> {
        val array = org.json.JSONArray(String(bytes, Charsets.UTF_8))
        return (0 until array.length()).mapNotNull { index ->
            val item = array.optJSONObject(index) ?: return@mapNotNull null
            ArchiveEntryEntity(
                id = item.optLong("id"),
                category = item.optString("category"),
                contactName = item.optString("contactName").takeUnless { it == "null" || it.isBlank() },
                title = item.optString("title"),
                content = item.optString("content"),
                createdAt = item.optLong("createdAt"),
                important = item.optBoolean("important"),
                audioFilePath = item.optString("audioFilePath").takeUnless { it == "null" || it.isBlank() }
            )
        }
    }

    private fun gzip(bytes: ByteArray): ByteArray {
        val output = java.io.ByteArrayOutputStream()
        java.util.zip.GZIPOutputStream(output).use { it.write(bytes) }
        return output.toByteArray()
    }

    private fun gunzip(bytes: ByteArray): ByteArray {
        val output = java.io.ByteArrayOutputStream()
        java.util.zip.GZIPInputStream(bytes.inputStream()).use { it.copyTo(output) }
        return output.toByteArray()
    }

    fun observeSkills(): Flow<List<SkillEntity>> = dao.observeSkills()
    suspend fun addSkill(name: String, description: String, prompt: String, enabled: Boolean = false): Long =
        dao.insertSkill(SkillEntity(name = name, description = description, prompt = prompt, enabled = enabled))
    suspend fun getEnabledSkills(): List<SkillEntity> = dao.getEnabledSkills()
    suspend fun getSkillById(id: Long): SkillEntity? = dao.getSkillById(id)
    suspend fun setSkillEnabled(id: Long, enabled: Boolean) = dao.setSkillEnabled(id, enabled)
    suspend fun deleteSkill(id: Long) = dao.deleteSkill(id)

    fun observeUpgrades(): Flow<List<UpgradeEntity>> = dao.observeUpgrades()
    suspend fun addUpgrade(title: String, description: String, patchFilesJson: String = "[]"): Long =
        dao.insertUpgrade(UpgradeEntity(title = title, description = description, patchFilesJson = patchFilesJson))
    suspend fun getUpgradeById(id: Long): UpgradeEntity? = dao.getUpgradeById(id)
    suspend fun updateUpgradeStatus(id: Long, status: String) = dao.updateUpgradeStatus(id, status)
    suspend fun deleteUpgrade(id: Long) = dao.deleteUpgrade(id)

    suspend fun rememberScenario(
        goalKey: String,
        goal: String,
        scenarioJson: String,
        summary: String,
        successful: Boolean,
        resultNote: String = ""
    ): Long = dao.insertScenarioExperience(
        ScenarioExperienceEntity(
            goalKey = goalKey.take(200),
            goal = AuditSanitizer.sanitize(goal),
            scenarioJson = AuditSanitizer.sanitize(scenarioJson),
            summary = AuditSanitizer.sanitize(summary),
            successful = successful,
            resultNote = AuditSanitizer.sanitize(resultNote)
        )
    )

    suspend fun getRecentScenarioExperiences(limit: Int = 20): List<ScenarioExperienceEntity> =
        dao.getRecentScenarioExperiences(limit)

    suspend fun getBestScenarioForGoal(goalKey: String): ScenarioExperienceEntity? =
        dao.getBestScenarioForGoal(goalKey)

    suspend fun rateScenarioExperience(id: Long, successful: Boolean, rating: Int, note: String = "") =
        dao.rateScenarioExperience(id, successful, rating.coerceIn(0, 5), note)
}
