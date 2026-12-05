package com.kt.caesuravo.core.database

import androidx.room.Database
import androidx.room.RoomDatabase
import com.kt.caesuravo.core.database.dao.AnnotationDao
import com.kt.caesuravo.core.database.dao.BookAliasDao
import com.kt.caesuravo.core.database.dao.BookDao
import com.kt.caesuravo.core.database.dao.HighlightReviewDao
import com.kt.caesuravo.core.database.dao.FullSyncStateDao
import com.kt.caesuravo.core.database.dao.SyncedSnapshotSliceDao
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
import com.kt.caesuravo.core.database.dao.PendingCloudDeletionDao
import com.kt.caesuravo.core.database.entity.PendingCloudDeletionEntity

/** Bumping this is a real Room migration + a docs/DATABASE_CHANGELOG.md entry, from day one (docs/PRODUCT_SPEC.md §2). */
const val DATABASE_VERSION = 41

@Database(
    entities = [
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
abstract class VayanaDatabase : RoomDatabase() {
    abstract fun bookDao(): BookDao
    abstract fun annotationDao(): AnnotationDao
    abstract fun wordLookupStatDao(): WordLookupStatDao
    abstract fun readingSessionDao(): ReadingSessionDao
    abstract fun shelfDao(): ShelfDao
    abstract fun vocabularyCardDao(): VocabularyCardDao
    abstract fun bookAliasDao(): BookAliasDao
    abstract fun tombstoneDao(): TombstoneDao
    abstract fun pendingCloudDeletionDao(): PendingCloudDeletionDao
    abstract fun highlightReviewDao(): HighlightReviewDao
    abstract fun epubPassageDao(): com.kt.caesuravo.core.database.dao.EpubPassageDao
    abstract fun fullSyncStateDao(): FullSyncStateDao
    abstract fun syncedSnapshotSliceDao(): SyncedSnapshotSliceDao
}
