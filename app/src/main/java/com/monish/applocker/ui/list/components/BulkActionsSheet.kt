package com.monish.applocker.ui.list.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Fingerprint
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.NotificationsOff
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import com.monish.applocker.core.model.AppEntry

/** 批量设置支持的上锁时长（与 AppFeatures.relockMinutes 的 0..10 语义一致）。 */
private val RelockOptions = listOf(0, 1, 2, 3, 5, 10)

private fun relockOptionLabel(minutes: Int): String =
    if (minutes <= 0) "立即上锁" else "${minutes} 分钟后上锁"

/**
 * 已上锁组的多选批量设置面板（不含独立密码）。
 *
 * 三态开关规则：所选应用并非全部开启时点击 → 全部开启；全部开启时点击 → 全部关闭。
 * 每次点击由调用方立即写入仓库（`batchUpdateFeatures`），本组件只读取最新入口数据。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BulkActionsSheet(
    entries: List<AppEntry>,
    rootAvailable: Boolean,
    onDismiss: () -> Unit,
    onSetInterceptNotifications: (Boolean) -> Unit,
    onSetSkipBiometric: (Boolean) -> Unit,
    onSetAllowUninstall: (Boolean) -> Unit,
    onSetRelockMinutes: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val features = entries.map { it.features }

    val interceptAll = features.isNotEmpty() && features.all { it.interceptNotifications }
    val interceptMixed = !interceptAll && features.any { it.interceptNotifications }
    val skipBiometricAll = features.isNotEmpty() && features.all { it.skipBiometric }
    val skipBiometricMixed = !skipBiometricAll && features.any { it.skipBiometric }
    val allowUninstallAll = features.isNotEmpty() && features.all { it.allowUninstall }
    val allowUninstallMixed = !allowUninstallAll && features.any { it.allowUninstall }
    val relockValues = features.map { it.relockMinutes }.distinct()
    val relockMixed = relockValues.size > 1
    val relockMinutes = relockValues.singleOrNull() ?: 0

    var relockMenuExpanded by remember { mutableStateOf(false) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        modifier = modifier,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 24.dp, end = 24.dp, bottom = 24.dp),
        ) {
            Text(
                text = "批量设置",
                style = MaterialTheme.typography.titleLarge,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = "已选择 ${entries.size} 个应用，改动立即生效",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(8.dp))
            BulkSwitchRow(
                icon = Icons.Default.NotificationsOff,
                title = "拦截通知",
                description = "隐藏该应用的通知内容（需要通知使用权）",
                checked = interceptAll,
                mixed = interceptMixed,
                enabled = true,
                onCheckedChange = onSetInterceptNotifications,
            )
            BulkSwitchRow(
                icon = Icons.Default.Fingerprint,
                title = "不使用生物识别",
                description = "这些应用只允许密码解锁",
                checked = skipBiometricAll,
                mixed = skipBiometricMixed,
                enabled = true,
                onCheckedChange = onSetSkipBiometric,
            )
            BulkSwitchRow(
                icon = Icons.Default.DeleteOutline,
                title = "允许卸载",
                description = if (rootAvailable) "关闭后阻止卸载被锁应用" else "需要 Root 权限",
                checked = allowUninstallAll,
                mixed = allowUninstallMixed,
                enabled = rootAvailable,
                onCheckedChange = onSetAllowUninstall,
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 56.dp)
                    .padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = Icons.Default.Timer,
                    contentDescription = null,
                    modifier = Modifier.size(24.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "关闭后上锁时间",
                        style = MaterialTheme.typography.bodyLarge,
                    )
                    Text(
                        text = if (relockMixed) "所选应用当前设置不同" else relockOptionLabel(relockMinutes),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Spacer(Modifier.width(12.dp))
                Box {
                    TextButton(onClick = { relockMenuExpanded = true }) {
                        Text(if (relockMixed) "多个值" else relockOptionLabel(relockMinutes))
                        Icon(
                            imageVector = Icons.Default.KeyboardArrowDown,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                    DropdownMenu(
                        expanded = relockMenuExpanded,
                        onDismissRequest = { relockMenuExpanded = false },
                    ) {
                        RelockOptions.forEach { minutes ->
                            DropdownMenuItem(
                                text = { Text(relockOptionLabel(minutes)) },
                                onClick = {
                                    relockMenuExpanded = false
                                    onSetRelockMinutes(minutes)
                                },
                                trailingIcon = {
                                    if (!relockMixed && relockMinutes == minutes) {
                                        Icon(
                                            imageVector = Icons.Default.Check,
                                            contentDescription = null,
                                        )
                                    }
                                },
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
            TextButton(
                onClick = onDismiss,
                modifier = Modifier
                    .align(Alignment.End)
                    .heightIn(min = 48.dp),
            ) {
                Text("完成")
            }
        }
    }
}

@Composable
private fun BulkSwitchRow(
    icon: ImageVector,
    title: String,
    description: String,
    checked: Boolean,
    mixed: Boolean,
    enabled: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            modifier = Modifier.size(24.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                color = if (enabled) {
                    MaterialTheme.colorScheme.onSurface
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
            )
            Text(
                text = if (mixed) "部分开启，点按可全部开启" else description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.width(12.dp))
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            enabled = enabled,
        )
    }
}
