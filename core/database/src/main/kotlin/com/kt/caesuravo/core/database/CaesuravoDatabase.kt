package com.kt.caesuravo.core.database

import androidx.room.AutoMigration
import androidx.room.Database
import com.kt.caesuravo.core.database.entity.BookListeningSettings
import com.kt.caesuravo.core.database.entity.BookListeningDao
import androidx.room.RoomDatabase
import com.kt.caesuravo.core.database.dao.AnnotationDao
import com.kt.caesuravo.core.database.dao.BookAliasDao
import com.kt.caesuravo.core.database.dao.BookDao
import com.kt.caesuravo.core.database.dao.HighlightReviewDao
import com.kt.caesuravo.core.database.dao.ReadingSessionDao
import com.kt.caesuravo.core.database.dao.ShelfDao
import com.kt.caesuravo.core.database.dao.TombstoneDao
import com.kt.caesuravo.core.database.dao.VocabularyCardDao
import com.kt.caesuravo.core.database.dao.WordLookupStatDao
import com.kt.caesuravo.core.database.entity.AnnotationEntity
import com.kt.caesuravo.core.database.entity.AnnotationFtsEntity
import com.kt.caesuravo.core.database.entity.BookAliasEntity
import com.kt.caesuravo.core.database.entity.BookEntity
import com.kt.caesuravo.core.database.entity.BookFtsEntity
import com.kt.caesuravo.core.database.entity.BookShelfCrossRefEntity
import com.kt.caesuravo.core.database.entity.HighlightReviewEntity
import com.kt.caesuravo.core.database.entity.FullSyncStateEntity
import com.kt.caesuravo.core.database.entity.SyncedSnapshotSliceEntity
import com.kt.caesuravo.core.database.entity.ReadingSessionEntity
import com.kt.caesuravo.core.database.entity.ShelfEntity
import com.kt.caesuravo.core.database.entity.TombstoneEntity
import com.kt.caesuravo.core.database.entity.VocabularyCardEntity
import com.kt.caesuravo.core.database.entity.WordLookupStatEntity
import com.kt.caesuravo.core.database.entity.PendingCloudDeletionEntity

/** Schema 3 shipped on the first signed release. Keep its exported schema and migration path. */
const val FIRST_RELEASE_SCHEMA = 3
const val DATABASE_VERSION = 4

fun supportsDatabase(version: Int) = version in FIRST_RELEASE_SCHEMA..DATABASE_VERSION

@Database(
    autoMigrations = [AutoMigration(from = 3, to = 4)],
    entities = [
        BookListeningSettings::class,
        BookEntity::class, AnnotationEntity::class, WordLookupStatEntity::class, ReadingSessionEntity::class,
        ShelfEntity::class, BookShelfCrossRefEntity::class, VocabularyCardEntity::class,
        BookAliasEntity::class, TombstoneEntity::class, BookFtsEntity::class, AnnotationFtsEntity::class,
        PendingCloudDeletionEntity::class, HighlightReviewEntity::class,
        FullSyncStateEntity::class,
        com.kt.caesuravo.core.database.entity.EpubChapterEntity::class,
        com.kt.caesuravo.core.database.entity.EpubPassageEntity::class,
        com.kt.caesuravo.core.database.entity.EpubPassageTextEntity::class,
        SyncedSnapshotSliceEntity::class,
        com.kt.caesuravo.core.database.entity.SyncSliceVersionEntity::class,
    ],
    version = DATABASE_VERSION,
    exportSchema = true,
)
abstract class CaesuravoDatabase : RoomDatabase() {
    abstract fun bookListeningDao(): BookListeningDao
    abstract fun bookDao(): BookDao
    abstract fun annotationDao(): AnnotationDao
    abstract fun wordLookupStatDao(): WordLookupStatDao
    abstract fun readingSessionDao(): ReadingSessionDao
    abstract fun shelfDao(): ShelfDao
    abstract fun vocabularyCardDao(): VocabularyCardDao
    abstract fun bookAliasDao(): BookAliasDao
    abstract fun tombstoneDao(): TombstoneDao
    abstract fun highlightReviewDao(): HighlightReviewDao
    abstract fun epubPassageDao(): com.kt.caesuravo.core.database.dao.EpubPassageDao
}
