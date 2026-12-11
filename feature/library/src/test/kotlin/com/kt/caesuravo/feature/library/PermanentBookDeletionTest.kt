package com.kt.caesuravo.feature.library

import androidx.room.Room
import com.kt.caesuravo.core.database.CaesuravoDatabase
import com.kt.caesuravo.core.database.entity.AnnotationEntity
import com.kt.caesuravo.core.database.entity.BookAliasEntity
import com.kt.caesuravo.core.database.entity.BookEntity
import com.kt.caesuravo.core.database.entity.BookShelfCrossRefEntity
import com.kt.caesuravo.core.database.entity.ReadingSessionEntity
import com.kt.caesuravo.core.database.entity.ShelfEntity
import com.kt.caesuravo.core.database.entity.VocabularyCardEntity
import com.kt.caesuravo.core.database.repository.BookRepositoryImpl
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Repository-level permanent deletion against a real (in-memory) Room database. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], manifest = Config.NONE)
class PermanentBookDeletionTest {
    private lateinit var database: CaesuravoDatabase
    private lateinit var repository: BookRepositoryImpl

    @BeforeTest
    fun setUp() {
        database = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), CaesuravoDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repository = BookRepositoryImpl(
            database = database,
            bookDao = database.bookDao(),
            bookAliasDao = database.bookAliasDao(),
            tombstoneDao = database.tombstoneDao(),
            readingSessionDao = database.readingSessionDao(),
            vocabularyCardDao = database.vocabularyCardDao(),
        )
    }

    @AfterTest
    fun tearDown() {
        database.close()
    }

    @Test
    fun purgeEverywhereRemovesTheBookAndEverythingThatHangsOffIt() = runBlocking {
        val bookId = database.bookDao().insert(book(syncId = "book-a", fileHash = "hash-a"))
        val annotationId = database.annotationDao().insert(
            AnnotationEntity(
                bookId = bookId, type = "HIGHLIGHT", colorKey = "yellow", locator = "epubcfi(/6/2)", chapterTitle = null,
                chapterHref = null, selectedText = "A line", readerNote = null, createdAt = 1, updatedAt = 1,
            ),
        )
        database.readingSessionDao().insert(ReadingSessionEntity(bookId = bookId, startedAt = 1, endedAt = 61, durationSeconds = 60))
        val shelfId = database.shelfDao().insert(ShelfEntity(name = "Favourites", createdAt = 1, updatedAt = 1))
        database.shelfDao().addBookToShelf(BookShelfCrossRefEntity(bookId = bookId, shelfId = shelfId))
        val cardId = database.vocabularyCardDao().insert(
            VocabularyCardEntity(
                word = "ephemeral", definition = "short-lived", sentence = null, bookId = bookId, bookTitle = "Book A",
                createdAt = 1, lastReviewedAt = null, known = false,
            ),
        )
        database.bookAliasDao().upsert(BookAliasEntity(syncId = "book-a-elsewhere", fileHash = "hash-a", createdAt = 1))

        val purged = repository.purgeEverywhere(bookId)

        assertEquals(listOf("books/a.epub", "covers/a.jpg", "covers/a-custom.jpg"), purged?.localFilePaths)
        assertNull(database.bookDao().getById(bookId))
        assertNull(database.annotationDao().getById(annotationId))
        assertEquals(emptyList(), database.readingSessionDao().syncIdsForBook(bookId))
        assertEquals(0, count("SELECT COUNT(*) FROM book_shelf_cross_ref"))
        assertEquals("ephemeral", database.vocabularyCardDao().getById(cardId)?.word)
        assertNull(database.vocabularyCardDao().getById(cardId)?.bookId)
        assertNull(database.bookAliasDao().findByFileHash("hash-a"))
        assertEquals("book", database.tombstoneDao().findBySyncId("book-a")?.entityType)
        assertEquals("book_purge", database.tombstoneDao().findBySyncId("purge:book-a")?.entityType)
        assertEquals("book_purge", database.tombstoneDao().findBySyncId("purge:book-a-elsewhere")?.entityType)
        assertEquals(0, count("SELECT COUNT(*) FROM pending_cloud_deletions"))
    }

    @Test
    fun purgingAMissingBookDoesNothing() = runBlocking {
        assertNull(repository.purgeEverywhere(42))
        assertEquals(0, count("SELECT COUNT(*) FROM tombstones"))
    }

    @Test
    fun purgingPdfDoesNotQueueLegacyCloudAssets() = runBlocking {
        val id = database.bookDao().insert(
            book(syncId = "pdf", fileHash = "b".repeat(64)).copy(format = "PDF"),
        )
        repository.purgeEverywhere(id)
        assertNull(database.bookDao().getById(id))
        assertEquals("book_purge", database.tombstoneDao().findBySyncId("purge:pdf")?.entityType)
        assertEquals(0, count("SELECT COUNT(*) FROM pending_cloud_deletions"))
    }

    private fun count(sql: String): Int = database.query(sql, null).use { cursor ->
        cursor.moveToFirst()
        cursor.getInt(0)
    }

    private fun book(
        syncId: String,
        fileHash: String,
        updatedAt: Long = 1,
        isDeleted: Boolean = false,
        withAssets: Boolean = true,
        deletionUpdatedAt: Long? = null,
    ) = BookEntity(
        syncId = syncId,
        title = "Book A",
        author = null,
        series = null,
        seriesNumber = null,
        description = null,
        coverPath = "covers/a.jpg",
        filePath = "books/a.epub",
        format = "EPUB",
        fileHash = fileHash,
        fileAssetId = "fileasset00000001".takeIf { withAssets },
        coverAssetId = "coverasset0000001".takeIf { withAssets },
        lastLocator = null,
        readingPercent = 0.5f,
        rating = 0f,
        groupId = null,
        isDeleted = isDeleted,
        wordCount = null,
        pageEstimate = null,
        createdAt = 1,
        updatedAt = updatedAt,
        lastReadAt = null,
        customCoverPath = "covers/a-custom.jpg",
        goodreadsCoverPath = "covers/a.jpg",
        deletionUpdatedAt = deletionUpdatedAt,
    )
}
