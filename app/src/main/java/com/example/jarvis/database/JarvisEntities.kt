
package com.example.jarvis.database

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "interactions",
    indices = [
        Index(value = ["createdAt"])
    ]
)
data class InteractionEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,

    val role: String,

    val content: String,

    val createdAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "skills",
    indices = [
        Index(value = ["name"], unique = true)
    ]
)
data class SkillEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,

    val name: String,

    val description: String,

    val prompt: String,

    val enabled: Boolean = false,

    val createdAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "upgrades",
    indices = [
        Index(value = ["createdAt"])
    ]
)
data class UpgradeEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,

    val title: String,

    val description: String,

    val patchFilesJson: String = "[]",

    val status: String = "PENDING",

    val createdAt: Long = System.currentTimeMillis()
)
