package com.kt.caesuravo.core.database.repository

import androidx.room.withTransaction
import com.kt.caesuravo.core.database.CaesuravoDatabase
import com.kt.caesuravo.core.database.dao.TombstoneDao
import com.kt.caesuravo.core.database.dao.VocabularyCardDao
import com.kt.caesuravo.core.database.entity.TombstoneEntity
import com.kt.caesuravo.core.database.entity.VocabularyCardEntity
import com.kt.caesuravo.core.database.model.VocabularyCard
import javax.inject.Inject
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

class VocabularyCardRepositoryImpl @Inject constructor(
    private val database: CaesuravoDatabase,
    private val vocabularyCardDao: VocabularyCardDao,
    private val tombstoneDao: TombstoneDao,
) : VocabularyCardRepository {

    override fun observeAll(): Flow<List<VocabularyCard>> =
        vocabularyCardDao.observeAll().map { entities -> entities.map { it.toDomain() } }

    override suspend fun save(word: String, definition: String, sentence: String?, bookId: Long?, bookTitle: String?): Boolean =
        database.withTransaction {
            if (vocabularyCardDao.findByWord(word) != null) return@withTransaction false
            vocabularyCardDao.insert(
                VocabularyCardEntity(
                    word = word,
                    definition = definition,
                    sentence = sentence,
                    bookId = bookId,
                    bookTitle = bookTitle,
                    createdAt = System.currentTimeMillis(),
                    lastReviewedAt = null,
                    known = false,
                ),
            )
            true
        }

    override suspend fun getForReview(limit: Int): List<VocabularyCard> =
        vocabularyCardDao.getForReview(System.currentTimeMillis(), limit).map { it.toDomain() }

    override suspend fun review(id: Long, grade: ReviewGrade) {
        val card = vocabularyCardDao.getById(id) ?: return
        val now = System.currentTimeMillis()
        val next = VocabularySchedule.next(card.repetitions, card.intervalDays, card.easeFactor, grade, now)
        vocabularyCardDao.updateSchedule(
            id = id,
            reviewedAt = now,
            known = next.known,
            dueAt = next.dueAt,
            intervalDays = next.intervalDays,
            easeFactor = next.easeFactor,
            repetitions = next.repetitions,
        )
    }

    override suspend fun markKnown(id: Long) {
        vocabularyCardDao.markKnown(id, System.currentTimeMillis())
    }

    override fun observeDueCount(now: Long): Flow<Int> = vocabularyCardDao.observeDueCount(now)

    override suspend fun findByWord(word: String): VocabularyCard? = vocabularyCardDao.findByWord(word)?.toDomain()

    override fun observeKnownWords(): Flow<List<String>> = vocabularyCardDao.observeKnownWords()

    override suspend fun delete(id: Long) {
        database.withTransaction {
            vocabularyCardDao.getById(id)?.let { card ->
                tombstoneDao.upsert(TombstoneEntity(syncId = card.syncId, entityType = TombstoneEntityType.VOCABULARY_CARD.value, deletedAt = System.currentTimeMillis()))
            }
            vocabularyCardDao.delete(id)
        }
    }


}

private fun VocabularyCardEntity.toDomain(): VocabularyCard = VocabularyCard(
    id = id,
    word = word,
    definition = definition,
    sentence = sentence,
    bookId = bookId,
    bookTitle = bookTitle,
    createdAt = createdAt,
    lastReviewedAt = lastReviewedAt,
    known = known,
    dueAt = dueAt,
    intervalDays = intervalDays,
    easeFactor = easeFactor,
    repetitions = repetitions,
)
