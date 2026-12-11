package com.kt.caesuravo.format.ocr

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest

/**
 * A Tesseract model the app downloads when it is first used (none ships in the APK), pinned to one commit of
 * tessdata_fast and its SHA-256. [textLanguage] is the BCP 47 language of the text it reads.
 */
enum class OcrModel(
    val id: String,
    /** Tesseract's language name: `<language>.traineddata` in `tessdata/`. */
    val language: String,
    private val path: String,
    val sizeBytes: Long,
    val sha256: String,
    val textLanguage: String,
) {
    EnglishFast("eng-fast", "eng", "eng.traineddata", 4_113_088, "7d4322bd2a7749724879683fc3912cb542f19906c83bcc1a52132556427170b2", "en"),
    ;

    val url: String get() = "https://raw.githubusercontent.com/tesseract-ocr/tessdata_fast/$TessdataCommit/$path"

    companion object {
        /** The only model available for new recognition. */
        val selectableForNewRecognition: List<OcrModel> = listOf(EnglishFast)

        fun supportsNewRecognition(model: OcrModel): Boolean =
            model in selectableForNewRecognition

        fun byId(id: String?): OcrModel? = entries.firstOrNull { it.id == id }

        /** The model for books in [language] (a BCP 47 tag, `ta` or `ta-IN`), or null. */
        fun forLanguage(language: String?): OcrModel? {
            val primary = language?.substringBefore('-')?.lowercase() ?: return null
            return entries.firstOrNull { it.textLanguage == primary }
        }

        // tessdata_fast at the time the hashes above were taken (2026-10-20).
        private const val TessdataCommit = "87416418657359cb625c412a48b6e1d6d41c29bd"
    }
}

/**
 * Downloaded models under `<dataPath>/tessdata/`, the layout Tesseract expects. A model is only ever installed whole
 * and with the expected SHA-256; anything else is deleted.
 */
class OcrModelFiles(val dataPath: File) {
    init {
        // Process death skips the installer's finally; leave recent partials for other books still downloading.
        val cutoff = System.currentTimeMillis() - PartialMaxAgeMillis
        File(dataPath, "tessdata").listFiles().orEmpty()
            .filter { it.isFile && it.name.endsWith(".part") && it.lastModified() < cutoff }
            .forEach { it.delete() }
    }

    fun isInstalled(model: OcrModel): Boolean = file(model).length() == model.sizeBytes

    fun installedBytes(model: OcrModel): Long = file(model).takeIf { it.isFile }?.length() ?: 0L

    /** Call through BookRecognition.removeModel so a queued/active worker cannot lose its model. */
    internal fun remove(model: OcrModel): Boolean = (!file(model).exists() || file(model).delete()).also { if (it) OcrStore.changed() }

    /** Downloads [model] unless it is already installed. Throws on a network error or a file that doesn't match. */
    fun download(model: OcrModel) {
        require(OcrModel.supportsNewRecognition(model)) {
            "Unsupported OCR model for download: ${model.id}"
        }
        if (isInstalled(model)) return
        val connection = URL(model.url).openConnection() as HttpURLConnection
        connection.connectTimeout = TimeoutMillis
        connection.readTimeout = TimeoutMillis
        connection.instanceFollowRedirects = false
        try {
            if (connection.responseCode != HttpURLConnection.HTTP_OK) throw IOException("HTTP ${connection.responseCode} for ${model.id}")
            connection.inputStream.use { install(model, it) }
        } finally {
            connection.disconnect()
        }
    }

    /** Writes [source] as [model]'s file if its size and SHA-256 match; otherwise throws and leaves nothing behind. */
    fun install(model: OcrModel, source: InputStream) {
        installVerified(source, model.id, model.sizeBytes, model.sha256, file(model))
        OcrStore.changed()
    }

    private fun file(model: OcrModel) = File(File(dataPath, "tessdata"), "${model.language}.traineddata")

    private companion object {
        const val TimeoutMillis = 30_000
        const val PartialMaxAgeMillis = 24 * 60 * 60 * 1000L
    }
}

/** Writes [source] to [target] only if it is exactly [sizeBytes] long with this [sha256]; nothing is left otherwise. */
internal fun installVerified(source: InputStream, name: String, sizeBytes: Long, sha256: String, target: File) {
    target.parentFile?.mkdirs()
    val partial = File.createTempFile("${target.name}.", ".part", target.absoluteFile.parentFile)
    val digest = MessageDigest.getInstance("SHA-256")
    var length = 0L
    try {
        partial.outputStream().use { output ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val read = source.read(buffer)
                if (read < 0) break
                length += read
                if (length > sizeBytes) throw IOException("$name is larger than expected")
                digest.update(buffer, 0, read)
                output.write(buffer, 0, read)
            }
        }
        val actual = digest.digest().joinToString("") { "%02x".format(it) }
        if (length != sizeBytes || actual != sha256) throw IOException("$name does not match its pinned SHA-256")
        Files.move(partial.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
    } finally {
        partial.delete()
    }
}
