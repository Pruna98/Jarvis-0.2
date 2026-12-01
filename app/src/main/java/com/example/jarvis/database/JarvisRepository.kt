
package com.example.jarvis.database

import kotlinx.coroutines.flow.Flow

class JarvisRepository(
    private val dao: JarvisDao
) {

    // История общения

    fun observeInteractions(
        limit: Int = 200
    ): Flow<List<InteractionEntity>> {
        return dao.observeInteractions(limit)
    }

    suspend fun rememberInteraction(
        role: String,
        content: String
    ): Long {
        return dao.insertInteraction(
            InteractionEntity(
                role = role,
                content = content
            )
        )
    }

    suspend fun getRecentInteractions(
        limit: Int = 30
    ): List<InteractionEntity> {
        return dao.getRecentInteractions(limit)
    }

    suspend fun clearInteractions() {
        dao.clearInteractions()
    }

    // Навыки

    fun observeSkills(): Flow<List<SkillEntity>> {
        return dao.observeSkills()
    }

    suspend fun addSkill(
        name: String,
        description: String,
        prompt: String,
        enabled: Boolean = false
    ): Long {
        return dao.insertSkill(
            SkillEntity(
                name = name,
                description = description,
                prompt = prompt,
                enabled = enabled
            )
        )
    }

    suspend fun getEnabledSkills(): List<SkillEntity> {
        return dao.getEnabledSkills()
    }

    suspend fun getSkillById(id: Long): SkillEntity? {
        return dao.getSkillById(id)
    }

    suspend fun setSkillEnabled(
        id: Long,
        enabled: Boolean
    ) {
        dao.setSkillEnabled(id, enabled)
    }

    suspend fun deleteSkill(id: Long) {
        dao.deleteSkill(id)
    }

    // Обновления

    fun observeUpgrades(): Flow<List<UpgradeEntity>> {
        return dao.observeUpgrades()
    }

    suspend fun addUpgrade(
        title: String,
        description: String,
        patchFilesJson: String = "[]"
    ): Long {
        return dao.insertUpgrade(
            UpgradeEntity(
                title = title,
                description = description,
                patchFilesJson = patchFilesJson
            )
        )
    }

    suspend fun getUpgradeById(id: Long): UpgradeEntity? {
        return dao.getUpgradeById(id)
    }

    suspend fun updateUpgradeStatus(
        id: Long,
        status: String
    ) {
        dao.updateUpgradeStatus(id, status)
    }

    suspend fun deleteUpgrade(id: Long) {
        dao.deleteUpgrade(id)
    }
}
