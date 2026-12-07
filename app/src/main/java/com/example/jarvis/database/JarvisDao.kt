package com.example.jarvis.database

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

@Dao
interface JarvisDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertInteraction(interaction: InteractionEntity): Long

    @Query("SELECT * FROM interactions ORDER BY createdAt DESC LIMIT :limit")
    fun observeInteractions(limit: Int = 200): Flow<List<InteractionEntity>>

    @Query("SELECT * FROM interactions ORDER BY createdAt DESC LIMIT :limit")
    suspend fun getRecentInteractions(limit: Int = 30): List<InteractionEntity>

    @Query("DELETE FROM interactions")
    suspend fun clearInteractions()

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAuditEvent(event: AuditEventEntity): Long

    @Query("SELECT * FROM audit_events WHERE taskId = :taskId ORDER BY createdAt ASC")
    suspend fun getAuditEventsForTask(taskId: String): List<AuditEventEntity>

    @Query("SELECT * FROM audit_events ORDER BY createdAt DESC LIMIT :limit")
    suspend fun getRecentAuditEvents(limit: Int = 500): List<AuditEventEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSkill(skill: SkillEntity): Long

    @Query("SELECT * FROM skills ORDER BY createdAt DESC")
    fun observeSkills(): Flow<List<SkillEntity>>

    @Query("SELECT * FROM skills WHERE enabled = 1 ORDER BY createdAt DESC")
    suspend fun getEnabledSkills(): List<SkillEntity>

    @Query("SELECT * FROM skills WHERE id = :id LIMIT 1")
    suspend fun getSkillById(id: Long): SkillEntity?

    @Query("UPDATE skills SET enabled = :enabled WHERE id = :id")
    suspend fun setSkillEnabled(id: Long, enabled: Boolean)

    @Query("DELETE FROM skills WHERE id = :id")
    suspend fun deleteSkill(id: Long)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertUpgrade(upgrade: UpgradeEntity): Long

    @Query("SELECT * FROM upgrades ORDER BY createdAt DESC")
    fun observeUpgrades(): Flow<List<UpgradeEntity>>

    @Query("SELECT * FROM upgrades WHERE id = :id LIMIT 1")
    suspend fun getUpgradeById(id: Long): UpgradeEntity?

    @Query("UPDATE upgrades SET status = :status WHERE id = :id")
    suspend fun updateUpgradeStatus(id: Long, status: String)

    @Query("DELETE FROM upgrades WHERE id = :id")
    suspend fun deleteUpgrade(id: Long)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertScenarioExperience(experience: ScenarioExperienceEntity): Long

    @Query("SELECT * FROM scenario_experiences ORDER BY createdAt DESC LIMIT :limit")
    suspend fun getRecentScenarioExperiences(limit: Int = 20): List<ScenarioExperienceEntity>

    @Query("SELECT * FROM scenario_experiences WHERE goalKey = :goalKey AND successful = 1 AND userRating > 0 ORDER BY userRating DESC, createdAt DESC LIMIT 1")
    suspend fun getBestScenarioForGoal(goalKey: String): ScenarioExperienceEntity?

    @Query("UPDATE scenario_experiences SET successful = :successful, userRating = :rating, resultNote = :note WHERE id = :id")
    suspend fun rateScenarioExperience(id: Long, successful: Boolean, rating: Int, note: String)

    @Query("DELETE FROM scenario_experiences")
    suspend fun clearScenarioExperiences()

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertArchiveEntry(entry: ArchiveEntryEntity): Long

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertNightAnalysisBatch(batch: NightAnalysisBatchEntity): Long

    @Query("UPDATE night_analysis_batches SET status = 'PROCESSING', attemptCount = attemptCount + 1, leaseUntil = :leaseUntil, leaseToken = :leaseToken, updatedAt = :now WHERE fingerprint = :fingerprint AND status != 'COMPLETED' AND (status != 'PROCESSING' OR leaseUntil < :now)")
    suspend fun acquireNightAnalysisBatch(fingerprint: String, now: Long, leaseUntil: Long, leaseToken: String): Int

    @Query("UPDATE night_analysis_batches SET status = 'COMPLETED', resultEntryId = :resultEntryId, leaseUntil = 0, leaseToken = NULL, updatedAt = :now WHERE fingerprint = :fingerprint AND status = 'PROCESSING' AND leaseToken = :leaseToken")
    suspend fun markNightAnalysisBatchCompleted(fingerprint: String, resultEntryId: Long, now: Long, leaseToken: String): Int

    @Query("UPDATE night_analysis_batches SET status = 'FAILED', leaseUntil = 0, leaseToken = NULL, updatedAt = :now WHERE fingerprint = :fingerprint AND status = 'PROCESSING' AND leaseToken = :leaseToken")
    suspend fun markNightAnalysisBatchFailed(fingerprint: String, now: Long, leaseToken: String): Int

    @Transaction
    suspend fun claimNightAnalysisBatch(fingerprint: String, now: Long, leaseUntil: Long, leaseToken: String): Boolean {
        insertNightAnalysisBatch(
            NightAnalysisBatchEntity(
                fingerprint = fingerprint,
                status = "PENDING",
                attemptCount = 0,
                leaseUntil = 0L,
                leaseToken = null,
                createdAt = now,
                updatedAt = now
            )
        )
        return acquireNightAnalysisBatch(fingerprint, now, leaseUntil, leaseToken) == 1
    }

    @Transaction
    suspend fun completeNightAnalysisBatch(
        fingerprint: String,
        entry: ArchiveEntryEntity,
        now: Long,
        leaseToken: String
    ): Long {
        val entryId = insertArchiveEntry(entry)
        check(markNightAnalysisBatchCompleted(fingerprint, entryId, now, leaseToken) == 1) {
            "Night-analysis batch is not owned by this worker"
        }
        return entryId
    }


    @Query("SELECT * FROM archive_entries ORDER BY createdAt DESC LIMIT :limit")
    fun observeArchive(limit: Int = 500): Flow<List<ArchiveEntryEntity>>

    @Query("SELECT * FROM archive_entries WHERE id > :afterId ORDER BY id ASC LIMIT :limit")
    suspend fun getArchiveMigrationBatch(afterId: Long, limit: Int): List<ArchiveEntryEntity>

    @Query("SELECT * FROM archive_entries ORDER BY createdAt DESC LIMIT :limit")
    suspend fun getArchiveEntriesForSearch(limit: Int): List<ArchiveEntryEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun replaceArchiveEntry(entry: ArchiveEntryEntity)



    @Query("SELECT * FROM archive_entries WHERE category = :category AND id > :afterId ORDER BY id ASC LIMIT :limit")
    suspend fun getArchiveAnalysisPage(category: String, afterId: Long, limit: Int): List<ArchiveEntryEntity>

    @Query("SELECT segmentKey FROM archive_segments ORDER BY fromTimestamp ASC")
    suspend fun getArchiveSegmentKeys(): List<String>

    @Query("SELECT * FROM archive_segments WHERE segmentKey = :segmentKey LIMIT 1")
    suspend fun getArchiveSegment(segmentKey: String): ArchiveSegmentEntity?

    @Query("SELECT * FROM archive_entries WHERE category = :category ORDER BY createdAt DESC LIMIT :limit")
    suspend fun getArchiveByCategory(category: String, limit: Int = 500): List<ArchiveEntryEntity>

    @Query("SELECT * FROM archive_entries WHERE important = 1 ORDER BY createdAt DESC LIMIT :limit")
    suspend fun getImportantArchive(limit: Int = 500): List<ArchiveEntryEntity>

    @Query("SELECT * FROM archive_entries WHERE createdAt BETWEEN :from AND :to ORDER BY createdAt DESC LIMIT :limit")
    suspend fun getArchiveByDateRange(from: Long, to: Long, limit: Int = 500): List<ArchiveEntryEntity>

    @Query("SELECT * FROM archive_entries WHERE title LIKE '%' || :query || '%' OR content LIKE '%' || :query || '%' OR contactName LIKE '%' || :query || '%' ORDER BY createdAt DESC LIMIT :limit")
    suspend fun searchArchive(query: String, limit: Int = 200): List<ArchiveEntryEntity>

    @Query("UPDATE archive_entries SET important = :important WHERE id = :id")
    suspend fun setArchiveImportant(id: Long, important: Boolean)

    @Query("DELETE FROM archive_entries WHERE id = :id")
    suspend fun deleteArchiveEntry(id: Long)

    @Query("SELECT * FROM archive_entries WHERE createdAt < :cutoff ORDER BY createdAt ASC LIMIT :limit")
    suspend fun getArchiveEntriesForCompaction(cutoff: Long, limit: Int): List<ArchiveEntryEntity>

    @Query("DELETE FROM archive_entries WHERE id IN (:ids)")
    suspend fun deleteArchiveEntriesByIds(ids: List<Long>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertArchiveSegment(segment: ArchiveSegmentEntity)

    @Query("UPDATE archive_segments SET compressedPayload = :payload WHERE segmentKey = :segmentKey")
    suspend fun updateArchiveSegmentPayload(segmentKey: String, payload: ByteArray)



    @Query("SELECT * FROM archive_segments ORDER BY fromTimestamp ASC")
    suspend fun getArchiveSegments(): List<ArchiveSegmentEntity>

    @Query("SELECT COUNT(*) FROM archive_segments")
    suspend fun getArchiveSegmentCount(): Int
}
