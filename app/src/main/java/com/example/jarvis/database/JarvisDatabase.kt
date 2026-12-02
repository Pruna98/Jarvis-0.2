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
        ScenarioExperienceEntity::class
    ],
    version = 2,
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

        fun getDatabase(context: Context): JarvisDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    JarvisDatabase::class.java,
                    "jarvis_database"
                )
                    .addMigrations(MIGRATION_1_2)
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}
