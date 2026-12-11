package com.kt.caesuravo.format.ocr

import java.io.File
import java.security.MessageDigest
import java.util.zip.ZipFile
import java.util.UUID
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import org.json.JSONArray
import org.json.JSONObject

/**
 * Recognised pages, one JSON file per page in a folder per book: `<root>/<book key>/<page index>.json`. The book key
 * is the SHA-256 of the book's file (`books.fileHash`), so replacing the file starts over and the same file keeps its
 * text however it is moved. A page that has a file is done; recognition skips it.
 */
class OcrStore(internal val root: File) {
    init { OcrSyncArchives.recover(root) }

    fun pageCount(book: String): Int? = bookDir(book)?.let { directory ->
        runCatching { File(directory, "page-count").readText().toInt().takeIf { it > 0 } }.getOrNull()
    }

    fun recordPageCount(book: String, total: Int) {
        require(total > 0)
        val directory = bookDir(book) ?: return
        directory.mkdirs()
        if (pageCount(book) == total) return
        val partial = File(directory, "page-count.part")
        partial.writeText(total.toString())
        Files.move(partial.toPath(), File(directory, "page-count").toPath(), StandardCopyOption.REPLACE_EXISTING)
    }

    fun save(book: String, pageIndex: Int, page: RecognizedPage, model: String) {
        if (pageFile(book, pageIndex) == null) return
        writePage(book, pageIndex, page, model)
        val directory = bookDir(book) ?: return
        var invalidated = false
        for (marker in listOf(LineJoinsMarker, ParagraphsMarker)) {
            if (File(directory, marker).delete()) invalidated = true
        }
        if (invalidated) changed()
    }

    fun read(book: String, pageIndex: Int): RecognizedPage? =
        pageFile(book, pageIndex)?.takeIf { it.isFile }?.let { runCatching { recognizedPageFromJson(JSONObject(it.readText())) }.getOrNull() }

    /** The model a saved page was recognised with. */
    fun model(book: String, pageIndex: Int): String? =
        pageFile(book, pageIndex)?.takeIf { it.isFile }?.let { runCatching { JSONObject(it.readText()).optString("model") }.getOrNull() }

    /** Works out which line ends fall inside a word across the whole book and saves it with each page that changed. */
    fun saveLineJoins(book: String) {
        val pages = savedPages(book).mapNotNull { index -> read(book, index)?.let { index to it } }.toMap()
        for ((index, joins) in lineJoins(pages)) {
            val page = pages.getValue(index)
            if (page.joinedLines != joins) save(book, index, page.copy(joinedLines = joins), model(book, index).orEmpty())
        }
        bookDir(book)?.let { directory ->
            val partial = File(directory, "$LineJoinsMarker.part")
            partial.writeText(UUID.randomUUID().toString())
            Files.move(partial.toPath(), File(directory, LineJoinsMarker).toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
        changed()
    }

    /** Whether [saveLineJoins] has run since the book was last fully recognised. */
    fun hasLineJoins(book: String): Boolean = bookDir(book)?.let { File(it, LineJoinsMarker).isFile } == true

    /** Saves the single reconstructed paragraph layout shared by the scanned-page and generated-EPUB readers. */
    fun saveParagraphs(book: String) {
        val indexes = savedPages(book).sorted()
        if (indexes.isEmpty()) return
        val pages = indexes.mapNotNull { index -> read(book, index)?.let { index to it } }.toMap()
        if (pages.keys != indexes.toSet()) return
        val starts = reconstructParagraphStarts(pages)
        val margins = reconstructNarrationMargins(pages)
        var changedPages = false
        for ((index, page) in pages) {
            val updated = page.copy(
                paragraphStarts = starts[index].orEmpty(),
                narrationMarginLines = margins[index].orEmpty(),
            )
            if (updated != page) {
                writePage(book, index, updated, model(book, index).orEmpty())
                changedPages = true
            }
        }
        val revision = paragraphRevision(book) ?: return
        val directory = bookDir(book) ?: return
        val marker = File(directory, ParagraphsMarker)
        val changedMarker = runCatching { marker.readText() != revision }.getOrDefault(true)
        if (changedMarker) {
            val partial = File(directory, "$ParagraphsMarker.part")
            partial.writeText(revision)
            Files.move(partial.toPath(), marker.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
        if (changedPages || changedMarker) changed()
    }

    /** Content-derived revision for validating OCR narration CFIs after recognition or layout regeneration. */
    fun textRevision(book: String): String? {
        val directory = bookDir(book) ?: return null
        val marker = File(directory, ParagraphsMarker)
        val revision = runCatching { marker.readText().trim() }.getOrNull() ?: return null
        return revision.takeIf { it == paragraphRevision(book) }
    }

    fun hasParagraphs(book: String): Boolean = textRevision(book) != null

    /** Stable across restarts, replaced whenever finalized recognition changes. Old empty markers remain usable. */
    fun searchRevision(book: String): String? = runCatching {
        bookDir(book)?.let { File(it, LineJoinsMarker) }
            ?.takeIf { it.isFile }?.let { "$SearchTextVersion:${it.readText().ifBlank { "legacy-${it.lastModified()}" }}" }
    }.getOrNull()

    fun searchPages(book: String): Sequence<RecognizedTextPage> {
        if (searchRevision(book) == null) return emptySequence()
        return savedPages(book).sorted().asSequence().mapNotNull { index ->
            val page = read(book, index) ?: return@mapNotNull null
            val text = buildString {
                page.lines.forEachIndexed { line, words ->
                    append(words.joinToString(" ") { it.text })
                    if (line !in page.joinedLines) append(' ')
                }
            }.trim()
            text.takeIf { it.isNotBlank() }?.let { RecognizedTextPage(index, it) }
        }
    }

    /** The book's recognised text as an EPUB (see [writeTextEpub]), or null if it hasn't been built. */
    fun textEpub(book: String): File? = bookDir(book)?.let { File(it, TextEpubName) }?.takeIf { file ->
        file.isFile && runCatching {
            // Earlier versions also published empty-spine EPUBs. Accept localized chapter numbers too.
            ZipFile(file).use { zip ->
                val revision = zip.getEntry(OcrTextRevisionEntry)?.let { zip.getInputStream(it).bufferedReader().use { input -> input.readText() } }
                revision != null && revision == textRevision(book) &&
                    zip.entries().asSequence().any { it.name.startsWith("OEBPS/c") && it.name.endsWith(".xhtml") }
            }
        }.getOrDefault(false)
    }

    /** For every printed page, the chapter file of [textEpub] its start is in. */
    fun textPageMap(book: String): List<String?> = runCatching {
        val json = JSONArray(File(bookDir(book), TextPageMapName).readText())
        List(json.length()) { json.optString(it).takeIf { file -> file.isNotEmpty() } }
    }.getOrDefault(emptyList())

    /** Builds the book's text EPUB from every page saved, replacing an older one. */
    fun buildTextEpub(book: String, title: String, author: String?, language: String) {
        val dir = bookDir(book) ?: return
        if (!hasLineJoins(book)) saveLineJoins(book)
        if (!hasParagraphs(book)) saveParagraphs(book)
        val pages = savedPages(book).mapNotNull { index -> read(book, index)?.let { index to it } }.toMap()
        val text = reflowRecognizedPages(pages)
        val readable = text.chapters.any { chapter ->
            !chapter.title.isNullOrBlank() || chapter.blocks.any { block ->
                block.parts.any { it is TextPart.Text && it.text.isNotBlank() }
            }
        }
        if (!readable) {
            File(dir, TextEpubName).delete()
            File(dir, TextPageMapName).delete()
            return
        }
        val revision = checkNotNull(textRevision(book)) { "Recognized text layout is not finalized" }
        writeTextEpub(text, title, author, language, File(dir, TextEpubName), File(dir, TextPageMapName), (pages.keys.max()) + 1,
            revision)
        // text built by an earlier version of the layout
        dir.listFiles().orEmpty()
            .filter { it.name.startsWith(TextFilePrefix) && it.name != TextEpubName && it.name != TextPageMapName }
            .forEach { it.delete() }
    }

    /** The page indexes saved so far. */
    fun savedPages(book: String): Set<Int> = bookDir(book)?.list().orEmpty()
        .mapNotNull { it.removeSuffix(".json").takeIf { name -> name != it }?.toIntOrNull() }
        .toSet()

    fun delete(book: String) {
        bookDir(book)?.deleteRecursively()
        changed()
    }

    /** How many books have recognised text, and how many bytes it all takes. */
    fun usage(): Pair<Int, Long> {
        val books = bookUsage()
        return books.size to books.values.sum()
    }

    fun bookUsage(): Map<String, Long> = root.listFiles().orEmpty()
        .filter { it.isDirectory && BookKeyPattern.matches(it.name) }
        .associate { book -> book.name to book.walk().filter { it.isFile }.sumOf { it.length() } }

    fun deleteAll() {
        root.listFiles().orEmpty().filter { it.isDirectory && BookKeyPattern.matches(it.name) }.forEach { it.deleteRecursively() }
        changed()
    }

    /** The file a page is saved in, or null for a key or index that could leave the store. */
    fun pageFile(book: String, pageIndex: Int): File? =
        if (pageIndex >= 0) bookDir(book)?.let { File(it, "$pageIndex.json") } else null

    private fun bookDir(book: String): File? = if (BookKeyPattern.matches(book)) File(root, book) else null

    private fun writePage(book: String, pageIndex: Int, page: RecognizedPage, model: String) {
        val file = requireNotNull(pageFile(book, pageIndex))
        file.parentFile?.mkdirs()
        val partial = File(file.parentFile, "${file.name}.part")
        partial.writeText(page.toJson(model).toString())
        Files.move(partial.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
    }

    private fun paragraphRevision(book: String): String? {
        val directory = bookDir(book) ?: return null
        val indexes = savedPages(book).sorted()
        if (indexes.isEmpty() || indexes.any { !File(directory, "$it.json").isFile }) return null
        val digest = MessageDigest.getInstance("SHA-256")
        digest.update("paragraph-layout-$ParagraphLayoutVersion\n".toByteArray())
        for (index in indexes) {
            val file = File(directory, "$index.json")
            digest.update("$index:${file.length()}:".toByteArray())
            file.inputStream().use { input ->
                val buffer = ByteArray(8192)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    digest.update(buffer, 0, count)
                }
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    companion object {
        private val updates = MutableStateFlow(0L)
        /** All instances share changes; readers/indexers often construct their own store for the same root. */
        val changes = updates.asStateFlow()
        internal fun changed() { updates.update { it + 1 } }
    }
}

data class RecognizedTextPage(val pageIndex: Int, val text: String)

/**
 * `{ "model": "mal-fast", "lines": [...], "joins": [2, 5], "paragraphHints": [4], "paragraphs": [4, 9] }`,
 * boxes in PDF points from the page's top-left corner. Paragraph hints come from Tesseract; `paragraphs` contains the
 * deterministic, geometry-augmented line starts shared by both OCR reader paths. `narrationMargins` identifies
 * lines omitted from speech while retaining them in the scanned page's selectable text.
 */
fun RecognizedPage.toJson(model: String): JSONObject = JSONObject()
    .put("model", model)
    .put("joins", JSONArray(joinedLines.sorted()))
    .put("paragraphHints", JSONArray(tesseractParagraphStarts.sorted()))
    .put("paragraphs", JSONArray(paragraphStarts.sorted()))
    .put("narrationMargins", JSONArray(narrationMarginLines.sorted()))
    .put("lines", JSONArray(lines.map { line ->
        JSONArray(line.map { word ->
            JSONArray()
                .put(word.text)
                .put(word.left.rounded())
                .put(word.top.rounded())
                .put(word.right.rounded())
                .put(word.bottom.rounded())
                .put(word.confidence.toDouble().let { Math.round(it).toInt() })
        })
    }))

fun recognizedPageFromJson(json: JSONObject): RecognizedPage {
    val lines = json.getJSONArray("lines")
    val joins = json.optJSONArray("joins")
    val paragraphHints = json.optJSONArray("paragraphHints")
    val paragraphs = json.optJSONArray("paragraphs")
    val narrationMargins = json.optJSONArray("narrationMargins")
    return RecognizedPage(
        joinedLines = List(joins?.length() ?: 0) { joins!!.getInt(it) }.toSet(),
        tesseractParagraphStarts = List(paragraphHints?.length() ?: 0) { paragraphHints!!.getInt(it) }.toSet(),
        paragraphStarts = List(paragraphs?.length() ?: 0) { paragraphs!!.getInt(it) }.toSet(),
        narrationMarginLines = List(narrationMargins?.length() ?: 0) { narrationMargins!!.getInt(it) }.toSet(),
        lines = List(lines.length()) { lineIndex ->
        val words = lines.getJSONArray(lineIndex)
        List(words.length()) { wordIndex ->
            val word = words.getJSONArray(wordIndex)
            RecognizedWord(
                // pages saved before a normalisation rule was added get it here
                text = normalizeRecognizedText(word.getString(0)),
                left = word.getDouble(1).toFloat(),
                top = word.getDouble(2).toFloat(),
                right = word.getDouble(3).toFloat(),
                bottom = word.getDouble(4).toFloat(),
                confidence = word.getDouble(5).toFloat(),
            )
        }
        }
    )
}

/**
 * The pages still to recognise, starting with the one being read and working outwards (after it first, then before
 * it), so the pages in front of the reader are ready first.
 */
fun pagesToRecognize(pages: List<Int>, saved: Set<Int>, startPage: Int): List<Int> =
    pages.filter { it !in saved }.distinct()
        .sortedWith(compareBy({ if (it >= startPage) it - startPage else startPage - it }, { if (it >= startPage) 0 else 1 }))

// Two decimals of a point is far finer than a printed letter.
private fun Float.rounded(): Double = Math.round(this * 100) / 100.0

private val BookKeyPattern = Regex("[0-9a-f]{64}")
internal const val LineJoinsMarker = "lines-joined"
internal const val ParagraphsMarker = "paragraphs-v1"
private const val SearchTextVersion = 1
// Versioned, so a change in how the text is laid out builds it again.
private const val TextFilePrefix = "text-v"
internal const val TextEpubName = "text-v6.epub"
internal const val TextPageMapName = "text-v6-pages.json"
