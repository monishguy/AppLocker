package com.monish.applocker.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import com.monish.applocker.core.model.AppFeatures
import com.monish.applocker.core.model.Credential
import com.monish.applocker.core.model.PerAppConfig
import com.monish.applocker.core.prefs.AppJson
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer

/** 每个应用的配置仓库（锁定状态、5 项功能、独立密码、时间戳）。 */
class AppConfigRepository(
    private val dataStore: DataStore<Preferences>,
    scope: CoroutineScope,
) {

    private val key = stringPreferencesKey(KEY_APP_CONFIGS)
    private val mapSerializer = MapSerializer(String.serializer(), PerAppConfig.serializer())

    val configs: StateFlow<Map<String, PerAppConfig>> = dataStore.data
        .catch { emit(emptyPreferences()) }
        .map { prefs -> decode(prefs[key]) }
        .stateIn(scope, SharingStarted.Eagerly, emptyMap())

    val current: Map<String, PerAppConfig> get() = configs.value

    fun configFor(packageName: String): PerAppConfig =
        current[packageName] ?: PerAppConfig(packageName = packageName)

    fun lockedPackages(): Set<String> =
        current.values.asSequence().filter { it.locked }.map { it.packageName }.toSet()

    fun interceptNotificationPackages(): Set<String> =
        current.values.asSequence()
            .filter { it.locked && it.features.interceptNotifications }
            .map { it.packageName }
            .toSet()

    suspend fun updateConfig(packageName: String, transform: (PerAppConfig) -> PerAppConfig) {
        dataStore.edit { prefs ->
            val map = decode(prefs[key]).toMutableMap()
            val existing = map[packageName] ?: PerAppConfig(packageName = packageName, addedAt = System.currentTimeMillis())
            map[packageName] = transform(existing)
            prefs[key] = AppJson.encodeToString(mapSerializer, map)
        }
    }

    suspend fun setLocked(packageName: String, locked: Boolean) = updateConfig(packageName) { config ->
        config.copy(locked = locked)
    }

    suspend fun setFeature(packageName: String, transform: (AppFeatures) -> AppFeatures) =
        updateConfig(packageName) { config -> config.copy(features = transform(config.features)) }

    suspend fun setRelockMinutes(packageName: String, minutes: Int) = setFeature(packageName) {
        it.copy(relockMinutes = minutes.coerceIn(0, 10))
    }

    suspend fun setIndependentCredential(packageName: String, credential: Credential?) =
        updateConfig(packageName) { config -> config.copy(independentCredential = credential) }

    suspend fun markUnlocked(packageName: String, atWallClock: Long = System.currentTimeMillis()) =
        updateConfig(packageName) { config -> config.copy(lastUnlockAt = atWallClock) }

    suspend fun remove(packageName: String) {
        dataStore.edit { prefs ->
            val map = decode(prefs[key]).toMutableMap()
            map.remove(packageName)
            prefs[key] = AppJson.encodeToString(mapSerializer, map)
        }
    }

    /** 批量改功能（多选批量操作使用）：对多个包应用同一个 transform。 */
    suspend fun batchUpdateFeatures(
        packageNames: Collection<String>,
        transform: (AppFeatures) -> AppFeatures,
    ) {
        if (packageNames.isEmpty()) return
        dataStore.edit { prefs ->
            val map = decode(prefs[key]).toMutableMap()
            val now = System.currentTimeMillis()
            packageNames.forEach { pkg ->
                val existing = map[pkg] ?: PerAppConfig(packageName = pkg, addedAt = now)
                map[pkg] = existing.copy(features = transform(existing.features))
            }
            prefs[key] = AppJson.encodeToString(mapSerializer, map)
        }
    }

    /** 批量上锁 / 取消上锁。 */
    suspend fun batchSetLocked(packageNames: Collection<String>, locked: Boolean) {
        if (packageNames.isEmpty()) return
        dataStore.edit { prefs ->
            val map = decode(prefs[key]).toMutableMap()
            val now = System.currentTimeMillis()
            packageNames.forEach { pkg ->
                val existing = map[pkg] ?: PerAppConfig(packageName = pkg, addedAt = now)
                map[pkg] = existing.copy(locked = locked)
            }
            prefs[key] = AppJson.encodeToString(mapSerializer, map)
        }
    }

    /** 一括添加：把一组包加入配置（默认未上锁，用于「添加应用」页）。 */
    suspend fun ensureAdded(packageNames: Collection<String>) {
        if (packageNames.isEmpty()) return
        dataStore.edit { prefs ->
            val map = decode(prefs[key]).toMutableMap()
            val now = System.currentTimeMillis()
            packageNames.forEach { pkg ->
                if (pkg !in map) {
                    map[pkg] = PerAppConfig(packageName = pkg, addedAt = now)
                }
            }
            prefs[key] = AppJson.encodeToString(mapSerializer, map)
        }
    }

    /** 清空所有应用配置（重置数据使用）。 */
    suspend fun clearAll() {
        dataStore.edit { prefs -> prefs.remove(key) }
    }

    /** 应用被卸载：移出已添加列表；保留配置 30 天便于重装恢复（由调用方决定是否 remove）。 */
    suspend fun purgeOrphanedConfigs(installedPackages: Set<String>) {
        dataStore.edit { prefs ->
            val map = decode(prefs[key]).toMutableMap()
            val iterator = map.entries.iterator()
            while (iterator.hasNext()) {
                val entry = iterator.next()
                if (entry.key !in installedPackages) {
                    iterator.remove()
                }
            }
            prefs[key] = AppJson.encodeToString(mapSerializer, map)
        }
    }

    private fun decode(json: String?): Map<String, PerAppConfig> {
        if (json.isNullOrBlank()) return emptyMap()
        return runCatching { AppJson.decodeFromString(mapSerializer, json) }
            .getOrElse { emptyMap() }
    }

    companion object {
        private const val KEY_APP_CONFIGS = "app_configs_v1"
    }
}
