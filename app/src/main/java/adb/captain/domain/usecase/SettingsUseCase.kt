/*
 * SPDX-FileCopyrightText: 2026 eatenlamp <https://github.com/eatenlamp>
 * SPDX-License-Identifier: AGPL-3.0-or-later
 *
 * ADB Captain. This ownership notice is part of the source and may not be
 * removed, hidden or replaced without written permission from eatenlamp.
 */

package adb.captain.domain.usecase

import adb.captain.domain.repository.SettingsRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import javax.inject.Inject

/**
 * UseCase для работы с настройками.
 */
class SettingsUseCase @Inject constructor(
    private val repository: SettingsRepository
) {
    fun isDarkTheme(): Flow<Boolean> = repository.isDarkTheme()
    suspend fun setDarkTheme(enabled: Boolean) = repository.setDarkTheme(enabled)

    fun getAppTheme(): Flow<String> = repository.getAppTheme()
    suspend fun setAppTheme(name: String) = repository.setAppTheme(name)

    fun isAutoCompleteEnabled(): Flow<Boolean> = repository.isAutoCompleteEnabled()
    suspend fun setAutoCompleteEnabled(enabled: Boolean) = repository.setAutoCompleteEnabled(enabled)

    fun getLanguage(): Flow<String> = repository.getLanguage()
    suspend fun setLanguage(lang: String) = repository.setLanguage(lang)

    fun hasSeenTutorial(): Flow<Boolean> = repository.hasSeenTutorial()
    suspend fun hasSeenTutorialNow(): Boolean = repository.hasSeenTutorial().first()
    suspend fun setTutorialSeen(seen: Boolean) = repository.setTutorialSeen(seen)

    fun isNewYearThemeEnabled(): Flow<Boolean> = repository.isNewYearThemeEnabled()
    suspend fun setNewYearTheme(enabled: Boolean) = repository.setNewYearTheme(enabled)
}
