package com.monish.applocker.ui

import android.app.Activity
import android.content.ComponentName
import android.os.Bundle
import android.os.SystemClock
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import com.monish.applocker.App
import com.monish.applocker.core.disguise.DisguiseManager
import com.monish.applocker.di.AppContainer
import com.monish.applocker.service.AppLockAccessibilityService
import com.monish.applocker.ui.about.AboutScreen
import com.monish.applocker.ui.list.AddAppsScreen
import com.monish.applocker.ui.list.MainListScreen
import com.monish.applocker.ui.onboarding.OnboardingScreen
import com.monish.applocker.ui.password.PasswordSetupMode
import com.monish.applocker.ui.password.PasswordSetupRequest
import com.monish.applocker.ui.password.PasswordSetupScreen
import com.monish.applocker.ui.settings.SettingsScreen
import com.monish.applocker.ui.theme.AppLockerTheme
import com.monish.applocker.ui.unlock.UnlockContract
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * 主 Activity：单 Activity + 自研栈式导航（不引入 navigation-compose）。
 *
 * 路由栈以 "|" 拼接的字符串持久化到 savedInstanceState（路由本身不含 '|'）：
 * main / settings / about / addapps / pwd:<mode>:<pkg>
 *
 * 首启（未设密码或未完成引导）→ OnboardingScreen。
 * 解锁页是另一个独立 Activity（UnlockActivity），不在此导航栈内。
 */
class MainActivity : ComponentActivity() {

    private val container: AppContainer get() = (application as App).container

    // ---- 应用锁自身的启动锁：每次把应用从后台带回前台都需要全局密码 ----
    private var selfUnlocked = false
    private var selfUnlockActive = false
    private var hasBeenStarted = false
    private var backgroundAtElapsed = 0L

    private val selfLockLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            selfUnlockActive = false
            if (result.resultCode == Activity.RESULT_OK) {
                selfUnlocked = true
                applyScreenshotPolicy(container.settingsRepository.current.allowScreenshotsInApp)
            } else {
                // 用户放弃解锁：直接退出应用，不展示内容。
                finish()
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        restoreSelfLockState(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val settings by container.settingsRepository.settings.collectAsStateWithLifecycle()
            var bootLoaded by rememberSaveable { mutableStateOf(false) }
            LaunchedEffect(Unit) {
                runCatching { container.settingsRepository.settings.first() }
                bootLoaded = true
            }

            // Root 增强：应用每次启动时静默把无障碍服务写回系统设置（幂等）。
            LaunchedEffect(settings.rootAutoRestoreEnabled) {
                if (settings.rootAutoRestoreEnabled) {
                    val context = this@MainActivity
                    container.appScope.launch {
                        runCatching {
                            container.rootBridge.enableAccessibilityService(
                                ComponentName(context, AppLockAccessibilityService::class.java),
                            )
                        }
                    }
                }
            }

            // 桌面伪装自愈：确保当前预设的 launcher alias 唯一启用（防止升级/桌面异常后图标消失）。
            LaunchedEffect(settings.disguisePreset, bootLoaded) {
                if (bootLoaded) {
                    container.appScope.launch {
                        runCatching { DisguiseManager.ensureApplied(this@MainActivity, settings.disguisePreset) }
                    }
                }
            }

            AppLockerTheme(darkMode = settings.darkMode, dynamicColor = settings.dynamicColor) {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background,
                ) {
                    if (!bootLoaded) {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator()
                        }
                    } else if (!settings.onboardingCompleted || !settings.hasCredential) {
                        OnboardingScreen(
                            onFinished = {
                                lifecycleScope.launch {
                                    container.settingsRepository.setOnboardingCompleted(true)
                                }
                            },
                        )
                    } else {
                        AppNavigation(container = container, allowScreenshots = settings.allowScreenshotsInApp)
                    }
                }
            }
        }
    }

    // ------------------------------------------------------------ 启动锁生命周期

    override fun onStart() {
        super.onStart()
        maybePromptSelfLock()
    }

    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations && !selfUnlockActive) {
            selfUnlocked = false
            hasBeenStarted = true
            backgroundAtElapsed = SystemClock.elapsedRealtime()
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean(KEY_SELF_UNLOCKED, selfUnlocked)
        outState.putBoolean(KEY_SELF_ACTIVE, selfUnlockActive)
        outState.putBoolean(KEY_HAS_STARTED, hasBeenStarted)
        outState.putLong(KEY_BACKGROUND_AT, backgroundAtElapsed)
        super.onSaveInstanceState(outState)
    }

    private fun restoreSelfLockState(savedInstanceState: Bundle?) {
        if (savedInstanceState == null) return
        selfUnlocked = savedInstanceState.getBoolean(KEY_SELF_UNLOCKED, false)
        selfUnlockActive = savedInstanceState.getBoolean(KEY_SELF_ACTIVE, false)
        hasBeenStarted = savedInstanceState.getBoolean(KEY_HAS_STARTED, false)
        backgroundAtElapsed = savedInstanceState.getLong(KEY_BACKGROUND_AT, 0L)
    }

    /**
     * 启动锁判定：
     * - 未设置密码 / 引导未完成 → 不锁（引导阶段需要频繁跳系统设置）；
     * - 首次启动（本进程第一次 onStart）或后台停留超过 [SELF_LOCK_GRACE_MS] → 要求全局密码；
     * - 与解锁页之间往返、屏幕旋转不重复弹。
     */
    private fun maybePromptSelfLock() {
        if (selfUnlockActive) return
        val settings = container.settingsRepository.current
        if (!settings.hasCredential || !settings.onboardingCompleted) return
        if (selfUnlocked) return
        if (hasBeenStarted &&
            SystemClock.elapsedRealtime() - backgroundAtElapsed < SELF_LOCK_GRACE_MS
        ) {
            return
        }
        selfUnlockActive = true
        // 锁屏期间禁止截屏（即便设置允许应用内截图，也先保护解锁过程）。
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        runCatching { selfLockLauncher.launch(UnlockContract.selfLockIntent(this)) }
            .onFailure { selfUnlockActive = false }
    }

    private fun applyScreenshotPolicy(allowScreenshots: Boolean) {
        if (allowScreenshots) {
            window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        } else {
            window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
    }

    private companion object {
        const val SELF_LOCK_GRACE_MS = 3_000L
        const val KEY_SELF_UNLOCKED = "self_unlocked"
        const val KEY_SELF_ACTIVE = "self_unlock_active"
        const val KEY_HAS_STARTED = "has_been_started"
        const val KEY_BACKGROUND_AT = "background_at_elapsed"
    }
}

private const val ROUTE_MAIN = "main"
private const val ROUTE_SETTINGS = "settings"
private const val ROUTE_ABOUT = "about"
private const val ROUTE_ADD_APPS = "addapps"
private const val ROUTE_PASSWORD_PREFIX = "pwd"
private const val ROUTE_SEPARATOR = "|"

@Composable
private fun AppNavigation(container: AppContainer, allowScreenshots: Boolean) {
    var stackEncoded by rememberSaveable { mutableStateOf(ROUTE_MAIN) }
    val stack = remember(stackEncoded) { stackEncoded.split(ROUTE_SEPARATOR) }

    fun push(route: String) {
        stackEncoded = stackEncoded + ROUTE_SEPARATOR + route
    }

    fun pop() {
        val current = stackEncoded.split(ROUTE_SEPARATOR)
        if (current.size > 1) {
            stackEncoded = current.dropLast(1).joinToString(ROUTE_SEPARATOR)
        }
    }

    // 主界面/设置页按设置决定是否允许截屏（解锁页始终 FLAG_SECURE）
    val view = LocalView.current
    LaunchedEffect(allowScreenshots) {
        val window = (view.context as? android.app.Activity)?.window ?: return@LaunchedEffect
        if (allowScreenshots) {
            window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        } else {
            window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
    }

    BackHandler(enabled = stack.size > 1) { pop() }

    val route = stack.lastOrNull() ?: ROUTE_MAIN
    when {
        route == ROUTE_MAIN -> MainListScreen(
            onOpenSettings = { push(ROUTE_SETTINGS) },
            onAddApps = { push(ROUTE_ADD_APPS) },
            onEditIndependentPassword = { packageName ->
                push(passwordRoute(PasswordSetupMode.INDEPENDENT, packageName))
            },
        )

        route == ROUTE_ADD_APPS -> AddAppsScreen(onBack = ::pop)

        route == ROUTE_SETTINGS -> SettingsScreen(
            onBack = ::pop,
            onChangeGlobalPassword = {
                push(passwordRoute(PasswordSetupMode.GLOBAL_CHANGE, null))
            },
            onOpenAbout = { push(ROUTE_ABOUT) },
        )

        route == ROUTE_ABOUT -> AboutScreen(onBack = ::pop)

        route.startsWith(ROUTE_PASSWORD_PREFIX) -> {
            val request = remember(route) { decodePasswordRoute(route) }
            PasswordSetupScreen(
                request = request,
                onDone = { pop() },
                onBack = ::pop,
            )
        }

        else -> {
            // 兜底：无效路由回主界面
            LaunchedEffect(route) { stackEncoded = ROUTE_MAIN }
        }
    }
}

private fun passwordRoute(mode: PasswordSetupMode, packageName: String?): String =
    buildString {
        append(ROUTE_PASSWORD_PREFIX).append(':').append(mode.name)
        if (packageName != null) append(':').append(packageName)
    }

private fun decodePasswordRoute(route: String): PasswordSetupRequest {
    val parts = route.split(':')
    val mode = parts.getOrNull(1)
        ?.let { runCatching { PasswordSetupMode.valueOf(it) }.getOrNull() }
        ?: PasswordSetupMode.GLOBAL_CREATE
    val pkg = parts.getOrNull(2)?.takeIf { it.isNotBlank() }
    return PasswordSetupRequest(mode = mode, targetPackage = pkg)
}
