package com.kt.caesuravo.feature.onboarding

import android.os.Build
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.kt.caesuravo.core.datastore.settings.SettingsRegistry
import com.kt.caesuravo.core.datastore.settings.SettingsRepository
import com.kt.caesuravo.core.designsystem.theme.DisplayProfile
import com.kt.caesuravo.core.designsystem.theme.EinkPalette
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.launch

@HiltViewModel
class OnboardingViewModel @Inject constructor(
    private val settingsRepository: SettingsRepository,
) : ViewModel() {
    /** The phone's own model name ("Pixel 9"), a sensible start the reader can change. */
    val suggestedDeviceName: String = Build.MODEL.orEmpty().trim().ifBlank { SettingsRegistry.DeviceName.defaultValue }

    fun chooseDisplayProfile(profile: DisplayProfile) {
        viewModelScope.launch {
            settingsRepository.update(SettingsRegistry.DisplayProfile, profile)
        }
    }

    fun chooseEinkPalette(palette: EinkPalette) {
        viewModelScope.launch { settingsRepository.update(SettingsRegistry.EinkPalette, palette) }
    }

    /** Saves this device's local statistics label and marks onboarding complete. */
    fun complete(deviceName: String) {
        viewModelScope.launch {
            deviceName.trim().takeIf { it.isNotEmpty() }?.let { settingsRepository.update(SettingsRegistry.DeviceName, it) }
            settingsRepository.updateOnboardingCompleted(true)
        }
    }
}
