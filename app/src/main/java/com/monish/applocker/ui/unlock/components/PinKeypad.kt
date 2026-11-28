package com.monish.applocker.ui.unlock.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Backspace
import androidx.compose.material.icons.filled.Fingerprint
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

private val KEY_GAP = 12.dp
private val KEY_MAX_SIZE = 72.dp
private val KEYPAD_MAX_WIDTH = 320.dp
private val DIGIT_ROWS = listOf(
    listOf('1', '2', '3'),
    listOf('4', '5', '6'),
    listOf('7', '8', '9'),
)

/**
 * 自绘 PIN 数字键盘（4 行 × 3 列，圆形按键，最大 72dp，整体最大宽 320dp 居中）。
 *
 * 动效（MD3 风格，120–300ms，不阻塞点击）：
 * - 按键按下 scale 0.92 + 背景 surfaceContainerHigh → primaryContainer + 前景色平滑过渡，松手 spring 回弹；
 * - 删除键长按 500ms 时沿圆形描边进度环渐进填充，长按触发清空并给 Confirm 触觉。
 *
 * 第 4 行：左 = 生物识别（不可用时隐藏但保留占位）、中 = 0、右 = 删除。
 * enabled = false 时整块 alpha 0.38 并忽略输入。
 * 无障碍：数字键由 Text 朗读；删除键「删除」；生物识别键「使用指纹解锁」。
 */
@Composable
fun PinKeypad(
    enabled: Boolean,
    showBiometric: Boolean,
    onDigit: (Char) -> Unit,
    onDelete: () -> Unit,
    onClearAll: () -> Unit,
    onBiometric: () -> Unit,
    modifier: Modifier = Modifier,
) {
    BoxWithConstraints(
        modifier = modifier
            .widthIn(max = KEYPAD_MAX_WIDTH)
            .fillMaxWidth(),
        contentAlignment = Alignment.Center,
    ) {
        val keySize: Dp = minOf(KEY_MAX_SIZE, (maxWidth - KEY_GAP * 2) / 3)
        Column(
            modifier = Modifier.alpha(if (enabled) 1f else 0.38f),
            verticalArrangement = Arrangement.spacedBy(KEY_GAP),
        ) {
            DIGIT_ROWS.forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(KEY_GAP)) {
                    row.forEach { digit ->
                        DigitKey(
                            digit = digit,
                            keySize = keySize,
                            enabled = enabled,
                            onDigit = onDigit,
                        )
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(KEY_GAP)) {
                if (showBiometric) {
                    BiometricKey(keySize = keySize, enabled = enabled, onBiometric = onBiometric)
                } else {
                    // 隐藏但保留格子，避免数字键位置跳动。
                    Spacer(modifier = Modifier.size(keySize))
                }
                DigitKey(
                    digit = '0',
                    keySize = keySize,
                    enabled = enabled,
                    onDigit = onDigit,
                )
                DeleteKey(
                    keySize = keySize,
                    enabled = enabled,
                    onDelete = onDelete,
                    onClearAll = onClearAll,
                )
            }
        }
    }
}

@Composable
private fun DigitKey(
    digit: Char,
    keySize: Dp,
    enabled: Boolean,
    onDigit: (Char) -> Unit,
) {
    val haptics = LocalHapticFeedback.current
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val colors = pressedKeyColors(pressed)
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.92f else 1f,
        animationSpec = spring(dampingRatio = 0.55f, stiffness = 700f),
        label = "digitKeyScale",
    )

    Box(
        modifier = Modifier
            .size(keySize)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(CircleShape)
            .background(colors.background)
            .clickable(
                enabled = enabled,
                role = Role.Button,
                interactionSource = interaction,
                onClick = {
                    haptics.performHapticFeedback(HapticFeedbackType.VirtualKey)
                    onDigit(digit)
                },
            ),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = digit.toString(),
            style = MaterialTheme.typography.headlineMedium,
            color = colors.content,
        )
    }
}

@Composable
private fun BiometricKey(
    keySize: Dp,
    enabled: Boolean,
    onBiometric: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val colors = pressedKeyColors(pressed)
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.92f else 1f,
        animationSpec = spring(dampingRatio = 0.55f, stiffness = 700f),
        label = "biometricKeyScale",
    )

    Box(
        modifier = Modifier
            .size(keySize)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(CircleShape)
            .background(colors.background)
            .clickable(
                enabled = enabled,
                role = Role.Button,
                interactionSource = interaction,
                onClick = onBiometric,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = Icons.Default.Fingerprint,
            contentDescription = "使用指纹解锁",
            tint = colors.content,
            modifier = Modifier.size(28.dp),
        )
    }
}

@Composable
private fun DeleteKey(
    keySize: Dp,
    enabled: Boolean,
    onDelete: () -> Unit,
    onClearAll: () -> Unit,
) {
    val haptics = LocalHapticFeedback.current
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val colors = pressedKeyColors(pressed)
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.94f else 1f,
        animationSpec = spring(dampingRatio = 0.55f, stiffness = 700f),
        label = "deleteKeyScale",
    )
    // 长按 500ms 的渐进反馈（与系统长按阈值一致）；松手快速回落。
    val longPressProgress by animateFloatAsState(
        targetValue = if (pressed) 1f else 0f,
        animationSpec = tween(durationMillis = 500, easing = LinearEasing),
        label = "deleteKeyHold",
    )
    val ringColor = MaterialTheme.colorScheme.primary

    Box(
        modifier = Modifier
            .size(keySize)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(CircleShape)
            .background(colors.background)
            .combinedClickable(
                enabled = enabled,
                role = Role.Button,
                interactionSource = interaction,
                onLongClickLabel = "清空全部",
                onLongClick = {
                    haptics.performHapticFeedback(HapticFeedbackType.Confirm)
                    onClearAll()
                },
                onClick = {
                    haptics.performHapticFeedback(HapticFeedbackType.VirtualKey)
                    onDelete()
                },
            ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = Icons.AutoMirrored.Filled.Backspace,
            contentDescription = "删除",
            tint = colors.content,
            modifier = Modifier.size(26.dp),
        )
        if (pressed) {
            Canvas(modifier = Modifier.matchParentSize()) {
                val inset = 3.dp.toPx()
                drawArc(
                    color = ringColor,
                    startAngle = -90f,
                    sweepAngle = 360f * longPressProgress,
                    useCenter = false,
                    topLeft = Offset(inset, inset),
                    size = Size(size.width - inset * 2f, size.height - inset * 2f),
                    style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round),
                )
            }
        }
    }
}

/** 按键按下 / 松开的背景与前景色（tween 平滑过渡）。 */
@Composable
private fun pressedKeyColors(pressed: Boolean): KeyColors {
    val background by animateColorAsState(
        targetValue = if (pressed) {
            MaterialTheme.colorScheme.primaryContainer
        } else {
            MaterialTheme.colorScheme.surfaceContainerHigh
        },
        animationSpec = tween(durationMillis = 140),
        label = "keyBackground",
    )
    val content by animateColorAsState(
        targetValue = if (pressed) {
            MaterialTheme.colorScheme.onPrimaryContainer
        } else {
            MaterialTheme.colorScheme.onSurface
        },
        animationSpec = tween(durationMillis = 140),
        label = "keyContent",
    )
    return KeyColors(background = background, content = content)
}

private data class KeyColors(
    val background: androidx.compose.ui.graphics.Color,
    val content: androidx.compose.ui.graphics.Color,
)
