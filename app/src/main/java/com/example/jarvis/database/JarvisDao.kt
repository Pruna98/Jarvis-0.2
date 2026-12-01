
package com.example.jarvis.database

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface JarvisDao {

    // История общения

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertInteraction(
        interaction: InteractionEntity
    ): Long

    @Query(
        """
        SELECT * FROM interactions
        ORDER BY createdAt DESC
        LIMIT :limit
        """
    )
    fun observeInteractions(
        limit: Int = 200
    ): Flow<List<InteractionEntity>>

    @Query(
        """
        SELECT * FROM interactions
        ORDER BY createdAt DESC
        LIMIT :limit
        """
    )
    suspend fun getRecentInteractions(
        limit: Int = 30
    ): List<InteractionEntity>

    @Query("DELETE FROM interactions")
    suspend fun clearInteractions()

    // Навыки

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSkill(
        skill: SkillEntity
    ): Long

    @Query("SELECT * FROM skills ORDER BY createdAt DESC")
    fun observeSkills(): Flow<List<SkillEntity>>

    @Query("SELECT * FROM skills WHERE enabled = 1 ORDER BY createdAt DESC")
    suspend fun getEnabledSkills(): List<SkillEntity>

    @Query("SELECT * FROM skills WHERE id = :id LIMIT 1")
    suspend fun getSkillById(id: Long): SkillEntity?

    @Query("UPDATE skills SET enabled = :enabled WHERE id = :id")
    suspend fun setSkillEnabled(
        id: Long,
        enabled: Boolean
    )

    @Query("DELETE FROM skills WHERE id = :id")
    suspend fun deleteSkill(id: Long)

    // Обновления

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertUpgrade(
        upgrade: UpgradeEntity
    ): Long

    @Query("SELECT * FROM upgrades ORDER BY createdAt DESC")
    fun observeUpgrades(): Flow<List<UpgradeEntity>>

    @Query("SELECT * FROM upgrades WHERE id = :id LIMIT 1")
    suspend fun getUpgradeById(id: Long): UpgradeEntity?

    @Query("UPDATE upgrades SET status = :status WHERE id = :id")
    suspend fun updateUpgradeStatus(
        id: Long,
        status: String
    )

    @Query("DELETE FROM upgrades WHERE id = :id")
    suspend fun deleteUpgrade(id: Long)
}
