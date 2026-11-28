package com.monish.applocker.ui.detail

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlin.math.abs

/** 滚轮单项高度：52dp（≥48dp 触摸目标）。 */
private val ItemHeight = 52.dp

/** 滚轮可视高度：5 项 = 260dp。 */
private val WheelHeight = ItemHeight * 5

/** 0 = 立即上锁；1..10 = N 分钟后上锁。 */
private val DelayOptions = (0..10).toList()

/**
 * 「关闭软件后上锁时间」滚轮对话框。
 *
 * 选项 0..10（0 显示「立即上锁」），以 [AlertDialog] 承载（叠在 1/4 屏面板之上，独立窗口，
 * 避免与面板滚动嵌套冲突）。
 *
 * 实现要点：
 * - 项高 52dp、可视 5 项（260dp）；`contentPadding` 上下 = (260−52)/2 = 104dp，使首/末项可滚到中心；
 * - `rememberSnapFlingBehavior` 松手吸附到中心（SnapPosition.Center）；
 * - 吸附/滚动到中心的项即时视为选中：`snapshotFlow { 最近中心项 index }`，每次跨项反馈 SegmentTick；
 * - 每项实现为 `selectable(role = RadioButton)`，TalkBack 可逐项遍历并双击选择（不依赖滚动手势）；
 * - 容器 `stateDescription = "当前：…"`。
 */
@Composable
fun AutoLockDelayDialog(
    initialMinutes: Int,
    onDismiss: () -> Unit,
    onConfirm: (Int) -> Unit,
) {
    val initialIndex = initialMinutes.coerceIn(0, DelayOptions.lastIndex)
    var selectedMinutes by rememberSaveable { mutableIntStateOf(initialIndex) }
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = initialIndex)
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val flingBehavior = rememberSnapFlingBehavior(listState)

    // 取「最接近视口中心」的项：contentPadding 让视口中心与项中心重合，
    // 吸附完成后 item.offset 恰好为 0。
    val centeredIndex by remember(listState) {
        derivedStateOf {
            val layoutInfo = listState.layoutInfo
            val visibleItems = layoutInfo.visibleItemsInfo
            if (visibleItems.isEmpty()) {
                listState.firstVisibleItemIndex
            } else {
                val viewportCenter =
                    (layoutInfo.viewportStartOffset + layoutInfo.viewportEndOffset) / 2
                visibleItems.minByOrNull { item ->
                    abs(item.offset + item.size / 2 - viewportCenter)
                }?.index ?: listState.firstVisibleItemIndex
            }
        }
    }

    LaunchedEffect(listState) {
        snapshotFlow { centeredIndex }
            .distinctUntilChanged()
            .collect { index ->
                val minutes = DelayOptions.getOrNull(index) ?: return@collect
                if (minutes != selectedMinutes) {
                    selectedMinutes = minutes
                    haptic.performHapticFeedback(HapticFeedbackType.SegmentTick)
                }
            }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("关闭软件后上锁时间") },
        text = {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(WheelHeight),
                contentAlignment = Alignment.Center,
            ) {
                // 中央高亮条（位于滚轮内容之下）
                Box(
                    modifier = Modifier
                        .fillMaxWidth(0.92f)
                        .height(44.dp)
                        .clip(RoundedCornerShape(20.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                )
                LazyColumn(
                    state = listState,
                    flingBehavior = flingBehavior,
                    contentPadding = PaddingValues(vertical = (WheelHeight - ItemHeight) / 2),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier
                        .fillMaxSize()
                        .semantics {
                            stateDescription = "当前：${relockLabel(selectedMinutes)}"
                        },
                ) {
                    itemsIndexed(DelayOptions, key = { _, minutes -> minutes }) { index, minutes ->
                        val isSelected = minutes == selectedMinutes
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(ItemHeight)
                                .selectable(
                                    selected = isSelected,
                                    role = Role.RadioButton,
                                    onClick = {
                                        selectedMinutes = minutes
                                        scope.launch { listState.animateScrollToItem(index) }
                                    },
                                ),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = relockLabel(minutes),
                                style = if (isSelected) {
                                    MaterialTheme.typography.titleMedium
                                } else {
                                    MaterialTheme.typography.bodyLarge
                                },
                                color = if (isSelected) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(selectedMinutes) }) {
                Text("确定")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消")
            }
        },
    )
}

/** 0 = 立即上锁；n = n 分钟后上锁（与 [com.monish.applocker.core.model.AppFeatures.relockLabel] 一致）。 */
private fun relockLabel(minutes: Int): String =
    if (minutes <= 0) "立即上锁" else "${minutes}分钟后上锁"
