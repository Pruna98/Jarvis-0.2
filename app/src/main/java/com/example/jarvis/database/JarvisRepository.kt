package com.example.jarvis.database

import kotlinx.coroutines.flow.Flow

class JarvisRepository(private val dao: JarvisDao) {
    fun observeInteractions(limit: Int = 200): Flow<List<InteractionEntity>> = dao.observeInteractions(limit)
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
        retentionPolicy: String = "SIX_MONTHS",
        audioFilePath: String? = null,
        createdAt: Long = System.currentTimeMillis()
    ): Long {
        require(category in setOf("DAY", "NIGHT", "CALL", "NOTE")) { "Неизвестная категория архива" }
        require(retentionPolicy in setOf("WEEK", "MONTH", "THREE_MONTHS", "SIX_MONTHS", "PERMANENT")) {
            "Неизвестный срок хранения"
        }
        require(title.length <= 200 && content.length <= 100_000) { "Запись архива слишком большая" }
        return dao.insertArchiveEntry(
            ArchiveEntryEntity(
                category = category,
                contactName = contactName?.take(200),
                title = title.trim(),
                content = content,
                createdAt = createdAt,
                important = important,
                retentionPolicy = retentionPolicy,
                audioFilePath = audioFilePath
            )
        )
    }

    fun observeArchive(limit: Int = 500): Flow<List<ArchiveEntryEntity>> = dao.observeArchive(limit)
    suspend fun getArchiveByCategory(category: String, limit: Int = 500) = dao.getArchiveByCategory(category, limit)
    suspend fun getImportantArchive(limit: Int = 500) = dao.getImportantArchive(limit)
    suspend fun getArchiveByDateRange(from: Long, to: Long, limit: Int = 500) =
        dao.getArchiveByDateRange(from, to, limit)
    suspend fun searchArchive(query: String, limit: Int = 200) = dao.searchArchive(query.trim(), limit)
    suspend fun setArchiveImportant(id: Long, important: Boolean) = dao.setArchiveImportant(id, important)
    suspend fun deleteArchiveEntry(id: Long) = dao.deleteArchiveEntry(id)
    suspend fun purgeExpiredArchiveEntries(now: Long = System.currentTimeMillis()) =
        dao.purgeExpiredArchiveEntries(now)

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
