package com.kt.caesuravo.reader.web

import java.io.File
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ReaderBridgeContractTest {
    @Test
    fun `bundled bridge exposes the current reader contract`() {
        val bridge = File("src/main/assets/bridge.js").readText()

        assertTrue(bridge.contains("window.CaesuravoReader ="))
        assertFalse(bridge.contains("window.VayanaReader"))
    }
}
