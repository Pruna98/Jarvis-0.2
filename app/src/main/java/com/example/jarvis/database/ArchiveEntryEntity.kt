package com.example.jarvis.database

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * Локальная запись архива. Содержимое не передаётся облачным моделям автоматически.
 * retentionPolicy: WEEK, MONTH, THREE_MONTHS, SIX_MONTHS или PERMANENT.
 */
@Entity(
    tableName = "archive_entries",
    indices = [
        Index(value = ["createdAt"]),
        Index(value = ["category", "createdAt"]),
        Index(value = ["important", "createdAt"])
    ]
)
data class ArchiveEntryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val category: String,
    val contactName: String? = null,
    val title: String,
    val content: String,
    val createdAt: Long = System.currentTimeMillis(),
    val important: Boolean = false,
    val retentionPolicy: String = "SIX_MONTHS",
    val audioFilePath: String? = null
)
