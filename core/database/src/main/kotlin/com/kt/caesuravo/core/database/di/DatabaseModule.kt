package com.kt.caesuravo.core.database.di

import android.content.Context
import androidx.room.Room
import com.kt.caesuravo.core.database.CaesuravoDatabase
import com.kt.caesuravo.core.database.dao.AnnotationDao
import com.kt.caesuravo.core.database.dao.BookAliasDao
import com.kt.caesuravo.core.database.dao.BookDao
import com.kt.caesuravo.core.database.dao.ReadingSessionDao
import com.kt.caesuravo.core.database.dao.ShelfDao
import com.kt.caesuravo.core.database.dao.TombstoneDao
import com.kt.caesuravo.core.database.dao.VocabularyCardDao
import com.kt.caesuravo.core.database.dao.WordLookupStatDao
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton
import com.kt.caesuravo.core.database.search.BookSearchIndexCallback
import com.kt.caesuravo.core.database.dao.HighlightReviewDao
import com.kt.caesuravo.core.database.sync.FullSyncChangeTrackerCallback

@Module
@InstallIn(SingletonComponent::class)
object DatabaseModule {

    @Provides
    @Singleton
    fun provideCaesuravoDatabase(@ApplicationContext context: Context): CaesuravoDatabase =
        Room.databaseBuilder(context, CaesuravoDatabase::class.java, "caesuravo.db")

            .addCallback(BookSearchIndexCallback)
            .addCallback(com.kt.caesuravo.core.database.search.EpubPassageIndexCallback)
            .addCallback(FullSyncChangeTrackerCallback)
            .build()

    @Provides
    fun provideEpubPassageDao(database: CaesuravoDatabase): com.kt.caesuravo.core.database.dao.EpubPassageDao = database.epubPassageDao()

    @Provides
    fun provideBookDao(database: CaesuravoDatabase): BookDao = database.bookDao()

    @Provides
    fun provideAnnotationDao(database: CaesuravoDatabase): AnnotationDao = database.annotationDao()

    @Provides
    fun provideWordLookupStatDao(database: CaesuravoDatabase): WordLookupStatDao = database.wordLookupStatDao()

    @Provides
    fun provideReadingSessionDao(database: CaesuravoDatabase): ReadingSessionDao = database.readingSessionDao()

    @Provides
    fun provideShelfDao(database: CaesuravoDatabase): ShelfDao = database.shelfDao()

    @Provides
    fun provideVocabularyCardDao(database: CaesuravoDatabase): VocabularyCardDao = database.vocabularyCardDao()

    @Provides
    fun provideBookAliasDao(database: CaesuravoDatabase): BookAliasDao = database.bookAliasDao()

    @Provides
    fun provideTombstoneDao(database: CaesuravoDatabase): TombstoneDao = database.tombstoneDao()

    @Provides
    fun provideHighlightReviewDao(database: CaesuravoDatabase): HighlightReviewDao = database.highlightReviewDao()

}
