package com.flowreader.app.data.local

import androidx.room.Database
import androidx.room.RoomDatabase

/**
 * Room database (ARCHITECTURE.md §8.4).
 *
 * NOTE on the scaffold shape: the scaffold shipped a single
 * [PlaceholderEntity] at version 1 explicitly as a placeholder ("The
 * implementing agent replaces it with the real entities"). This replaces it
 * with the real schema. Version 2 adds the end-card columns on chapters
 * (heading + next line); no migration is needed because no shipped database
 * exists yet (the app has not been released; version 1 was scaffold-only).
 * [FlowReaderApp]'s builder also uses `fallbackToDestructiveMigration()`
 * so a developer device that ran the scaffold build does not crash on the
 * schema change.
 */
@Database(
    entities = [
        BookEntity::class,
        ChapterEntity::class,
        ReviewNodeEntity::class,
        BookmarkEntity::class,
        HistoryEntity::class,
        ProgressEntity::class,
    ],
    version = 2,
    exportSchema = false,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun bookDao(): BookDao
    abstract fun chapterDao(): ChapterDao
    abstract fun nodeDao(): NodeDao
    abstract fun bookmarkDao(): BookmarkDao
    abstract fun historyDao(): HistoryDao
    abstract fun progressDao(): ProgressDao
}
