package com.monish.applocker.di

import android.app.Application
import com.monish.applocker.core.prefs.appLockerDataStore
import com.monish.applocker.core.root.RootBridge
import com.monish.applocker.core.util.AppBlacklist
import com.monish.applocker.data.AppConfigRepository
import com.monish.applocker.data.AttemptLimiter
import com.monish.applocker.data.InstalledAppsRepository
import com.monish.applocker.data.SessionRepository
import com.monish.applocker.data.SettingsRepository
import com.monish.applocker.domain.CredentialManager
import com.monish.applocker.domain.LockEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/**
 * 轻量手动依赖容器（个人项目，不引入 Hilt/Koin）。
 *
 * 所有成员惰性或即时创建，进程内单例；AccessibilityService / Activity / Compose 共用。
 */
class AppContainer(private val app: Application) {

    /** 应用级协程作用域：CPU/IO 工作由此发起，跟随进程生命周期。 */
    val appScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val dataStore = app.appLockerDataStore

    val settingsRepository: SettingsRepository by lazy { SettingsRepository(dataStore, appScope) }

    val appConfigRepository: AppConfigRepository by lazy { AppConfigRepository(dataStore, appScope) }

    val installedAppsRepository: InstalledAppsRepository by lazy { InstalledAppsRepository(app, appScope) }

    val sessionRepository: SessionRepository by lazy { SessionRepository() }

    val attemptLimiter: AttemptLimiter by lazy { AttemptLimiter(dataStore) }

    val credentialManager: CredentialManager by lazy {
        CredentialManager(settingsRepository, appConfigRepository, attemptLimiter)
    }

    val blacklist: AppBlacklist by lazy { AppBlacklist(app) }

    val rootBridge: RootBridge by lazy { RootBridge() }

    /** 锁定引擎：唯一决策中心（无障碍事件、盾、解锁页、会话）。 */
    val lockEngine: LockEngine by lazy { LockEngine(app, this) }
}
