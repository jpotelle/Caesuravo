package com.kt.caesuravo.core.database.repository

import androidx.room.withTransaction
import com.kt.caesuravo.core.database.CaesuravoDatabase
import com.kt.caesuravo.core.database.dao.BookDao
import com.kt.caesuravo.core.database.dao.ShelfDao
import com.kt.caesuravo.core.database.dao.TombstoneDao
import com.kt.caesuravo.core.database.entity.BookShelfCrossRefEntity
import com.kt.caesuravo.core.database.entity.ShelfEntity
import com.kt.caesuravo.core.database.entity.TombstoneEntity
import com.kt.caesuravo.core.database.model.Book
import com.kt.caesuravo.core.database.model.Shelf
import javax.inject.Inject
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

class ShelfRepositoryImpl @Inject constructor(
    private val database: CaesuravoDatabase,
    private val shelfDao: ShelfDao,
    private val bookDao: BookDao,
    private val tombstoneDao: TombstoneDao,
) : ShelfRepository {

    override fun observeAll(): Flow<List<Shelf>> =
        shelfDao.observeAll().map { entities -> entities.map { it.toDomain() } }

    override suspend fun create(name: String): Shelf {
        val now = System.currentTimeMillis()
        val entity = ShelfEntity(name = name, createdAt = now, updatedAt = now)
        val id = shelfDao.insert(entity)
        return entity.copy(id = id).toDomain()
    }

    override suspend fun delete(id: Long) {
        database.withTransaction {
            shelfDao.getById(id)?.let { shelf ->
                tombstoneDao.upsert(TombstoneEntity(syncId = shelf.syncId, entityType = TombstoneEntityType.SHELF.value, deletedAt = System.currentTimeMillis()))
            }
            shelfDao.delete(id)
        }
    }

    override fun observeBooksForShelf(shelfId: Long): Flow<List<Book>> =
        shelfDao.observeBooksForShelf(shelfId).map { entities -> entities.map { it.toDomain() } }

    override fun observeShelvesForBook(bookId: Long): Flow<List<Shelf>> =
        shelfDao.observeShelvesForBook(bookId).map { entities -> entities.map { it.toDomain() } }

    override fun observeShelfBookCounts(): Flow<Map<Long, Int>> =
        shelfDao.observeShelfBookCounts().map { counts -> counts.associate { it.shelfId to it.count } }

    override suspend fun addBookToShelf(bookId: Long, shelfId: Long) {
        database.withTransaction {
            val book = bookDao.getById(bookId)
            val shelf = shelfDao.getById(shelfId)
            if (book == null || book.isDeleted || shelf == null) return@withTransaction
            if (book != null && shelf != null) {
                tombstoneDao.deleteBySyncId(shelfMembershipTombstoneSyncId(book.syncId, shelf.syncId))
            }
            shelfDao.addBookToShelf(BookShelfCrossRefEntity(bookId = bookId, shelfId = shelfId, createdAt = System.currentTimeMillis()))
        }
    }

    override suspend fun removeBookFromShelf(bookId: Long, shelfId: Long) {
        database.withTransaction {
            val book = bookDao.getById(bookId)
            val shelf = shelfDao.getById(shelfId)
            if (book != null && shelf != null) {
                tombstoneDao.upsert(
                    TombstoneEntity(
                        syncId = shelfMembershipTombstoneSyncId(book.syncId, shelf.syncId),
                        entityType = TombstoneEntityType.SHELF_MEMBERSHIP.value,
                        deletedAt = System.currentTimeMillis(),
                    ),
                )
            }
            shelfDao.removeBookFromShelf(bookId, shelfId)
        }
    }


}

private fun ShelfEntity.toDomain(): Shelf = Shelf(id = id, name = name, createdAt = createdAt, updatedAt = updatedAt)
