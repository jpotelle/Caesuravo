package com.kt.caesuravo.format.ocr

import java.io.Closeable
import java.io.File
import java.nio.file.Files

/** Immutable OCR files for one open reader, captured while recognition owns the book lock. */
class OcrReaderSnapshot internal constructor(
    private val root: File,
    val pageDirectory: File,
    val revision: String?,
    val textEpub: File?,
    val textPageMap: List<String?>,
) : Closeable {
    override fun close() {
        check(root.deleteRecursively()) { "Could not remove OCR reader snapshot" }
    }
}

internal fun OcrStore.readerSnapshot(cache: File, book: String): OcrReaderSnapshot {
    require(Regex("[0-9a-f]{64}").matches(book)) { "Invalid OCR book key" }
    val source = File(root, book)
    val directory = Files.createTempDirectory(cache.toPath(), "ocr-reader-").toFile()
    try {
        val pages = File(directory, book).apply { check(mkdirs()) }
        val names = savedPages(book).map { "$it.json" } +
            listOf("page-count", LineJoinsMarker, ParagraphsMarker, TextEpubName, TextPageMapName)
        for (name in names) {
            val file = File(source, name)
            if (file.isFile) file.copyTo(File(pages, name))
        }
        val copy = OcrStore(directory)
        val revision = textRevision(book)
        check(copy.savedPages(book) == savedPages(book) && copy.textRevision(book) == revision) {
            "Recognized text changed while preparing the reader"
        }
        return OcrReaderSnapshot(directory, pages, revision, copy.textEpub(book), copy.textPageMap(book))
    } catch (error: Exception) {
        directory.deleteRecursively()
        throw error
    }
}
