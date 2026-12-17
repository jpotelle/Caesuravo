package com.kt.caesuravo.feature.settings

import com.kt.caesuravo.core.resources.uiText
import com.kt.caesuravo.core.resources.LocalizedException
import com.kt.caesuravo.core.resources.UiText
import com.kt.caesuravo.core.resources.R
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.kt.caesuravo.core.datastore.settings.ImportedFont
import com.kt.caesuravo.core.datastore.settings.Setting
import com.kt.caesuravo.core.datastore.settings.SettingsRepository
import com.kt.caesuravo.core.datastore.settings.SettingsRegistry
import com.kt.caesuravo.core.datastore.settings.SettingsSnapshot
import com.kt.caesuravo.core.filesystem.StorageRoots
import com.kt.caesuravo.feature.settings.backup.BackupInspection
import com.kt.caesuravo.feature.settings.backup.BackupManager
import com.kt.caesuravo.feature.settings.backup.AutomaticBackupSettings
import com.kt.caesuravo.feature.settings.backup.AutomaticBackupFrequency
import com.kt.caesuravo.feature.settings.backup.BackupFolderFile
import com.kt.caesuravo.feature.settings.backup.BackupOutcome
import com.kt.caesuravo.feature.settings.backup.InspectOutcome
import com.kt.caesuravo.feature.settings.backup.RestoreOutcome
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import java.util.UUID

sealed interface BackupUiState {
    data object Idle : BackupUiState
    data object Creating : BackupUiState
    data object Restoring : BackupUiState
    data object BackupComplete : BackupUiState
    data class BackupFailed(val message: UiText) : BackupUiState
    data class RestoreFailed(val message: UiText) : BackupUiState
    data class RestoreIncompatible(val message: UiText) : BackupUiState
}

data class BackupFolderFilesState(
    val loading: Boolean = false,
    val files: List<BackupFolderFile> = emptyList(),
    val error: UiText? = null,
)

sealed interface RestorePreviewState {
    data object Idle : RestorePreviewState
    data object Loading : RestorePreviewState
    data class Ready(val uri: Uri, val inspection: BackupInspection) : RestorePreviewState
    data class Failed(val message: UiText) : RestorePreviewState
}

sealed interface ReaderFontImportState {
    data object Idle : ReaderFontImportState
    data object Working : ReaderFontImportState
    data class Imported(val displayName: String) : ReaderFontImportState
    data class Failed(val message: UiText) : ReaderFontImportState
}

@HiltViewModel
class SettingsViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val settingsRepository: SettingsRepository,
    private val backupManager: BackupManager,
    private val automaticBackupSettings: AutomaticBackupSettings,
    private val storageRoots: StorageRoots,
) : ViewModel() {
    val settings: StateFlow<SettingsSnapshot> = settingsRepository.snapshot
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SettingsSnapshot())

    private val _backupState = MutableStateFlow<BackupUiState>(BackupUiState.Idle)
    val backupState: StateFlow<BackupUiState> = _backupState
    private var folderChoice: Job? = null
    private val checkingFolder = MutableStateFlow(false)
    val automaticBackup = combine(automaticBackupSettings.state, checkingFolder) { state, checking ->
        state.copy(checkingFolder = checking)
    }.stateIn(viewModelScope, SharingStarted.Eagerly, automaticBackupSettings.state.value)
    private val _backupFolderFiles = MutableStateFlow(BackupFolderFilesState())
    val backupFolderFiles: StateFlow<BackupFolderFilesState> = _backupFolderFiles
    private var backupFolderListingJob: Job? = null

    fun refreshBackupFolderFiles() {
        backupFolderListingJob?.cancel()
        if (automaticBackupSettings.state.value.folderUri == null) {
            _backupFolderFiles.value = BackupFolderFilesState()
            return
        }
        backupFolderListingJob = viewModelScope.launch {
            _backupFolderFiles.value = BackupFolderFilesState(loading = true)
            _backupFolderFiles.value = automaticBackupSettings.listBackupFiles().fold(
                onSuccess = { BackupFolderFilesState(files = it) },
                onFailure = { BackupFolderFilesState(error = it.uiText(R.string.settings_error_could_not_read_backup_folder)) },
            )
        }
    }

    fun chooseAutomaticBackupFolder(uri: Uri) {
        if (folderChoice?.isActive == true) return
        folderChoice = viewModelScope.launch {
            checkingFolder.value = true
            try {
                automaticBackupSettings.chooseFolder(uri).onFailure { throwable ->
                    automaticBackupSettings.recordError(throwable.uiText(R.string.settings_error_could_not_use_selected_folder))
                }
            } finally {
                checkingFolder.value = false
            }
        }
    }

    fun setAutomaticBackupKeepCount(count: Int) = automaticBackupSettings.setKeepCount(count)

    fun setAutomaticBackupFrequency(frequency: AutomaticBackupFrequency) {
        automaticBackupSettings.setFrequency(frequency).onFailure { throwable ->
            automaticBackupSettings.recordError(throwable.uiText(R.string.settings_error_could_not_update_backup_schedule))
        }
    }

    fun setAutomaticBackupChargingOnly(enabled: Boolean) {
        automaticBackupSettings.setChargingOnly(enabled).onFailure { throwable ->
            automaticBackupSettings.recordError(throwable.uiText(R.string.settings_error_could_not_update_backup_schedule))
        }
    }

    fun disableAutomaticBackup() {
        folderChoice?.cancel()
        automaticBackupSettings.disable()
        refreshBackupFolderFiles()
    }

    private val _restorePreview = MutableStateFlow<RestorePreviewState>(RestorePreviewState.Idle)
    val restorePreview: StateFlow<RestorePreviewState> = _restorePreview
    private var restoreInspectionJob: Job? = null

    private val _readerFontImportState = MutableStateFlow<ReaderFontImportState>(ReaderFontImportState.Idle)
    val readerFontImportState: StateFlow<ReaderFontImportState> = _readerFontImportState

    fun <T : Any> update(setting: Setting<T>, value: T) {
        viewModelScope.launch {
            if (setting == SettingsRegistry.ReaderFontFamily) {
                settingsRepository.updateReaderCustomFontId(null)
            }
            settingsRepository.update(setting, value)
        }
    }

    fun importReaderFont(source: Uri) {
        viewModelScope.launch {
            _readerFontImportState.value = ReaderFontImportState.Working
            val result = withContext(Dispatchers.IO) { copyReaderFont(context, storageRoots, source) }
            result.fold(
                onSuccess = { font ->
                    // Read through the repository, not `settings.value`: that StateFlow is WhileSubscribed(5s) and
                    // reports the empty default whenever nothing is collecting, which would wipe the existing list.
                    val existingFonts = settingsRepository.snapshot.first().readerImportedFonts
                    // Every import mints a fresh UUID for both id and fileName, so identity can never dedupe.
                    // Re-importing the same face is a replace: match on display name and drop the superseded copy.
                    val updatedFonts = existingFonts.filterNot { it.displayName.equals(font.displayName, ignoreCase = true) } + font
                    settingsRepository.updateReaderImportedFonts(updatedFonts)
                    withContext(Dispatchers.IO) { pruneOrphanFontFiles(storageRoots, updatedFonts) }
                    settingsRepository.updateReaderCustomFontId(font.id)
                    _readerFontImportState.value = ReaderFontImportState.Imported(font.displayName)
                },
                onFailure = { throwable ->
                    _readerFontImportState.value = ReaderFontImportState.Failed(throwable.uiText(R.string.settings_error_could_not_import_font))
                },
            )
        }
    }

    fun selectReaderCustomFont(fontId: String?) {
        viewModelScope.launch { settingsRepository.updateReaderCustomFontId(fontId) }
    }

    fun dismissReaderFontImportState() {
        _readerFontImportState.value = ReaderFontImportState.Idle
    }

    fun reset(setting: Setting<out Any>) {
        viewModelScope.launch { settingsRepository.reset(setting) }
    }

    fun resetAll() {
        viewModelScope.launch { settingsRepository.resetAll() }
    }

    fun createBackup(destination: Uri) {
        if (_backupState.value == BackupUiState.Creating || _backupState.value == BackupUiState.Restoring) return
        _backupState.value = BackupUiState.Creating
        viewModelScope.launch {
            _backupState.value = when (val outcome = backupManager.createBackup(destination)) {
                BackupOutcome.Success -> BackupUiState.BackupComplete
                is BackupOutcome.Failed -> BackupUiState.BackupFailed(outcome.message)
            }
            if (_backupState.value == BackupUiState.BackupComplete) refreshBackupFolderFiles()
        }
    }

    fun restoreBackup(source: Uri) {
        val preview = _restorePreview.value as? RestorePreviewState.Ready ?: return
        if (preview.uri != source || !preview.inspection.isCompatible ||
            _backupState.value == BackupUiState.Creating || _backupState.value == BackupUiState.Restoring) return
        restoreInspectionJob?.cancel()
        _restorePreview.value = RestorePreviewState.Idle
        _backupState.value = BackupUiState.Restoring
        viewModelScope.launch {
            when (val outcome = backupManager.restoreBackup(source)) {
                RestoreOutcome.Success -> Unit // process restarts on success; nothing left to update
                is RestoreOutcome.Incompatible -> _backupState.value = BackupUiState.RestoreIncompatible(outcome.message)
                is RestoreOutcome.Failed -> _backupState.value = BackupUiState.RestoreFailed(outcome.message)
            }
        }
    }

    fun dismissBackupState() {
        _backupState.value = BackupUiState.Idle
    }

    fun inspectRestoreFile(uri: Uri) {
        if (_backupState.value == BackupUiState.Creating || _backupState.value == BackupUiState.Restoring) return
        restoreInspectionJob?.cancel()
        restoreInspectionJob = viewModelScope.launch {
            _restorePreview.value = RestorePreviewState.Loading
            _restorePreview.value = when (val outcome = backupManager.inspectBackup(uri)) {
                is InspectOutcome.Success -> RestorePreviewState.Ready(uri, outcome.inspection)
                is InspectOutcome.Failed -> RestorePreviewState.Failed(outcome.message)
            }
        }
    }

    fun dismissRestorePreview() {
        restoreInspectionJob?.cancel()
        restoreInspectionJob = null
        _restorePreview.value = RestorePreviewState.Idle
    }
}

private val SupportedFontExtensions = setOf("ttf", "otf", "woff", "woff2")

private fun copyReaderFont(context: Context, storageRoots: StorageRoots, source: Uri): Result<ImportedFont> = runCatching {
    val unnamed = context.getString(R.string.settings_reader_imported_font_default_name)
    val displayName = context.contentResolver.displayName(source, unnamed)
    val extension = displayName.substringAfterLast('.', missingDelimiterValue = "")
        .lowercase(Locale.US)
        .takeIf { it in SupportedFontExtensions }
        ?: throw LocalizedException(R.string.settings_error_choose_ttf_otf_woff_woff2_font)
    val id = UUID.randomUUID().toString()
    val fileName = "$id.$extension"
    val destination = storageRoots.fontsDir.resolve(fileName)
    context.contentResolver.openInputStream(source)?.use { input ->
        destination.outputStream().use { output -> input.copyTo(output) }
    } ?: throw LocalizedException(R.string.settings_error_could_not_read_selected_font_file)
    ImportedFont(id = id, displayName = displayName.cleanDisplayName(unnamed), fileName = fileName)
}

/**
 * Deletes every file in the fonts directory no [fonts] entry still points at. Each import writes a new
 * `<uuid>.<ext>` file, so a replaced or dropped entry would otherwise leave its bytes on disk forever with
 * nothing left to reference them.
 */
private fun pruneOrphanFontFiles(storageRoots: StorageRoots, fonts: List<ImportedFont>) {
    val referenced = fonts.mapTo(mutableSetOf()) { it.fileName }
    storageRoots.fontsDir.listFiles()?.forEach { file ->
        if (file.isFile && file.name !in referenced) runCatching { file.delete() }
    }
}

private fun android.content.ContentResolver.displayName(uri: Uri, unnamed: String): String {
    query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
        val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
        if (index >= 0 && cursor.moveToFirst()) {
            val name = cursor.getString(index)
            if (!name.isNullOrBlank()) return name
        }
    }
    return uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() } ?: unnamed
}

private fun String.cleanDisplayName(unnamed: String): String =
    substringBeforeLast('.', missingDelimiterValue = this)
        .replace(Regex("\\s+"), " ")
        .trim()
        .ifBlank { unnamed }
