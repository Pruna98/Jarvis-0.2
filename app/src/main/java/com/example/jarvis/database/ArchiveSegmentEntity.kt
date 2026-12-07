package com.example.jarvis.database

import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * Пакет долговременного архива. Содержимое хранится локально в GZIP-сжатом JSON.
 * В базе остаются метаданные диапазона и один компактный BLOB.
 */
@Entity(tableName = "archive_segments")
data class ArchiveSegmentEntity(
    @PrimaryKey val segmentKey: String,
    val fromTimestamp: Long,
    val toTimestamp: Long,
    val entryCount: Int,
    val compressedPayload: ByteArray,
    val originalBytes: Long,
    val compressedBytes: Long,
    val createdAt: Long = System.currentTimeMillis()
)
