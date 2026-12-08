package com.kt.caesuravo.feature.reader

import com.kt.caesuravo.core.database.model.VocabularyCard
import com.kt.caesuravo.core.database.repository.VocabularyCardRepository
import com.kt.caesuravo.core.database.repository.WordLookupStatRepository
import com.kt.caesuravo.core.database.repository.ReviewGrade
import com.kt.caesuravo.core.datastore.settings.GutenbergRecentBook
import com.kt.caesuravo.core.datastore.settings.ImportedFont
import com.kt.caesuravo.core.datastore.settings.Setting
import com.kt.caesuravo.core.datastore.settings.SettingsRepository
import com.kt.caesuravo.core.datastore.settings.SettingsSnapshot
import com.kt.caesuravo.dictionary.api.DictionaryEntry
import com.kt.caesuravo.dictionary.api.DictionaryPackState
import com.kt.caesuravo.dictionary.api.DictionaryRepository
import com.kt.caesuravo.dictionary.api.DictionaryStatus
import com.kt.caesuravo.dictionary.api.FreeDictOffer
import com.kt.caesuravo.dictionary.api.OnlineDictionary
import com.kt.caesuravo.dictionary.api.OnlineDictionarySource
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest

@OptIn(ExperimentalCoroutinesApi::class)
class DefineViewModelDictionaryPolicyTest {
    @Test
    fun missingOfflineEntryDoesNotStartOnlineLookup() = runTest {
        val online = RecordingOnlineDictionary()
        val viewModel = DefineViewModel(
            dictionaryRepository = EmptyDictionaryRepository(),
            onlineDictionary = online,
            vocabularyCardRepository = EmptyVocabularyCardRepository(),
            wordLookupStatRepository = EmptyWordLookupStatRepository(),
            settingsRepository = EmptySettingsRepository(),
        )

        viewModel.lookupWord("word")
        advanceUntilIdle()

        assertEquals(emptyList(), online.lookups)
    }

}

private class RecordingOnlineDictionary : OnlineDictionary {
    val lookups = mutableListOf<Pair<String, OnlineDictionarySource>>()

    override suspend fun lookup(
        word: String,
        source: OnlineDictionarySource,
        language: String?,
    ): DictionaryEntry? {
        lookups += word to source
        return null
    }
}

private class EmptyDictionaryRepository : DictionaryRepository {
    override val englishPackState = MutableStateFlow<DictionaryPackState>(DictionaryPackState.Installed)
    override val dictionaries = MutableStateFlow<List<DictionaryStatus>>(emptyList())
    override suspend fun lookup(word: String, bookLanguage: String?) = null
    override suspend fun installEnglish(sourceUri: String) = Unit
    override suspend fun installGcide() = Unit
    override suspend fun installOlam() = Unit
    override suspend fun freeDictCatalog(): List<FreeDictOffer> = emptyList()
    override suspend fun installFreeDict(offer: FreeDictOffer) = Unit
    override suspend fun importStarDict(sourceUri: String, wordLanguage: String, meaningLanguage: String) = Unit
    override suspend fun remove(id: String) = Unit
    override fun moveUp(id: String) = Unit
}

private class EmptyVocabularyCardRepository : VocabularyCardRepository {
    override fun observeAll(): Flow<List<VocabularyCard>> = emptyFlow()
    override suspend fun save(word: String, definition: String, sentence: String?, bookId: Long?, bookTitle: String?) = false
    override suspend fun getForReview(limit: Int) = emptyList<VocabularyCard>()
    override suspend fun review(id: Long, grade: ReviewGrade) = Unit
    override suspend fun markKnown(id: Long) = Unit
    override fun observeDueCount(now: Long): Flow<Int> = flowOf(0)
    override suspend fun findByWord(word: String): VocabularyCard? = null
    override fun observeKnownWords(): Flow<List<String>> = flowOf(emptyList())
    override suspend fun delete(id: Long) = Unit
}

private class EmptyWordLookupStatRepository : WordLookupStatRepository {
    override fun observeTop(limit: Int): Flow<List<com.kt.caesuravo.core.database.model.WordLookupStat>> = flowOf(emptyList())
    override fun observeRecent(limit: Int): Flow<List<com.kt.caesuravo.core.database.model.WordLookupStat>> = flowOf(emptyList())
    override fun observeAllAggregated(limit: Int): Flow<List<com.kt.caesuravo.core.database.model.WordLookupStat>> = flowOf(emptyList())
    override suspend fun recordLookup(word: String, writerOrigin: String) = Unit
    override suspend fun removeWord(word: String) = Unit
}

private class EmptySettingsRepository : SettingsRepository {
    override val snapshot: Flow<SettingsSnapshot> = flowOf(SettingsSnapshot())
    override fun <T : Any> observe(setting: Setting<T>): Flow<T> = error("unused")
    override suspend fun <T : Any> update(setting: Setting<T>, value: T) = Unit
    override suspend fun updateReaderImportedFonts(fonts: List<ImportedFont>) = Unit
    override suspend fun updateReaderCustomFontId(fontId: String?) = Unit
    override suspend fun updateOnboardingCompleted(completed: Boolean) = Unit
    override val recentSearches: Flow<List<String>> = flowOf(emptyList())
    override suspend fun updateRecentSearches(transform: (List<String>) -> List<String>) = Unit
    override val recentGutenbergSearches: Flow<List<String>> = flowOf(emptyList())
    override val recentGutenbergBooks: Flow<List<GutenbergRecentBook>> = flowOf(emptyList())
    override val preferredGutenbergEdition: Flow<String> = flowOf("")
    override suspend fun recordGutenbergSearch(query: String) = Unit
    override suspend fun recordGutenbergBook(book: GutenbergRecentBook) = Unit
    override suspend fun updatePreferredGutenbergEdition(edition: String) = Unit
    override suspend fun clearGutenbergHistory() = Unit
    override suspend fun reset(setting: Setting<out Any>) = Unit
    override suspend fun resetAll() = Unit
    override suspend fun exportToMap(includeNonExportable: Boolean): Map<String, String> = emptyMap()
    override suspend fun importFromMap(values: Map<String, String>) = Unit
}
