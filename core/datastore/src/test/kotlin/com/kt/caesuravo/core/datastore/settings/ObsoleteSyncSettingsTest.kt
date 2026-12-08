package com.kt.caesuravo.core.datastore.settings

import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.mutablePreferencesOf
import androidx.datastore.preferences.core.preferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ObsoleteSyncSettingsTest {
    @Test
    fun legacySyncSettingsAreRemovedButTheLocalDeviceNameIsKept() = runBlocking {
        val deviceNameKey = stringPreferencesKey(SettingsRegistry.DeviceName.key)
        val stored = preferencesOf(
            booleanPreferencesKey("sync.github_enabled") to true,
            booleanPreferencesKey("sync.background_full_sync") to true,
            stringPreferencesKey("sync.github_owner") to "owner",
            stringPreferencesKey("sync.github_repository") to "library",
            stringPreferencesKey("sync.github_branch") to "main",
            stringPreferencesKey("sync.github_token") to "obsolete-token",
            stringPreferencesKey("sync.github_passphrase") to "obsolete-passphrase",
            intPreferencesKey("sync.reading_auto_sync_pages") to 3,
            stringPreferencesKey("sync.launch_reading_progress_check_marker") to """{"bookId":1}""",
            deviceNameKey to "My Palma",
        )

        assertTrue(RemoveObsoleteGitHubSyncSettingsMigration.shouldMigrate(stored))
        val migrated = RemoveObsoleteGitHubSyncSettingsMigration.migrate(stored)

        assertFalse(RemoveObsoleteGitHubSyncSettingsMigration.shouldMigrate(migrated))
        assertNull(migrated[booleanPreferencesKey("sync.github_enabled")])
        assertNull(migrated[booleanPreferencesKey("sync.background_full_sync")])
        assertNull(migrated[stringPreferencesKey("sync.github_owner")])
        assertNull(migrated[stringPreferencesKey("sync.github_repository")])
        assertNull(migrated[stringPreferencesKey("sync.github_branch")])
        assertNull(migrated[stringPreferencesKey("sync.github_token")])
        assertNull(migrated[stringPreferencesKey("sync.github_passphrase")])
        assertNull(migrated[intPreferencesKey("sync.reading_auto_sync_pages")])
        assertNull(migrated[stringPreferencesKey("sync.launch_reading_progress_check_marker")])
        assertEquals("My Palma", migrated[deviceNameKey])
    }

    @Test
    fun restoringLegacySettingsDoesNotRecreateSyncCredentials() {
        val preferences = mutablePreferencesOf()
        preferences.importSettings(
            mapOf(
                "sync.github_enabled" to "true",
                "sync.github_owner" to "owner",
                "sync.github_repository" to "library",
                "sync.github_token" to "obsolete-token",
                "sync.github_passphrase" to "obsolete-passphrase",
                SettingsRegistry.DeviceName.key to "My Palma",
            ),
        )

        assertNull(preferences[booleanPreferencesKey("sync.github_enabled")])
        assertNull(preferences[stringPreferencesKey("sync.github_owner")])
        assertNull(preferences[stringPreferencesKey("sync.github_repository")])
        assertNull(preferences[stringPreferencesKey("sync.github_token")])
        assertNull(preferences[stringPreferencesKey("sync.github_passphrase")])
        assertEquals("My Palma", preferences[stringPreferencesKey(SettingsRegistry.DeviceName.key)])
        assertFalse(SettingsRegistry.persisted.any { it.key.startsWith("sync.github") })
    }
}
