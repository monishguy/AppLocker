package com.monish.applocker.ui.unlock

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.monish.applocker.core.crypto.CredentialHasher
import com.monish.applocker.core.model.CredentialType
import com.monish.applocker.data.AttemptLimiter
import com.monish.applocker.ui.components.AppIcon
import com.monish.applocker.ui.unlock.components.GesturePattern
import com.monish.applocker.ui.unlock.components.PinDots
import com.monish.applocker.ui.unlock.components.PinKeypad
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * 解锁页内容（自包含输入状态机）。
 *
 * Activity 负责领域校验（[verify]/[recordFailure]/[loadLimiterState]）、生物识别与
 * 生命周期收尾；本组件负责 PIN/手势输入、自动提交、错误抖动、冷却倒计时与成功动画。
 * 成功后先播放「对勾放大 + 淡出」动画，再回调 [onUnlocked]，由 Activity 放行并关闭。
 */
@Composable
fun UnlockScreen(
    appLabel: String,
    packageName: String,
    credentialType: CredentialType,
    useBiometric: Boolean,
    biometricSuccessSignal: Int,
    notice: String?,
    loadLimiterState: suspend () -> AttemptLimiter.State,
    verify: suspend (String) -> Boolean,
    recordFailure: suspend () -> AttemptLimiter.State,
    onBiometricClick: () -> Unit,
    onUnlocked: () -> Unit,
    modifier: Modifier = Modifier,
    /** 应用自身启动锁的伪装封面图标（drawable 资源）；null 时按包名加载真实图标。 */
    iconRes: Int? = null,
) {
    val haptics = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val pinLength = credentialType.pinLength

    var pin by remember { mutableStateOf("") }
    var pinError by remember { mutableStateOf(false) }
    var patternError by remember { mutableStateOf(false) }
    var errorText by remember { mutableStateOf<String?>(null) }
    var submitting by remember { mutableStateOf(false) }
    var success by remember { mutableStateOf(false) }
    var limiterState by remember { mutableStateOf(AttemptLimiter.State()) }
    var cooldownRemaining by remember { mutableIntStateOf(0) }

    /**
     * 明文输入缓冲：仅内存、不参与组合、不进 rememberSaveable。
     * 点击回调内**同步**增删，保证快速连点（同一帧多次点击）逐个记录、不丢 digit。
     */
    val digits = remember { StringBuilder() }

    val checkScale = remember { Animatable(0f) }
    val checkAlpha = remember { Animatable(1f) }
    val pageAlpha = remember { Animatable(1f) }
    val pageScale = remember { Animatable(1f) }

    // 初始失败次数 / 冷却时间从持久化限流器读取（进程被杀也不清零）。
    LaunchedEffect(Unit) {
        runCatching { loadLimiterState() }.getOrNull()?.let { limiterState = it }
    }

    // 每秒刷新冷却倒计时。
    LaunchedEffect(limiterState.cooldownUntilWall) {
        while (true) {
            val remaining = limiterState.remainingSeconds()
            cooldownRemaining = remaining
            if (remaining <= 0) break
            delay(1000)
        }
        // 冷却结束后清掉「尝试次数过多」文案，恢复普通输入提示。
        if (limiterState.cooldownUntilWall > 0L) errorText = null
    }

    // 生物识别成功：直接进入成功动画。
    LaunchedEffect(biometricSuccessSignal) {
        if (biometricSuccessSignal > 0 && !success) {
            digits.clear()
            pin = ""
            pinError = false
            patternError = false
            errorText = null
            submitting = false
            haptics.performHapticFeedback(HapticFeedbackType.Confirm)
            success = true
        }
    }

    // 成功动画：对勾 scale 0.6→1.15→1，随后对勾淡出 + 整页轻微 fade/scale，再回调放行。
    LaunchedEffect(success) {
        if (!success) return@LaunchedEffect
        checkScale.snapTo(0.6f)
        checkAlpha.snapTo(1f)
        checkScale.animateTo(1.15f, animationSpec = tween(durationMillis = 150))
        checkScale.animateTo(1f, animationSpec = tween(durationMillis = 100))
        delay(120)
        coroutineScope {
            launch { checkAlpha.animateTo(0f, animationSpec = tween(durationMillis = 200)) }
            launch { pageAlpha.animateTo(0f, animationSpec = tween(durationMillis = 260)) }
            launch { pageScale.animateTo(0.98f, animationSpec = tween(durationMillis = 260)) }
        }
        onUnlocked()
    }

    val coolingDown = cooldownRemaining > 0
    val inputEnabled = !submitting && !success && !coolingDown

    // 读取实时状态（而非本次组合捕获的 inputEnabled），避免失败恢复瞬间吞掉第一个按键。
    fun isInputActive(): Boolean = !submitting && !success && cooldownRemaining <= 0

    fun clearError() {
        pinError = false
        errorText = null
    }

    fun clearPinInput() {
        digits.clear()
        pin = ""
        pinError = false
    }

    suspend fun verifySecret(secret: String): Boolean = runCatching { verify(secret) }.getOrDefault(false)

    suspend fun handleFailure(isPattern: Boolean) {
        val state = runCatching { recordFailure() }.getOrNull()
        if (state != null) limiterState = state
        if (isPattern) patternError = true else pinError = true
        haptics.performHapticFeedback(HapticFeedbackType.Reject)
        errorText = failureText(limiterState, isPattern)
        delay(480)
        if (isPattern) {
            patternError = false
        } else {
            clearPinInput()
        }
        submitting = false
    }

    /**
     * 满位数后由**点击回调同步启动**校验（不依赖 LaunchedEffect(pin) 的时序），
     * 用同步置位的 [submitting] 防重入，保证一次输入只校验一次。
     */
    fun submitPin(secret: String) {
        if (submitting || success) return
        submitting = true
        scope.launch {
            val ok = verifySecret(secret)
            if (ok) {
                haptics.performHapticFeedback(HapticFeedbackType.Confirm)
                success = true
            } else {
                handleFailure(isPattern = false)
            }
        }
    }

    // 数字键：同步追加 → 同步更新 UI 状态 → 达到位数立即启动校验。
    val onDigit: (Char) -> Unit = { digit ->
        if (isInputActive() && digits.length < pinLength) {
            pinError = false
            errorText = null
            digits.append(digit)
            pin = digits.toString()
            if (digits.length >= pinLength) {
                submitPin(digits.toString())
            }
        }
    }

    val onDelete: () -> Unit = {
        if (isInputActive() && digits.isNotEmpty()) {
            errorText = null
            pinError = false
            digits.deleteCharAt(digits.length - 1)
            pin = digits.toString()
        }
    }

    val onClearAll: () -> Unit = {
        if (isInputActive()) {
            errorText = null
            clearPinInput()
        }
    }

    // 手势：抬手后由 scope.launch 校验，submitting 防重入（同一手势只提交一次）。
    val onGestureComplete: (List<Int>) -> Unit = { points ->
        if (isInputActive() && points.size >= 4) {
            clearError()
            submitting = true
            val secret = CredentialHasher.encodePattern(points)
            scope.launch {
                val ok = verifySecret(secret)
                if (ok) {
                    haptics.performHapticFeedback(HapticFeedbackType.Confirm)
                    success = true
                } else {
                    handleFailure(isPattern = true)
                }
            }
        }
    }

    val cooldownText = if (coolingDown) "尝试次数过多，请 $cooldownRemaining 秒后再试" else null
    val errorLine = cooldownText ?: errorText ?: notice
    val errorLineIsError = cooldownText != null || errorText != null

    val title: AnnotatedString = if (success) {
        AnnotatedString("已解锁")
    } else {
        buildAnnotatedString {
            append("「")
            withStyle(SpanStyle(fontWeight = FontWeight.Medium)) { append(appLabel) }
            append("」已上锁")
        }
    }
    val prompt = when {
        success -> "已解锁"
        submitting -> "正在验证…"
        credentialType == CredentialType.PATTERN -> "请绘制解锁图案"
        else -> "请输入 $pinLength 位密码"
    }

    Surface(
        modifier = modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.surface,
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                modifier = Modifier
                    .widthIn(max = 400.dp)
                    .fillMaxWidth()
                    .align(Alignment.Center)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 24.dp)
                    .graphicsLayer {
                        alpha = pageAlpha.value
                        scaleX = pageScale.value
                        scaleY = pageScale.value
                    },
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Spacer(Modifier.height(48.dp))

                Box(modifier = Modifier.size(72.dp), contentAlignment = Alignment.Center) {
                    if (iconRes != null) {
                        Image(
                            painter = painterResource(iconRes),
                            contentDescription = null,
                            modifier = Modifier
                                .size(72.dp)
                                .clip(RoundedCornerShape(20.dp)),
                            contentScale = ContentScale.Crop,
                        )
                    } else {
                        AppIcon(
                            packageName = packageName,
                            label = appLabel,
                            size = 72.dp,
                            corner = 20.dp,
                        )
                    }
                    if (success) {
                        Box(
                            modifier = Modifier
                                .size(72.dp)
                                .clip(RoundedCornerShape(20.dp))
                                .background(MaterialTheme.colorScheme.primaryContainer),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Default.Check,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier
                                    .size(40.dp)
                                    .graphicsLayer {
                                        scaleX = checkScale.value
                                        scaleY = checkScale.value
                                        alpha = checkAlpha.value
                                    },
                            )
                        }
                    }
                }

                Spacer(Modifier.height(24.dp))

                Text(
                    text = title,
                    style = MaterialTheme.typography.headlineSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.semantics { heading() },
                )

                Spacer(Modifier.height(8.dp))

                Text(
                    text = prompt,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )

                Spacer(Modifier.height(32.dp))

                if (credentialType == CredentialType.PATTERN) {
                    GesturePattern(
                        enabled = inputEnabled,
                        error = patternError,
                        onPatternComplete = onGestureComplete,
                        modifier = Modifier
                            .widthIn(max = 288.dp)
                            .fillMaxWidth(),
                    )
                } else {
                    PinDots(
                        length = pinLength,
                        filled = pin.length,
                        error = pinError,
                    )
                }

                // 验证中：圆点下方显示轻量跳动圆点（固定 16dp 高度，不引起布局跳动）。
                Box(
                    modifier = Modifier
                        .height(16.dp)
                        .fillMaxWidth(),
                    contentAlignment = Alignment.Center,
                ) {
                    if (submitting && !success) {
                        VerifyingDots()
                    }
                }

                // 错误行：默认最小 20dp，保证错误文案出现时布局不跳动。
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
                            color = if (errorLineIsError) {
                                MaterialTheme.colorScheme.error
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            textAlign = TextAlign.Center,
                            maxLines = 2,
                        )
                    }
                }

                if (credentialType.isPin) {
                    Spacer(Modifier.height(24.dp))
                    PinKeypad(
                        enabled = inputEnabled,
                        showBiometric = useBiometric,
                        onDigit = onDigit,
                        onDelete = onDelete,
                        onClearAll = onClearAll,
                        onBiometric = onBiometricClick,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                Spacer(Modifier.height(24.dp))
            }
        }
    }
}

/** 「正在验证…」时圆点下方的三个跳动小圆点（轻量、不阻塞输入）。 */
@Composable
private fun VerifyingDots(modifier: Modifier = Modifier) {
    val transition = rememberInfiniteTransition(label = "verifyingDots")
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        repeat(3) { index ->
            val alpha by transition.animateFloat(
                initialValue = 0.2f,
                targetValue = 1f,
                animationSpec = infiniteRepeatable(
                    animation = tween(
                        durationMillis = 420,
                        delayMillis = index * 120,
                        easing = LinearEasing,
                    ),
                    repeatMode = RepeatMode.Reverse,
                ),
                label = "verifyingDot$index",
            )
            Box(
                modifier = Modifier
                    .size(6.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primary.copy(alpha = alpha)),
            )
        }
    }
}

/** 失败文案：冷却中显示倒计时，否则显示剩余尝试次数。 */
private fun failureText(state: AttemptLimiter.State, isPattern: Boolean): String {
    if (state.isCoolingDown) {
        return "尝试次数过多，请 ${state.remainingSeconds().coerceAtLeast(1)} 秒后再试"
    }
    return if (isPattern) {
        "图案错误"
    } else {
        "密码错误，还可尝试 ${attemptsRemaining(state)} 次"
    }
}

/** 距离下一个冷却阈值（5 / 10 / 15 次）还剩几次尝试。 */
private fun attemptsRemaining(state: AttemptLimiter.State): Int {
    val nextThreshold = when {
        state.failures < 5 -> 5
        state.failures < 10 -> 10
        else -> 15
    }
    return (nextThreshold - state.failures).coerceAtLeast(1)
}
