package com.kt.caesuravo.feature.settings.backup

import com.kt.caesuravo.core.resources.UiText
import com.kt.caesuravo.core.database.supportsDatabase

data class BackupManifest(
    val appVersion: String,
    val backupFormatVersion: Int,
    val databaseVersion: Int,
    val createdAt: Long,
)

sealed interface BackupOutcome {
    data object Success : BackupOutcome
    data class Failed(val message: UiText) : BackupOutcome
}

sealed interface RestoreOutcome {
    data object Success : RestoreOutcome
    data class Incompatible(val message: UiText) : RestoreOutcome
    data class Failed(val message: UiText) : RestoreOutcome
}

data class BackupInspection(
    val manifest: BackupManifest,
    val bookCount: Int,
    val annotationCount: Int,
    val settingsCount: Int,
    val totalBytes: Long,
    val isNewerFormat: Boolean,
    val isNewerDatabase: Boolean,
    /** Null for older archives that did not include reader customizations. */
    val importedFontCount: Int? = null,
    val availableBytes: Long = Long.MAX_VALUE,
    val pronunciationBookCount: Int = 0,
) {
    val hasStagingSpace: Boolean get() = availableBytes >= totalBytes
    val isCompatible: Boolean get() = !isNewerFormat && !isNewerDatabase && supportsDatabase(manifest.databaseVersion)
}

sealed interface InspectOutcome {
    data class Success(val inspection: BackupInspection) : InspectOutcome
    data class Failed(val message: UiText) : InspectOutcome
}
