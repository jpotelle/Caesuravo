package com.kt.caesuravo.feature.settings.backup

import com.kt.caesuravo.core.resources.failUnless
import com.kt.caesuravo.core.resources.uiText
import com.kt.caesuravo.core.resources.LocalizedException
import com.kt.caesuravo.core.resources.UiText
import com.kt.caesuravo.core.resources.R
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.room.RoomDatabase
import com.kt.caesuravo.core.database.supportsDatabase
import com.kt.caesuravo.core.database.CaesuravoDatabase
import com.kt.caesuravo.core.database.model.BookFormat
import java.io.File

/** Validates the staged copy and rejects incompatible schemas before live data is closed or moved. */
internal fun validateStagedBackup(
    context: Context,
    stagingDir: File,
    declaredVersion: Int,
    libraryDir: File = stagingDir,
    archiveFiles: Set<String>? = null,
) {
    val stagedDb = File(stagingDir, "database/caesuravo.db")
    SQLiteDatabase.openDatabase(stagedDb.path, null, SQLiteDatabase.OPEN_READWRITE).use { db ->
        failUnless(
            supportsDatabase(db.version) && db.version == declaredVersion,
            R.string.settings_error_backup_database_version_does_not_match,
        )
        db.rawQuery("PRAGMA integrity_check", null).use { cursor ->
            failUnless(
                cursor.moveToFirst() && cursor.getString(0) == "ok" && !cursor.moveToNext(),
                R.string.settings_error_backup_database_damaged,
            )
        }
        // Force Room to inspect the actual schema, even if an invalid database contains
        // a copied identity hash.
        db.execSQL("DROP TABLE IF EXISTS room_master_table")
    }

    val validationDb = Room.databaseBuilder(context, CaesuravoDatabase::class.java, stagedDb.absolutePath)
        .setJournalMode(RoomDatabase.JournalMode.TRUNCATE)
        .build()
    try {
        val db = validationDb.openHelper.writableDatabase
        db.query("PRAGMA foreign_key_check").use { cursor ->
            failUnless(!cursor.moveToFirst(), R.string.settings_error_backup_database_contains_broken_references)
        }
        db.query(RequiredFilesQuery).use { cursor ->
            validateLibraryFiles(cursor) { path, directory ->
                if (archiveFiles != null) path in archiveFiles else {
                    val root = File(libraryDir, directory).canonicalFile
                    val file = File(libraryDir, path).canonicalFile
                    file.path.startsWith(root.path + File.separator) && file.isFile && file.length() > 0L
                }
            }
        }
    } finally {
        // TRUNCATE and close leave the migrated database self-contained for the final rename.
        validationDb.close()
    }
}

private const val RequiredFilesQuery =
    "SELECT filePath, coverPath, format, fileAvailability FROM books WHERE isDeleted = 0"

/** Reject incomplete plans before opening the destination or rotating any known-good copy. */
internal fun validatePlannedLibrary(snapshot: File, nonEmptyEntries: Set<String>) {
    SQLiteDatabase.openDatabase(snapshot.path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
        db.rawQuery(RequiredFilesQuery, null).use { cursor ->
            validateLibraryFiles(cursor) { path, _ -> path in nonEmptyEntries }
        }
    }
}

private fun validateLibraryFiles(cursor: Cursor, exists: (String, String) -> Boolean) {
    fun checkFile(path: String, directory: String) {
        failUnless(
            path.startsWith("$directory/") && path.split('/').none { it == ".." || it == "." || it.isEmpty() } &&
                exists(path, directory),
            R.string.settings_error_backup_missing_file, directory, path,
        )
    }
    while (cursor.moveToNext()) {
        val format = BookFormat.valueOf(cursor.getString(2))
        if (!format.isOffline && cursor.getString(3) == "LOCAL") checkFile(cursor.getString(0), "books")
        if (!cursor.isNull(1)) checkFile(cursor.getString(1), "covers")
    }
}
