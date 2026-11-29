package com.monish.applocker.domain

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import com.monish.applocker.data.SessionRepository
import com.monish.applocker.di.AppContainer
import com.monish.applocker.ui.shield.WindowShieldController
import com.monish.applocker.ui.unlock.UnlockContract
import kotlinx.coroutines.launch

/**
 * 锁定引擎：全应用唯一的决策中心。
 *
 * 职责：
 * 1. 接收无障碍窗口事件 → 判断顶层包是否被锁、会话是否有效；
 * 2. 需要锁定时立即显示全屏盾，并拉起 [com.monish.applocker.ui.unlock.UnlockActivity]；
 * 3. 维护「解锁会话」：解锁成功后放行；离开前台记录 leftAt；按策略惰性重锁；
 * 4. 息屏/服务重建/进程死亡 → 全部重锁（安全默认）。
 *
 * 线程模型：所有方法都在主线程调用（AccessibilityService 回调、Activity 生命周期、
 * 广播接收器均为主线程）。图标加载等 IO 通过 [AppContainer.appScope] 异步完成后回主线程。
 */
class LockEngine(
    private val appContext: Context,
    private val container: AppContainer,
) {

    private val mainHandler = Handler(Looper.getMainLooper())
    private val shield = WindowShieldController(appContext)
    private val ownPackage = appContext.packageName

    private var accessibilityService: AccessibilityService? = null

    /** 当前正在显示解锁页（或盾）的包名。 */
    var currentPromptPackage: String? = null
        private set

    private var promptedAtUptime = 0L
    private var lastTopPackage: String? = null

    /** 无障碍服务是否就绪（保护是否生效）。 */
    val isServiceReady: Boolean get() = accessibilityService != null

    // ---------------------------------------------------------------- 生命周期

    fun onServiceConnected(service: AccessibilityService) {
        accessibilityService = service
        // 注意：服务重连不应该清空解锁会话（用户可能正在解锁过程中，或系统/测试工具
        // 临时重绑了无障碍服务）。进程死亡时会话随内存丢失，已天然全部重锁。
        // 重连后延迟重新校验当前前台窗口，避免重连期间漏锁。
        mainHandler.removeCallbacks(reevaluateRunnable)
        mainHandler.postDelayed(reevaluateRunnable, 300)
        Log.i(TAG, "accessibility connected")
    }

    fun onServiceDestroyed() {
        accessibilityService = null
        currentPromptPackage = null
        shield.hide()
        mainHandler.removeCallbacks(reevaluateRunnable)
        // 不清空会话：系统可能临时解绑/重绑无障碍服务（如无障碍开关刷新、测试工具注册）。
        // 真正的保护中断由“重连后重新校验 + 失效告警”兜底。
        Log.i(TAG, "accessibility destroyed")
    }

    private val reevaluateRunnable = Runnable { reevaluateTopWindow() }

    fun onScreenOff() {
        container.sessionRepository.clearAll()
        shield.hide()
        // 息屏也视作离开前台：root 隐私增强开启时清理最近任务缩略图。
        lastTopPackage?.let { pkg ->
            container.appConfigRepository.current[pkg]?.let { config ->
                if (config.locked) maybeClearRecentTask(pkg)
            }
        }
        Log.i(TAG, "screen off -> relock all")
    }

    /** 息屏解锁后回到前台：重新检查当前顶部窗口（防止绕过）。 */
    fun onUserPresent() {
        reevaluateTopWindow()
    }

    // ---------------------------------------------------------------- 事件入口

    fun onWindowEvent(packageName: String?) {
        if (packageName.isNullOrBlank()) return
        if (packageName == ownPackage) return // 本应用（含解锁页/主界面）自身事件忽略
        val now = SystemClock.elapsedRealtime()

        // 顶层包发生变化 → 上一个被锁应用视为「离开前台」
        val previousTop = lastTopPackage
        if (previousTop != packageName) {
            lastTopPackage = packageName
            if (previousTop != null) handleLeftForeground(previousTop, now)
        }

        val config = container.appConfigRepository.current[packageName] ?: return
        if (!config.locked) return
        if (container.blacklist.isProtected(packageName)) return
        if (packageName == currentPromptPackage) return

        val session = container.sessionRepository.session(packageName)
        if (!SessionRepository.shouldLock(config, session, now)) {
            if (currentPromptPackage == null) shield.hide()
            return
        }
        prompt(packageName)
    }

    private fun handleLeftForeground(packageName: String, nowUptime: Long) {
        val config = container.appConfigRepository.current[packageName] ?: return
        if (!config.locked) return
        val immediate = config.features.relockMinutes <= 0
        container.sessionRepository.onLeftForeground(packageName, nowUptime, immediate)
        maybeClearRecentTask(packageName)
    }

    /**
     * Root 隐私增强：被锁应用离开前台后销毁其最近任务（连同缩略图），避免最近任务泄露内容。
     * 代价：应用冷启动、后台状态/下载可能中断；因此默认关闭，需用户在 Root 设置中开启。
     */
    private fun maybeClearRecentTask(packageName: String) {
        val settings = container.settingsRepository.current
        if (!settings.rootClearRecentsOnLeave || !settings.rootFeatureEnabled) return
        if (container.blacklist.isProtected(packageName)) return
        if (container.appConfigRepository.current[packageName]?.locked != true) return
        container.appScope.launch {
            runCatching { container.rootBridge.removeRecentTask(packageName) }
        }
    }

    // ---------------------------------------------------------------- 解锁页回调

    fun onUnlockActivityResumed(packageName: String) {
        if (currentPromptPackage == packageName) {
            shield.hide()
        }
    }

    /** 解锁页消失（无论成功与否）。 */
    fun onUnlockActivityFinished(packageName: String, unlocked: Boolean) {
        if (currentPromptPackage == packageName) {
            currentPromptPackage = null
            shield.hide()
        }
        if (unlocked) {
            lastTopPackage = packageName
        }
    }

    /** 验证成功：建立会话、放行、撤盾。由 UnlockActivity 调用。 */
    fun grantUnlock(packageName: String) {
        currentPromptPackage = null
        lastTopPackage = packageName
        container.sessionRepository.grant(packageName)
        shield.hide()
        container.appScope.launch {
            runCatching { container.appConfigRepository.markUnlocked(packageName) }
        }
        Log.i(TAG, "unlocked: $packageName")
    }

    /** 盾被点击（Activity 启动被系统拦截等异常时的手动重试）。 */
    fun onShieldClicked() {
        val pkg = currentPromptPackage ?: return
        launchUnlockActivity(pkg)
    }

    /** 用户对某应用执行「立即上锁」。 */
    fun lockNow(packageName: String) {
        container.sessionRepository.clear(packageName)
        if (lastTopPackage == packageName) {
            prompt(packageName)
        }
    }

    fun lockAllNow() {
        container.sessionRepository.clearAll()
        lastTopPackage?.let { pkg ->
            val config = container.appConfigRepository.current[pkg]
            if (config?.locked == true) prompt(pkg)
        }
    }

    /** 从设置/权限页返回或系统事件后，重新校验当前顶部窗口。 */
    fun reevaluateTopWindow() {
        val service = accessibilityService ?: return
        val pkg = runCatching { service.rootInActiveWindow?.packageName?.toString() }.getOrNull()
        if (pkg != null) onWindowEvent(pkg)
    }

    // ---------------------------------------------------------------- 内部

    private fun prompt(packageName: String) {
        val now = SystemClock.elapsedRealtime()
        if (currentPromptPackage == packageName && now - promptedAtUptime < PROMPT_DEBOUNCE_MS) return
        currentPromptPackage = packageName
        promptedAtUptime = now

        val label = container.installedAppsRepository.labelFor(packageName)
        shield.show(packageName, label) { onShieldClicked() }
        container.appScope.launch {
            val icon = container.installedAppsRepository.loadIcon(packageName)
            if (icon != null) {
                mainHandler.post { shield.updateIcon(icon) }
            }
        }
        launchUnlockActivity(packageName)
    }

    private fun launchUnlockActivity(packageName: String) {
        val started = runCatching {
            appContext.startActivity(UnlockContract.intent(appContext, packageName))
        }.isSuccess
        if (!started) {
            Log.w(TAG, "launch UnlockActivity failed for $packageName (keeping shield for retry)")
        }
    }

    companion object {
        private const val TAG = "LockEngine"
        private const val PROMPT_DEBOUNCE_MS = 500L
    }
}
