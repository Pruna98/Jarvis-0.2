package com.example.jarvis.news.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

/**
 * Separate file by design: News Intelligence cannot read or mutate the
 * personal Jarvis archive through this database.
 */
@Database(
    entities = [
        NewsSourceEntity::class,
        RawFeedObservationEntity::class,
        NewsArticleEntity::class,
        NewsArticleRevisionEntity::class,
        NewsSourceSightingEntity::class,
        NewsFeedCheckpointEntity::class,
        NewsCollectionRunEntity::class,
        NewsClaimEntity::class,
        NewsEvidenceEntity::class
    ],
    version = 1,
    exportSchema = false
)
abstract class NewsIntelligenceDatabase : RoomDatabase() {
    abstract fun newsDao(): NewsDao

    companion object {
        private const val DATABASE_NAME = "news_intelligence.db"

        @Volatile
        private var instance: NewsIntelligenceDatabase? = null

        fun getDatabase(context: Context): NewsIntelligenceDatabase {
            return instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    NewsIntelligenceDatabase::class.java,
                    DATABASE_NAME
                )
                    // No destructive migration: news evidence must never be silently discarded.
                    .build()
                    .also { instance = it }
            }
        }
    }
}
