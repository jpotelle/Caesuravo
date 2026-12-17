package com.kt.caesuravo.feature.settings.backup

import android.content.Context
import com.kt.caesuravo.core.datastore.settings.ImportedFont
import com.kt.caesuravo.core.datastore.settings.NarrationSegmentMode
import com.kt.caesuravo.core.datastore.settings.SettingsRepository
import com.kt.caesuravo.core.resources.R
import com.kt.caesuravo.core.resources.failUnless
import java.io.File
import kotlinx.coroutines.flow.first
import org.json.JSONArray
import org.json.JSONObject

/** Format 3 reader settings. Archives made before Bedtime Mode omit the optional bedtimeBooks field. */
internal data class ReaderCustomizationsBackup(
    val fonts: List<ImportedFont>,
    val selectedFontId: String?,
    val pronunciations: Map<String, String>,
    val bedtimeBooks: Map<String, Any> = emptyMap(),
) {
    fun toJson(): String = JSONObject().apply {
        put("fonts", JSONArray().apply {
            fonts.forEach { font ->
                put(JSONObject().put("id", font.id).put("displayName", font.displayName).put("fileName", font.fileName))
            }
        })
        put("selectedFontId", selectedFontId ?: JSONObject.NULL)
        put("pronunciations", JSONObject(pronunciations))
        put("bedtimeBooks", JSONObject(bedtimeBooks))
    }.toString()

    fun validateFonts(directory: File) {
        val root = directory.canonicalFile
        validateFontFiles { name ->
            val file = File(root, name).canonicalFile
            file.parentFile == root && file.isFile && file.length() > 0
        }
    }

    fun validateFontFiles(exists: (String) -> Boolean) {
        failUnless(fonts.map { it.id }.distinct().size == fonts.size, R.string.settings_error_backup_archive_contains_invalid_entry)
        for (font in fonts) {
            failUnless(
                font.id.isNotBlank() && font.displayName.isNotBlank() &&
                    font.fileName.isNotBlank() && '/' !in font.fileName && '\\' !in font.fileName &&
                    exists(font.fileName),
                R.string.settings_error_backup_missing_file, "fonts", font.fileName,
            )
        }
        failUnless(selectedFontId == null || fonts.any { it.id == selectedFontId }, R.string.settings_error_backup_archive_contains_invalid_entry)
    }

    suspend fun restore(context: Context, settings: SettingsRepository) {
        settings.updateReaderImportedFonts(fonts)
        settings.updateReaderCustomFontId(selectedFontId)
        val editor = context.getSharedPreferences(ReaderPronunciationsPreferences, Context.MODE_PRIVATE).edit().clear()
        pronunciations.forEach { (bookKey, rules) -> editor.putString(bookKey, rules) }
        // The restore restarts the process immediately: await durable preferences instead of apply().
        failUnless(editor.commit(), R.string.settings_error_restore_failed)
        // Replace the whole book-keyed store so a restored library cannot inherit unrelated reminders.
        val bedtime = context.getSharedPreferences(BedtimePreferences, Context.MODE_PRIVATE).edit().clear()
        bedtimeBooks.forEach { (key, value) ->
            if (value is Int) bedtime.putInt(key, value) else bedtime.putString(key, value as String)
        }
        failUnless(bedtime.commit(), R.string.settings_error_restore_failed)
    }

    companion object {
        suspend fun capture(context: Context, settings: SettingsRepository): ReaderCustomizationsBackup {
            val snapshot = settings.snapshot.first()
            val pronunciations = context.getSharedPreferences(ReaderPronunciationsPreferences, Context.MODE_PRIVATE)
                .all.mapValues { (_, value) -> value as String }
            val bedtime = context.getSharedPreferences(BedtimePreferences, Context.MODE_PRIVATE).all
            return ReaderCustomizationsBackup(snapshot.readerImportedFonts, snapshot.readerCustomFontId, pronunciations,
                parseBedtime(JSONObject(bedtime)))
        }

        // Keep sync IDs, CFI strings and integer counts exactly as BedtimeBookMode stores them.
        // Reject partial or wrongly typed records during inspection, before the live database closes.
        private fun parseBedtime(data: JSONObject): Map<String, Any> {
            val values = data.keys().asSequence().associateWith { data.get(it) }
            values.forEach { (key, value) ->
                require(key.isNotBlank())
                when {
                    key.endsWith(".size") || key.endsWith(".mode") -> {
                        val book = key.substringBeforeLast('.')
                        require(book.isNotBlank() && (values[book] as? String)?.isNotBlank() == true)
                        require(!book.endsWith(".mode") && !book.endsWith(".size"))
                    }
                    value == "" -> Unit // Enabled before the first sentence started.
                    else -> {
                        require(value is String && value.isNotBlank())
                        val mode = values["$key.mode"]
                        require(NarrationSegmentMode.entries.any { it.name == mode && it != NarrationSegmentMode.CONTINUOUS })
                        val size = values["$key.size"]
                        require(size is Int && size > 0)
                    }
                }
            }
            return values
        }

        fun parse(text: String): ReaderCustomizationsBackup {
            val json = JSONObject(text)
            val fonts = json.getJSONArray("fonts")
            val pronunciations = json.getJSONObject("pronunciations")
            return ReaderCustomizationsBackup(
                bedtimeBooks = if (json.has("bedtimeBooks")) parseBedtime(json.getJSONObject("bedtimeBooks")) else emptyMap(),
                fonts = List(fonts.length()) { index ->
                    val font = fonts.getJSONObject(index)
                    ImportedFont(font.getString("id"), font.getString("displayName"), font.getString("fileName"))
                },
                selectedFontId = if (json.isNull("selectedFontId")) null else json.getString("selectedFontId"),
                pronunciations = pronunciations.keys().asSequence().associateWith { key ->
                    val rules = pronunciations.getString(key)
                    val array = JSONArray(rules)
                    repeat(array.length()) { index ->
                        val rule = array.getJSONObject(index)
                        rule.getString("original")
                        rule.getString("spoken")
                    }
                    rules
                },
            )
        }
    }
}

internal const val ReaderCustomizationsEntry = "reader-customizations.json"
// These two private stores are owned by :feature:reader.
private const val BedtimePreferences = "reader_bedtime_books"
private const val ReaderPronunciationsPreferences = "reader_pronunciations"
