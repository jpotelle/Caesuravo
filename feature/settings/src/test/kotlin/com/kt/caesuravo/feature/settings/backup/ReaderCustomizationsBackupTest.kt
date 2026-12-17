package com.kt.caesuravo.feature.settings.backup

import android.content.Context
import android.net.Uri
import com.kt.caesuravo.core.common.DefaultDispatcherProvider
import com.kt.caesuravo.core.common.Hashing
import com.kt.caesuravo.core.database.entity.BookListeningSettings
import com.kt.caesuravo.core.database.di.DatabaseModule
import com.kt.caesuravo.core.datastore.settings.DataStoreSettingsRepository
import com.kt.caesuravo.core.datastore.settings.SettingsRepository
import com.kt.caesuravo.core.datastore.settings.ImportedFont
import com.kt.caesuravo.core.filesystem.StorageRoots
import java.io.File
import java.util.zip.ZipFile
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertFails
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.flow.first
import org.json.JSONObject
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], manifest = Config.NONE)
class ReaderCustomizationsBackupTest {
    @get:Rule val temp = TemporaryFolder()

    @Test
    fun backupIncludesImportedFontBytesMetadataSelectionAndBookPronunciations() = runBlocking {
        val context: Context = RuntimeEnvironment.getApplication()
        val database = DatabaseModule.provideCaesuravoDatabase(context)
        val settings = DataStoreSettingsRepository(context)
        val roots = StorageRoots(context)
        val font = ImportedFont("custom-font", "My font", "custom-font.ttf")
        val rules = """[{"original":"Caesuravo","spoken":"Vaayana"}]"""
        try {
            database.openHelper.writableDatabase
            File(roots.fontsDir, font.fileName).writeText("font bytes")
            settings.updateReaderImportedFonts(listOf(font))
            settings.updateReaderCustomFontId(font.id)
            context.getSharedPreferences("reader_pronunciations", Context.MODE_PRIVATE)
                .edit().putString("stable-book-sync-id", rules).commit()
            val bedtime = context.getSharedPreferences("reader_bedtime_books", Context.MODE_PRIVATE)
            bedtime.edit().clear().putString("active", "epubcfi(/6/4!/4/2:0)").putString("active.mode", "PARAGRAPHS")
                .putInt("active.size", 3).putString("new", "").commit()
            val bedtimeSnapshot = bedtime.all.toMap()
            val archive = File(temp.root, "backup.zip")
            val manager = BackupManager(context, database, settings, roots, DefaultDispatcherProvider())

            assertEquals(BackupOutcome.Success, manager.createBackup(Uri.fromFile(archive)))

            ZipFile(archive).use { zip ->
                val fontEntry = assertNotNull(zip.getEntry("fonts/${font.fileName}"))
                assertEquals("font bytes", zip.getInputStream(fontEntry).bufferedReader().use { it.readText() })
                val entry = assertNotNull(zip.getEntry("reader-customizations.json"))
                val json = JSONObject(zip.getInputStream(entry).bufferedReader().use { it.readText() })
                assertEquals(font.id, json.getJSONArray("fonts").getJSONObject(0).getString("id"))
                assertEquals(font.id, json.getString("selectedFontId"))
                assertEquals(rules, json.getJSONObject("pronunciations").getString("stable-book-sync-id"))

                val staging = temp.newFolder("staging")
                zip.entries().asSequence().filterNot { it.isDirectory }.forEach { item ->
                    val file = File(staging, item.name)
                    file.parentFile?.mkdirs()
                    zip.getInputStream(item).use { input -> file.outputStream().use { input.copyTo(it) } }
                }
                val restored = ReaderCustomizationsBackup.parse(json.toString())
                restored.validateFonts(File(staging, "fonts"))

                // Apply exactly the metadata/preferences path used after the manager swaps the staged files.
                val oldFont = ImportedFont("previous-font", "Previous font", "previous.ttf")
                settings.updateReaderImportedFonts(listOf(oldFont))
                settings.updateReaderCustomFontId(oldFont.id)
                context.getSharedPreferences("reader_pronunciations", Context.MODE_PRIVATE)
                    .edit().clear().putString("unrelated-old-book", "[]").commit()
                bedtime.edit().clear().putString("old", "").commit()
                val beforeRestore = ReaderCustomizationsBackup.capture(context, settings)
                restored.restore(context, settings)
                assertEquals(bedtimeSnapshot, bedtime.all.toMap())
                assertEquals(3, bedtime.getInt("active.size", 0))
                assertEquals(listOf(font), settings.snapshot.first().readerImportedFonts)
                assertEquals(font.id, settings.snapshot.first().readerCustomFontId)
                val preferences = context.getSharedPreferences("reader_pronunciations", Context.MODE_PRIVATE)
                assertEquals(rules, preferences.getString("stable-book-sync-id", null))
                assertNull(preferences.getString("unrelated-old-book", null))

                // The rollback snapshot restores the previous customizations, including preference removals.
                beforeRestore.restore(context, settings)
                assertEquals(setOf("old"), bedtime.all.keys)
                json.remove("bedtimeBooks")
                ReaderCustomizationsBackup.parse(json.toString()).restore(context, settings)
                assertTrue(bedtime.all.isEmpty())
                beforeRestore.restore(context, settings)
                assertEquals(listOf(oldFont), settings.snapshot.first().readerImportedFonts)
                assertEquals(oldFont.id, settings.snapshot.first().readerCustomFontId)
                assertEquals(mapOf("unrelated-old-book" to "[]"), preferences.all)
            }
            val inspection = manager.inspectBackup(Uri.fromFile(archive)) as InspectOutcome.Success
            assertTrue(inspection.inspection.isCompatible)
            assertEquals(1, inspection.inspection.importedFontCount)
            assertEquals(1, inspection.inspection.pronunciationBookCount)

            val legacy = copyArchive(archive, "legacy.zip", 1) { it == ReaderCustomizationsEntry || it.startsWith("fonts/") }
            assertTrue(manager.inspectBackup(Uri.fromFile(legacy)) is InspectOutcome.Failed)

            val beforeInvalidRestore = ReaderCustomizationsBackup.capture(context, settings)
            val missingFont = copyArchive(archive, "missing-font.zip", 3) { it.startsWith("fonts/") }
            assertTrue(manager.inspectBackup(Uri.fromFile(missingFont)) is InspectOutcome.Failed)
            assertTrue(manager.restoreBackup(Uri.fromFile(missingFont)) is RestoreOutcome.Failed)
            assertTrue(database.openHelper.writableDatabase.isOpen)
            assertEquals("font bytes", File(roots.fontsDir, font.fileName).readText())
            assertEquals(beforeInvalidRestore, ReaderCustomizationsBackup.capture(context, settings))

            val missingMetadata = copyArchive(archive, "missing-metadata.zip", 3) { it == ReaderCustomizationsEntry }
            assertTrue(manager.restoreBackup(Uri.fromFile(missingMetadata)) is RestoreOutcome.Failed)
            assertTrue(manager.inspectBackup(Uri.fromFile(missingMetadata)) is InspectOutcome.Failed)
            assertTrue(database.openHelper.writableDatabase.isOpen)
        } finally {
            database.close()
        }
    }

    @Test
    fun failedSettingsSwapRecoversDatabaseLibraryAndReminder() = runBlocking {
        val context: Context = RuntimeEnvironment.getApplication()
        val db = DatabaseModule.provideCaesuravoDatabase(context)
        val real = DataStoreSettingsRepository(context)
        var imports = 0
        val failing = object : SettingsRepository by real {
            override suspend fun importFromMap(values: Map<String, String>) {
                real.importFromMap(values)
                if (++imports == 1) error("Simulated failure after settings write")
            }
        }
        val roots = StorageRoots(context)
        val book = File(roots.booksDir, "book.epub")
        val prefs = context.getSharedPreferences("reader_bedtime_books", Context.MODE_PRIVATE)
        val manager = BackupManager(context, db, failing, roots, DefaultDispatcherProvider())
        val uri = Uri.fromFile(File(temp.root, "rollback.zip"))
        try {
            db.openHelper.writableDatabase
            book.writeText("archived")
            prefs.edit().clear().putString("archived", "").commit()
            assertEquals(BackupOutcome.Success, manager.createBackup(uri))
            book.writeText("live")
            prefs.edit().clear().putString("live", "").commit()
            db.openHelper.writableDatabase.execSQL("CREATE TABLE restore_marker (id INTEGER)")
            var restarts = 0
            assertTrue(manager.restoreBackup(uri) { restarts++ } is RestoreOutcome.Failed)
            assertEquals(1, restarts)
            assertEquals(2, imports)
            assertEquals("live", book.readText())
            assertEquals(setOf("live"), prefs.all.keys)
            assertTrue(!roots.resolve(".restore-incoming").exists())
            val reopened = DatabaseModule.provideCaesuravoDatabase(context)
            try {
                reopened.openHelper.readableDatabase.query("SELECT COUNT(*) FROM restore_marker").use {
                    assertTrue(it.moveToFirst())
                }
            } finally {
                reopened.close()
            }
        } finally {
            db.close()
            prefs.edit().clear().commit()
        }
    }

    @Test
    fun restoresNarratedBookAndCompletedBedtimeGroupTogether() = runBlocking {
        val context: Context = RuntimeEnvironment.getApplication()
        val database = DatabaseModule.provideCaesuravoDatabase(context)
        val settings = DataStoreSettingsRepository(context)
        val roots = StorageRoots(context)
        val book = File(roots.booksDir, "novel.epub")
        val prefs = context.getSharedPreferences("reader_bedtime_books", Context.MODE_PRIVATE)
        val archive = Uri.fromFile(File(temp.root, "with-audio.zip"))
        val manager = BackupManager(context, database, settings, roots, DefaultDispatcherProvider())
        try {
            database.openHelper.writableDatabase.execSQL("""
                INSERT INTO books (id, syncId, title, filePath, format, fileHash, readingPercent, rating,
                    isDeleted, createdAt, updatedAt, totalReadingSeconds, fileAvailability)
                VALUES (1, 'novel', 'Novel', 'books/novel.epub', 'EPUB', 'h', 0, 0, 0, 0, 0, 0, 'LOCAL')
            """.trimIndent())
            val options = BookListeningSettings(1, "engine", "voice", 1.2f, 1f, "PARAGRAPHS", 2, 3, 60)
            val listening = database.bookListeningDao()
            listening.save(options)
            assertNull(listening.get(2))
            // Exercise multiple transfer buffers with an EPUB-shaped ZIP, without shipping a recording.
            val fixture = System.getenv("CAESURAVO_TEST_EPUB")?.takeIf { it.isNotBlank() }
            if (fixture != null) {
                File(fixture).copyTo(book, overwrite = true)
            } else ZipOutputStream(book.outputStream()).use { zip ->
                zip.putNextEntry(ZipEntry("mimetype"))
                zip.write("application/epub+zip".toByteArray())
                zip.putNextEntry(ZipEntry("OPS/narration.ogg"))
                zip.write(kotlin.random.Random(42).nextBytes(200_003))
            }
            val digest = Hashing.sha256(book.inputStream())
            prefs.edit().clear().putString("novel", "epubcfi(/6/4!/4/2:0)").putString("novel.mode", "PARAGRAPHS")
                .putInt("novel.size", 3).commit()
            val expected = prefs.all.toMap()
            assertEquals(BackupOutcome.Success, manager.createBackup(archive, verify = true))
            assertTrue(manager.inspectBackup(archive) is InspectOutcome.Success)
            val incomplete = copyArchive(File(temp.root, "with-audio.zip"), "missing-book.zip", 3) {
                it == "books/novel.epub"
            }
            assertTrue(manager.inspectBackup(Uri.fromFile(incomplete)) is InspectOutcome.Failed)
            assertTrue(database.openHelper.writableDatabase.isOpen)
            assertEquals(options, listening.get(1))
            assertTrue(book.delete())
            val existing = File(temp.root, "previous.zip").apply { writeText("preserved") }
            assertTrue(manager.createBackup(Uri.fromFile(existing)) is BackupOutcome.Failed)
            assertEquals("preserved", existing.readText())
            listening.reset(1)
            assertNull(listening.get(1))
            book.writeText("different edition")
            prefs.edit().clear().putString("other", "").commit()
            var restarts = 0
            assertEquals(RestoreOutcome.Success, manager.restoreBackup(archive) { restarts++ })
            assertEquals(1, restarts)
            assertEquals(expected, prefs.all)
            val reopened = DatabaseModule.provideCaesuravoDatabase(context)
            try {
                assertEquals(options, reopened.bookListeningDao().get(1))
            } finally {
                reopened.close()
            }
            assertEquals(digest, Hashing.sha256(book.inputStream()))
        } finally {
            prefs.edit().clear().commit()
            database.close()
        }
    }

    private fun copyArchive(source: File, name: String, version: Int, omit: (String) -> Boolean): File = File(temp.root, name).also { target ->
        ZipOutputStream(target.outputStream()).use { output ->
            ZipFile(source).use { zip ->
                zip.entries().asSequence().filterNot { omit(it.name) }.forEach { entry ->
                    output.putNextEntry(ZipEntry(entry.name))
                    zip.getInputStream(entry).use { input ->
                        if (entry.name == "manifest.json") {
                            val json = JSONObject(input.bufferedReader().readText()).put("backupFormatVersion", version)
                            output.write(json.toString().toByteArray())
                        } else input.copyTo(output)
                    }
                    output.closeEntry()
                }
            }
        }
    }

    @Test
    fun invalidFontPathsMissingFilesAndSelectionsAreRejectedBeforeRestore() {
        val directory = temp.newFolder()
        File(directory, "font.ttf").writeText("font")
        val font = ImportedFont("font", "My font", "font.ttf")
        val valid = ReaderCustomizationsBackup(listOf(font), font.id, emptyMap())
        valid.validateFonts(directory)
        listOf("../outside.ttf", "nested/font.ttf", "..\\outside.ttf", "", "missing.ttf").forEach { path ->
            assertFails(path) { valid.copy(fonts = listOf(font.copy(fileName = path))).validateFonts(directory) }
        }
        assertFails { valid.copy(selectedFontId = "missing-id").validateFonts(directory) }
        assertFails { valid.copy(fonts = listOf(font, font)).validateFonts(directory) }
        File(directory, "font.ttf").writeBytes(byteArrayOf())
        assertFails { valid.validateFonts(directory) }
    }

    @Test
    fun invalidBedtimeRemindersAreRejectedBeforeRestore() {
        val json = JSONObject(ReaderCustomizationsBackup(emptyList(), null, emptyMap()).toJson())
        fun invalid(data: JSONObject) {
            assertFails { ReaderCustomizationsBackup.parse(json.put("bedtimeBooks", data).toString()) }
        }
        invalid(JSONObject().put("book", "position"))
        invalid(JSONObject().put("orphan.mode", "PARAGRAPH"))
        invalid(JSONObject().put("book", 9))
        invalid(JSONObject().put("book", "here").put("book.mode", "CONTINUOUS").put("book.size", 1))
        invalid(JSONObject().put("book", "here").put("book.mode", "SENTENCES").put("book.size", "3"))
        invalid(JSONObject().put("book", "here").put("book.mode", "PARAGRAPHS").put("book.size", 0))
    }

    @Test
    fun emptyCustomizationPayloadRoundTripsAndMalformedPronunciationsAreRejected() {
        val empty = ReaderCustomizationsBackup(emptyList(), null, emptyMap())
        assertEquals(empty, ReaderCustomizationsBackup.parse(empty.toJson()))
        empty.validateFonts(temp.newFolder())
        val malformed = JSONObject(empty.toJson()).put("pronunciations", JSONObject().put("book", "not JSON"))
        assertFails { ReaderCustomizationsBackup.parse(malformed.toString()) }
    }
}
