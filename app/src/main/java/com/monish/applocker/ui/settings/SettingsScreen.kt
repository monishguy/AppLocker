package com.monish.applocker.ui.settings

import android.app.Activity
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import androidx.biometric.BiometricManager
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.filled.AccessibilityNew
import androidx.compose.material.icons.filled.BatteryAlert
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Fingerprint
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Screenshot
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Tag
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.monish.applocker.App
import com.monish.applocker.R
import com.monish.applocker.core.disguise.DisguiseManager
import com.monish.applocker.core.disguise.DisguisePresets
import com.monish.applocker.core.model.CredentialType
import com.monish.applocker.core.model.DarkModeOption
import com.monish.applocker.core.model.DisguisePreset
import com.monish.applocker.core.model.GlobalSettings
import com.monish.applocker.core.model.SortMode
import com.monish.applocker.core.util.PermissionUtils
import com.monish.applocker.service.AppLockAccessibilityService
import com.monish.applocker.service.AppLockDeviceAdminReceiver
import com.monish.applocker.service.NotificationGuardService
import com.monish.applocker.ui.settings.components.AppLegalInfo
import com.monish.applocker.ui.settings.components.DisguisePresetRow
import com.monish.applocker.ui.settings.components.LegalTextDialog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 系统权限状态快照；null 表示尚未检测完成。 */
private data class PermissionSnapshot(
    val accessibility: Boolean? = null,
    val overlay: Boolean? = null,
    val notificationAccess: Boolean? = null,
    val batteryOptimizationIgnored: Boolean? = null,
)

/**
 * 设置页：安全、防护状态、Root（高级）、外观、列表、数据、关于。
 *
 * 所有修改即时持久化到 DataStore；权限状态在 ON_RESUME 时重新检测（从系统设置返回后自动刷新）。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    onBack: () -> Unit,
    onChangeGlobalPassword: () -> Unit,
    onOpenAbout: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val container = remember { (context.applicationContext as App).container }
    val settings by container.settingsRepository.settings.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    var permissions by remember { mutableStateOf(detectPermissions(context)) }
    var rootGranted by remember { mutableStateOf(container.rootBridge.lastKnown) }
    var rootChecking by remember { mutableStateOf(false) }

    var showBiometricDialog by remember { mutableStateOf(false) }
    var showDarkModeDialog by remember { mutableStateOf(false) }
    var showSortMenu by remember { mutableStateOf(false) }
    var showResetDialog by remember { mutableStateOf(false) }
    var resetAcknowledged by remember { mutableStateOf(false) }
    var resetting by remember { mutableStateOf(false) }
    var pendingDisguisePreset by remember { mutableStateOf<DisguisePreset?>(null) }
    var showLicenseDialog by remember { mutableStateOf(false) }
    var showDisclaimerDialog by remember { mutableStateOf(false) }
    var showRealUninstallDialog by remember { mutableStateOf(false) }
    // 真实防卸载：设备管理员激活状态（ON_RESUME 时实时刷新，覆盖从系统设置返回的场景）。
    var deviceAdminActive by remember { mutableStateOf(isDeviceAdminActive(context)) }
    // 已跳转系统「添加设备管理员」页：返回后提示激活结果。
    var pendingDeviceAdminRequest by remember { mutableStateOf(false) }

    val biometricAvailable = remember(context) { isBiometricAvailable(context) }
    val versionText = remember(context) { AppLegalInfo.versionLine(context) }
    val deviceAdminComponent = remember(context) {
        ComponentName(context, AppLockDeviceAdminReceiver::class.java)
    }

    // 从系统设置返回后自动刷新权限状态与设备管理员状态。
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        permissions = detectPermissions(context)
        deviceAdminActive = isDeviceAdminActive(context)
        if (pendingDeviceAdminRequest) {
            pendingDeviceAdminRequest = false
            val active = deviceAdminActive
            scope.launch {
                snackbarHostState.showSnackbar(
                    if (active) "已启用防卸载" else "未启用防卸载，可在系统设置中检查",
                )
            }
        }
    }

    val detectRoot: () -> Unit = {
        if (!rootChecking) {
            rootChecking = true
            scope.launch {
                // 探测会触发系统 root 授权弹窗，必须在 IO 线程执行，避免卡住主线程。
                val granted = withContext(Dispatchers.IO) { container.rootBridge.detect() }
                rootGranted = granted
                rootChecking = false
                if (!granted) {
                    // 检测失败/取消授权：关闭依赖 root 的增强开关，避免残留不可用状态。
                    if (container.settingsRepository.current.rootFeatureEnabled) {
                        container.settingsRepository.setRootFeatureEnabled(false)
                    }
                    if (container.settingsRepository.current.rootAutoRestoreEnabled) {
                        container.settingsRepository.setRootAutoRestoreEnabled(false)
                    }
                }
                snackbarHostState.showSnackbar(if (granted) "已获取 Root 权限" else "未获取 Root 权限")
            }
        }
    }

    val resetAllData: () -> Unit = {
        if (!resetting) {
            resetting = true
            scope.launch {
                val success = runCatching {
                    container.appConfigRepository.clearAll()
                    container.settingsRepository.update { GlobalSettings() }
                    container.sessionRepository.clearAll()
                }.isSuccess
                resetting = false
                if (success) {
                    val activity = context as? Activity
                    if (activity != null) {
                        showResetDialog = false
                        activity.recreate()
                    } else {
                        showResetDialog = false
                        snackbarHostState.showSnackbar("已重置所有数据")
                        onBack()
                    }
                } else {
                    snackbarHostState.showSnackbar("重置失败，请重试")
                }
            }
        }
    }

    // 真实防卸载 / 最近任务清理的可用条件：Root 增强已开启且当前已获得 root 授权。
    val deviceAdminExplanation = stringResource(R.string.device_admin_explanation)
    val rootEnhancementAvailable = settings.rootFeatureEnabled && rootGranted == true
    // 真实防卸载开关：开启跳系统「添加设备管理员」授权页；关闭直接移除（可能抛 SecurityException，已捕获）。
    val toggleAntiUninstall: (Boolean) -> Unit = { enabled ->
        if (enabled) {
            if (!deviceAdminActive) {
                val started = runCatching {
                    pendingDeviceAdminRequest = true
                    context.startActivity(
                        Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN)
                            .putExtra(DevicePolicyManager.EXTRA_DEVICE_ADMIN, deviceAdminComponent)
                            .putExtra(
                                DevicePolicyManager.EXTRA_ADD_EXPLANATION,
                                deviceAdminExplanation,
                            )
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    )
                    true
                }.getOrDefault(false)
                if (!started) {
                    pendingDeviceAdminRequest = false
                    scope.launch { snackbarHostState.showSnackbar("无法打开设备管理员设置页") }
                }
            }
        } else {
            val removed = runCatching {
                val dpm = context.getSystemService(DevicePolicyManager::class.java)
                    ?: return@runCatching false
                dpm.removeActiveAdmin(deviceAdminComponent)
                !dpm.isAdminActive(deviceAdminComponent)
            }.getOrDefault(false)
            deviceAdminActive = isDeviceAdminActive(context)
            scope.launch {
                snackbarHostState.showSnackbar(
                    if (removed) "已关闭防卸载" else "关闭失败，请在系统设置中停用设备管理员",
                )
            }
        }
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        topBar = {
            TopAppBar(
                title = { Text("设置") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "返回",
                        )
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        containerColor = MaterialTheme.colorScheme.background,
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = PaddingValues(bottom = 32.dp),
        ) {
            // ---------------- 安全 ----------------
            item(key = "security") {
                Column {
                    SectionHeader("安全")
                    SettingsNavigationRow(
                        icon = Icons.Filled.Lock,
                        title = "修改全局密码",
                        subtitle = "当前：${credentialTypeLabel(settings.credential?.type)}",
                        onClick = onChangeGlobalPassword,
                    )
                    SettingsDivider()
                    SettingsSwitchRow(
                        icon = Icons.Filled.Fingerprint,
                        title = "使用生物识别",
                        subtitle = if (biometricAvailable) {
                            "解锁时优先使用指纹/人脸，失败可输入密码"
                        } else {
                            "设备未录入生物识别或硬件不可用，暂不可开启"
                        },
                        checked = settings.biometricEnabled,
                        enabled = biometricAvailable,
                        onCheckedChange = { enabled ->
                            if (enabled) {
                                showBiometricDialog = true
                            } else {
                                scope.launch { container.settingsRepository.setBiometricEnabled(false) }
                            }
                        },
                    )
                }
            }

            // ---------------- 防护状态 ----------------
            item(key = "protection") {
                Column {
                    SectionHeader("防护状态")
                    val missing = buildList {
                        if (permissions.accessibility == false) add("无障碍服务")
                        if (permissions.overlay == false) add("悬浮窗权限")
                    }
                    if (missing.isNotEmpty()) {
                        SettingsWarningNote(
                            "保护未完全开启：${missing.joinToString("、")}未开启，应用锁可能无法正常工作。",
                        )
                    }
                    SettingsStatusRow(
                        icon = Icons.Filled.AccessibilityNew,
                        title = "无障碍服务",
                        granted = permissions.accessibility,
                        grantedHint = "已开启，可检测前台应用",
                        deniedHint = "未开启，应用锁无法工作",
                        onOpenSettings = { PermissionUtils.openAccessibilitySettings(context) },
                    )
                    SettingsDivider()
                    SettingsStatusRow(
                        icon = Icons.Filled.Layers,
                        title = "悬浮窗权限",
                        granted = permissions.overlay,
                        grantedHint = "已授权，可显示解锁页",
                        deniedHint = "未授权，解锁页覆盖可能失效",
                        onOpenSettings = { PermissionUtils.openOverlaySettings(context) },
                    )
                    SettingsDivider()
                    SettingsStatusRow(
                        icon = Icons.Filled.Notifications,
                        title = "通知使用权",
                        granted = permissions.notificationAccess,
                        grantedHint = "已开启，可拦截已选应用的通知",
                        deniedHint = "未开启，通知拦截不可用",
                        onOpenSettings = { PermissionUtils.openNotificationListenerSettings(context) },
                    )
                    SettingsDivider()
                    SettingsStatusRow(
                        icon = Icons.Filled.BatteryAlert,
                        title = "电池优化",
                        granted = permissions.batteryOptimizationIgnored,
                        grantedHint = "已忽略电池优化",
                        deniedHint = "未忽略，部分系统可能限制后台",
                        onOpenSettings = { PermissionUtils.openBatteryOptimizationSettings(context) },
                    )
                }
            }

            // ---------------- Root（高级） ----------------
            item(key = "root") {
                Column {
                    SectionHeader("Root（高级）")
                    RootStatusRow(rootGranted = rootGranted)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.End,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (rootChecking) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = "正在请求授权…",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        } else {
                            OutlinedButton(onClick = detectRoot) {
                                Text("检测 / 申请 Root 权限")
                            }
                        }
                    }
                    SettingsSwitchRow(
                        icon = Icons.Filled.Security,
                        title = "启用 Root 增强能力",
                        subtitle = if (rootGranted == true) {
                            "实验性功能，可能随系统更新失效"
                        } else {
                            "需要先成功获取 Root 权限"
                        },
                        checked = settings.rootFeatureEnabled && rootGranted == true,
                        enabled = rootGranted == true,
                        onCheckedChange = { enabled ->
                            scope.launch {
                                container.settingsRepository.setRootFeatureEnabled(enabled)
                                // 总开关关闭时一并关闭「开机自动恢复」，避免残留不可用状态。
                                if (!enabled) {
                                    container.settingsRepository.setRootAutoRestoreEnabled(false)
                                }
                            }
                        },
                    )
                    SettingsDivider()
                    SettingsSwitchRow(
                        icon = Icons.Filled.Refresh,
                        title = "开机自动恢复无障碍（Root）",
                        subtitle = if (rootGranted == true && settings.rootFeatureEnabled) {
                            "使用 root 在开机和启动时自动重新开启无障碍服务，解决部分系统重启后保护失效的问题。需要 root 授权。"
                        } else {
                            "需要先检测并授权 Root（并开启上方「启用 Root 增强能力」）"
                        },
                        checked = settings.rootAutoRestoreEnabled && rootGranted == true,
                        enabled = rootGranted == true && settings.rootFeatureEnabled,
                        onCheckedChange = { enabled ->
                            if (enabled) {
                                scope.launch {
                                    // 先保存设置，再立即用 root 把无障碍服务写回系统设置（幂等）。
                                    container.settingsRepository.setRootAutoRestoreEnabled(true)
                                    val written = withContext(Dispatchers.IO) {
                                        container.rootBridge.enableAccessibilityService(
                                            ComponentName(context, AppLockAccessibilityService::class.java),
                                        )
                                    }
                                    if (written) {
                                        snackbarHostState.showSnackbar("已设置，重启后自动恢复；当前状态已生效")
                                    } else {
                                        container.settingsRepository.setRootAutoRestoreEnabled(false)
                                        snackbarHostState.showSnackbar("设置已保存，但当前写入失败（可能未授权 root）")
                                    }
                                }
                            } else {
                                scope.launch {
                                    container.settingsRepository.setRootAutoRestoreEnabled(false)
                                    snackbarHostState.showSnackbar("已关闭自动恢复")
                                }
                            }
                        },
                    )
                    SettingsDivider()
                    // Root 隐私增强：离开被锁应用后由拦截引擎用 root 销毁其最近任务；本行只负责开关持久化。
                    SettingsSwitchRow(
                        icon = Icons.Filled.DeleteSweep,
                        title = "离开被锁应用即销毁最近任务（Root）",
                        subtitle = if (rootEnhancementAvailable) {
                            "隐私增强：被锁应用一离开前台，就用 root 销毁它的最近任务卡片，避免最近任务缩略图泄露内容。" +
                                "代价：应用会冷启动、后台状态/下载可能中断。默认关闭。"
                        } else {
                            "需要先启用 Root 增强并授权"
                        },
                        checked = settings.rootClearRecentsOnLeave,
                        enabled = rootEnhancementAvailable,
                        onCheckedChange = { enabled ->
                            scope.launch {
                                container.settingsRepository.setRootClearRecentsOnLeave(enabled)
                                snackbarHostState.showSnackbar(
                                    if (enabled) "已开启：离开被锁应用后将销毁其最近任务" else "已关闭最近任务清理",
                                )
                            }
                        },
                    )
                    SettingsDivider()
                    // 真实防卸载：设备管理员激活后系统会阻止本应用被直接卸载。
                    SettingsSwitchRow(
                        icon = Icons.Filled.Block,
                        title = "防止被卸载（设备管理员）",
                        subtitle = when {
                            deviceAdminActive -> "已启用：他人无法直接卸载本应用"
                            rootEnhancementAvailable -> "真实防护：启用后不能直接卸载本应用"
                            else -> "需要先启用 Root 增强并授权"
                        },
                        checked = deviceAdminActive,
                        enabled = rootEnhancementAvailable,
                        onCheckedChange = toggleAntiUninstall,
                    )
                    Text(
                        text = buildString {
                            append("真实防护：启用后他人无法直接卸载本应用；真正的卸载需先在本设置关闭此项，再到系统设置卸载。")
                            if (deviceAdminActive && !rootEnhancementAvailable) {
                                append("当前可在 系统设置 → 安全 → 设备管理 中停用「应用锁」。")
                            }
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                    )
                    Text(
                        text = "本应用不使用前台服务保活，无常驻通知；保护由系统绑定的无障碍服务承担。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                    )
                    Text(
                        text = "风险提示：Root 能力未经官方渠道认证，系统更新或安全策略变化可能导致失效；" +
                            "请确认设备已获得可信的 Root 授权。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                    )
                }
            }

            // ---------------- 外观 ----------------
            item(key = "appearance") {
                Column {
                    SectionHeader("外观")
                    SettingsSwitchRow(
                        icon = Icons.Filled.Palette,
                        title = "动态取色",
                        subtitle = "跟随壁纸配色（Android 12+），关闭后使用基线配色",
                        checked = settings.dynamicColor,
                        onCheckedChange = { enabled ->
                            scope.launch { container.settingsRepository.setDynamicColor(enabled) }
                        },
                    )
                    SettingsDivider()
                    SettingsNavigationRow(
                        icon = Icons.Filled.DarkMode,
                        title = "深色模式",
                        subtitle = settings.darkMode.label,
                        onClick = { showDarkModeDialog = true },
                    )
                }
            }

            // ---------------- 桌面伪装 ----------------
            item(key = "disguise") {
                Column {
                    SectionHeader("桌面伪装")
                    Text(
                        text = "把桌面上的图标和名称伪装成常见工具（计算器/天气/阅读/短信）。" +
                            "打开后仍会要求输入密码；解锁页封面也会同步伪装，不暴露真实用途。",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                    )
                    Spacer(Modifier.height(8.dp))
                    val presets = DisguisePresets.all()
                    presets.forEachIndexed { index, preset ->
                        DisguisePresetRow(
                            preset = preset,
                            selected = settings.disguisePreset == preset,
                            onClick = { pendingDisguisePreset = preset },
                        )
                        if (index != presets.lastIndex) {
                            SettingsDivider()
                        }
                    }
                }
            }

            // ---------------- 列表 ----------------
            item(key = "list") {
                Column {
                    SectionHeader("列表")
                    Box {
                        SettingsNavigationRow(
                            icon = Icons.AutoMirrored.Filled.Sort,
                            title = "排序方式",
                            subtitle = settings.sortMode.label,
                            onClick = { showSortMenu = true },
                        )
                        DropdownMenu(
                            expanded = showSortMenu,
                            onDismissRequest = { showSortMenu = false },
                        ) {
                            SortMode.entries.forEach { mode ->
                                DropdownMenuItem(
                                    text = { Text(mode.label) },
                                    onClick = {
                                        showSortMenu = false
                                        scope.launch { container.settingsRepository.setSortMode(mode) }
                                    },
                                    trailingIcon = {
                                        if (settings.sortMode == mode) {
                                            Icon(
                                                imageVector = Icons.Filled.Check,
                                                contentDescription = "已选中",
                                            )
                                        }
                                    },
                                )
                            }
                        }
                    }
                    SettingsDivider()
                    SettingsSwitchRow(
                        icon = Icons.Filled.Tag,
                        title = "显示全部功能标签",
                        subtitle = if (settings.tagDisplayAll) {
                            "显示所有已开启功能的标签"
                        } else {
                            "仅显示非默认功能的标签"
                        },
                        checked = settings.tagDisplayAll,
                        onCheckedChange = { enabled ->
                            scope.launch { container.settingsRepository.setTagDisplayAll(enabled) }
                        },
                    )
                    SettingsDivider()
                    SettingsSwitchRow(
                        icon = Icons.Filled.Screenshot,
                        title = "允许主界面截屏",
                        subtitle = "解锁页始终禁止截屏",
                        checked = settings.allowScreenshotsInApp,
                        onCheckedChange = { allowed ->
                            scope.launch { container.settingsRepository.setAllowScreenshotsInApp(allowed) }
                        },
                    )
                }
            }

            // ---------------- 数据 ----------------
            item(key = "data") {
                Column {
                    SectionHeader("数据")
                    SettingsDangerRow(
                        icon = Icons.Filled.RestartAlt,
                        title = "重置所有数据",
                        subtitle = "删除所有上锁设置、功能设置与密码",
                        onClick = {
                            resetAcknowledged = false
                            showResetDialog = true
                        },
                    )
                }
            }

            // ---------------- 关于 ----------------
            item(key = "about") {
                Column {
                    SectionHeader("关于")
                    SettingsNavigationRow(
                        icon = Icons.Filled.Info,
                        title = "关于应用锁",
                        subtitle = "版本信息、隐私说明与已知限制",
                        onClick = onOpenAbout,
                    )
                }
            }

            // ---------------- 关于与免责声明 ----------------
            item(key = "about_legal") {
                Column {
                    SectionHeader("关于与免责声明")
                    SettingsInfoRow(
                        icon = Icons.Filled.Info,
                        title = "版本信息",
                        value = versionText,
                    )
                    SettingsDivider()
                    SettingsNavigationRow(
                        icon = Icons.Filled.Share,
                        title = "软件仓库",
                        subtitle = AppLegalInfo.repositoryUrl,
                        onClick = {
                            if (!AppLegalInfo.openRepository(context)) {
                                scope.launch { snackbarHostState.showSnackbar("无法打开浏览器") }
                            }
                        },
                    )
                    SettingsDivider()
                    SettingsNavigationRow(
                        icon = Icons.Filled.Description,
                        title = "开源许可证",
                        subtitle = AppLegalInfo.licenseLine,
                        onClick = { showLicenseDialog = true },
                    )
                    SettingsDivider()
                    SettingsNavigationRow(
                        icon = Icons.Filled.Warning,
                        title = "免责声明",
                        subtitle = "使用前请阅读",
                        onClick = { showDisclaimerDialog = true },
                    )
                    SettingsDivider()
                    // 用户已知的伪装流程说明：真正的卸载入口在此，避免被「极速卸载」误导。
                    SettingsNavigationRow(
                        icon = Icons.Filled.DeleteForever,
                        title = "真正的卸载方式",
                        subtitle = "系统设置卸载，或先关闭「防止被卸载」",
                        onClick = { showRealUninstallDialog = true },
                    )
                }
            }
        }
    }

    // ---------------- 生物识别说明对话框 ----------------
    if (showBiometricDialog) {
        AlertDialog(
            onDismissRequest = { showBiometricDialog = false },
            title = { Text("开启生物识别解锁？") },
            text = {
                Text(
                    "开启后，解锁时优先使用指纹或人脸识别；识别失败或取消时，仍可输入密码解锁。" +
                        "生物识别数据由系统安全管理，本应用无法读取。",
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showBiometricDialog = false
                        scope.launch { container.settingsRepository.setBiometricEnabled(true) }
                    },
                ) {
                    Text("开启")
                }
            },
            dismissButton = {
                TextButton(onClick = { showBiometricDialog = false }) {
                    Text("取消")
                }
            },
        )
    }

    // ---------------- 深色模式对话框 ----------------
    if (showDarkModeDialog) {
        AlertDialog(
            onDismissRequest = { showDarkModeDialog = false },
            title = { Text("深色模式") },
            text = {
                Column {
                    SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                        DarkModeOption.entries.forEachIndexed { index, option ->
                            SegmentedButton(
                                selected = settings.darkMode == option,
                                onClick = {
                                    showDarkModeDialog = false
                                    scope.launch { container.settingsRepository.setDarkMode(option) }
                                },
                                shape = SegmentedButtonDefaults.itemShape(
                                    index = index,
                                    count = DarkModeOption.entries.size,
                                ),
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                                icon = {},
                                label = { Text(option.label) },
                            )
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = "切换后立即生效。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { showDarkModeDialog = false }) {
                    Text("关闭")
                }
            },
        )
    }

    // ---------------- 重置所有数据（二次确认） ----------------
    if (showResetDialog) {
        AlertDialog(
            onDismissRequest = { if (!resetting) showResetDialog = false },
            title = { Text("重置所有数据？") },
            text = {
                Column {
                    Text("将删除所有上锁设置、功能设置和密码。此操作不可恢复。")
                    Spacer(Modifier.height(8.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { if (!resetting) resetAcknowledged = !resetAcknowledged },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(
                            checked = resetAcknowledged,
                            onCheckedChange = { if (!resetting) resetAcknowledged = it },
                            enabled = !resetting,
                        )
                        Text(
                            text = "我已了解，无法恢复",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = resetAllData,
                    enabled = resetAcknowledged && !resetting,
                ) {
                    if (resetting) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                        )
                        Spacer(Modifier.width(8.dp))
                        Text("正在重置…")
                    } else {
                        Text("重置", color = MaterialTheme.colorScheme.error)
                    }
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showResetDialog = false },
                    enabled = !resetting,
                ) {
                    Text("取消")
                }
            },
        )
    }

    // ---------------- 桌面伪装切换确认 ----------------
    val pendingPreset = pendingDisguisePreset
    if (pendingPreset != null) {
        val targetLabel = DisguisePresets.label(pendingPreset)
        val previousPreset = settings.disguisePreset
        val restoreDefault = pendingPreset == DisguisePreset.NONE
        AlertDialog(
            onDismissRequest = { pendingDisguisePreset = null },
            title = { Text("切换桌面伪装") },
            text = {
                Text(
                    if (restoreDefault) {
                        "桌面图标与名称将恢复为「应用锁」。"
                    } else {
                        "桌面图标与名称将变为「$targetLabel」。打开应用仍需要密码；" +
                            "解锁页封面也会显示为「$targetLabel」。切换后桌面可能需要几秒刷新，" +
                            "若图标没变化可重启桌面/重新添加图标。"
                    },
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingDisguisePreset = null
                        if (pendingPreset != previousPreset) {
                            scope.launch {
                                container.settingsRepository.setDisguisePreset(pendingPreset)
                                // alias 切换使用 DONT_KILL_APP，不应导致 Activity 重启。
                                val applied = withContext(Dispatchers.IO) {
                                    DisguiseManager.apply(context, pendingPreset)
                                }
                                if (applied) {
                                    snackbarHostState.showSnackbar(
                                        "已切换为「$targetLabel」；若桌面图标未刷新，请稍候或重启桌面",
                                    )
                                } else {
                                    container.settingsRepository.setDisguisePreset(previousPreset)
                                    snackbarHostState.showSnackbar("切换失败，请重试")
                                }
                            }
                        }
                    },
                ) {
                    Text("切换")
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDisguisePreset = null }) {
                    Text("取消")
                }
            },
        )
    }

    // ---------------- 真正的卸载方式 ----------------
    if (showRealUninstallDialog) {
        AlertDialog(
            onDismissRequest = { showRealUninstallDialog = false },
            title = { Text("真正的卸载方式") },
            text = {
                Text(
                    "1. 若开启了「防止被卸载」，先在 系统设置 → 安全 → 设备管理 中停用「应用锁」；\n" +
                        "2. 在 系统设置 → 应用 → 应用锁 → 卸载。\n\n" +
                        "桌面上的「极速卸载」快捷方式只是伪装流程，不会真正卸载。" +
                        "系统设置里显示的是应用本名「应用锁」，与桌面伪装无关。",
                )
            },
            confirmButton = {
                TextButton(onClick = { showRealUninstallDialog = false }) {
                    Text("知道了")
                }
            },
        )
    }

    // ---------------- 开源许可证 ----------------
    if (showLicenseDialog) {
        LegalTextDialog(
            title = "开源许可证",
            text = AppLegalInfo.mitLicenseText,
            onDismiss = { showLicenseDialog = false },
        )
    }

    // ---------------- 免责声明 ----------------
    if (showDisclaimerDialog) {
        LegalTextDialog(
            title = "免责声明",
            text = AppLegalInfo.disclaimerText,
            onDismiss = { showDisclaimerDialog = false },
        )
    }
}

// ---------------------------------------------------------------------------
// 行组件（自绘 SettingsRow 变体，参考 docs/research/md3-ui.md §3.8）
// ---------------------------------------------------------------------------

@Composable
private fun SectionHeader(title: String) {
    Text(
        text = title,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 24.dp, bottom = 8.dp),
    )
}

@Composable
private fun SettingsDivider() {
    HorizontalDivider(
        modifier = Modifier.padding(start = 56.dp, end = 16.dp),
        color = MaterialTheme.colorScheme.outlineVariant,
    )
}

@Composable
private fun SettingsInfoRow(
    icon: ImageVector,
    title: String,
    value: String,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(24.dp),
        )
        Spacer(Modifier.width(16.dp))
        Text(
            text = title,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f),
        )
        Spacer(Modifier.width(16.dp))
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun SettingsNavigationRow(
    icon: ImageVector,
    title: String,
    subtitle: String? = null,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClickLabel = title, onClick = onClick)
            .heightIn(min = if (subtitle == null) 56.dp else 72.dp)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(24.dp),
        )
        Spacer(Modifier.width(16.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface,
            )
            if (subtitle != null) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Spacer(Modifier.width(16.dp))
        Icon(
            imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(24.dp),
        )
    }
}

@Composable
private fun SettingsSwitchRow(
    icon: ImageVector,
    title: String,
    subtitle: String? = null,
    checked: Boolean,
    enabled: Boolean = true,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = if (subtitle == null) 56.dp else 72.dp)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(24.dp),
        )
        Spacer(Modifier.width(16.dp))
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
            if (subtitle != null) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Spacer(Modifier.width(16.dp))
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            enabled = enabled,
        )
    }
}

@Composable
private fun SettingsStatusRow(
    icon: ImageVector,
    title: String,
    granted: Boolean?,
    grantedHint: String,
    deniedHint: String,
    onOpenSettings: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClickLabel = "打开系统设置", onClick = onOpenSettings)
            .heightIn(min = 76.dp)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(24.dp),
        )
        Spacer(Modifier.width(16.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = when (granted) {
                    true -> grantedHint
                    false -> deniedHint
                    null -> "正在检测权限状态…"
                },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.width(8.dp))
        Column(horizontalAlignment = Alignment.End) {
            PermissionStatusPill(granted = granted)
            TextButton(
                onClick = onOpenSettings,
                contentPadding = PaddingValues(horizontal = 8.dp),
            ) {
                Text("去设置")
            }
        }
    }
}

@Composable
private fun RootStatusRow(rootGranted: Boolean?) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 72.dp)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = Icons.Filled.Security,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(24.dp),
        )
        Spacer(Modifier.width(16.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = "Root 状态",
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = when (rootGranted) {
                    true -> "已授权，可启用实验性增强能力"
                    false -> "未授权，可重试申请（需要设备已 Root）"
                    null -> "未检测，可点击下方按钮检测 / 申请"
                },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.width(8.dp))
        RootStatusPill(rootGranted = rootGranted)
    }
}

@Composable
private fun SettingsDangerRow(
    icon: ImageVector,
    title: String,
    subtitle: String? = null,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClickLabel = title, onClick = onClick)
            .heightIn(min = if (subtitle == null) 56.dp else 72.dp)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.error,
            modifier = Modifier.size(24.dp),
        )
        Spacer(Modifier.width(16.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.error,
            )
            if (subtitle != null) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun PermissionStatusPill(granted: Boolean?) {
    val containerColor = when (granted) {
        true -> MaterialTheme.colorScheme.primaryContainer
        false -> MaterialTheme.colorScheme.errorContainer
        null -> MaterialTheme.colorScheme.surfaceContainerHighest
    }
    val contentColor = when (granted) {
        true -> MaterialTheme.colorScheme.onPrimaryContainer
        false -> MaterialTheme.colorScheme.onErrorContainer
        null -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    val label = when (granted) {
        true -> "已开启"
        false -> "未开启"
        null -> "检测中…"
    }
    StatusPill(label = label, containerColor = containerColor, contentColor = contentColor)
}

@Composable
private fun RootStatusPill(rootGranted: Boolean?) {
    val containerColor = when (rootGranted) {
        true -> MaterialTheme.colorScheme.primaryContainer
        false -> MaterialTheme.colorScheme.errorContainer
        null -> MaterialTheme.colorScheme.surfaceContainerHighest
    }
    val contentColor = when (rootGranted) {
        true -> MaterialTheme.colorScheme.onPrimaryContainer
        false -> MaterialTheme.colorScheme.onErrorContainer
        null -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    val label = when (rootGranted) {
        true -> "已授权"
        false -> "未授权"
        null -> "未检测到"
    }
    StatusPill(label = label, containerColor = containerColor, contentColor = contentColor)
}

@Composable
private fun StatusPill(label: String, containerColor: Color, contentColor: Color) {
    Surface(
        color = containerColor,
        contentColor = contentColor,
        shape = CircleShape,
        modifier = Modifier.height(24.dp),
    ) {
        Box(modifier = Modifier.padding(horizontal = 8.dp), contentAlignment = Alignment.Center) {
            Text(text = label, style = MaterialTheme.typography.labelSmall)
        }
    }
}

@Composable
private fun SettingsWarningNote(text: String) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.errorContainer,
        contentColor = MaterialTheme.colorScheme.onErrorContainer,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.padding(12.dp),
        )
    }
}

// ---------------------------------------------------------------------------
// 状态检测 / 文案工具
// ---------------------------------------------------------------------------

private fun detectPermissions(context: Context): PermissionSnapshot = PermissionSnapshot(
    accessibility = PermissionUtils.isAccessibilityServiceEnabled(
        context,
        AppLockAccessibilityService::class.java,
    ),
    overlay = PermissionUtils.canDrawOverlays(context),
    notificationAccess = PermissionUtils.isNotificationListenerEnabled(
        context,
        ComponentName(context, NotificationGuardService::class.java),
    ),
    batteryOptimizationIgnored = PermissionUtils.isIgnoringBatteryOptimizations(context),
)

/** 设备管理员是否已激活（实时查询，设备管理员激活期间系统会阻止本应用被直接卸载）。 */
private fun isDeviceAdminActive(context: Context): Boolean = runCatching {
    val dpm = context.getSystemService(DevicePolicyManager::class.java) ?: return@runCatching false
    dpm.isAdminActive(ComponentName(context, AppLockDeviceAdminReceiver::class.java))
}.getOrDefault(false)

private fun isBiometricAvailable(context: Context): Boolean = runCatching {
    BiometricManager.from(context).canAuthenticate(
        BiometricManager.Authenticators.BIOMETRIC_STRONG or
            BiometricManager.Authenticators.BIOMETRIC_WEAK,
    ) == BiometricManager.BIOMETRIC_SUCCESS
}.getOrDefault(false)

private fun credentialTypeLabel(type: CredentialType?): String = when (type) {
    CredentialType.PIN4 -> "4 位数字密码"
    CredentialType.PIN6 -> "6 位数字密码"
    CredentialType.PATTERN -> "手势图案"
    null -> "未设置"
}
