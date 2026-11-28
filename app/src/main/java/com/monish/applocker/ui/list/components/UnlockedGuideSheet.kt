package com.monish.applocker.ui.list.components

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
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Fingerprint
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.NotificationsOff
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.monish.applocker.core.model.AppEntry
import com.monish.applocker.ui.components.AppIcon

/**
 * 未上锁行的单击引导面板（约 1/4–1/3 屏）：
 * 只读展示上锁后可用的 5 项能力，底部「上锁」按钮是**唯一**能改变状态的入口。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun UnlockedGuideSheet(
    entry: AppEntry,
    onDismiss: () -> Unit,
    onLock: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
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
            Row(verticalAlignment = Alignment.CenterVertically) {
                AppIcon(
                    packageName = entry.packageName,
                    label = entry.label,
                    size = 32.dp,
                    corner = 8.dp,
                )
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = entry.label,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "上锁后打开该应用需要密码",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Spacer(Modifier.height(16.dp))
            GuideCapability(
                icon = Icons.Default.NotificationsOff,
                text = "拦截通知：隐藏通知内容（需通知使用权）",
            )
            GuideCapability(
                icon = Icons.Default.Fingerprint,
                text = "不使用生物识别：只允许密码解锁",
            )
            GuideCapability(
                icon = Icons.Default.DeleteOutline,
                text = "允许卸载：关闭后阻止卸载（需 Root 权限）",
            )
            GuideCapability(
                icon = Icons.Default.Lock,
                text = "独立密码：与全局密码不同",
            )
            GuideCapability(
                icon = Icons.Default.Timer,
                text = "关闭后上锁时间：立即或 1–10 分钟后重新上锁",
            )
            Spacer(Modifier.height(8.dp))
            Button(
                onClick = onLock,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp),
            ) {
                Text("上锁")
            }
        }
    }
}

@Composable
private fun GuideCapability(
    icon: ImageVector,
    text: String,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            modifier = Modifier.size(18.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.width(12.dp))
        Text(
            text = text,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
