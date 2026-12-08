package com.kt.caesuravo.core.database.repository

/** What a permanent deletion removed, for the caller to finish off (local files) and report. */
data class PurgedBook(
    val syncId: String,
    val title: String,
    /** The book file and cover files, root-relative. Still on disk until the caller deletes them. */
    val localFilePaths: List<String>,
)
