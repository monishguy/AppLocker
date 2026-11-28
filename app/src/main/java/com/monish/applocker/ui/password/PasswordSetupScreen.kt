package com.monish.applocker.ui.password

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.monish.applocker.App
import com.monish.applocker.core.crypto.CredentialHasher
import com.monish.applocker.core.model.CredentialType
import com.monish.applocker.data.AttemptLimiter
import com.monish.applocker.ui.unlock.components.GesturePattern
import com.monish.applocker.ui.unlock.components.PinDots
import com.monish.applocker.ui.unlock.components.PinKeypad
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private enum class SetupStage {
    VERIFY,
    ENTER,
    CONFIRM,
}

/**
 * 全局/独立密码设置页（单页状态机，无导航库）。
 *
 * - GLOBAL_CREATE：选类型 → 输入 → 确认 → setGlobal；
 * - GLOBAL_CHANGE：先验证旧全局密码（限流 scope = global）→ 选类型 → 输入 → 确认 → setGlobal；
 * - INDEPENDENT：未设置时直接新建；已设置时先验证当前独立密码（scope = 包名），
 *   也可选择「用全局密码重置」（验证全局密码后设新独立密码）或验证后「移除独立密码」。
 *
 * 输入内容仅存 `remember`（不进 rememberSaveable/Bundle）；验证阶段不使用生物识别。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PasswordSetupScreen(
    request: PasswordSetupRequest,
    onDone: (PasswordSetupResult) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val container = remember(context) { (context.applicationContext as App).container }
    val credentials = container.credentialManager
    val mode = request.mode
    val targetPackage = request.targetPackage

    val globalCredential = remember { credentials.globalCredential() }
    val independentCredential = remember(targetPackage) {
        targetPackage?.let { container.appConfigRepository.configFor(it).independentCredential }
    }
    val hasIndependent = independentCredential != null
    val appLabel = remember(targetPackage) {
        targetPackage?.let { container.installedAppsRepository.labelFor(it) }
    }

    fun defaultNewType(): CredentialType = when (mode) {
        PasswordSetupMode.GLOBAL_CREATE -> CredentialType.PIN4
        PasswordSetupMode.GLOBAL_CHANGE -> globalCredential?.type ?: CredentialType.PIN4
        PasswordSetupMode.INDEPENDENT -> independentCredential?.type
            ?: globalCredential?.type
            ?: CredentialType.PIN4
    }

    var stage by remember(mode, targetPackage) {
        mutableStateOf(
            when (mode) {
                PasswordSetupMode.GLOBAL_CREATE -> SetupStage.ENTER
                PasswordSetupMode.GLOBAL_CHANGE -> if (globalCredential != null) SetupStage.VERIFY else SetupStage.ENTER
                PasswordSetupMode.INDEPENDENT -> if (hasIndependent) SetupStage.VERIFY else SetupStage.ENTER
            },
        )
    }
    var selectedType by remember(mode, targetPackage) { mutableStateOf(defaultNewType()) }
    /** 独立密码验证阶段：改用全局密码验证后再重置独立密码。 */
    var resetWithGlobal by remember { mutableStateOf(false) }
    /** 独立密码验证阶段：验证通过后移除独立密码。 */
    var removeMode by remember { mutableStateOf(false) }

    val verifyCredential = if (mode == PasswordSetupMode.INDEPENDENT && !resetWithGlobal) {
        independentCredential
    } else {
        globalCredential
    }
    val verifyType = verifyCredential?.type ?: CredentialType.PIN4
    val verifyScope: String? = if (mode == PasswordSetupMode.INDEPENDENT && !resetWithGlobal) {
        targetPackage
    } else {
        null
    }

    var pin by remember { mutableStateOf("") }
    var firstSecret by remember { mutableStateOf<String?>(null) }
    var errorText by remember { mutableStateOf<String?>(null) }
    var errorFlag by remember { mutableStateOf(false) }
    var submitting by remember { mutableStateOf(false) }
    var limiterState by remember { mutableStateOf(AttemptLimiter.State()) }
    var cooldownRemaining by remember { mutableIntStateOf(0) }

    val haptics = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()

    val inputType = if (stage == SetupStage.VERIFY) verifyType else selectedType

    // 验证阶段的限流状态（持久化，杀进程不清零）。
    LaunchedEffect(verifyScope, stage) {
        if (stage == SetupStage.VERIFY) {
            runCatching { credentials.limiterState(verifyScope) }.getOrNull()?.let { limiterState = it }
        }
    }

    // 冷却倒计时每秒刷新。
    LaunchedEffect(limiterState.cooldownUntilWall) {
        while (true) {
            val remaining = limiterState.remainingSeconds()
            cooldownRemaining = remaining
            if (remaining <= 0) break
            delay(1000)
        }
    }

    // 错误态自动复位（抖动 400ms 后）。
    LaunchedEffect(errorFlag) {
        if (errorFlag) {
            delay(500)
            errorFlag = false
        }
    }

    val coolingDown = cooldownRemaining > 0
    val inputEnabled = !submitting && !coolingDown

    fun resetInputs() {
        pin = ""
        firstSecret = null
        errorText = null
        errorFlag = false
    }

    suspend fun verifyCurrent(secret: String) {
        submitting = true
        val ok = runCatching {
            if (mode == PasswordSetupMode.INDEPENDENT && !resetWithGlobal) {
                credentials.verifyForApp(targetPackage.orEmpty(), secret)
            } else {
                credentials.verifyGlobal(secret)
            }
        }.getOrDefault(false)
        if (!ok) {
            val state = runCatching { credentials.recordFailure(verifyScope) }.getOrNull()
            if (state != null) limiterState = state
            errorFlag = true
            haptics.performHapticFeedback(HapticFeedbackType.Reject)
            errorText = if (verifyType == CredentialType.PATTERN) {
                "图案错误"
            } else {
                "密码错误，还可尝试 ${attemptsRemaining(limiterState)} 次"
            }
            delay(500)
            pin = ""
            submitting = false
            return
        }
        runCatching { credentials.resetFailures(verifyScope) }
        if (removeMode && mode == PasswordSetupMode.INDEPENDENT && targetPackage != null) {
            runCatching { credentials.clearIndependent(targetPackage) }
            onDone(PasswordSetupResult(mode, verifyType))
            return
        }
        resetInputs()
        stage = SetupStage.ENTER
        submitting = false
    }

    suspend fun saveSecret(secret: String) {
        submitting = true
        val result = runCatching {
            when (mode) {
                PasswordSetupMode.GLOBAL_CREATE,
                PasswordSetupMode.GLOBAL_CHANGE -> credentials.setGlobal(selectedType, secret)

                PasswordSetupMode.INDEPENDENT -> credentials.setIndependent(
                    checkNotNull(targetPackage) { "独立密码缺少目标应用" },
                    selectedType,
                    secret,
                )
            }
        }
        if (result.isSuccess) {
            runCatching {
                credentials.resetFailures(if (mode == PasswordSetupMode.INDEPENDENT) targetPackage else null)
            }
            onDone(PasswordSetupResult(mode, selectedType))
        } else {
            submitting = false
            errorFlag = true
            errorText = "保存失败，请重试"
            android.util.Log.e("PasswordSetup", "save failed", result.exceptionOrNull())
            haptics.performHapticFeedback(HapticFeedbackType.Reject)
        }
    }

    suspend fun handleConfirm(secret: String) {
        val expected = firstSecret
        if (expected == null) {
            resetInputs()
            stage = SetupStage.ENTER
            return
        }
        if (secret != expected) {
            errorFlag = true
            errorText = "两次输入不一致，请重新输入"
            haptics.performHapticFeedback(HapticFeedbackType.Reject)
            firstSecret = null
            pin = ""
            delay(500)
            stage = SetupStage.ENTER
            return
        }
        saveSecret(secret)
    }

    // PIN 输入满位数自动提交（输入/确认阶段同理）。
    // 注意：验证/保存是挂起操作，必须放到 rememberCoroutineScope 里执行；
    // 若直接在 LaunchedEffect 中调用，紧接的 pin = "" 会改变 LaunchedEffect 的 key，
    // 导致正在进行的挂起操作被取消（LeftCompositionCancellationException）。
    LaunchedEffect(pin, stage, inputType) {
        if (!inputType.isPin) return@LaunchedEffect
        if (pin.length < inputType.pinLength || submitting || cooldownRemaining > 0) return@LaunchedEffect
        val secret = pin
        when (stage) {
            SetupStage.VERIFY -> scope.launch { verifyCurrent(secret) }
            SetupStage.ENTER -> {
                firstSecret = secret
                pin = ""
                errorText = null
                stage = SetupStage.CONFIRM
            }
            SetupStage.CONFIRM -> {
                pin = ""
                scope.launch { handleConfirm(secret) }
            }
        }
    }

    // ------------------------------------------------------------ 输入回调

    val onDigit: (Char) -> Unit = { digit ->
        if (inputEnabled && pin.length < inputType.pinLength) {
            errorText = null
            errorFlag = false
            pin += digit
        }
    }
    val onDelete: () -> Unit = {
        if (inputEnabled) {
            errorText = null
            pin = pin.dropLast(1)
        }
    }
    val onClearAll: () -> Unit = {
        if (inputEnabled) {
            errorText = null
            pin = ""
        }
    }
    val onPatternComplete: (List<Int>) -> Unit = { points ->
        if (inputEnabled && points.size >= 4) {
            val secret = CredentialHasher.encodePattern(points)
            scope.launch {
                when (stage) {
                    SetupStage.VERIFY -> verifyCurrent(secret)
                    SetupStage.ENTER -> {
                        firstSecret = secret
                        errorText = null
                        stage = SetupStage.CONFIRM
                    }
                    SetupStage.CONFIRM -> handleConfirm(secret)
                }
            }
        }
    }

    val handleBack: () -> Unit = {
        if (stage == SetupStage.CONFIRM) {
            // 确认步骤中的返回键先回到输入步骤。
            resetInputs()
            stage = SetupStage.ENTER
        } else {
            onBack()
        }
    }
    BackHandler(onBack = handleBack)

    // ------------------------------------------------------------ 文案

    val screenTitle = when (mode) {
        PasswordSetupMode.GLOBAL_CREATE -> "设置密码"
        PasswordSetupMode.GLOBAL_CHANGE -> "修改密码"
        PasswordSetupMode.INDEPENDENT -> "设置独立密码"
    }
    val headerText = when (stage) {
        SetupStage.VERIFY -> "验证当前密码"
        SetupStage.ENTER -> "输入新密码"
        SetupStage.CONFIRM -> "再次输入以确认"
    }
    val subtitle = when {
        submitting -> "正在验证…"
        stage == SetupStage.VERIFY && resetWithGlobal -> "输入全局密码以重置独立密码"
        stage == SetupStage.VERIFY && removeMode -> "输入当前独立密码以确认移除"
        inputType == CredentialType.PATTERN ->
            if (stage == SetupStage.VERIFY) "请绘制当前解锁图案" else "请绘制至少 4 个点"
        stage == SetupStage.VERIFY -> "请输入当前 ${inputType.pinLength} 位密码"
        else -> "请输入 ${inputType.pinLength} 位密码"
    }
    val cooldownText = if (coolingDown) "尝试次数过多，请 $cooldownRemaining 秒后再试" else null
    val errorLine = cooldownText ?: errorText

    // ------------------------------------------------------------ 布局

    Scaffold(
        modifier = modifier.fillMaxSize(),
        topBar = {
            TopAppBar(
                title = { Text(screenTitle) },
                navigationIcon = {
                    IconButton(onClick = handleBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "返回",
                        )
                    }
                },
            )
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Column(
                modifier = Modifier
                    .widthIn(max = 400.dp)
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Spacer(Modifier.height(16.dp))

                if (mode == PasswordSetupMode.INDEPENDENT && appLabel != null) {
                    Text(
                        text = "应用：$appLabel",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )
                    Spacer(Modifier.height(16.dp))
                }

                Text(
                    text = headerText,
                    style = MaterialTheme.typography.headlineSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.semantics { heading() },
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )

                if (stage == SetupStage.ENTER) {
                    Spacer(Modifier.height(24.dp))
                    SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                        val types = CredentialType.entries
                        types.forEachIndexed { index, type ->
                            SegmentedButton(
                                selected = selectedType == type,
                                onClick = {
                                    if (selectedType != type) {
                                        selectedType = type
                                        resetInputs()
                                    }
                                },
                                shape = SegmentedButtonDefaults.itemShape(
                                    index = index,
                                    count = types.size,
                                ),
                            ) {
                                Text(typeLabel(type))
                            }
                        }
                    }
                }

                Spacer(Modifier.height(32.dp))

                if (inputType == CredentialType.PATTERN) {
                    // stage/type 变化时重建，清空上一轮的已绘制路径。
                    key(stage, inputType) {
                        GesturePattern(
                            enabled = inputEnabled,
                            error = errorFlag,
                            onPatternComplete = onPatternComplete,
                            modifier = Modifier
                                .widthIn(max = 288.dp)
                                .fillMaxWidth(),
                        )
                    }
                } else {
                    PinDots(
                        length = inputType.pinLength,
                        filled = pin.length,
                        error = errorFlag,
                    )
                }

                Spacer(Modifier.height(16.dp))

                Box(
                    modifier = Modifier
                        .heightIn(min = 20.dp)
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    if (errorLine != null) {
                        Text(
                            text = errorLine,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.error,
                            textAlign = TextAlign.Center,
                            maxLines = 2,
                        )
                    }
                }

                if (inputType.isPin) {
                    Spacer(Modifier.height(24.dp))
                    PinKeypad(
                        enabled = inputEnabled,
                        showBiometric = false,
                        onDigit = onDigit,
                        onDelete = onDelete,
                        onClearAll = onClearAll,
                        onBiometric = {},
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                if (stage == SetupStage.VERIFY && mode == PasswordSetupMode.INDEPENDENT) {
                    Spacer(Modifier.height(8.dp))
                    // 竖排避免大字号下两个按钮横向溢出。
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        if (hasIndependent && !resetWithGlobal) {
                            TextButton(
                                onClick = {
                                    removeMode = !removeMode
                                    resetInputs()
                                },
                            ) {
                                Text(
                                    text = if (removeMode) "取消移除" else "移除独立密码",
                                    color = if (removeMode) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.error
                                    },
                                )
                            }
                        }
                        TextButton(
                            onClick = {
                                resetWithGlobal = !resetWithGlobal
                                removeMode = false
                                resetInputs()
                            },
                        ) {
                            Text(if (resetWithGlobal) "改用独立密码验证" else "用全局密码重置")
                        }
                    }
                }

                Spacer(Modifier.height(32.dp))
            }
        }
    }
}

private fun typeLabel(type: CredentialType): String = when (type) {
    CredentialType.PIN4 -> "4 位 PIN"
    CredentialType.PIN6 -> "6 位 PIN"
    CredentialType.PATTERN -> "手势"
}

private fun attemptsRemaining(state: AttemptLimiter.State): Int {
    val nextThreshold = when {
        state.failures < 5 -> 5
        state.failures < 10 -> 10
        else -> 15
    }
    return (nextThreshold - state.failures).coerceAtLeast(1)
}
