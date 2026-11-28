package com.monish.applocker.ui.detail

import android.content.ComponentName
import androidx.biometric.BiometricManager
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.monish.applocker.App
import com.monish.applocker.core.model.AppEntry
import com.monish.applocker.core.util.PermissionUtils
import com.monish.applocker.service.NotificationGuardService
import com.monish.applocker.ui.components.AppIcon
import com.monish.applocker.ui.detail.components.FeatureSwitchRow
import com.monish.applocker.ui.detail.components.NavigationFeatureRow
import kotlinx.coroutines.launch

/**
 * 每应用设置面板（约 1/4 屏高的 [ModalBottomSheet]）。
 *
 * 5 个功能项全部**即时保存**（无「保存」按钮）：
 * 1. 拦截通知（Switch，即时写 DataStore）
 * 2. 不使用生物识别（Switch，需全局开生物识别且设备可用才可操作）
 * 3. 允许卸载（Switch，需开启 Root 增强并已授予 root 才可操作）
 * 4. 独立密码（导航行：先隐藏面板，再 onDismiss + onEditIndependentPassword）
 * 5. 关闭软件后上锁时间（导航行：打开滚轮对话框，确定后即时保存）
 *
 * 交互铁律：Switch 行只有 Switch 可切换，行文字/空白不可点击（整行不加 clickable）；
 * 导航行整行可点。
 *
 * 高度：内容高度 = 屏高 × 25%，clamp 216dp..300dp，且不超过屏高 50%；
 * 内部 `Column + verticalScroll` 保证 5 项均可滚动到达（面板高度不随内容变化）。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppDetailSheet(
    app: AppEntry,
    onDismiss: () -> Unit,
    onEditIndependentPassword: (packageName: String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val container = remember(context) { (context.applicationContext as App).container }
    val scope = rememberCoroutineScope()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    // 以仓库数据为准（写 DataStore 后自动回填）；仓库尚未加载时回退到传入的 AppEntry。
    val configs by container.appConfigRepository.configs.collectAsState()
    val config = configs[app.packageName] ?: app.config
    val features = config.features

    val settings by container.settingsRepository.settings.collectAsState()

    val notificationAccessGranted = remember {
        PermissionUtils.isNotificationListenerEnabled(
            context,
            ComponentName(context, NotificationGuardService::class.java),
        )
    }

    // 设备是否具备可用的生物识别（已录入硬件/凭据）。仅用于 UI 门控，不发起认证。
    val biometricAvailable = remember {
        BiometricManager.from(context).canAuthenticate(
            BiometricManager.Authenticators.BIOMETRIC_STRONG or
                BiometricManager.Authenticators.BIOMETRIC_WEAK,
        ) == BiometricManager.BIOMETRIC_SUCCESS
    }
    val biometricUsable = settings.biometricEnabled && biometricAvailable
    val biometricHint = when {
        !biometricAvailable -> "设备未录入生物识别"
        !settings.biometricEnabled -> "未启用生物识别"
        else -> null
    }

    // 「允许卸载」仅在开启 Root 增强且已获得 root 授权时可操作。
    val rootReady = settings.rootFeatureEnabled && container.rootBridge.lastKnown == true

    var showRelockDialog by remember { mutableStateOf(false) }

    // 面板高度自适应内容：不再固定 1/4 屏，保证 5 个菜单项一屏完整可见；
    // 极端小屏 / 超大字体下内容超过 75% 屏高时才内部滚动。
    val screenHeight = LocalConfiguration.current.screenHeightDp.dp
    val maxPanelHeight = (screenHeight * 0.75f).coerceAtLeast(320.dp)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        modifier = modifier,
        sheetState = sheetState,
        // shape / containerColor / scrim / dragHandle / contentWindowInsets 全部使用 M3 默认。
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = maxPanelHeight)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp),
        ) {
                // 标题行：24dp 图标 + 应用名 + 「完成」
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    AppIcon(
                        packageName = app.packageName,
                        label = app.label,
                        size = 24.dp,
                        corner = 8.dp,
                    )
                    Spacer(Modifier.width(12.dp))
                    Text(
                        text = app.label,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(
                        onClick = {
                            scope.launch { sheetState.hide() }
                                .invokeOnCompletion { onDismiss() }
                        },
                    ) {
                        Text("完成")
                    }
                }

                // 1. 拦截通知：未授予通知使用权时仍可开启，仅提示。
                FeatureSwitchRow(
                    title = "拦截通知",
                    checked = features.interceptNotifications,
                    onCheckedChange = { checked ->
                        scope.launch {
                            container.appConfigRepository.setFeature(app.packageName) {
                                it.copy(interceptNotifications = checked)
                            }
                        }
                    },
                    supportingText = if (!notificationAccessGranted) {
                        "需授予通知使用权后生效"
                    } else {
                        null
                    },
                )

                // 2. 不使用生物识别：全局未启用生物识别 / 设备无可用生物识别时禁用。
                FeatureSwitchRow(
                    title = "不使用生物识别",
                    checked = features.skipBiometric,
                    enabled = biometricUsable,
                    onCheckedChange = { checked ->
                        scope.launch {
                            container.appConfigRepository.setFeature(app.packageName) {
                                it.copy(skipBiometric = checked)
                            }
                        }
                    },
                    supportingText = if (!biometricUsable) biometricHint else null,
                )

                // 3. 允许卸载：第三方应用需要 root 才能阻止卸载，未就绪时禁用并说明。
                FeatureSwitchRow(
                    title = "允许卸载",
                    checked = features.allowUninstall,
                    enabled = rootReady,
                    onCheckedChange = { checked ->
                        scope.launch {
                            container.appConfigRepository.setFeature(app.packageName) {
                                it.copy(allowUninstall = checked)
                            }
                        }
                    },
                    supportingText = if (!rootReady) {
                        "需要 Root 权限才能阻止卸载"
                    } else {
                        "实验性：真正阻止卸载需要系统级设备所有者能力，当前版本可能不生效"
                    },
                )

                // 4. 独立密码：先隐藏面板再关闭面板 + 进入全屏独立密码页，避免面板盖住新页面。
                NavigationFeatureRow(
                    title = "独立密码",
                    value = if (config.hasIndependentPassword) "已设置" else "未设置",
                    onClickLabel = "打开独立密码设置",
                    onClick = {
                        scope.launch { sheetState.hide() }.invokeOnCompletion {
                            onDismiss()
                            onEditIndependentPassword(app.packageName)
                        }
                    },
                )

                // 5. 关闭软件后上锁时间：点击打开滚轮对话框，确定后即时保存。
                NavigationFeatureRow(
                    title = "关闭软件后上锁时间",
                    value = features.relockLabel,
                    valueColor = MaterialTheme.colorScheme.primary,
                    onClickLabel = "选择上锁时间",
                    onClick = { showRelockDialog = true },
                )

                Spacer(Modifier.height(8.dp))
        }

        if (showRelockDialog) {
            AutoLockDelayDialog(
                initialMinutes = features.relockMinutes,
                onDismiss = { showRelockDialog = false },
                onConfirm = { minutes ->
                    showRelockDialog = false
                    scope.launch {
                        container.appConfigRepository.setRelockMinutes(app.packageName, minutes)
                    }
                },
            )
        }
    }
}
