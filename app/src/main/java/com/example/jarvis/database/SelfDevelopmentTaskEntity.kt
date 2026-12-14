package com.example.jarvis.database

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * История задач саморазвития. Секреты здесь не хранятся: только текст задачи,
 * план, пути файлов патча и их содержимое в пределах лимитов политики,
 * хеши исходников, флаги проверок и данные проверенного APK.
 */
@Entity(
    tableName = "selfdev_tasks",
    indices = [Index(value = ["updatedAt"]), Index(value = ["stage"])]
)
data class SelfDevelopmentTaskEntity(
    @PrimaryKey val taskId: String,
    val taskText: String,
    val stage: String,
    val planJson: String = "[]",
    val filesJson: String = "[]",
    val sourceHashesJson: String = "{}",
    val sourcesJson: String = "[]",
    val staticCheckPassed: Boolean = false,
    val independentReviewDone: Boolean = false,
    val checksPassed: Boolean = false,
    val apkVerified: Boolean = false,
    val cloudEnabled: Boolean = false,
    val cloudConsentGiven: Boolean = false,
    val planApproved: Boolean = false,
    val appliedBackupId: String? = null,
    val lastError: String? = null,
    val apkPath: String? = null,
    val apkVersionCode: Int = 0,
    val apkVersionName: String = "",
    val apkSha256: String = "",
    val apkSignerSha256: String = "",
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
)
