package com.kt.caesuravo.core.database.repository

import androidx.room.withTransaction
import com.kt.caesuravo.core.database.CaesuravoDatabase
import com.kt.caesuravo.core.database.dao.TombstoneDao
import com.kt.caesuravo.core.database.dao.WordLookupStatDao
import com.kt.caesuravo.core.database.entity.TombstoneEntity
import com.kt.caesuravo.core.database.entity.LegacyWriterOrigin
import com.kt.caesuravo.core.database.entity.WordLookupStatEntity
import com.kt.caesuravo.core.database.model.WordLookupStat
import javax.inject.Inject
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

class WordLookupStatRepositoryImpl @Inject constructor(
    private val dao: WordLookupStatDao,
    private val database: CaesuravoDatabase,
    private val tombstoneDao: TombstoneDao,
) : WordLookupStatRepository {

    override fun observeTop(limit: Int): Flow<List<WordLookupStat>> =
        dao.observeTop(limit).map { entities -> entities.map { it.toDomain() } }

    override fun observeRecent(limit: Int): Flow<List<WordLookupStat>> =
        dao.observeRecent(limit).map { entities -> entities.map { it.toDomain() } }

    override fun observeAllAggregated(limit: Int): Flow<List<WordLookupStat>> = observeTop(limit)

    override suspend fun recordLookup(word: String, writerOrigin: String) {
        val normalizedWord = word.normalizedLookupWord() ?: return
        val normalizedWriterOrigin = writerOrigin.normalizedWriterOrigin()
        val now = System.currentTimeMillis()
        if (dao.insertIfAbsent(WordLookupStatEntity(normalizedWord, 1, now, normalizedWriterOrigin)) == -1L) {
            dao.incrementLookup(normalizedWord, normalizedWriterOrigin, now)
        }
    }

    override suspend fun removeWord(word: String) {
        val normalizedWord = word.normalizedLookupWord() ?: return
        val now = System.currentTimeMillis()
        database.withTransaction {
            dao.deleteWord(normalizedWord, now)
            tombstoneDao.upsert(
                TombstoneEntity(syncId = wordLookupTombstoneId(normalizedWord), entityType = TombstoneEntityType.WORD_LOOKUP.value, deletedAt = now),
            )
        }
    }


}

private fun WordLookupStatEntity.toDomain(): WordLookupStat = WordLookupStat(
    word = word,
    count = count,
    lastLookedUpAt = lastLookedUpAt,
)

private fun String.normalizedLookupWord(): String? = trim()
    .lowercase()
    .takeIf { it.isNotEmpty() && it.length <= MaxLookupWordChars }

private fun String.normalizedWriterOrigin(): String = trim()
    .ifBlank { LegacyWriterOrigin }
    .take(MaxWriterOriginChars)

private const val MaxLookupWordChars = 120
private const val MaxWriterOriginChars = 120
