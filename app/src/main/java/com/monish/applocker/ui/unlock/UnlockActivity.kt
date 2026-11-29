package com.monish.applocker.ui.unlock

import android.app.Activity
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.addCallback
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import com.monish.applocker.App
import com.monish.applocker.core.model.CredentialType
import com.monish.applocker.di.AppContainer
import com.monish.applocker.ui.theme.AppLockerTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * 解锁页（独立 Activity，独立 task、不进最近任务、noHistory）。
 *
 * 安全要点：
 * - FLAG_SECURE + API 33 setRecentsScreenshotEnabled(false)；
 * - 返回键/手势只回桌面（绝不落回被锁应用）；
 * - PIN/手势输入仅存内存，不写入 Bundle/日志；
 * - 宿主为 FragmentActivity（androidx.biometric 的 BiometricPrompt 要求）。
 *
 * 与 LockEngine 的契约：onResume → onUnlockActivityResumed，成功 → grantUnlock，
 * onDestroy → onUnlockActivityFinished（unlocked 标记用于会话放行判定）。
 */
class UnlockActivity : FragmentActivity() {

    private lateinit var container: AppContainer
    private var packageName: String = ""
    private var appLabel: String = ""
    /** 自身启动锁的伪装封面图标（drawable 资源 id）。 */
    private var selfIconRes: Int? = null
    /** true = 应用锁自身的启动锁（由 MainActivity 以 ActivityResult 启动，密码只认全局密码）。 */
    private var selfLock = false
    /** 失败限流作用域：独立密码按应用计数；否则全局密码按全局作用域计数。 */
    private var attemptScope: String? = null
    private var unlocked = false

    private var biometricPrompt: BiometricPrompt? = null
    private var biometricAutoShown = false
    private var biometricInFlight = false
    private var biometricLockedOut = false

    private val biometricSuccessSignal = mutableIntStateOf(0)
    private val biometricUsable = mutableStateOf(false)
    private val biometricNotice = mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        container = (application as App).container

        packageName = intent.getStringExtra(UnlockContract.EXTRA_PACKAGE).orEmpty()
        if (packageName.isBlank()) {
            finish()
            return
        }
        selfLock = intent.getBooleanExtra(UnlockContract.EXTRA_SELF_LOCK, false)

        // 安全窗口属性：禁止截屏/录屏、验证期间保持屏幕常亮。
        // Debug 包允许截图，便于真机 QA（release 始终 FLAG_SECURE）。
        if (!isDebuggableBuild()) {
            window.setFlags(
                WindowManager.LayoutParams.FLAG_SECURE,
                WindowManager.LayoutParams.FLAG_SECURE,
            )
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !isDebuggableBuild()) {
            setRecentsScreenshotEnabled(false)
        }
        enableEdgeToEdge()

        val disguisePreset = container.settingsRepository.current.disguisePreset
        appLabel = if (selfLock) {
            disguisePreset.label
        } else {
            container.installedAppsRepository.labelFor(packageName)
        }
        selfIconRes = if (selfLock && disguisePreset != com.monish.applocker.core.model.DisguisePreset.NONE) {
            // 注意：painterResource 不支持 adaptive-icon（mipmap/ic_launcher），
            // 默认「应用锁」继续走 AppIcon 加载真实图标，避免崩溃。
            com.monish.applocker.core.disguise.DisguisePresets.iconRes(disguisePreset)
        } else {
            null
        }
        val credential = container.credentialManager.credentialFor(packageName)
        if (credential == null) {
            // 未设置任何密码时无法验证，不建立会话直接结束（由盾/引擎继续拦截）。
            finish()
            return
        }
        attemptScope = if (container.credentialManager.hasIndependentPassword(packageName)) {
            packageName
        } else {
            null
        }

        val settings = container.settingsRepository.current
        val features = container.appConfigRepository.configFor(packageName).features
        val authenticators = BiometricManager.Authenticators.BIOMETRIC_STRONG or
            BiometricManager.Authenticators.BIOMETRIC_WEAK
        val canAuthenticate = BiometricManager.from(this).canAuthenticate(authenticators) ==
            BiometricManager.BIOMETRIC_SUCCESS
        // 应用锁自身的启动锁按需求只接受全局密码（生物识别仅用于其它被锁应用）。
        biometricUsable.value = !selfLock && settings.biometricEnabled &&
            !features.skipBiometric && canAuthenticate

        onBackPressedDispatcher.addCallback(this) { goHome() }

        val credentialType: CredentialType = credential.type

        setContent {
            val currentSettings by container.settingsRepository.settings.collectAsStateWithLifecycle()
            AppLockerTheme(
                darkMode = currentSettings.darkMode,
                dynamicColor = currentSettings.dynamicColor,
            ) {
                UnlockScreen(
                    appLabel = appLabel,
                    packageName = packageName,
                    credentialType = credentialType,
                    useBiometric = biometricUsable.value && !biometricLockedOut,
                    biometricSuccessSignal = biometricSuccessSignal.intValue,
                    notice = biometricNotice.value,
                    loadLimiterState = { container.credentialManager.limiterState(attemptScope) },
                    verify = { secret -> container.credentialManager.verifyForApp(packageName, secret) },
                    recordFailure = { container.credentialManager.recordFailure(attemptScope) },
                    onBiometricClick = { showBiometricPrompt() },
                    onUnlocked = { handleUnlockSuccess() },
                    modifier = Modifier.fillMaxSize(),
                    iconRes = selfIconRes,
                )
                // 页面显示 300ms 后自动唤起一次生物识别（条件满足时）。
                LaunchedEffect(Unit) {
                    delay(300)
                    if (biometricUsable.value && !biometricLockedOut && !biometricAutoShown) {
                        biometricAutoShown = true
                        showBiometricPrompt()
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        if (!selfLock && ::container.isInitialized && packageName.isNotBlank()) {
            container.lockEngine.onUnlockActivityResumed(packageName)
        }
    }

    override fun onDestroy() {
        runCatching { biometricPrompt?.cancelAuthentication() }
        biometricPrompt = null
        if (!selfLock && ::container.isInitialized && packageName.isNotBlank()) {
            container.lockEngine.onUnlockActivityFinished(packageName, unlocked)
        }
        super.onDestroy()
    }

    // ------------------------------------------------------------ 生物识别

    private fun isDebuggableBuild(): Boolean =
        (applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0

    private fun showBiometricPrompt() {
        if (biometricLockedOut || !biometricUsable.value || biometricInFlight) return
        val prompt = createBiometricPromptIfNeeded() ?: return
        val info = BiometricPrompt.PromptInfo.Builder()
            .setTitle("解锁「$appLabel」")
            .setSubtitle("使用指纹或人脸解锁")
            .setNegativeButtonText("使用密码")
            .setAllowedAuthenticators(
                BiometricManager.Authenticators.BIOMETRIC_STRONG or
                    BiometricManager.Authenticators.BIOMETRIC_WEAK,
            )
            .build()
        biometricInFlight = true
        val started = runCatching { prompt.authenticate(info) }.isSuccess
        if (!started) {
            biometricInFlight = false
            biometricUsable.value = false
            biometricNotice.value = "生物识别不可用，请使用密码"
        }
    }

    private fun createBiometricPromptIfNeeded(): BiometricPrompt? {
        biometricPrompt?.let { return it }
        if (!biometricUsable.value) return null
        val created = runCatching {
            BiometricPrompt(
                this,
                mainExecutor,
                object : BiometricPrompt.AuthenticationCallback() {
                    override fun onAuthenticationSucceeded(
                        result: BiometricPrompt.AuthenticationResult,
                    ) {
                        biometricInFlight = false
                        biometricSuccessSignal.intValue += 1
                    }

                    override fun onAuthenticationFailed() {
                        // 单次指纹不匹配：系统弹窗会继续等待，不打断用户、不计入应用层错误。
                    }

                    override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                        biometricInFlight = false
                        when (errorCode) {
                            // 取消 / 点「使用密码」：静默回退 PIN/手势，本次会话不再自动弹窗。
                            BiometricPrompt.ERROR_NEGATIVE_BUTTON,
                            BiometricPrompt.ERROR_USER_CANCELED,
                            BiometricPrompt.ERROR_CANCELED -> Unit
                            // 系统锁死：本次会话禁用生物识别，仅 PIN/手势。
                            BiometricPrompt.ERROR_LOCKOUT,
                            BiometricPrompt.ERROR_LOCKOUT_PERMANENT -> {
                                biometricLockedOut = true
                                biometricUsable.value = false
                                biometricNotice.value = "生物识别已锁定，请使用密码"
                            }
                            // 硬件不可用：隐藏按钮并提示。
                            BiometricPrompt.ERROR_HW_NOT_PRESENT,
                            BiometricPrompt.ERROR_HW_UNAVAILABLE,
                            BiometricPrompt.ERROR_NO_SPACE,
                            BiometricPrompt.ERROR_UNABLE_TO_PROCESS -> {
                                biometricUsable.value = false
                                biometricNotice.value = "生物识别不可用，请使用密码"
                            }
                            else -> Unit
                        }
                    }
                },
            )
        }.getOrNull()
        biometricPrompt = created
        return created
    }

    // ------------------------------------------------------------ 放行 / 返回

    private fun handleUnlockSuccess() {
        if (unlocked) return
        unlocked = true
        if (selfLock) {
            // 应用锁自身的启动锁：把结果交还 MainActivity，由它继续展示界面。
            lifecycleScope.launch {
                runCatching { container.credentialManager.resetFailures(attemptScope) }
                setResult(Activity.RESULT_OK)
                finish()
            }
            return
        }
        container.lockEngine.grantUnlock(packageName)
        lifecycleScope.launch {
            runCatching { container.credentialManager.resetFailures(attemptScope) }
            // 解锁页在独立任务栈中；先显式把目标应用带回前台（已存在的 task 会被复用），
            // 再移除解锁任务，避免部分机型 finish 后落到桌面。
            container.installedAppsRepository.launchIntentFor(packageName)?.let { targetIntent ->
                runCatching { startActivity(targetIntent) }
            }
            finishAndRemoveTask()
        }
    }

    /** 返回键/返回手势：只回系统桌面，绝不落回被锁应用（自身启动锁则直接退出应用）。 */
    private fun goHome() {
        if (selfLock) {
            setResult(Activity.RESULT_CANCELED)
            finishAffinity()
            return
        }
        runCatching {
            startActivity(
                Intent(Intent.ACTION_MAIN)
                    .addCategory(Intent.CATEGORY_HOME)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }
        finishAndRemoveTask()
    }
}
