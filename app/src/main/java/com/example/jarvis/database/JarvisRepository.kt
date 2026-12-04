package com.example.jarvis.database

import kotlinx.coroutines.flow.Flow

class JarvisRepository(private val dao: JarvisDao) {
    fun observeInteractions(limit: Int = 200): Flow<List<InteractionEntity>> = dao.observeInteractions(limit)

    suspend fun recordAuditEvent(taskId: String, eventType: String, actor: String, detail: String, success: Boolean? = null): Long =
        dao.insertAuditEvent(AuditEventEntity(taskId = taskId.take(80), eventType = eventType.take(80), actor = actor.take(80), detail = AuditSanitizer.sanitize(detail).take(4000), success = success))

    suspend fun getRecentAuditEvents(limit: Int = 500): List<AuditEventEntity> = dao.getRecentAuditEvents(limit.coerceIn(1, 2000))

    suspend fun getAuditEventsForTask(taskId: String): List<AuditEventEntity> = dao.getAuditEventsForTask(taskId.take(80))
    suspend fun rememberInteraction(role: String, content: String): Long =
        dao.insertInteraction(InteractionEntity(role = role, content = content))
    suspend fun getRecentInteractions(limit: Int = 30): List<InteractionEntity> = dao.getRecentInteractions(limit)
    suspend fun clearInteractions() = dao.clearInteractions()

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
        return dao.insertArchiveEntry(
            ArchiveEntryEntity(
                category = category,
                contactName = contactName?.take(200),
                title = title.trim(),
                content = content,
                createdAt = createdAt,
                important = important,
                audioFilePath = audioFilePath
            )
        )
    }

    fun observeArchive(limit: Int = 500): Flow<List<ArchiveEntryEntity>> = dao.observeArchive(limit)

    suspend fun getArchiveByCategory(category: String, limit: Int = 500): List<ArchiveEntryEntity> =
        (dao.getArchiveByCategory(category, limit) + readCompressedArchive().filter { it.category == category })
            .sortedByDescending { it.createdAt }.take(limit)

    suspend fun getImportantArchive(limit: Int = 500): List<ArchiveEntryEntity> =
        (dao.getImportantArchive(limit) + readCompressedArchive().filter { it.important })
            .sortedByDescending { it.createdAt }.take(limit)

    suspend fun getArchiveByDateRange(from: Long, to: Long, limit: Int = 500): List<ArchiveEntryEntity> =
        (dao.getArchiveByDateRange(from, to, limit) + readCompressedArchive().filter { it.createdAt in from..to })
            .sortedByDescending { it.createdAt }.take(limit)

    suspend fun searchArchive(query: String, limit: Int = 200): List<ArchiveEntryEntity> {
        val term = query.trim()
        if (term.isBlank()) return emptyList()
        val active = dao.searchArchive(term, limit)
        val archived = readCompressedArchive().filter {
            it.title.contains(term, true) ||
                it.content.contains(term, true) ||
                it.contactName?.contains(term, true) == true
        }
        return (active + archived).distinctBy { it.id }.sortedByDescending { it.createdAt }.take(limit)
    }

    suspend fun setArchiveImportant(id: Long, important: Boolean) {
        dao.setArchiveImportant(id, important)
        // Archived rows live inside immutable compressed segments. Rewrite only the
        // segment containing this id, preserving every other entry and its metadata.
        for (segment in dao.getArchiveSegments()) {
            val entries = try {
                decodeArchiveEntries(gunzip(segment.compressedPayload))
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
                    compressedPayload = compressed,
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
        require(batchSize in 1..1000)
        var moved = 0
        while (true) {
            val entries = dao.getArchiveEntriesForCompaction(cutoff, batchSize)
            if (entries.isEmpty()) break
            val payload = encodeArchiveEntries(entries)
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
                    compressedPayload = compressed,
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
            runCatching { decodeArchiveEntries(gunzip(segment.compressedPayload)) }.getOrDefault(emptyList())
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
            goalKey = goalKey,
            goal = goal,
            scenarioJson = scenarioJson,
            summary = summary,
            successful = successful,
            resultNote = resultNote
        )
    )

    suspend fun getRecentScenarioExperiences(limit: Int = 20): List<ScenarioExperienceEntity> =
        dao.getRecentScenarioExperiences(limit)

    suspend fun getBestScenarioForGoal(goalKey: String): ScenarioExperienceEntity? =
        dao.getBestScenarioForGoal(goalKey)

    suspend fun rateScenarioExperience(id: Long, successful: Boolean, rating: Int, note: String = "") =
        dao.rateScenarioExperience(id, successful, rating.coerceIn(0, 5), note)
}
