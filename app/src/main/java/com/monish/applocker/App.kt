package com.monish.applocker

import android.app.Application
import android.app.NotificationManager
import com.monish.applocker.di.AppContainer

class App : Application() {

    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        cleanupLegacyForegroundNotification()
    }

    /**
     * 旧版本曾使用前台服务保活（常驻通知 id=1001 / channel=guard_status）。
     * 新版本已移除前台服务，这里做一次性清理，避免升级后通知栏残留无法滑除的旧通知。
     */
    private fun cleanupLegacyForegroundNotification() {
        runCatching {
            val manager = getSystemService(NotificationManager::class.java) ?: return
            manager.cancel(LEGACY_NOTIFICATION_ID)
            manager.deleteNotificationChannel(LEGACY_CHANNEL_ID)
        }
    }

    private companion object {
        const val LEGACY_NOTIFICATION_ID = 1001
        const val LEGACY_CHANNEL_ID = "guard_status"
    }
}
