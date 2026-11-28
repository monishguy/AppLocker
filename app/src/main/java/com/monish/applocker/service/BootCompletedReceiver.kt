package com.monish.applocker.service

import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import com.monish.applocker.App
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * 开机广播：
 * - 系统会在开机后自动重新绑定已启用的无障碍服务，因此普通用户无需额外保活；
 * - Root 用户开启「开机自动恢复」后，用 root 把无障碍服务重新写回系统设置，
 *   解决部分 OEM 开机后清空无障碍授权的问题（实验性）。
 *
 * 不使用前台服务常驻（低功耗，无后台保活窗口）。
 */
class BootCompletedReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context?, intent: Intent?) {
        if (context == null || intent?.action != Intent.ACTION_BOOT_COMPLETED) return
        val app = context.applicationContext as? App ?: return
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val enabled = app.container.settingsRepository.settings.value.rootAutoRestoreEnabled
                if (enabled) {
                    app.container.rootBridge.enableAccessibilityService(
                        ComponentName(context, AppLockAccessibilityService::class.java),
                    )
                }
            } finally {
                pending.finish()
            }
        }
    }
}
