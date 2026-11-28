package com.monish.applocker.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import kotlinx.coroutines.flow.first

/**
 * 口令错误限流：失败次数与冷却截止时间持久化（杀进程不清零）。
 *
 * 策略：累计失败 5 次 → 冷却 30s；10 次 → 5 分钟；15 次及以上 → 15 分钟（上限）。
 */
class AttemptLimiter(private val dataStore: DataStore<Preferences>) {

    data class State(val failures: Int = 0, val cooldownUntilWall: Long = 0L) {
        fun remainingSeconds(now: Long = System.currentTimeMillis()): Int =
            ((cooldownUntilWall - now) / 1000L).toInt().coerceAtLeast(0)

        val isCoolingDown: Boolean get() = remainingSeconds() > 0
    }

    suspend fun state(scope: String): State {
        val prefs = dataStore.data.first()
        return State(
            failures = prefs[intPreferencesKey(keyFailures(scope))] ?: 0,
            cooldownUntilWall = prefs[longPreferencesKey(keyCooldown(scope))] ?: 0L,
        )
    }

    /** 记录一次失败，返回更新后的状态（含可能的冷却）。 */
    suspend fun recordFailure(scope: String): State {
        var newState = State()
        dataStore.edit { prefs ->
            val failures = (prefs[intPreferencesKey(keyFailures(scope))] ?: 0) + 1
            val cooldownMillis = when {
                failures >= 15 -> 15 * 60_000L
                failures >= 10 -> 5 * 60_000L
                failures >= 5 -> 30_000L
                else -> 0L
            }
            val until = if (cooldownMillis > 0) System.currentTimeMillis() + cooldownMillis else 0L
            prefs[intPreferencesKey(keyFailures(scope))] = failures
            prefs[longPreferencesKey(keyCooldown(scope))] = until
            newState = State(failures, until)
        }
        return newState
    }

    suspend fun reset(scope: String) {
        dataStore.edit { prefs ->
            prefs.remove(intPreferencesKey(keyFailures(scope)))
            prefs.remove(longPreferencesKey(keyCooldown(scope)))
        }
    }

    companion object {
        const val SCOPE_GLOBAL = "global"
        fun scopeForApp(packageName: String): String = "app:$packageName"

        private fun keyFailures(scope: String) = "attempt_failures_$scope"
        private fun keyCooldown(scope: String) = "attempt_cooldown_$scope"
    }
}
