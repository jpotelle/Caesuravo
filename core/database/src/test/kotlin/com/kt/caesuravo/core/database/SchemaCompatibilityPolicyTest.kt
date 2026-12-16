package com.kt.caesuravo.core.database

import java.io.File
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Guards the upgrade promise: Caesuravo 0.1.0 (schema 3) is the compatibility floor, so every later schema must have
 * an exported definition and the live database may never silently fall back to dropping user data.
 */
class SchemaCompatibilityPolicyTest {
    private val schemaDir = File("schemas/com.kt.caesuravo.core.database.CaesuravoDatabase")

    @Test
    fun `every schema from the 0_1_0 baseline to the current version is exported`() {
        for (version in 3..DATABASE_VERSION) {
            val file = File(schemaDir, "$version.json")
            assertTrue(file.isFile, "Missing exported schema $version.json; never delete or edit historical schemas")
            assertTrue(file.readText().contains("\"version\": $version"), "$version.json declares another version")
        }
    }

    @Test
    fun `a schema version is only added together with its exported definition`() {
        assertTrue(File(schemaDir, "$DATABASE_VERSION.json").isFile)
        assertFalse(File(schemaDir, "${DATABASE_VERSION + 1}.json").exists(), "Exported schema is ahead of DATABASE_VERSION")
    }

    @Test
    fun `the database is never built with a destructive migration fallback`() {
        val sources = File("src/main").walkTopDown().filter { it.extension == "kt" }
        val offenders = sources.filter { it.readText().contains("fallbackToDestructiveMigration") }.map { it.name }.toList()
        assertEquals(emptyList<String>(), offenders)
    }
}
