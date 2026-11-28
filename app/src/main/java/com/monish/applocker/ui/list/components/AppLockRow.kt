package com.monish.applocker.ui.list.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.monish.applocker.core.model.AppEntry
import com.monish.applocker.ui.components.AppIcon

/**
 * 主列表行。
 *
 * 关键交互约束（只有 Switch 能改变上锁状态）：
 * - 左侧「图标 + 名称 + 标签」区域与右侧 Switch 是**兄弟节点**，各自处理点击；
 * - 左侧区域：单击 = 打开详情/上锁引导（由调用方区分）；长按 = 进入多选（并选中该行）；
 * - 右侧 Switch 独立处理 onCheckedChange，不与左侧点击区重叠；
 * - 多选态下 Switch 完全替换为 Checkbox（仅视觉，`onCheckedChange = null`），
 *   整行由 `toggleable(role = Checkbox)` 提供勾选语义。
 */
@Composable
fun AppLockRow(
    entry: AppEntry,
    selectionMode: Boolean,
    selected: Boolean,
    tagDisplayAll: Boolean,
    isProtected: Boolean,
    onOpenDetail: () -> Unit,
    onEnterSelection: () -> Unit,
    onToggleSelection: () -> Unit,
    onLockedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    interactive: Boolean = true,
) {
    val rowColor = if (selectionMode && selected) {
        MaterialTheme.colorScheme.secondaryContainer
    } else {
        MaterialTheme.colorScheme.surface
    }
    val titleColor = if (selectionMode && selected) {
        MaterialTheme.colorScheme.onSecondaryContainer
    } else {
        MaterialTheme.colorScheme.onSurface
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .background(rowColor)
            .alpha(if (interactive) 1f else 0.38f),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // ---- 左侧：可点击 / 长按区（与 Switch 兄弟化，互不干扰）----
        Row(
            modifier = Modifier
                .weight(1f)
                .then(
                    if (selectionMode) {
                        Modifier.toggleable(
                            value = selected,
                            enabled = interactive,
                            role = Role.Checkbox,
                            onValueChange = {
                                if (interactive) onToggleSelection()
                            },
                        )
                    } else {
                        Modifier.combinedClickable(
                            enabled = interactive && !isProtected,
                            onClickLabel = if (entry.isLocked) "打开应用设置" else "查看上锁说明",
                            onLongClickLabel = "进入多选",
                            onLongClick = {
                                if (interactive && !isProtected) onEnterSelection()
                            },
                            onClick = {
                                if (interactive && !isProtected) onOpenDetail()
                            },
                        )
                    },
                )
                .padding(start = 16.dp, top = 10.dp, bottom = 10.dp, end = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AppIcon(
                packageName = entry.packageName,
                label = entry.label,
                size = 48.dp,
                corner = 12.dp,
            )
            Spacer(Modifier.width(16.dp))
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = entry.label,
                    style = MaterialTheme.typography.bodyLarge,
                    color = titleColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                when {
                    isProtected -> Text(
                        text = "系统关键应用，不可锁定",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error,
                    )

                    entry.isLocked -> FeatureTagRow(
                        entry = entry,
                        tagDisplayAll = tagDisplayAll,
                    )
                }
            }
        }

        // ---- 右侧：Switch（普通态）/ Checkbox（多选态视觉）----
        Box(
            modifier = Modifier
                .padding(start = 12.dp, end = 16.dp)
                .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                .then(
                    if (selectionMode && interactive) {
                        // 多选态下点行尾复选框区域同样切换选中（视觉 Checkbox 本身不处理事件）。
                        Modifier.clickable(
                            onClickLabel = if (selected) "取消选择" else "选择",
                            onClick = onToggleSelection,
                        )
                    } else {
                        Modifier
                    },
                ),
            contentAlignment = Alignment.Center,
        ) {
            if (selectionMode) {
                Checkbox(
                    checked = selected,
                    onCheckedChange = null,
                    modifier = Modifier.clearAndSetSemantics { },
                )
            } else {
                Switch(
                    checked = entry.isLocked,
                    onCheckedChange = onLockedChange,
                    enabled = !isProtected,
                    modifier = Modifier.semantics {
                        contentDescription = "${entry.label} 上锁开关"
                    },
                )
            }
        }
    }
}
