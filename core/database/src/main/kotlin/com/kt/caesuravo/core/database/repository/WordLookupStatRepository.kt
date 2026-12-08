package com.kt.caesuravo.core.database.repository

import com.kt.caesuravo.core.database.entity.LegacyWriterOrigin
import com.kt.caesuravo.core.database.model.WordLookupStat
import kotlinx.coroutines.flow.Flow

interface WordLookupStatRepository {
    fun observeTop(limit: Int): Flow<List<WordLookupStat>>
    fun observeRecent(limit: Int): Flow<List<WordLookupStat>>
    fun observeAllAggregated(limit: Int): Flow<List<WordLookupStat>>
    suspend fun recordLookup(word: String, writerOrigin: String = LegacyWriterOrigin)

    /** Removes [word] from Learn words. */
    suspend fun removeWord(word: String)

}
