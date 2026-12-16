package com.kt.caesuravo.core.database.entity

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Upsert

/** An absent row means follow global preferences. Keep device-specific voices out of book sync. */
@Entity(
    tableName = "book_listening_settings",
    foreignKeys = [ForeignKey(
        entity = BookEntity::class, parentColumns = ["id"], childColumns = ["bookId"],
        onDelete = ForeignKey.CASCADE,
    )],
)
data class BookListeningSettings(
    @PrimaryKey val bookId: Long,
    val engine: String,
    val voice: String,
    val rate: Float,
    val pitch: Float,
    val segment: String,
    val sentences: Int,
    val paragraphs: Int,
    val durationSeconds: Int,
)

@Dao
interface BookListeningDao {
    @Query("SELECT * FROM book_listening_settings WHERE bookId = :id")
    suspend fun get(id: Long): BookListeningSettings?

    @Upsert
    suspend fun save(settings: BookListeningSettings)

    @Query("DELETE FROM book_listening_settings WHERE bookId = :id")
    suspend fun reset(id: Long)
}
