package com.example.jarvis.database

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * Локальная запись архива. Содержимое не передаётся облачным моделям автоматически.
 * Срок активного хранения задаётся один раз для всего архива в ArchiveSettingsStore.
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
    val audioFilePath: String? = null
)
