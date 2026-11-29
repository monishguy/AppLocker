package com.monish.applocker

import android.app.Application
import android.app.NotificationManager
import android.content.Intent
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import com.monish.applocker.di.AppContainer
import com.monish.applocker.ui.decoy.FakeUninstallActivity

class App : Application() {

    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        cleanupLegacyForegroundNotification()
        registerFakeUninstallShortcut()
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

    /**
     * 注册「极速卸载」动态 shortcut（长按桌面图标可见）。
     *
     * 幂等：已存在同 id 的 shortcut 时走 updateShortcuts，否则 pushDynamicShortcut；
     * 任何异常（启动器不支持、限流、数据异常）都被吞掉，绝不影响应用启动。
     * 静态兜底见 res/xml/shortcuts.xml（挂在 LauncherDefault 与 4 个伪装 alias 上）。
     */
    private fun registerFakeUninstallShortcut() {
        runCatching {
            val shortcut = buildFakeUninstallShortcut()
            val existing = runCatching {
                ShortcutManagerCompat.getShortcuts(
                    this,
                    ShortcutManagerCompat.FLAG_MATCH_DYNAMIC or ShortcutManagerCompat.FLAG_MATCH_PINNED,
                )
            }.getOrDefault(emptyList<ShortcutInfoCompat>())
            val updated = existing.any { it.id == FAKE_UNINSTALL_SHORTCUT_ID } &&
                runCatching {
                    ShortcutManagerCompat.updateShortcuts(this, listOf(shortcut))
                }.getOrDefault(false)
            if (!updated) {
                ShortcutManagerCompat.pushDynamicShortcut(this, shortcut)
            }
        }
    }

    private fun buildFakeUninstallShortcut(): ShortcutInfoCompat {
        val intent = Intent(this, FakeUninstallActivity::class.java).apply {
            // ShortcutInfo 要求 intent 带 action；显式组件保证不会被其它应用劫持。
            action = Intent.ACTION_VIEW
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return ShortcutInfoCompat.Builder(this, FAKE_UNINSTALL_SHORTCUT_ID)
            .setShortLabel(getString(R.string.shortcut_fake_uninstall_short))
            .setLongLabel(getString(R.string.shortcut_fake_uninstall_long))
            .setIcon(IconCompat.createWithResource(this, R.drawable.ic_shortcut_uninstall))
            .setIntent(intent)
            .setRank(0)
            .build()
    }

    private companion object {
        const val LEGACY_NOTIFICATION_ID = 1001
        const val LEGACY_CHANNEL_ID = "guard_status"
        const val FAKE_UNINSTALL_SHORTCUT_ID = "fake_uninstall"
    }
}
