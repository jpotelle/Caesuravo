package com.kt.caesuravo.core.database.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/** Legacy Room schema retained for on-device database compatibility; current code does not use it. */
@Entity(
    tableName = "tombstones",
    indices = [Index(value = ["entityType"]), Index(value = ["deletedAt"])],
)
data class TombstoneEntity(
    @PrimaryKey val syncId: String,
    val entityType: String,
    val deletedAt: Long,
)
