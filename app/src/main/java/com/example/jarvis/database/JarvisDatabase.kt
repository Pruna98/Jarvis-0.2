package com.example.jarvis.database

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        InteractionEntity::class,
        SkillEntity::class,
        UpgradeEntity::class,
        ScenarioExperienceEntity::class,
        ArchiveEntryEntity::class,
        ArchiveSegmentEntity::class,
        AuditEventEntity::class,
        SelfDevelopmentTaskEntity::class
    ],
    version = 6,
    exportSchema = false
)
abstract class JarvisDatabase : RoomDatabase() {
    abstract fun jarvisDao(): JarvisDao

    companion object {
        @Volatile
        private var INSTANCE: JarvisDatabase? = null

        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS scenario_experiences (
                        id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        goalKey TEXT NOT NULL,
                        goal TEXT NOT NULL,
                        scenarioJson TEXT NOT NULL,
                        summary TEXT NOT NULL,
                        successful INTEGER NOT NULL,
                        userRating INTEGER NOT NULL DEFAULT 0,
                        resultNote TEXT NOT NULL DEFAULT '',
                        createdAt INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                database.execSQL("CREATE INDEX IF NOT EXISTS index_scenario_experiences_goalKey ON scenario_experiences(goalKey)")
                database.execSQL("CREATE INDEX IF NOT EXISTS index_scenario_experiences_createdAt ON scenario_experiences(createdAt)")
            }
        }

        private val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS archive_entries (
                        id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        category TEXT NOT NULL,
                        contactName TEXT,
                        title TEXT NOT NULL,
                        content TEXT NOT NULL,
                        createdAt INTEGER NOT NULL,
                        important INTEGER NOT NULL,
                        retentionPolicy TEXT NOT NULL,
                        audioFilePath TEXT
                    )
                    """.trimIndent()
                )
                database.execSQL("CREATE INDEX IF NOT EXISTS index_archive_entries_createdAt ON archive_entries(createdAt)")
                database.execSQL("CREATE INDEX IF NOT EXISTS index_archive_entries_category_createdAt ON archive_entries(category, createdAt)")
                database.execSQL("CREATE INDEX IF NOT EXISTS index_archive_entries_important_createdAt ON archive_entries(important, createdAt)")
            }
        }

        private val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS archive_segments (
                        segmentKey TEXT NOT NULL PRIMARY KEY,
                        fromTimestamp INTEGER NOT NULL,
                        toTimestamp INTEGER NOT NULL,
                        entryCount INTEGER NOT NULL,
                        compressedPayload BLOB NOT NULL,
                        originalBytes INTEGER NOT NULL,
                        compressedBytes INTEGER NOT NULL,
                        createdAt INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                // Rebuild active archive without the incorrect per-entry retention field.
                database.execSQL(
                    """
                    CREATE TABLE archive_entries_new (
                        id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        category TEXT NOT NULL,
                        contactName TEXT,
                        title TEXT NOT NULL,
                        content TEXT NOT NULL,
                        createdAt INTEGER NOT NULL,
                        important INTEGER NOT NULL,
                        audioFilePath TEXT
                    )
                    """.trimIndent()
                )
                database.execSQL(
                    """
                    INSERT INTO archive_entries_new
                        (id, category, contactName, title, content, createdAt, important, audioFilePath)
                    SELECT id, category, contactName, title, content, createdAt, important, audioFilePath
                    FROM archive_entries
                    """.trimIndent()
                )
                database.execSQL("DROP TABLE archive_entries")
                database.execSQL("ALTER TABLE archive_entries_new RENAME TO archive_entries")
                database.execSQL("CREATE INDEX IF NOT EXISTS index_archive_entries_createdAt ON archive_entries(createdAt)")
                database.execSQL("CREATE INDEX IF NOT EXISTS index_archive_entries_category_createdAt ON archive_entries(category, createdAt)")
                database.execSQL("CREATE INDEX IF NOT EXISTS index_archive_entries_important_createdAt ON archive_entries(important, createdAt)")
            }
        }


        private val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL("CREATE TABLE IF NOT EXISTS audit_events (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, taskId TEXT NOT NULL, eventType TEXT NOT NULL, actor TEXT NOT NULL, detail TEXT NOT NULL, success INTEGER, createdAt INTEGER NOT NULL)")
                database.execSQL("CREATE INDEX IF NOT EXISTS index_audit_events_taskId ON audit_events(taskId)")
                database.execSQL("CREATE INDEX IF NOT EXISTS index_audit_events_createdAt ON audit_events(createdAt)")
            }
        }

        private val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `selfdev_tasks` (
                        `taskId` TEXT NOT NULL,
                        `taskText` TEXT NOT NULL,
                        `stage` TEXT NOT NULL,
                        `planJson` TEXT NOT NULL,
                        `filesJson` TEXT NOT NULL,
                        `sourceHashesJson` TEXT NOT NULL,
                        `sourcesJson` TEXT NOT NULL,
                        `staticCheckPassed` INTEGER NOT NULL,
                        `independentReviewDone` INTEGER NOT NULL,
                        `checksPassed` INTEGER NOT NULL,
                        `apkVerified` INTEGER NOT NULL,
                        `cloudEnabled` INTEGER NOT NULL,
                        `cloudConsentGiven` INTEGER NOT NULL,
                        `planApproved` INTEGER NOT NULL,
                        `appliedBackupId` TEXT,
                        `lastError` TEXT,
                        `apkPath` TEXT,
                        `apkVersionCode` INTEGER NOT NULL,
                        `apkVersionName` TEXT NOT NULL,
                        `apkSha256` TEXT NOT NULL,
                        `apkSignerSha256` TEXT NOT NULL,
                        `createdAt` INTEGER NOT NULL,
                        `updatedAt` INTEGER NOT NULL,
                        PRIMARY KEY(`taskId`)
                    )
                    """.trimIndent()
                )
                database.execSQL("CREATE INDEX IF NOT EXISTS `index_selfdev_tasks_updatedAt` ON `selfdev_tasks` (`updatedAt`)")
                database.execSQL("CREATE INDEX IF NOT EXISTS `index_selfdev_tasks_stage` ON `selfdev_tasks` (`stage`)")
            }
        }

        fun getDatabase(context: Context): JarvisDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    JarvisDatabase::class.java,
                    "jarvis_database"
                )
                    .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6)
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}
