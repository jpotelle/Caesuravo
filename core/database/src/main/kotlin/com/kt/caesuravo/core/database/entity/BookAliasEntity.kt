package com.kt.caesuravo.core.database.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/** Legacy Room schema retained for on-device database compatibility; current code does not use it. */
@Entity(
    tableName = "book_aliases",
    indices = [Index(value = ["fileHash"], unique = true)],
)
data class BookAliasEntity(
    @PrimaryKey val syncId: String,
    val fileHash: String,
    val createdAt: Long,
)
