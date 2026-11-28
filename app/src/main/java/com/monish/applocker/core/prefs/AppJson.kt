package com.monish.applocker.core.prefs

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.serialization.json.Json

/** 全局 DataStore（单文件，所有配置以 JSON 字符串形式存放在各自的 key 下）。 */
val Context.appLockerDataStore: DataStore<Preferences> by preferencesDataStore(name = "applocker_prefs")

/** 全局 JSON 配置：允许字段演进（ignoreUnknownKeys），默认值参与编码。 */
val AppJson: Json = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
    prettyPrint = false
}
