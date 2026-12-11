package com.kt.caesuravo.feature.library

import androidx.room.Room
import com.kt.caesuravo.core.database.CaesuravoDatabase
import com.kt.caesuravo.core.database.repository.WordLookupStatRepositoryImpl
import com.kt.caesuravo.core.database.repository.wordLookupTombstoneId
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Removing a word from Learn words and looking it up again. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], manifest = Config.NONE)
class WordLookupRemovalTest {
    private lateinit var database: CaesuravoDatabase
    private lateinit var words: WordLookupStatRepositoryImpl

    @BeforeTest
    fun setUp() {
        database = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), CaesuravoDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        words = WordLookupStatRepositoryImpl(database.wordLookupStatDao(), database, database.tombstoneDao())
    }

    @AfterTest
    fun tearDown() = database.close()

    @Test
    fun removedWordStaysGoneUntilLookedUpAgain() = runBlocking {
        words.recordLookup("Those", "Pixel")
        words.recordLookup("creativity", "Pixel")

        words.removeWord("those")

        assertEquals(listOf("creativity"), words.observeTop(10).first().map { it.word })
        assertNotNull(database.tombstoneDao().findBySyncId(wordLookupTombstoneId("those")))
        // A real lookup afterwards counts afresh.
        words.recordLookup("those", "Pixel")
        assertEquals(1, words.observeTop(10).first().single { it.word == "those" }.count)
    }


}
