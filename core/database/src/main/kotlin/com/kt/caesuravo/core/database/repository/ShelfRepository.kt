package com.kt.caesuravo.core.database.repository

import com.kt.caesuravo.core.database.model.Book
import com.kt.caesuravo.core.database.model.Shelf
import kotlinx.coroutines.flow.Flow

interface ShelfRepository {
    fun observeAll(): Flow<List<Shelf>>

    suspend fun create(name: String): Shelf

    suspend fun delete(id: Long)

    fun observeBooksForShelf(shelfId: Long): Flow<List<Book>>

    fun observeShelvesForBook(bookId: Long): Flow<List<Shelf>>

    /** How many books each shelf holds, by shelf id; a shelf without books is missing from the map. */
    fun observeShelfBookCounts(): Flow<Map<Long, Int>>

    suspend fun addBookToShelf(bookId: Long, shelfId: Long)

    suspend fun removeBookFromShelf(bookId: Long, shelfId: Long)



}
