package com.monish.applocker.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import com.monish.applocker.core.model.Credential
import com.monish.applocker.core.model.DarkModeOption
import com.monish.applocker.core.model.GlobalSettings
import com.monish.applocker.core.model.SortMode
import com.monish.applocker.core.prefs.AppJson
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

/** 全局设置仓库（密码凭证、生物识别、排序、主题等）。 */
class SettingsRepository(
    private val dataStore: DataStore<Preferences>,
    scope: CoroutineScope,
) {

    private val key = stringPreferencesKey(KEY_GLOBAL_SETTINGS)

    val settings: StateFlow<GlobalSettings> = dataStore.data
        .catch { emit(emptyPreferences()) }
        .map { prefs -> decode(prefs[key]) }
        .stateIn(scope, SharingStarted.Eagerly, GlobalSettings())

    val current: GlobalSettings get() = settings.value

    suspend fun update(transform: (GlobalSettings) -> GlobalSettings) {
        dataStore.edit { prefs ->
            val updated = transform(decode(prefs[key]))
            prefs[key] = AppJson.encodeToString(GlobalSettings.serializer(), updated)
        }
    }

    suspend fun setCredential(credential: Credential?) = update { it.copy(credential = credential) }

    suspend fun setBiometricEnabled(enabled: Boolean) = update { it.copy(biometricEnabled = enabled) }

    suspend fun setSortMode(mode: SortMode) = update { it.copy(sortMode = mode) }

    suspend fun setDefaultRelockMinutes(minutes: Int) =
        update { it.copy(defaultRelockMinutes = minutes.coerceIn(0, 10)) }

    suspend fun setOnboardingCompleted(completed: Boolean) =
        update { it.copy(onboardingCompleted = completed) }

    suspend fun setRootFeatureEnabled(enabled: Boolean) = update { it.copy(rootFeatureEnabled = enabled) }

    suspend fun setRootAutoRestoreEnabled(enabled: Boolean) =
        update { it.copy(rootAutoRestoreEnabled = enabled) }

    suspend fun setRootClearRecentsOnLeave(enabled: Boolean) =
        update { it.copy(rootClearRecentsOnLeave = enabled) }

    suspend fun setTagDisplayAll(all: Boolean) = update { it.copy(tagDisplayAll = all) }

    suspend fun setDynamicColor(enabled: Boolean) = update { it.copy(dynamicColor = enabled) }

    suspend fun setDarkMode(option: DarkModeOption) = update { it.copy(darkMode = option) }

    suspend fun setAllowScreenshotsInApp(allowed: Boolean) = update { it.copy(allowScreenshotsInApp = allowed) }

    suspend fun setDisguisePreset(preset: com.monish.applocker.core.model.DisguisePreset) =
        update { it.copy(disguisePreset = preset) }

    private fun decode(json: String?): GlobalSettings {
        if (json.isNullOrBlank()) return GlobalSettings()
        return runCatching { AppJson.decodeFromString(GlobalSettings.serializer(), json) }
            .getOrElse { GlobalSettings() }
    }

    companion object {
        private const val KEY_GLOBAL_SETTINGS = "global_settings_v1"
    }
}
