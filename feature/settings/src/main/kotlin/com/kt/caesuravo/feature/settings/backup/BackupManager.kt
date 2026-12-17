package com.kt.caesuravo.feature.settings.backup

import com.kt.caesuravo.core.resources.failUnless
import com.kt.caesuravo.core.resources.uiText
import com.kt.caesuravo.core.resources.LocalizedException
import com.kt.caesuravo.core.resources.UiText
import com.kt.caesuravo.core.resources.R
import android.content.Context
import java.io.InputStream
import java.security.DigestOutputStream
import java.security.MessageDigest
import android.content.Intent
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import com.kt.caesuravo.core.common.DispatcherProvider
import com.kt.caesuravo.core.common.runCatchingCancellable
import com.kt.caesuravo.core.database.DATABASE_VERSION
import com.kt.caesuravo.core.database.FIRST_RELEASE_SCHEMA
import com.kt.caesuravo.core.database.CaesuravoDatabase
import com.kt.caesuravo.core.datastore.settings.SettingsRepository
import com.kt.caesuravo.core.datastore.settings.SettingsRegistry
import com.kt.caesuravo.core.filesystem.StorageRoots
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * Everything that makes a backup restorable on a fresh install: the database (books,
 * annotations, word-lookup stats), settings, book/cover files, imported fonts, pronunciation corrections and bedtime reminders - as one zip,
 * so restoring is "pick the file" with no server, account, or network involved (the product specification §4.9).
 *
 * Restore is stash-then-commit: every live path it's about to overwrite is first moved aside
 * (same-directory rename, so it's cheap and atomic on any filesystem) rather than deleted, and
 * only discarded once every step has succeeded. Anything that throws after the database is
 * closed rolls the stashed files back before restarting - a failed restore should never be
 * worse than not restoring.
 */
@Singleton
class BackupManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val database: CaesuravoDatabase,
    private val settingsRepository: SettingsRepository,
    private val storageRoots: StorageRoots,
    private val dispatchers: DispatcherProvider,
) {
    private val operationMutex = Mutex()

    suspend fun createBackup(destination: Uri, verify: Boolean = false): BackupOutcome = withContext(dispatchers.io) {
        operationMutex.withLock {
            var openedDestination = false
            var databaseSnapshot: File? = null
            try {
                val liveDatabase = database.openHelper.writableDatabase
                failUnless(
                    context.getDatabasePath(DatabaseFileName).isFile,
                    R.string.settings_error_could_not_find_app_database,
                )
                val snapshot = File.createTempFile("caesuravo-backup-", ".db", context.cacheDir)
                databaseSnapshot = snapshot
                createDatabaseBackupSnapshot(liveDatabase, snapshot)
                // Check restore limits before opening (and potentially truncating) the destination.
                val plan = planBackup(snapshot)
                val output = context.contentResolver.openOutputStream(destination)
                    ?: return@withContext BackupOutcome.Failed(UiText.Res(R.string.settings_error_could_not_open_selected_location))
                openedDestination = true
                val digest = if (verify) MessageDigest.getInstance("SHA-256") else null
                val sink = if (digest != null) DigestOutputStream(output, digest) else output
                ZipOutputStream(BufferedOutputStream(sink, TransferBufferSize)).use { zip ->
                    for ((name, bytes) in plan.metadata) {
                        zip.putNextEntry(ZipEntry(name))
                        zip.write(bytes)
                        zip.closeEntry()
                    }
                    val buffer = ByteArray(TransferBufferSize)
                    for (entry in plan.files) writeFile(zip, entry, buffer)
                }
                // Read the provider's closed file, including the ZIP directory, before rotation.
                if (digest != null) {
                    val verified = context.contentResolver.openInputStream(destination)?.use {
                        matchesBackupDigest(it, digest.digest())
                    }
                    failUnless(verified == true, R.string.backup_verification_failed)
                }
                BackupOutcome.Success
            } catch (cancellation: CancellationException) {
                if (openedDestination) runCatching { context.contentResolver.delete(destination, null, null) }
                throw cancellation
            } catch (throwable: Throwable) {
                if (openedDestination) runCatchingCancellable { context.contentResolver.delete(destination, null, null) }
                BackupOutcome.Failed(throwable.uiText(R.string.settings_error_backup_failed))
            } finally {
                databaseSnapshot?.delete()
            }
        }
    }

    /** Stream the archive once, staging only the database for integrity checks and counts. */
    suspend fun inspectBackup(source: Uri): InspectOutcome = withContext(dispatchers.io) {
        operationMutex.withLock {
            val preview = File(context.cacheDir, "backup-inspection")
            val tempDb = File(preview, "database/$DatabaseFileName")
            try {
                failUnless(preview.deleteRecursively() && tempDb.parentFile!!.mkdirs(),
                    R.string.settings_error_could_not_read_backup)
                val nonEmptyEntries = HashSet<String>()
                var manifest: BackupManifest? = null
                var settingsCount = 0
                var fileBookCount = 0
                var sawDatabase = false
                var readerCustomizations: ReaderCustomizationsBackup? = null
                var totalBytes = 0L
                val seenEntries = HashSet<String>()
                val input = context.contentResolver.openInputStream(source)
                    ?: return@withContext InspectOutcome.Failed(UiText.Res(R.string.settings_error_could_not_open_selected_file))
                ZipInputStream(BufferedInputStream(input, TransferBufferSize)).use { zip ->
                    val buffer = ByteArray(TransferBufferSize)
                    var entryCount = 0
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val entry = zip.nextEntry ?: break
                        failUnless(
                            ++entryCount <= MaxBackupEntries,
                            R.string.settings_error_backup_archive_contains_too_many_entries,
                        )
                        validateEntryName(entry.name, seenEntries)
                        if (!entry.isDirectory) {
                            suspend fun metadata(): String {
                                val text = readBounded(zip, MaxMetadataBytes)
                                totalBytes = checkedBackupSize(totalBytes, text.toByteArray().size.toLong())
                                return text
                            }
                            when (entry.name) {
                                "manifest.json" -> manifest = parseManifestJson(metadata())
                                "settings.json" -> settingsCount = JSONObject(metadata()).length()
                                ReaderCustomizationsEntry -> readerCustomizations = ReaderCustomizationsBackup.parse(metadata())
                                "database/$DatabaseFileName" -> {
                                    sawDatabase = true
                                    tempDb.parentFile?.mkdirs()
                                    FileOutputStream(tempDb).use { output -> totalBytes = consumeEntry(zip, buffer, totalBytes, output) }
                                }
                                else -> {
                                    if (entry.name.startsWith("books/")) fileBookCount++
                                    val before = totalBytes
                                    totalBytes = consumeEntry(zip, buffer, totalBytes)
                                    if (totalBytes > before) nonEmptyEntries += entry.name
                                }
                            }
                        }
                        zip.closeEntry()
                    }
                }
                val finalManifest = manifest
                    ?: return@withContext InspectOutcome.Failed(UiText.Res(R.string.settings_error_not_a_caesuravo_backup))
                if (!sawDatabase) {
                    return@withContext InspectOutcome.Failed(UiText.Res(R.string.settings_error_backup_has_no_database))
                }
                failUnless(finalManifest.backupFormatVersion == CurrentBackupFormatVersion && readerCustomizations != null,
                    R.string.settings_error_backup_missing_file, "", ReaderCustomizationsEntry)
                if (finalManifest.databaseVersion in FIRST_RELEASE_SCHEMA..DATABASE_VERSION) {
                    // Validate the private database copy with the restore path. The large books stay in the ZIP.
                    readerCustomizations?.validateFontFiles { "fonts/$it" in nonEmptyEntries }
                    validateStagedBackup(context, preview, finalManifest.databaseVersion, archiveFiles = nonEmptyEntries)
                }
                val (bookCount, annotationCount) = countRows(tempDb, fileBookCount)
                InspectOutcome.Success(
                    BackupInspection(
                        manifest = finalManifest,
                        bookCount = bookCount,
                        annotationCount = annotationCount,
                        settingsCount = settingsCount,
                        availableBytes = storageRoots.rootDir.usableSpace,
                        totalBytes = totalBytes,
                        isNewerFormat = finalManifest.backupFormatVersion != CurrentBackupFormatVersion,
                        isNewerDatabase = finalManifest.databaseVersion > DATABASE_VERSION,
                        importedFontCount = readerCustomizations?.fonts?.size,
                        pronunciationBookCount = readerCustomizations?.pronunciations?.size ?: 0,
                    ),
                )
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (throwable: Throwable) {
                InspectOutcome.Failed(throwable.uiText(R.string.settings_error_could_not_read_backup))
            } finally {
                preview.deleteRecursively()
            }
        }
    }

    private fun countRows(dbFile: File, fallbackBookCount: Int): Pair<Int, Int> {
        if (!dbFile.isFile) return fallbackBookCount to 0
        return SQLiteDatabase.openDatabase(dbFile.path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
            db.rawQuery("PRAGMA quick_check", null).use { cursor ->
                failUnless(
                    cursor.moveToFirst() && cursor.getString(0) == "ok" && !cursor.moveToNext(),
                    R.string.settings_error_backup_database_damaged,
                )
            }
            val books = countTable(db, "SELECT COUNT(*) FROM books WHERE isDeleted = 0") ?: fallbackBookCount
            val annotations = countTable(db, "SELECT COUNT(*) FROM annotations") ?: 0
            books to annotations
        }
    }

    private fun countTable(db: SQLiteDatabase, query: String): Int? = runCatching {
        db.rawQuery(query, null).use { cursor -> if (cursor.moveToFirst()) cursor.getInt(0) else null }
    }.getOrNull()

    private suspend fun readBounded(zip: ZipInputStream, limit: Int): String {
        val output = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (true) {
            currentCoroutineContext().ensureActive()
            val count = zip.read(buffer)
            if (count < 0) break
            output.write(buffer, 0, count)
            failUnless(output.size() <= limit, R.string.settings_error_backup_metadata_unexpectedly_large)
        }
        return output.toString("UTF-8")
    }

    private suspend fun consumeEntry(zip: ZipInputStream, buffer: ByteArray, initialBytes: Long, output: OutputStream? = null): Long {
        var total = initialBytes
        while (true) {
            currentCoroutineContext().ensureActive()
            val count = zip.read(buffer)
            if (count < 0) break
            failUnless(total <= MaxRestoreTotalBytes - count, R.string.settings_error_backup_unexpectedly_large)
            total += count
            output?.write(buffer, 0, count)
        }
        return total
    }

    suspend fun restoreBackup(source: Uri): RestoreOutcome = restoreBackup(source, ::restartApp)

    // Tests can exercise the complete file swap without terminating the test VM.
    internal suspend fun restoreBackup(source: Uri, restart: () -> Unit): RestoreOutcome = withContext(dispatchers.io) {
        operationMutex.withLock {
            val stagingDir = File(context.noBackupFilesDir, "restore-staging")
            // Stage large assets beside their final paths. Internal cache and external
            // app files can be on different volumes, so crossing them at commit would copy.
            val incoming = File(storageRoots.rootDir, ".restore-incoming")
            try {
                for (directory in listOf(stagingDir, incoming)) {
                    failUnless(directory.deleteRecursively() && directory.mkdirs(), R.string.settings_error_restore_failed)
                }
                val input = context.contentResolver.openInputStream(source)
                    ?: return@withContext RestoreOutcome.Failed(UiText.Res(R.string.settings_error_could_not_open_selected_file))
                ZipInputStream(BufferedInputStream(input, TransferBufferSize)).use { zip -> extractAll(zip, stagingDir, incoming) }

                val manifest = readManifest(File(stagingDir, "manifest.json"))
                    ?: return@withContext RestoreOutcome.Failed(UiText.Res(R.string.settings_error_not_a_caesuravo_backup))
                if (manifest.backupFormatVersion != CurrentBackupFormatVersion) {
                    return@withContext RestoreOutcome.Incompatible(UiText.Res(R.string.settings_error_backup_format_too_new))
                }
                if (manifest.databaseVersion > DATABASE_VERSION) {
                    return@withContext RestoreOutcome.Incompatible(UiText.Res(R.string.settings_error_backup_data_too_new))
                }
                if (manifest.databaseVersion < FIRST_RELEASE_SCHEMA) {
                    return@withContext RestoreOutcome.Incompatible(UiText.Res(R.string.settings_error_backup_database_version_does_not_match))
                }

                val stagedDb = File(stagingDir, "database/$DatabaseFileName")
                if (!stagedDb.isFile) {
                    return@withContext RestoreOutcome.Failed(UiText.Res(R.string.settings_error_backup_has_no_database_unchanged))
                }

                val settingsFile = File(stagingDir, "settings.json")
                val restoredSettings = if (settingsFile.isFile) readSettingsMap(settingsFile) else emptyMap()
                // Restoring a pre-shortcut backup must not silently take over the volume buttons.
                val settingsMap = mapOf(SettingsRegistry.BedtimeVolumeKeys.key to "false") + restoredSettings
                val customizationsFile = File(stagingDir, ReaderCustomizationsEntry)
                failUnless(manifest.backupFormatVersion == CurrentBackupFormatVersion && customizationsFile.isFile,
                    R.string.settings_error_backup_missing_file, "", ReaderCustomizationsEntry)
                val customizations = ReaderCustomizationsBackup.parse(customizationsFile.readText())
                customizations.validateFonts(File(incoming, "fonts"))
                val originalCustomizations = ReaderCustomizationsBackup.capture(context, settingsRepository)

                validateStagedBackup(context, stagingDir, manifest.databaseVersion, incoming)
                val originalSettings = settingsRepository.exportToMap()

                // Point of no return: once the live database is closed the process can no
                // longer serve requests, so every path from here ends in a restart.
                val dbFile = context.getDatabasePath(DatabaseFileName)
                val dbWal = File(dbFile.path + "-wal")
                val dbShm = File(dbFile.path + "-shm")
                val stashed = listOf(dbFile, dbWal, dbShm, storageRoots.booksDir, storageRoots.coversDir, storageRoots.fontsDir)

                val moved = mutableListOf<File>()
                database.close()
                try {
                    for (file in stashed) {
                        stashAside(file)
                        moved += file
                    }
                    dbFile.parentFile?.mkdirs()
                    failUnless(stagedDb.renameTo(dbFile), R.string.settings_error_restore_failed)
                    for (directory in listOf("books", "covers", "fonts")) {
                        val staged = File(incoming, directory)
                        if (staged.isDirectory) {
                            failUnless(staged.renameTo(storageRoots.resolve(directory)), R.string.settings_error_restore_failed)
                        }
                    }
                    customizations.restore(context, settingsRepository)
                    settingsRepository.importFromMap(settingsMap)
                } catch (failure: Throwable) {
                    return@withContext withContext(NonCancellable) {
                        var recovered = true
                        for (file in moved.asReversed()) {
                            if (runCatching { unstash(file) }.isFailure) recovered = false
                        }
                        if (runCatching { originalCustomizations.restore(context, settingsRepository) }.isFailure) recovered = false
                        if (runCatching { settingsRepository.importFromMap(originalSettings) }.isFailure) recovered = false
                        incoming.deleteRecursively()
                        stagingDir.deleteRecursively()
                        restart()
                        RestoreOutcome.Failed(if (recovered) UiText.Res(
                            R.string.settings_error_restore_rolled_back,
                            failure.uiText(R.string.settings_error_restore_failed),
                        ) else UiText.Res(R.string.backup_recovery_incomplete))
                    }
                }
                // Once committed, a failed cleanup or restart must never roll back
                // from partly discarded stashes.
                moved.forEach { discardStash(it) }
                incoming.deleteRecursively()
                stagingDir.deleteRecursively()
                restart()
                RestoreOutcome.Success
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (throwable: Throwable) {
                RestoreOutcome.Failed(throwable.uiText(R.string.settings_error_restore_failed))
            } finally {
                incoming.deleteRecursively()
                stagingDir.deleteRecursively()
            }
        }
    }

    private fun stashAside(file: File) {
        val backup = file.restoreBackupSibling()
        failUnless(!backup.exists(), R.string.backup_recovery_incomplete)
        if (file.exists()) failUnless(file.renameTo(backup), R.string.settings_error_restore_failed)
    }

    private fun unstash(file: File) {
        val backup = file.restoreBackupSibling()
        failUnless(file.deleteRecursively(), R.string.settings_error_restore_failed)
        if (backup.exists()) failUnless(backup.renameTo(file), R.string.settings_error_restore_failed)
    }

    private fun discardStash(file: File) {
        file.restoreBackupSibling().deleteRecursively()
    }

    private fun File.restoreBackupSibling(): File = File(parentFile, "$name.restore-bak")

    private data class BackupFile(val file: File, val name: String, val bytes: Long)
    private data class BackupPlan(val metadata: Map<String, ByteArray>, val files: List<BackupFile>)

    private suspend fun planBackup(snapshot: File): BackupPlan {
        val manifest = JSONObject().apply {
            put("appVersion", appVersionName())
            put("backupFormatVersion", CurrentBackupFormatVersion)
            put("databaseVersion", DATABASE_VERSION)
            put("createdAt", System.currentTimeMillis())
        }
        val settings = JSONObject()
        settingsRepository.exportToMap().forEach { (key, value) -> settings.put(key, value) }
        val data = ReaderCustomizationsBackup.capture(context, settingsRepository)
        data.validateFonts(storageRoots.fontsDir)
        val metadata = mapOf(
            "manifest.json" to manifest.toString().toByteArray(),
            "settings.json" to settings.toString().toByteArray(),
            ReaderCustomizationsEntry to data.toJson().toByteArray(),
        )
        failUnless(metadata.values.all { it.size <= MaxMetadataBytes },
            R.string.settings_error_backup_metadata_unexpectedly_large)
        val files = mutableListOf<BackupFile>()
        val names = metadata.keys.toMutableSet()
        var total = metadata.values.sumOf { it.size.toLong() }
        val coroutine = currentCoroutineContext()
        fun include(file: File, name: String) {
            coroutine.ensureActive()
            failUnless(names.size < MaxBackupEntries, R.string.settings_error_backup_archive_contains_too_many_entries)
            validateEntryName(name, names)
            val size = file.length()
            total = checkedBackupSize(total, size)
            files += BackupFile(file, name, size)
        }
        fun directory(root: File, prefix: String) {
            if (!root.isDirectory) return
            root.walkTopDown().onFail { _, error -> throw error }.filter { it.isFile }.forEach {
                include(it, "$prefix/${it.relativeTo(root).invariantSeparatorsPath}")
            }
        }
        data.fonts.forEach { include(File(storageRoots.fontsDir, it.fileName), "fonts/${it.fileName}") }
        include(snapshot, "database/$DatabaseFileName")
        directory(storageRoots.booksDir, "books")
        directory(storageRoots.coversDir, "covers")
        validatePlannedLibrary(snapshot, files.asSequence().filter { it.bytes > 0 }.map { it.name }.toHashSet())
        return BackupPlan(metadata, files)
    }

    private suspend fun writeFile(zip: ZipOutputStream, entry: BackupFile, buffer: ByteArray) {
        val (file, entryName, expected) = entry
        var remaining = expected
        // EPUB is already a ZIP container. Stream it once without recompressing hours of audio.
        val epub = file.extension.equals("epub", ignoreCase = true)
        if (epub) zip.setLevel(Deflater.NO_COMPRESSION)
        zip.putNextEntry(ZipEntry(entryName))
        val context = currentCoroutineContext()
        file.inputStream().use { input ->
            while (true) {
                context.ensureActive()
                val read = input.read(buffer)
                if (read < 0) break
                remaining -= read
                failUnless(remaining >= 0, R.string.backup_file_changed)
                zip.write(buffer, 0, read)
            }
        }
        failUnless(remaining == 0L, R.string.backup_file_changed)
        zip.closeEntry()
        if (epub) zip.setLevel(Deflater.DEFAULT_COMPRESSION)
    }

    private suspend fun extractAll(zip: ZipInputStream, stagingDir: File, incoming: File) {
        val coroutine = currentCoroutineContext()
        var entryCount = 0
        var cumulativeBytes = 0L
        val seenEntries = HashSet<String>()
        val buffer = ByteArray(TransferBufferSize)
        while (true) {
            val entry = zip.nextEntry ?: break
            failUnless(
                ++entryCount <= MaxBackupEntries,
                R.string.settings_error_backup_archive_contains_too_many_entries,
            )
            validateEntryName(entry.name, seenEntries)
            if (!entry.isDirectory) {
                val destination = when (entry.name.substringBefore('/')) {
                    "books", "covers", "fonts" -> incoming
                    else -> stagingDir
                }
                val destinationRoot = destination.canonicalPath + File.separator
                val outFile = File(destination, entry.name).canonicalFile
                failUnless(
                    outFile.path.startsWith(destinationRoot),
                    R.string.settings_error_backup_archive_contains_invalid_entry,
                )
                outFile.parentFile?.mkdirs()
                FileOutputStream(outFile).use { output ->
                    var entryBytes = 0L
                    while (true) {
                        coroutine.ensureActive()
                        val count = zip.read(buffer)
                        if (count < 0) break
                        failUnless(
                            cumulativeBytes <= MaxRestoreTotalBytes - count,
                            R.string.settings_error_backup_unexpectedly_large,
                        )
                        cumulativeBytes += count
                        entryBytes += count
                        if (entry.name == "manifest.json" || entry.name == "settings.json" || entry.name == ReaderCustomizationsEntry) {
                            failUnless(
                                entryBytes <= MaxMetadataBytes,
                                R.string.settings_error_backup_metadata_unexpectedly_large,
                            )
                        }
                        output.write(buffer, 0, count)
                    }
                }
            }
            zip.closeEntry()
        }
    }

    private fun readManifest(file: File): BackupManifest? {
        if (!file.isFile) return null
        return parseManifestJson(file.readText(Charsets.UTF_8))
    }

    private fun parseManifestJson(text: String): BackupManifest {
        val json = JSONObject(text)
        failUnless(
            json.getInt("backupFormatVersion") == CurrentBackupFormatVersion && json.optInt("databaseVersion", 0) > 0,
            R.string.settings_error_backup_manifest_has_invalid_version_information,
        )
        return BackupManifest(
            appVersion = json.optString("appVersion", ""),
            backupFormatVersion = json.getInt("backupFormatVersion"),
            databaseVersion = json.optInt("databaseVersion", 0),
            createdAt = json.getLong("createdAt"),
        )
    }

    private fun readSettingsMap(file: File): Map<String, String> {
        val json = JSONObject(file.readText(Charsets.UTF_8))
        return json.keys().asSequence().associateWith { key -> json.getString(key) }
    }

    private fun appVersionName(): String = runCatching {
        context.packageManager.getPackageInfo(context.packageName, 0).versionName
    }.getOrNull().orEmpty()

    private fun restartApp() {
        val intent = context.packageManager.getLaunchIntentForPackage(context.packageName)
            ?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        if (intent != null) context.startActivity(intent)
        Runtime.getRuntime().exit(0)
    }

    private companion object {
        const val DatabaseFileName = "caesuravo.db"
        const val CurrentBackupFormatVersion = 3
        const val MaxBackupEntries = 200_000
        const val TransferBufferSize = 64 * 1024
        const val MaxMetadataBytes = 1024 * 1024
    }
}

internal const val MaxRestoreTotalBytes = 20L * 1024L * 1024L * 1024L

internal fun checkedBackupSize(total: Long, bytes: Long): Long {
    failUnless(bytes >= 0 && total in 0..(MaxRestoreTotalBytes - bytes), R.string.backup_size_limit)
    return total + bytes
}

internal fun validateEntryName(name: String, seenEntries: MutableSet<String>) {
    val path = name.removeSuffix("/")
    failUnless(
        path.isNotEmpty() && '\\' !in path && path.split('/').all { it.isNotEmpty() && it != "." && it != ".." },
        R.string.settings_error_backup_archive_contains_invalid_entry,
    )
    failUnless(seenEntries.add(path), R.string.settings_error_backup_archive_contains_duplicate_entries)
}

internal suspend fun matchesBackupDigest(input: InputStream, expected: ByteArray): Boolean {
    val digest = MessageDigest.getInstance("SHA-256")
    val buffer = ByteArray(64 * 1024)
    while (true) {
        currentCoroutineContext().ensureActive()
        val count = input.read(buffer)
        if (count < 0) break
        digest.update(buffer, 0, count)
    }
    return MessageDigest.isEqual(expected, digest.digest())
}
