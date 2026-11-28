package com.monish.applocker.ui.unlock.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.offset
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import kotlin.math.abs

private const val NODE_COUNT = 9
private const val MIN_PATTERN_POINTS = 4
private const val HIT_RADIUS_FACTOR = 0.32f

/**
 * 3×3 手势解锁点阵。
 *
 * 规则与系统图案锁一致：不可重复经过同一点；手指从一点划到另一点时，若线段中间存在
 * 未使用的节点，自动纳入该中间点；抬手时 ≥4 点提交（少于 4 点不提交并清空）。
 *
 * 视觉（MD3 风格、轻量动效）：节点直径 12dp；已激活节点 = primary 实心 + 24% 透明外环；
 * 每个新激活节点有一次半径/透明度 pop（spring，约 150ms）；路径用 [Path] + 4dp
 * [StrokeCap.Round] 绘制并实时跟随手指。error 时路径/节点变 error 色并抖动 400ms，随后清空。
 *
 * 无障碍：容器提供 contentDescription 说明；手势本身对 TalkBack 不可操作，手势用户需
 * 依赖生物识别或备用 PIN（由页面层保证）。
 */
@Composable
fun GesturePattern(
    enabled: Boolean,
    error: Boolean,
    onPatternComplete: (List<Int>) -> Unit,
    modifier: Modifier = Modifier,
) {
    val haptics = LocalHapticFeedback.current
    var path by remember { mutableStateOf<List<Int>>(emptyList()) }
    var finger by remember { mutableStateOf<Offset?>(null) }
    val shake = remember { Animatable(0f) }
    // 最新激活节点的 pop 动画（1.45 → 1，spring 回弹）。
    val nodePop = remember { Animatable(1f) }

    val primary = MaterialTheme.colorScheme.primary
    val errorColor = MaterialTheme.colorScheme.error
    val idleFill = MaterialTheme.colorScheme.surfaceContainerHighest
    val outline = MaterialTheme.colorScheme.outline
    val lineColor = if (error) errorColor else primary

    LaunchedEffect(path.size) {
        if (path.isNotEmpty()) {
            nodePop.snapTo(1.45f)
            nodePop.animateTo(
                targetValue = 1f,
                animationSpec = spring(dampingRatio = 0.5f, stiffness = 900f),
            )
        }
    }

    LaunchedEffect(error) {
        if (error) {
            finger = null
            shake.snapTo(0f)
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
            path = emptyList()
        }
    }

    Canvas(
        modifier = modifier
            .aspectRatio(1f)
            .offset(x = shake.value.dp)
            .semantics {
                contentDescription = "手势解锁图案区域，绘制至少 $MIN_PATTERN_POINTS 个点"
            }
            .pointerInput(enabled) {
                if (!enabled) return@pointerInput
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val canvasSize = size.toSize()
                    val start = hitNode(down.position, canvasSize, emptyList())
                    if (start == null) {
                        path = emptyList()
                        finger = down.position
                        // 仍消费本次手势，避免外层滚动容器抢走事件。
                        var released = !down.pressed
                        while (!released) {
                            val event = awaitPointerEvent()
                            event.changes.forEach { it.consume() }
                            released = event.changes.none { it.pressed }
                        }
                        finger = null
                        return@awaitEachGesture
                    }

                    path = listOf(start)
                    finger = down.position
                    haptics.performHapticFeedback(HapticFeedbackType.VirtualKey)

                    var pressed = true
                    while (pressed) {
                        val event = awaitPointerEvent()
                        event.changes.forEach { it.consume() }
                        val change = event.changes.firstOrNull { it.id == down.id }
                            ?: event.changes.firstOrNull()
                        if (change != null) {
                            finger = change.position
                            if (change.pressed) {
                                val hit = hitNode(change.position, canvasSize, path)
                                if (hit != null) {
                                    path = addIntermediate(path.last(), hit, path)
                                    haptics.performHapticFeedback(HapticFeedbackType.VirtualKey)
                                }
                            }
                            pressed = change.pressed
                        } else {
                            pressed = false
                        }
                    }
                    finger = null

                    val completed = path
                    if (completed.size >= MIN_PATTERN_POINTS) {
                        onPatternComplete(completed)
                    } else {
                        path = emptyList()
                    }
                }
            },
    ) {
        val cell = size.minDimension / 3f
        val nodeRadius = 6.dp.toPx()
        val ringRadius = 10.dp.toPx()
        val lineWidth = 4.dp.toPx()
        val ringStroke = 1.dp.toPx()

        val current = path
        val latest = current.lastOrNull()
        val fingerPosition = finger

        // 1) 路径（圆头圆角折线），手指拖动中实时延长到手指位置。
        if (current.isNotEmpty()) {
            val gesturePath = Path()
            val firstCenter = nodeCenter(current.first(), cell)
            gesturePath.moveTo(firstCenter.x, firstCenter.y)
            for (index in 1 until current.size) {
                val center = nodeCenter(current[index], cell)
                gesturePath.lineTo(center.x, center.y)
            }
            if (fingerPosition != null) {
                gesturePath.lineTo(fingerPosition.x, fingerPosition.y)
            }
            drawPath(
                path = gesturePath,
                color = lineColor,
                style = Stroke(
                    width = lineWidth,
                    cap = StrokeCap.Round,
                    join = StrokeJoin.Round,
                ),
            )
        }

        // 2) 节点（连线下、节点上）；最新节点带 pop 缩放。
        for (index in 0 until NODE_COUNT) {
            val center = nodeCenter(index, cell)
            val active = index in current
            if (active) {
                val popScale = if (index == latest) nodePop.value else 1f
                drawCircle(
                    color = lineColor.copy(alpha = 0.24f),
                    radius = ringRadius * popScale,
                    center = center,
                )
                drawCircle(
                    color = lineColor,
                    radius = nodeRadius * popScale,
                    center = center,
                )
            } else {
                drawCircle(color = idleFill, radius = nodeRadius, center = center)
                drawCircle(
                    color = outline,
                    radius = nodeRadius,
                    center = center,
                    style = Stroke(width = ringStroke),
                )
            }
        }
    }
}

private fun nodeCenter(index: Int, cell: Float): Offset =
    Offset((index % 3 + 0.5f) * cell, (index / 3 + 0.5f) * cell)

/** 返回离 [position] 最近的未使用节点（命中半径 cell * 0.32），没有则 null。 */
private fun hitNode(position: Offset, size: Size, used: List<Int>): Int? {
    val cell = size.minDimension / 3f
    var bestIndex: Int? = null
    var bestDistance = Float.MAX_VALUE
    for (index in 0 until NODE_COUNT) {
        if (index in used) continue
        val distance = (nodeCenter(index, cell) - position).getDistance()
        if (distance < bestDistance) {
            bestDistance = distance
            bestIndex = index
        }
    }
    return if (bestIndex != null && bestDistance <= cell * HIT_RADIUS_FACTOR) bestIndex else null
}

/**
 * 与 Android 系统图案锁一致：若 [from] 到 [to] 的线段跨越了未被使用的中间节点，先把
 * 中间节点依次纳入路径，再追回 [to]。
 */
private fun addIntermediate(from: Int, to: Int, current: List<Int>): List<Int> {
    val result = current.toMutableList()
    val fromRow = from / 3
    val fromCol = from % 3
    val rowDelta = to / 3 - fromRow
    val colDelta = to % 3 - fromCol
    val steps = gcd(abs(rowDelta), abs(colDelta))
    if (steps > 1) {
        for (step in 1 until steps) {
            val row = fromRow + rowDelta / steps * step
            val col = fromCol + colDelta / steps * step
            val middle = row * 3 + col
            if (middle !in result) result.add(middle)
        }
    }
    if (to !in result) result.add(to)
    return result
}

private fun gcd(a: Int, b: Int): Int {
    var x = a
    var y = b
    while (y != 0) {
        val temp = y
        y = x % y
        x = temp
    }
    return if (x == 0) 1 else x
}
