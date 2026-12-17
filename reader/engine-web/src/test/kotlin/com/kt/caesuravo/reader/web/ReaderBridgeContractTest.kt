package com.kt.caesuravo.reader.web

import android.webkit.JavascriptInterface
import java.io.File
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ReaderBridgeContractTest {
    private val assets = File("src/main/assets")
    private val engine = File("src/main/kotlin/com/kt/caesuravo/reader/web/FoliateBookEngine.kt").readText()
    private val bridge = assets.resolve("bridge.js").readText()

    private fun Regex.namesIn(source: String) = findAll(source).map { it.groupValues[1] }.toSet()

    @Test
    fun `bundled bridge exposes the current reader contract`() {
        assertTrue(bridge.contains("window.CaesuravoReader ="))
        assertFalse(bridge.contains("window.VayanaReader"))
    }

    @Test
    fun `direct calls and asynchronous requests have JavaScript exports`() {
        val direct = Regex("""window\.CaesuravoReader\.(\w+)\(""").namesIn(engine)
        val requests = Regex("""requestBridge\(\s*"(\w+)"""").namesIn(engine)
        assertTrue("open" in direct && "startSpeech" in requests, "Update the call matchers if the bridge changes")
        val exports = Regex("""window\.CaesuravoReader\s*=\s*\{([^}]+)}""")
            .find(bridge)!!.groupValues[1].split(',').map { it.substringBefore(':').trim() }.toSet()
        assertEquals(emptySet<String>(), (direct + requests) - exports, "Missing JavaScript exports")
    }

    @Test
    fun `packaged reader calls only annotated Android methods`() {
        val method = Regex("""AndroidBridge\??\.(\w+)\(""")
        val calls = listOf("bridge.js", "foliate/epub.js", "foliate/pdf.js")
            .flatMap { method.namesIn(assets.resolve(it).readText()) }.toSet()
        assertTrue("onEvent" in calls && "registerResource" in calls)
        val exposed = FoliateBookEngine::class.java.declaredClasses.single { it.simpleName == "JsBridge" }
            .declaredMethods.filter { it.isAnnotationPresent(JavascriptInterface::class.java) }
            .map { it.name }.toSet()
        assertEquals(emptySet<String>(), calls - exposed, "Missing Android callbacks")
    }

    @Test
    fun `reader modules and supported lazy imports are present offline`() {
        assertTrue(assets.resolve("reader.html").readText().contains("src=\"./bridge.js\""))
        val optional = setOf("comic-book.js", "fb2.js", "mobi.js", "vendor/fflate.js", "tts.js")
        val imports = Regex("""(?:^import\s+(?:[^\n]+?\s+from\s+)?|import\(\s*)['"]\./([^'"]+)['"]""",
            RegexOption.MULTILINE)
        val visited = mutableSetOf<File>()
        fun visit(module: File) {
            assertTrue(module.isFile, "Missing reader module: $module")
            if (!visited.add(module) || module.parentFile.name in setOf("vendor", "pdfjs")) return
            for (path in imports.namesIn(module.readText())) {
                if (module.name == "view.js" && path in optional) continue
                visit(module.resolveSibling(path))
            }
        }
        visit(assets.resolve("bridge.js"))
        for (path in listOf("opus-overlay.js", "foliate/search.js", "foliate/epub.js", "foliate/pdf.js")) {
            assertTrue(assets.resolve(path) in visited, "Reader no longer imports $path")
        }
    }
}
