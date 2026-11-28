package com.monish.applocker.ui.onboarding

import android.content.ComponentName
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AccessibilityNew
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.monish.applocker.App
import com.monish.applocker.core.util.PermissionUtils
import com.monish.applocker.service.AppLockAccessibilityService
import com.monish.applocker.service.NotificationGuardService
import com.monish.applocker.ui.password.PasswordSetupMode
import com.monish.applocker.ui.password.PasswordSetupRequest
import com.monish.applocker.ui.password.PasswordSetupScreen
import kotlinx.coroutines.launch

/** 引导总步数：欢迎 → 密码 → 无障碍 → 悬浮窗 → 通知/电池 → 完成。 */
private const val TOTAL_STEPS = 6

/**
 * 首次使用引导（单页分步）。
 *
 * 流程：
 * 0 欢迎 + 保护边界声明 → 1 设置全局密码（不可跳过）→ 2 无障碍服务 → 3 悬浮窗权限
 * → 4 通知使用权 / 电池优化（均可选）→ 5 完成。
 *
 * 权限步骤未授予时仍可「下一步」，但完成页会明确提示保护未完全开启，不阻塞用户。
 */
@Composable
fun OnboardingScreen(
    onFinished: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val container = remember { (context.applicationContext as App).container }
    val settings by container.settingsRepository.settings.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()

    var step by rememberSaveable { mutableStateOf(0) }

    var accessibilityGranted by remember {
        mutableStateOf(
            PermissionUtils.isAccessibilityServiceEnabled(context, AppLockAccessibilityService::class.java),
        )
    }
    var overlayGranted by remember { mutableStateOf(PermissionUtils.canDrawOverlays(context)) }
    var notificationGranted by remember {
        mutableStateOf(
            PermissionUtils.isNotificationListenerEnabled(
                context,
                ComponentName(context, NotificationGuardService::class.java),
            ),
        )
    }
    var batteryIgnored by remember { mutableStateOf(PermissionUtils.isIgnoringBatteryOptimizations(context)) }

    // 从系统设置返回时（ON_RESUME）自动刷新权限状态，无需手动刷新。
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        accessibilityGranted =
            PermissionUtils.isAccessibilityServiceEnabled(context, AppLockAccessibilityService::class.java)
        overlayGranted = PermissionUtils.canDrawOverlays(context)
        notificationGranted = PermissionUtils.isNotificationListenerEnabled(
            context,
            ComponentName(context, NotificationGuardService::class.java),
        )
        batteryIgnored = PermissionUtils.isIgnoringBatteryOptimizations(context)
    }

    BackHandler(enabled = step > 0) { step -= 1 }

    Surface(modifier = modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .safeDrawingPadding()
                .padding(horizontal = 24.dp),
        ) {
            // 步骤 1 内嵌的 PasswordSetupScreen 自带顶栏与返回按钮，这里只保留进度指示；
            // 若密码已设置（返回本步）则没有内嵌页面，因此恢复本页返回按钮。
            OnboardingHeader(
                step = step,
                showBack = step > 0 && (step != 1 || settings.hasCredential),
                onBack = { if (step > 0) step -= 1 },
            )

            AnimatedContent(
                targetState = step,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                transitionSpec = {
                    fadeIn(animationSpec = tween(durationMillis = 250)) togetherWith
                        fadeOut(animationSpec = tween(durationMillis = 150))
                },
                label = "onboarding_step",
            ) { currentStep ->
                when (currentStep) {
                    0 -> WelcomeStepContent()
                    1 -> PasswordStepContent(
                        hasCredential = settings.hasCredential,
                        onBack = { step = 0 },
                        onPasswordReady = { step = 2 },
                    )

                    2 -> AccessibilityStepContent(
                        granted = accessibilityGranted,
                        onOpenSettings = { PermissionUtils.openAccessibilitySettings(context) },
                    )

                    3 -> OverlayStepContent(
                        granted = overlayGranted,
                        onOpenSettings = { PermissionUtils.openOverlaySettings(context) },
                    )

                    4 -> OptionalPermissionsStepContent(
                        notificationGranted = notificationGranted,
                        batteryIgnored = batteryIgnored,
                        onOpenNotificationSettings = {
                            PermissionUtils.openNotificationListenerSettings(context)
                        },
                        onOpenBatterySettings = {
                            PermissionUtils.openBatteryOptimizationSettings(context)
                        },
                    )

                    else -> DoneStepContent(
                        hasCredential = settings.hasCredential,
                        accessibilityGranted = accessibilityGranted,
                        overlayGranted = overlayGranted,
                        notificationGranted = notificationGranted,
                        batteryIgnored = batteryIgnored,
                    )
                }
            }

            // 密码步骤由 PasswordSetupScreen 自己提供操作按钮，这里不再叠加底部操作栏。
            if (step != 1) {
                Spacer(Modifier.height(8.dp))
                OnboardingBottomActions(
                    step = step,
                    accessibilityGranted = accessibilityGranted,
                    overlayGranted = overlayGranted,
                    onPrevious = { if (step > 0) step -= 1 },
                    onNext = { step = (step + 1).coerceAtMost(TOTAL_STEPS - 1) },
                    onFinish = {
                        if (!settings.hasCredential) {
                            step = 1
                        } else {
                            scope.launch {
                                container.settingsRepository.setOnboardingCompleted(true)
                                onFinished()
                            }
                        }
                    },
                )
            }
        }
    }
}

// ---------------------------------------------------------------------------
// 顶部步骤指示
// ---------------------------------------------------------------------------

@Composable
private fun OnboardingHeader(step: Int, showBack: Boolean, onBack: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (showBack) {
            IconButton(onClick = onBack) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = "上一步",
                )
            }
        } else {
            Spacer(Modifier.width(48.dp))
        }
        LinearProgressIndicator(
            progress = { (step + 1).toFloat() / TOTAL_STEPS.toFloat() },
            modifier = Modifier
                .weight(1f)
                .height(4.dp)
                .clip(CircleShape),
            color = MaterialTheme.colorScheme.primary,
            trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
        )
        Text(
            text = "第 ${step + 1} 步 / 共 $TOTAL_STEPS 步",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier
                .padding(start = 12.dp)
                .semantics { contentDescription = "第 ${step + 1} 步，共 $TOTAL_STEPS 步" },
        )
    }
}

// ---------------------------------------------------------------------------
// 底部统一操作栏
// ---------------------------------------------------------------------------

@Composable
private fun OnboardingBottomActions(
    step: Int,
    accessibilityGranted: Boolean,
    overlayGranted: Boolean,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onFinish: () -> Unit,
) {
    val hint = when {
        step == 2 && !accessibilityGranted -> "未开启也可以继续，但应用锁将无法检测前台应用，保护不会生效。"
        step == 3 && !overlayGranted -> "未授权也可以继续，但解锁页可能无法覆盖在被保护应用之上。"
        step == 4 -> "以上两项均为可选，未开启仅影响通知拦截与后台稳定性。"
        else -> null
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 16.dp),
    ) {
        if (hint != null) {
            Text(
                text = hint,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = 8.dp),
            )
        }
        when (step) {
            0 -> Button(
                onClick = onNext,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp),
            ) {
                Text("开始配置")
            }

            5 -> Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                OutlinedButton(
                    onClick = onPrevious,
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp),
                ) {
                    Text("上一步")
                }
                Button(
                    onClick = onFinish,
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp),
                ) {
                    Text("开始使用")
                }
            }

            else -> Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                OutlinedButton(
                    onClick = onPrevious,
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp),
                ) {
                    Text("上一步")
                }
                Button(
                    onClick = onNext,
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp),
                ) {
                    Text("下一步")
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------
// 步骤 0：欢迎 / 边界声明
// ---------------------------------------------------------------------------

@Composable
private fun WelcomeStepContent() {
    ScrollableStepColumn {
        StepIcon(Icons.Filled.Shield)
        StepTitle("欢迎使用应用锁")
        StepDescription("用密码保护你选择的应用。解锁后才能查看应用内容，通知也可以隐藏。")
        BulletList(
            listOf(
                "只保护你选择的应用，其余应用不受影响",
                "支持指纹/人脸、数字密码、手势三种解锁方式",
                "数据仅保存在本机，不上传任何信息",
            ),
        )
        Spacer(Modifier.height(24.dp))
        InfoCard(
            title = "关于保护边界",
            body = "本应用纯本地运行：没有网络权限、没有广告，数据只保存在本机。" +
                "它用于防止同设备他人随手打开你的应用，无法对抗 ADB 调试、Root、安全模式" +
                "或强制停止等系统级手段，请勿用于对抗专业攻击。",
        )
        Spacer(Modifier.height(24.dp))
    }
}

// ---------------------------------------------------------------------------
// 步骤 1：设置全局密码（内嵌密码设置页）
// ---------------------------------------------------------------------------

@Composable
private fun PasswordStepContent(
    hasCredential: Boolean,
    onBack: () -> Unit,
    onPasswordReady: () -> Unit,
) {
    if (hasCredential) {
        // 从后续步骤返回本步时密码已经设置过，避免再次进入创建流程。
        ScrollableStepColumn {
            StepIcon(Icons.Filled.Lock)
            StepTitle("解锁密码已设置")
            StepDescription("全局密码已保存，可以继续开启保护所需的系统权限。")
            BulletList(
                listOf(
                    "密码以加盐哈希保存，不保存明文",
                    "忘记密码时可在设置中验证后修改",
                    "可在支持时开启生物识别解锁",
                ),
            )
            Spacer(Modifier.height(24.dp))
            Button(
                onClick = onPasswordReady,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp),
            ) {
                Text("下一步")
            }
            Spacer(Modifier.height(16.dp))
        }
    } else {
        // 该页面由 ui-unlock 模块提供；未设置密码前不允许离开本步（底部无下一步）。
        PasswordSetupScreen(
            request = PasswordSetupRequest(mode = PasswordSetupMode.GLOBAL_CREATE),
            onDone = { onPasswordReady() },
            onBack = onBack,
            modifier = Modifier.fillMaxSize(),
        )
    }
}

// ---------------------------------------------------------------------------
// 步骤 2：无障碍服务
// ---------------------------------------------------------------------------

@Composable
private fun AccessibilityStepContent(
    granted: Boolean,
    onOpenSettings: () -> Unit,
) {
    ScrollableStepColumn {
        StepIcon(Icons.Filled.AccessibilityNew)
        StepTitle("开启无障碍服务")
        StepDescription("应用锁通过无障碍服务判断当前打开的应用，并在受保护应用出现时显示解锁页。")
        BulletList(
            listOf(
                "检测应用何时进入前台",
                "在受保护应用之上显示解锁页",
                "只读取包名与窗口层级，不读取界面文字或输入内容",
            ),
        )
        Spacer(Modifier.height(24.dp))
        InfoCard(
            title = "为什么需要",
            body = "没有无障碍服务，应用锁无法知道当前打开的是哪个应用，保护也就不会生效。" +
                "你可以随时在系统设置中关闭它，关闭后保护自动失效。",
        )
        Spacer(Modifier.height(16.dp))
        PermissionStatusCard(
            title = "无障碍服务",
            granted = granted,
            grantedHint = "已开启，可以继续",
            deniedHint = "尚未开启，保护不会生效",
            actionLabel = "去开启",
            onAction = onOpenSettings,
        )
        Spacer(Modifier.height(24.dp))
    }
}

// ---------------------------------------------------------------------------
// 步骤 3：悬浮窗权限
// ---------------------------------------------------------------------------

@Composable
private fun OverlayStepContent(
    granted: Boolean,
    onOpenSettings: () -> Unit,
) {
    ScrollableStepColumn {
        StepIcon(Icons.Filled.Layers)
        StepTitle("授予悬浮窗权限")
        StepDescription("解锁页需要显示在受保护应用之上，部分系统版本要求单独授予悬浮窗权限。")
        BulletList(
            listOf(
                "在受保护应用之上覆盖解锁页",
                "只用于显示解锁界面，不遮挡其它系统界面",
                "可随时在系统设置中关闭",
            ),
        )
        Spacer(Modifier.height(24.dp))
        InfoCard(
            title = "可以跳过吗",
            body = "若你的系统没有该设置项，可以先跳过；多数系统上解锁页仍会以全屏页面显示。" +
                "但部分机型在缺少该权限时无法覆盖被保护应用，建议尽量开启。",
        )
        Spacer(Modifier.height(16.dp))
        PermissionStatusCard(
            title = "悬浮窗权限",
            granted = granted,
            grantedHint = "已授权，可以继续",
            deniedHint = "尚未授权，解锁页覆盖可能失效",
            actionLabel = "去授权",
            onAction = onOpenSettings,
        )
        Spacer(Modifier.height(24.dp))
    }
}

// ---------------------------------------------------------------------------
// 步骤 4：通知使用权 + 电池优化（均为可选）
// ---------------------------------------------------------------------------

@Composable
private fun OptionalPermissionsStepContent(
    notificationGranted: Boolean,
    batteryIgnored: Boolean,
    onOpenNotificationSettings: () -> Unit,
    onOpenBatterySettings: () -> Unit,
) {
    ScrollableStepColumn {
        StepIcon(Icons.Filled.Notifications)
        StepTitle("可选：通知与后台权限")
        StepDescription("以下权限均为可选项，不开启也能使用应用锁，只是相关能力会受限。")

        Spacer(Modifier.height(24.dp))
        InfoCard(
            title = "通知使用权（可选）",
            body = "开启后，可以选择在被保护应用收到通知时隐藏通知内容。" +
                "本应用不会把通知内容用于其它用途，也可以随时关闭。",
        )
        Spacer(Modifier.height(12.dp))
        PermissionStatusCard(
            title = "通知使用权",
            granted = notificationGranted,
            grantedHint = "已开启，通知拦截可用",
            deniedHint = "未开启，通知拦截不可用",
            actionLabel = "去开启",
            onAction = onOpenNotificationSettings,
        )

        Spacer(Modifier.height(24.dp))
        InfoCard(
            title = "忽略电池优化（可选）",
            body = "防止系统在后台停止保护服务。不设置时应用锁仍可使用，" +
                "但部分机型可能在后台被系统停止，导致保护中断。",
        )
        Spacer(Modifier.height(12.dp))
        PermissionStatusCard(
            title = "电池优化",
            granted = batteryIgnored,
            grantedHint = "已允许后台运行",
            deniedHint = "未设置，后台可能被停止",
            actionLabel = "去设置",
            onAction = onOpenBatterySettings,
        )
        Spacer(Modifier.height(24.dp))
    }
}

// ---------------------------------------------------------------------------
// 步骤 5：完成
// ---------------------------------------------------------------------------

@Composable
private fun DoneStepContent(
    hasCredential: Boolean,
    accessibilityGranted: Boolean,
    overlayGranted: Boolean,
    notificationGranted: Boolean,
    batteryIgnored: Boolean,
) {
    val criticalReady = hasCredential && accessibilityGranted && overlayGranted
    ScrollableStepColumn {
        StepIcon(Icons.Filled.CheckCircle)
        StepTitle("设置完成")
        StepDescription("保护已就绪。你可以随时在设置中调整权限与密码。")
        Spacer(Modifier.height(24.dp))
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            SummaryRow(label = "解锁密码", granted = hasCredential)
            SummaryRow(label = "无障碍服务", granted = accessibilityGranted)
            SummaryRow(label = "悬浮窗权限", granted = overlayGranted)
            SummaryRow(label = "通知使用权（可选）", granted = notificationGranted)
            SummaryRow(label = "电池优化（可选）", granted = batteryIgnored)
        }
        if (!criticalReady) {
            Spacer(Modifier.height(16.dp))
            WarningCard(
                title = "保护未完全开启",
                body = buildString {
                    append("以下关键项尚未完成：")
                    if (!hasCredential) append("解锁密码、")
                    if (!accessibilityGranted) append("无障碍服务、")
                    if (!overlayGranted) append("悬浮窗权限、")
                    setLength(length - 1)
                    append("。你可以先用「上一步」补齐，或稍后在设置中开启。")
                },
            )
        }
        Spacer(Modifier.height(16.dp))
        Text(
            text = "解锁页与密码数据仅保存在本机；卸载本应用会删除全部数据。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun SummaryRow(label: String, granted: Boolean) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = if (granted) Icons.Filled.CheckCircle else Icons.Filled.Warning,
            contentDescription = null,
            tint = if (granted) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.error
            },
            modifier = Modifier.size(20.dp),
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f),
        )
        PermissionStatusPill(granted = granted)
    }
}

// ---------------------------------------------------------------------------
// 复用小组件
// ---------------------------------------------------------------------------

@Composable
private fun ScrollableStepColumn(content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(vertical = 8.dp),
        verticalArrangement = Arrangement.Top,
        content = content,
    )
}

@Composable
private fun StepIcon(icon: ImageVector) {
    Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Box(
            modifier = Modifier
                .size(96.dp)
                .clip(MaterialTheme.shapes.extraLarge)
                .background(MaterialTheme.colorScheme.primaryContainer),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                modifier = Modifier.size(44.dp),
            )
        }
    }
}

@Composable
private fun StepTitle(text: String) {
    Spacer(Modifier.height(24.dp))
    Text(
        text = text,
        style = MaterialTheme.typography.headlineSmall,
        color = MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.semantics { heading() },
    )
}

@Composable
private fun StepDescription(text: String) {
    Spacer(Modifier.height(12.dp))
    Text(
        text = text,
        style = MaterialTheme.typography.bodyLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun BulletList(items: List<String>) {
    Spacer(Modifier.height(24.dp))
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        items.forEach { item ->
            Row(verticalAlignment = Alignment.Top) {
                Icon(
                    imageVector = Icons.Filled.CheckCircle,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = item,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
        }
    }
}

@Composable
private fun InfoCard(title: String, body: String) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = body,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun WarningCard(title: String, body: String) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.errorContainer,
        contentColor = MaterialTheme.colorScheme.onErrorContainer,
    ) {
        Row(modifier = Modifier.padding(16.dp), verticalAlignment = Alignment.Top) {
            Icon(
                imageVector = Icons.Filled.Warning,
                contentDescription = null,
                modifier = Modifier.size(20.dp),
            )
            Spacer(Modifier.width(8.dp))
            Column {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = body,
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
    }
}

@Composable
private fun PermissionStatusCard(
    title: String,
    granted: Boolean,
    grantedHint: String,
    deniedHint: String,
    actionLabel: String,
    onAction: () -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f),
                )
                PermissionStatusPill(granted = granted)
            }
            Spacer(Modifier.height(4.dp))
            Text(
                text = if (granted) grantedHint else deniedHint,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(8.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = onAction) {
                    Text(if (granted) "已开启 · 去设置" else actionLabel)
                }
            }
        }
    }
}

@Composable
private fun PermissionStatusPill(granted: Boolean) {
    val containerColor = if (granted) {
        MaterialTheme.colorScheme.primaryContainer
    } else {
        MaterialTheme.colorScheme.errorContainer
    }
    val contentColor = if (granted) {
        MaterialTheme.colorScheme.onPrimaryContainer
    } else {
        MaterialTheme.colorScheme.onErrorContainer
    }
    Surface(
        color = containerColor,
        contentColor = contentColor,
        shape = CircleShape,
        modifier = Modifier.height(24.dp),
    ) {
        Box(modifier = Modifier.padding(horizontal = 8.dp), contentAlignment = Alignment.Center) {
            Text(
                text = if (granted) "已开启" else "未开启",
                style = MaterialTheme.typography.labelSmall,
            )
        }
    }
}
