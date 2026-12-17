package com.kt.caesuravo.feature.settings.backup

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class AutomaticBackupTest {
    @Test
    fun rotationOrdersBothFilenamePrefixesByTime() {
        val names = listOf("caesuravo-auto-1790060400000.zip", "Caesuravo-auto-1790060401000.zip")
        assertEquals(names.last(), names.maxBy(::automaticBackupTimestamp))
    }

    @Test
    fun verificationDetectsPartialOrCorruptedCopies() = kotlinx.coroutines.runBlocking {
        val bytes = ByteArray(140_123) { it.toByte() }
        val expected = java.security.MessageDigest.getInstance("SHA-256").digest(bytes)
        assertTrue(matchesBackupDigest(bytes.inputStream(), expected))
        assertFalse(matchesBackupDigest(bytes.copyOf(bytes.size - 1).inputStream(), expected))
        bytes[70_000] = 0
        assertFalse(matchesBackupDigest(bytes.inputStream(), expected))
    }

    @Test
    fun frequencyChoicesUseStableDayIntervalsAndDefaultToDailyForExistingUsers() {
        assertEquals(1L, AutomaticBackupFrequency.DAILY.intervalDays)
        assertEquals(7L, AutomaticBackupFrequency.WEEKLY.intervalDays)
        assertEquals(30L, AutomaticBackupFrequency.EVERY_30_DAYS.intervalDays)
        assertEquals(AutomaticBackupFrequency.DAILY, AutomaticBackupFrequency.fromStored(null))
        assertEquals(AutomaticBackupFrequency.WEEKLY, AutomaticBackupFrequency.fromStored("WEEKLY"))
        assertEquals(AutomaticBackupFrequency.DAILY, AutomaticBackupFrequency.fromStored("UNKNOWN"))
    }

    @Test
    fun rotationRecognizesOnlyTimestampedAutomaticArchives() {
        assertTrue(isAutomaticBackupFile("Caesuravo-auto-1790060400000.zip"))
        assertTrue(isAutomaticBackupFile("caesuravo-auto-1790060400000.zip"))
        assertFalse(isAutomaticBackupFile("caesuravo-backup-2026-09-22.zip"))
        assertFalse(isAutomaticBackupFile("Caesuravo-auto-.zip"))
        assertFalse(isAutomaticBackupFile("Caesuravo-auto-1790060400000.txt"))
        assertFalse(isAutomaticBackupFile("Caesuravo-auto-1790060400000.zip.old"))
        assertFalse(isAutomaticBackupFile("Caesuravo-auto-1790060400000.zip.pending"))
        assertFalse(isAutomaticBackupFile("caesuravo-auto-.zip"))
        assertFalse(isAutomaticBackupFile("caesuravo-auto-1790060400000.txt"))
        assertFalse(isAutomaticBackupFile("caesuravo-auto-1790060400000.zip.old"))
        assertTrue(isAutomaticBackupPendingFile("caesuravo-auto-1790060400000.zip.pending"))
        assertTrue(isAutomaticBackupPendingFile("Caesuravo-auto-1790060400000.zip.pending"))
    }

    @Test
    fun fileDateUsesProviderTimestampThenAutomaticFilenameAsFallback() {
        assertEquals(1_790_060_400_000L, backupFileTimestamp("Caesuravo-auto-1790060400000.zip", 0L))
        assertEquals(1_790_060_500_000L, backupFileTimestamp("caesuravo-auto-1790060400000.zip", 1_790_060_500_000L))
        assertEquals(1_790_060_400_000L, backupFileTimestamp("caesuravo-auto-1790060400000.zip", 0L))
        assertEquals(0L, backupFileTimestamp("other.zip", 0L))
    }

    @Test
    fun folderListIncludesCompletedZipFilesAndExcludesPendingWrites() {
        assertTrue(isBackupFolderDisplayFile("Caesuravo-auto-1790060400000.zip"))
        assertTrue(isBackupFolderDisplayFile("caesuravo-auto-1790060400000.zip"))
        assertTrue(isBackupFolderDisplayFile("my-manual-backup.ZIP"))
        assertFalse(isBackupFolderDisplayFile("caesuravo-auto-1790060400000.zip.pending"))
        assertFalse(isBackupFolderDisplayFile("notes.txt"))
    }
}
