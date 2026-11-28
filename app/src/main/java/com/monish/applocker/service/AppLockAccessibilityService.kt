package com.monish.applocker.service

import android.accessibilityservice.AccessibilityService
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.view.accessibility.AccessibilityEvent
import androidx.core.content.ContextCompat
import com.monish.applocker.App

/**
 * 无障碍服务：唯一的前台应用检测通道，也是低功耗方案里唯一的常驻组件。
 *
 * 系统负责绑定/保活（无需前台服务、无常驻通知）；息屏/亮屏广播在本服务内动态注册，
 * 用来清空解锁会话与恢复保护。
 *
 * 只读取事件里的包名 / 窗口 active 状态，不读取界面内容（服务配置 canRetrieveWindowContent
 * 仅用于 windows 层级判断，代码中不调用 getRoot 系 API）。
 */
class AppLockAccessibilityService : AccessibilityService() {

    private val engine get() = (application as App).container.lockEngine

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                Intent.ACTION_SCREEN_OFF -> engine.onScreenOff()
                Intent.ACTION_USER_PRESENT -> engine.onUserPresent()
            }
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        engine.onServiceConnected(this)
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_USER_PRESENT)
        }
        runCatching {
            ContextCompat.registerReceiver(
                this,
                screenReceiver,
                filter,
                ContextCompat.RECEIVER_NOT_EXPORTED,
            )
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        when (event.eventType) {
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED -> {
                engine.onWindowEvent(event.packageName?.toString())
            }

            AccessibilityEvent.TYPE_WINDOWS_CHANGED -> {
                val pkg = event.packageName?.toString() ?: currentActivePackage()
                engine.onWindowEvent(pkg)
            }
        }
    }

    override fun onInterrupt() = Unit

    override fun onUnbind(intent: Intent?): Boolean {
        runCatching { unregisterReceiver(screenReceiver) }
        engine.onServiceDestroyed()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        runCatching { unregisterReceiver(screenReceiver) }
        super.onDestroy()
    }

    /** 当前 active 窗口所属应用（用于事件不带包名时兜底）。 */
    private fun currentActivePackage(): String? = runCatching {
        windows.firstOrNull { it.isActive }?.root?.packageName?.toString()
    }.getOrNull()
}
