package com.monish.applocker.ui.decoy

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.monish.applocker.App
import com.monish.applocker.core.disguise.DisguisePresets
import com.monish.applocker.core.model.DisguisePreset
import com.monish.applocker.ui.components.AppIcon
import com.monish.applocker.ui.theme.AppLockerTheme
import kotlinx.coroutines.delay

/**
 * 假卸载页（用户已知的伪装流程）。
 *
 * 由桌面「极速卸载」shortcut 启动：显示当前桌面伪装的图标与名称（未伪装时显示「应用锁」），
 * 点击「卸载」后播放几步假进度，最终提示「卸载失败」。
 *
 * 安全边界：本页不要求密码，也不执行任何真实卸载 / 数据删除 / 系统调用；
 * 唯一副作用是 finish 或跳回桌面。真正卸载方式见设置页「关于与免责声明 → 真正的卸载方式」。
 */
class FakeUninstallActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val container = (application as App).container
        val versionName = currentVersionName()
        setContent {
            val settings by container.settingsRepository.settings.collectAsStateWithLifecycle()
            AppLockerTheme(darkMode = settings.darkMode, dynamicColor = settings.dynamicColor) {
                val preset = settings.disguisePreset
                val appLabel = DisguisePresets.label(preset)
                // NONE 的 iconRes 是 adaptive-icon，painterResource 不支持，改走 AppIcon 加载真实图标。
                val iconRes = remember(preset) {
                    if (preset == DisguisePreset.NONE) null else DisguisePresets.iconRes(preset)
                }
                FakeUninstallScreen(
                    appLabel = appLabel,
                    iconRes = iconRes,
                    versionName = versionName,
                    isDefaultPreset = preset == DisguisePreset.NONE,
                    onClose = { finish() },
                    onGoHome = ::goHome,
                )
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun currentVersionName(): String = runCatching {
        packageManager.getPackageInfo(packageName, 0).versionName?.takeIf { it.isNotBlank() }
    }.getOrNull() ?: "1.0"

    /** 「返回桌面」：直接回 Launcher，避免落回启动前的界面（与真实卸载完成后的落点一致）。 */
    private fun goHome() {
        runCatching {
            startActivity(
                Intent(Intent.ACTION_MAIN)
                    .addCategory(Intent.CATEGORY_HOME)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }
        finish()
    }
}

/** 假卸载流程的三个阶段。 */
private enum class DecoyStage { CONFIRM, UNINSTALLING, FAILED }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FakeUninstallScreen(
    appLabel: String,
    iconRes: Int?,
    versionName: String,
    isDefaultPreset: Boolean,
    onClose: () -> Unit,
    onGoHome: () -> Unit,
) {
    // 返回键允许随时退出（回桌面或直接关闭），不要求密码。
    BackHandler { onClose() }

    var stage by rememberSaveable { mutableStateOf(DecoyStage.CONFIRM) }
    var stepIndex by remember { mutableIntStateOf(0) }
    val progress = remember { Animatable(0f) }
    val steps = remember(isDefaultPreset) {
        listOf(
            // 伪装状态下不出现「应用锁」字样，避免假界面暴露真实用途。
            if (isDefaultPreset) "正在停止应用锁服务…" else "正在停止应用服务…",
            "正在清除应用数据…",
            "正在移除应用…",
        )
    }
    val warningText = if (isDefaultPreset) {
        "卸载后将同时删除所有锁定记录与密码，且无法恢复。"
    } else {
        "卸载后将删除该应用的所有本地数据与设置，且无法恢复。"
    }

    LaunchedEffect(stage) {
        if (stage != DecoyStage.UNINSTALLING) return@LaunchedEffect
        stepIndex = 0
        progress.snapTo(0f)
        // 每步 600–900ms，进度条线性推进到 0→1。
        val durations = listOf(700L, 800L, 900L)
        durations.forEachIndexed { index, duration ->
            stepIndex = index
            progress.animateTo(
                targetValue = (index + 1).toFloat() / durations.size,
                animationSpec = tween(durationMillis = duration.toInt(), easing = LinearEasing),
            )
        }
        delay(400)
        stage = DecoyStage.FAILED
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        topBar = {
            TopAppBar(
                title = { Text("卸载应用") },
                navigationIcon = {
                    IconButton(onClick = onClose) {
                        Icon(imageVector = Icons.Filled.Close, contentDescription = "关闭")
                    }
                },
            )
        },
        containerColor = MaterialTheme.colorScheme.background,
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            when (stage) {
                DecoyStage.CONFIRM -> ConfirmContent(
                    appLabel = appLabel,
                    iconRes = iconRes,
                    versionName = versionName,
                    warningText = warningText,
                    onUninstall = { stage = DecoyStage.UNINSTALLING },
                )

                DecoyStage.UNINSTALLING -> UninstallingContent(
                    appLabel = appLabel,
                    iconRes = iconRes,
                    stepText = steps[stepIndex.coerceIn(0, steps.lastIndex)],
                    progress = progress.value,
                )

                DecoyStage.FAILED -> FailedContent(
                    onClose = onClose,
                    onGoHome = onGoHome,
                )
            }
        }
    }
}

// ---------------------------------------------------------------------------
// 三个阶段的内容
// ---------------------------------------------------------------------------

@Composable
private fun ConfirmContent(
    appLabel: String,
    iconRes: Int?,
    versionName: String,
    warningText: String,
    onUninstall: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(Modifier.height(32.dp))
        DecoyAppIcon(iconRes = iconRes, appLabel = appLabel, size = 72.dp)
        Spacer(Modifier.height(16.dp))
        Text(
            text = appLabel,
            style = MaterialTheme.typography.headlineSmall,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = "版本 $versionName",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(28.dp))
        AppInfoCard(versionName = versionName)
        Spacer(Modifier.height(28.dp))
        Text(
            text = "卸载「$appLabel」？",
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = warningText,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(24.dp))
        Button(
            onClick = onUninstall,
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = MaterialTheme.colorScheme.error,
                contentColor = MaterialTheme.colorScheme.onError,
            ),
        ) {
            Text("卸载")
        }
        Spacer(Modifier.height(32.dp))
    }
}

@Composable
private fun UninstallingContent(
    appLabel: String,
    iconRes: Int?,
    stepText: String,
    progress: Float,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        DecoyAppIcon(iconRes = iconRes, appLabel = appLabel, size = 72.dp)
        Spacer(Modifier.height(24.dp))
        Text(
            text = "正在卸载「$appLabel」",
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(32.dp))
        LinearProgressIndicator(
            progress = { progress },
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(16.dp))
        Text(
            text = stepText,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = "${(progress * 100).toInt()}%",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(24.dp))
        Text(
            text = "请勿关闭应用或断开连接。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun FailedContent(
    onClose: () -> Unit,
    onGoHome: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Box(
            modifier = Modifier
                .size(96.dp)
                .background(MaterialTheme.colorScheme.errorContainer, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Filled.ErrorOutline,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onErrorContainer,
                modifier = Modifier.size(48.dp),
            )
        }
        Spacer(Modifier.height(24.dp))
        Text(
            text = "卸载失败",
            style = MaterialTheme.typography.headlineSmall,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Spacer(Modifier.height(12.dp))
        Text(
            text = "系统拒绝了对该应用的卸载请求（错误码 -25）",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = "请稍后重试。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(40.dp))
        Button(
            onClick = onClose,
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp),
        ) {
            Text("完成")
        }
        Spacer(Modifier.height(8.dp))
        TextButton(
            onClick = onGoHome,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text("返回桌面")
        }
    }
}

// ---------------------------------------------------------------------------
// 共用小组件
// ---------------------------------------------------------------------------

/** 伪装图标：预设用 painterResource 绘制伪装图标；未伪装时用真实应用图标（AppIcon）。 */
@Composable
private fun DecoyAppIcon(
    iconRes: Int?,
    appLabel: String,
    size: Dp,
) {
    val corner = size * 0.28f
    if (iconRes != null) {
        Image(
            painter = painterResource(id = iconRes),
            contentDescription = null,
            modifier = Modifier
                .size(size)
                .clip(RoundedCornerShape(corner)),
            contentScale = ContentScale.Crop,
        )
    } else {
        AppIcon(
            packageName = LocalContext.current.packageName,
            label = appLabel,
            size = size,
            corner = corner,
        )
    }
}

/** 应用信息卡：纯展示的假信息（版本信息真实，其余为固定占位文案）。 */
@Composable
private fun AppInfoCard(versionName: String) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
            AppInfoRow(label = "版本", value = versionName)
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            AppInfoRow(label = "应用大小", value = "24.6 MB")
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            AppInfoRow(label = "数据", value = "3.2 MB")
        }
    }
}

@Composable
private fun AppInfoRow(label: String, value: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}
