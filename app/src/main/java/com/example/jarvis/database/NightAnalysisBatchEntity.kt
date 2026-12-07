package com.example.jarvis.database

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "night_analysis_batches",
    indices = [Index(value = ["status"]), Index(value = ["updatedAt"])]
)
data class NightAnalysisBatchEntity(
    @PrimaryKey val fingerprint: String,
    val status: String,
    val attemptCount: Int,
    val resultEntryId: Long? = null,
    val leaseUntil: Long = 0L,
    val leaseToken: String? = null,
    val createdAt: Long,
    val updatedAt: Long
)
