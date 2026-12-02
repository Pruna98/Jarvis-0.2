package com.example.jarvis.database

import kotlinx.coroutines.flow.Flow

class JarvisRepository(private val dao: JarvisDao) {
    fun observeInteractions(limit: Int = 200): Flow<List<InteractionEntity>> = dao.observeInteractions(limit)
    suspend fun rememberInteraction(role: String, content: String): Long =
        dao.insertInteraction(InteractionEntity(role = role, content = content))
    suspend fun getRecentInteractions(limit: Int = 30): List<InteractionEntity> = dao.getRecentInteractions(limit)
    suspend fun clearInteractions() = dao.clearInteractions()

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
