package com.kt.caesuravo.feature.library

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.execSQL

internal fun SQLiteConnection.createFullSyncTrackedTables() {
    execSQL(
        """
        CREATE TABLE `books` (
            `id` INTEGER PRIMARY KEY NOT NULL,
            `syncId` TEXT, `title` TEXT, `author` TEXT, `series` TEXT, `seriesNumber` TEXT,
            `description` TEXT, `tagsCsv` TEXT, `coverPath` TEXT, `filePath` TEXT,
            `fileAvailability` TEXT, `format` TEXT, `fileHash` TEXT, `fileAssetId` TEXT,
            `fileAssetSha256` TEXT, `fileAssetSizeBytes` INTEGER, `fileAssetUploadedAt` INTEGER,
            `coverAssetId` TEXT, `coverAssetSha256` TEXT, `coverAssetSizeBytes` INTEGER,
            `coverAssetUploadedAt` INTEGER, `rating` INTEGER, `groupId` TEXT, `wordCount` INTEGER,
            `pageEstimate` INTEGER, `createdAt` INTEGER, `customFontSizePercent` INTEGER,
            `customLineHeight` REAL, `customFontFamily` TEXT, `customSideMarginPercent` INTEGER,
            `goodreadsUrl` TEXT, `goodreadsRating` REAL, `goodreadsRatingsCount` INTEGER,
            `originalPublicationYear` INTEGER, `customCoverPath` TEXT, `goodreadsCoverPath` TEXT,
            `physicalOwnership` TEXT, `borrowReturnAt` INTEGER, `gutenbergId` INTEGER,
            `lastLocator` TEXT, `readingPercent` REAL, `updatedAt` INTEGER, `lastReadAt` INTEGER,
            `startedReadingAt` INTEGER, `finishedReadingAt` INTEGER, `totalReadingSeconds` INTEGER,
            `readNextAddedAt` INTEGER, `readNextUpdatedAt` INTEGER, `deletionUpdatedAt` INTEGER,
            `isDeleted` INTEGER
        )
        """.trimIndent(),
    )
    execSQL(
        "CREATE TABLE `annotations` " +
            "(`id` INTEGER PRIMARY KEY NOT NULL, `colorKey` TEXT NOT NULL DEFAULT 'yellow')",
    )
    execSQL("CREATE TABLE `shelves` (`id` INTEGER PRIMARY KEY NOT NULL)")
    execSQL("CREATE TABLE `book_shelf_cross_ref` (`id` INTEGER PRIMARY KEY NOT NULL)")
    execSQL("CREATE TABLE `vocabulary_cards` (`id` INTEGER PRIMARY KEY NOT NULL)")
}
