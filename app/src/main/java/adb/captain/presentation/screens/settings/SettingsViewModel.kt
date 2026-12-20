/*
 * SPDX-FileCopyrightText: 2026 eatenlamp <https://github.com/eatenlamp>
 * SPDX-License-Identifier: AGPL-3.0-or-later
 *
 * ADB Captain. This ownership notice is part of the source and may not be
 * removed, hidden or replaced without written permission from eatenlamp.
 */

package adb.captain.presentation.screens.settings

import adb.captain.R
import adb.captain.domain.model.NewYearSeason
import adb.captain.domain.usecase.SettingsUseCase
import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val useCase: SettingsUseCase,
    @param:ApplicationContext private val context: Context
) : ViewModel() {

    val isDarkTheme: StateFlow<Boolean> = useCase.isDarkTheme()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), true)

    val appTheme: StateFlow<String> = useCase.getAppTheme()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), "TealNavy")

    val isAutoCompleteEnabled: StateFlow<Boolean> = useCase.isAutoCompleteEnabled()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), true)

    val language: StateFlow<String> = useCase.getLanguage()
        .stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5000),
            context.getString(R.string.default_language)
        )

    val isNewYearThemeEnabled: StateFlow<Boolean> = useCase.isNewYearThemeEnabled()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), NewYearSeason.isActive())

    fun setNewYearTheme(enabled: Boolean) {
        viewModelScope.launch { useCase.setNewYearTheme(enabled) }
    }

    fun setDarkTheme(enabled: Boolean) {
        viewModelScope.launch { useCase.setDarkTheme(enabled) }
    }

    fun setAppTheme(name: String) {
        viewModelScope.launch { useCase.setAppTheme(name) }
    }

    fun setAutoCompleteEnabled(enabled: Boolean) {
        viewModelScope.launch { useCase.setAutoCompleteEnabled(enabled) }
    }

    fun setLanguage(lang: String) {
        viewModelScope.launch { useCase.setLanguage(lang) }
    }

    fun markTutorialSeen() {
        viewModelScope.launch { useCase.setTutorialSeen(true) }
    }

    suspend fun hasSeenTutorialNow(): Boolean = useCase.hasSeenTutorialNow()
}
