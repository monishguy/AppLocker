package com.monish.applocker.ui.list.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.monish.applocker.core.model.AppEntry

/**
 * 只读功能小标签（自绘，不用 M3 Chip）。
 *
 * 不用 Chip 的原因：Chip 必须提供 onClick，会向 TalkBack 暴露「按钮」角色，
 * 并带有 48dp 最小高度，会把列表行撑高；这里只需要纯展示。
 */
@Composable
fun FeatureTag(
    text: String,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        shape = MaterialTheme.shapes.small,
        color = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
        )
    }
}

/**
 * 行内功能标签行（仅已上锁应用展示）。
 *
 * 顺序固定：拦截通知 → 仅密码 → 允许卸载 → 独立密码 → 上锁时间。
 *
 * [tagDisplayAll] 语义：
 * - true：所有已开启功能的标签都显示，并且时间标签始终显示（默认「立即上锁」也会显示）；
 * - false：仅显示非默认项（三个开关默认 false，上锁时间默认 0 = 立即上锁）。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FeatureTagRow(
    entry: AppEntry,
    tagDisplayAll: Boolean,
    modifier: Modifier = Modifier,
) {
    val features = entry.features
    val hasIndependentPassword = entry.config.hasIndependentPassword
    val labels = remember(features, hasIndependentPassword, tagDisplayAll) {
        buildList {
            if (features.interceptNotifications) add("拦截通知")
            if (features.skipBiometric) add("仅密码")
            if (features.allowUninstall) add("允许卸载")
            if (hasIndependentPassword) add("独立密码")
            if (features.relockMinutes > 0 || tagDisplayAll) add(features.relockLabel)
        }
    }
    if (labels.isEmpty()) return
    FlowRow(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        labels.forEach { label ->
            FeatureTag(text = label)
        }
    }
}
