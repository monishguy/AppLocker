package com.monish.applocker.ui.unlock.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

private val DOT_SIZE = 12.dp
private val DOT_GAP = 16.dp

/**
 * PIN 圆点指示器。
 *
 * - 12dp 圆点、间距 16dp；
 * - 未输入：透明填充 + 1.5dp outline 边框；已输入：primary 实心；错误：error 色；
 * - 每个点亮动画：scale 0.6 → 1.15 → 1（spring）+ 颜色平滑过渡；
 * - 「当前待输入位」以 primary 加粗描边 + 微透明底轻微高亮；
 * - 错误：整行水平抖动 400ms + alpha 闪烁一次。
 *
 * 动画均短促轻量（120–400ms），不阻塞输入；系统关闭动画时 Compose 会瞬时完成。
 * 无障碍：容器朗读「已输入 N 位，共 M 位密码」并作为 liveRegion 播报，不朗读具体数字。
 */
@Composable
fun PinDots(
    length: Int,
    filled: Int,
    error: Boolean,
    modifier: Modifier = Modifier,
) {
    val shake = remember { Animatable(0f) }
    val flashAlpha = remember { Animatable(1f) }

    LaunchedEffect(error) {
        if (error) {
            shake.snapTo(0f)
            flashAlpha.snapTo(1f)
            coroutineScope {
                launch {
                    shake.animateTo(
                        targetValue = 0f,
                        animationSpec = keyframes {
                            durationMillis = 400
                            -12f at 0
                            12f at 60
                            -8f at 140
                            8f at 220
                            0f at 320
                        },
                    )
                }
                launch {
                    flashAlpha.animateTo(0.4f, animationSpec = tween(durationMillis = 90))
                    flashAlpha.animateTo(1f, animationSpec = tween(durationMillis = 160))
                }
            }
        }
    }

    val activeColor = if (error) {
        MaterialTheme.colorScheme.error
    } else {
        MaterialTheme.colorScheme.primary
    }
    val idleBorderColor = if (error) {
        MaterialTheme.colorScheme.error
    } else {
        MaterialTheme.colorScheme.outline
    }

    Row(
        modifier = modifier
            .offset(x = shake.value.dp)
            .graphicsLayer { alpha = flashAlpha.value }
            .semantics {
                contentDescription = "已输入 $filled 位，共 $length 位密码"
                liveRegion = LiveRegionMode.Polite
            },
        horizontalArrangement = Arrangement.spacedBy(DOT_GAP),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        repeat(length) { index ->
            PinDot(
                isFilled = index < filled,
                isCurrent = !error && index == filled && filled < length,
                activeColor = activeColor,
                idleBorderColor = idleBorderColor,
            )
        }
    }
}

@Composable
private fun PinDot(
    isFilled: Boolean,
    isCurrent: Boolean,
    activeColor: Color,
    idleBorderColor: Color,
) {
    val scale = remember { Animatable(1f) }

    LaunchedEffect(isFilled) {
        if (isFilled) {
            // 点亮：0.6 → 1.15 → 1，spring 回弹；已存在 MutableState 动画不重复提交。
            scale.snapTo(0.6f)
            scale.animateTo(1.15f, animationSpec = tween(durationMillis = 120))
            scale.animateTo(1f, animationSpec = spring(dampingRatio = 0.55f, stiffness = 380f))
        } else {
            scale.animateTo(1f, animationSpec = tween(durationMillis = 120))
        }
    }

    val fillColor by animateColorAsState(
        targetValue = if (isFilled) activeColor else Color.Transparent,
        animationSpec = tween(durationMillis = 150),
        label = "pinDotFill",
    )
    val outlineColor by animateColorAsState(
        targetValue = when {
            isFilled -> Color.Transparent
            isCurrent -> activeColor.copy(alpha = 0.8f)
            else -> idleBorderColor
        },
        animationSpec = tween(durationMillis = 150),
        label = "pinDotOutline",
    )
    val currentHighlight by animateColorAsState(
        targetValue = if (isCurrent) activeColor.copy(alpha = 0.14f) else Color.Transparent,
        animationSpec = tween(durationMillis = 150),
        label = "pinDotCurrent",
    )

    Box(
        modifier = Modifier
            .size(DOT_SIZE)
            .graphicsLayer {
                scaleX = scale.value
                scaleY = scale.value
            }
            .background(color = currentHighlight, shape = CircleShape)
            .border(
                width = if (isCurrent) 2.dp else 1.5.dp,
                color = outlineColor,
                shape = CircleShape,
            )
            .background(color = fillColor, shape = CircleShape),
    )
}
