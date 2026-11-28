package com.monish.applocker.service

import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import com.monish.applocker.App

/**
 * 通知拦截：对开启「拦截通知」的已上锁应用，收到通知后立即取消。
 *
 * 限制（产品需如实告知）：
 * - 需要用户在系统设置授予「通知使用权」；
 * - 首次通知可能短暂闪现；前台服务/媒体等持续通知可能被重新发出；
 * - 系统通知（来电、闹钟等）不在拦截范围。
 */
class NotificationGuardService : NotificationListenerService() {

    private val container get() = (application as App).container

    override fun onListenerConnected() {
        super.onListenerConnected()
        Log.i(TAG, "notification listener connected")
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        val notification = sbn ?: return
        val packageName = notification.packageName ?: return
        if (packageName in container.appConfigRepository.interceptNotificationPackages()) {
            runCatching { cancelNotification(notification.key) }
                .onFailure { Log.w(TAG, "cancel notification failed: ${notification.key}", it) }
        }
    }

    companion object {
        private const val TAG = "NotificationGuard"
    }
}
