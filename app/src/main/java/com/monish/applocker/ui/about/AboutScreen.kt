package com.monish.applocker.ui.about

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.monish.applocker.ui.settings.components.AppLegalInfo
import com.monish.applocker.ui.settings.components.LegalTextDialog

/**
 * 关于页：应用名与版本、隐私说明、已知限制、开源组件许可。
 *
 * 纯静态页面：不做任何网络请求，也不读取业务数据。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AboutScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val versionText = remember(context) { "版本 " + AppLegalInfo.versionLine(context) }
    var showLicenseDialog by remember { mutableStateOf(false) }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        topBar = {
            TopAppBar(
                title = { Text("关于") },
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
        containerColor = MaterialTheme.colorScheme.background,
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp),
        ) {
            Spacer(Modifier.height(24.dp))
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(
                    modifier = Modifier
                        .size(72.dp)
                        .background(
                            color = MaterialTheme.colorScheme.primaryContainer,
                            shape = MaterialTheme.shapes.large,
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Filled.Shield,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.size(36.dp),
                    )
                }
                Spacer(Modifier.height(16.dp))
                Text(
                    text = "应用锁",
                    style = MaterialTheme.typography.headlineSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.semantics { heading() },
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = versionText,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "纯本地运行 · 无网络 · 无广告",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            AboutSectionTitle("软件仓库")
            AboutLinkCard(
                title = "GitHub 仓库",
                value = AppLegalInfo.repositoryUrl,
                onClick = { AppLegalInfo.openRepository(context) },
            )

            AboutSectionTitle("隐私说明")
            AboutBulletList(
                items = listOf(
                    "应用没有申请网络权限（INTERNET），不会访问网络。",
                    "密码、应用配置与解锁记录仅保存在本机，不上传任何信息。",
                    "无障碍服务只读取窗口所属应用包名与窗口层级，不读取界面文字、输入内容或密码。",
                    "不收集设备标识，不包含广告或统计 SDK。",
                ),
                icon = Icons.Filled.CheckCircle,
                tint = MaterialTheme.colorScheme.primary,
            )

            AboutSectionTitle("已知限制")
            AboutBulletList(
                items = listOf(
                    "无法对抗 ADB 调试、Root、安全模式、强制停止等系统级或专业手段。",
                    "无法隐藏其它应用在最近任务中的缩略图，受系统限制。",
                    "通知拦截并非 100%：首次通知可能短暂闪现，持续通知可能被重新发出。",
                    "冷启动或极端性能场景下，被保护应用可能极短暂显示。",
                    "分屏、画中画场景为 best-effort，部分系统版本可能无法覆盖。",
                    "依赖系统权限与后台存活，部分定制系统可能终止后台服务导致保护中断。",
                ),
                icon = Icons.Filled.Warning,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            AboutSectionTitle("开源许可")
            Text(
                text = "本应用以 MIT License 授权；使用的第三方开源组件见下，均以 Apache License 2.0 授权，版权归各自所有者。",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(12.dp))
            AboutLinkCard(
                title = AppLegalInfo.licenseLine,
                value = "查看完整 MIT 许可证文本",
                onClick = { showLicenseDialog = true },
            )
            Spacer(Modifier.height(12.dp))
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.large,
                color = MaterialTheme.colorScheme.surfaceContainerLow,
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    licenseComponents.forEach { (name, license) ->
                        Row {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = name,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                                Text(
                                    text = license,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }

            AboutSectionTitle("免责声明")
            Text(
                text = AppLegalInfo.disclaimerText,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            Spacer(Modifier.height(24.dp))
            Text(
                text = "数据仅保存在本机，不上传任何应用使用记录。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 32.dp),
            )
        }
    }

    if (showLicenseDialog) {
        LegalTextDialog(
            title = "开源许可证",
            text = AppLegalInfo.mitLicenseText,
            onDismiss = { showLicenseDialog = false },
        )
    }
}

@Composable
private fun AboutLinkCard(
    title: String,
    value: String,
    onClick: () -> Unit,
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.large)
            .clickable(onClickLabel = value, onClick = onClick),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = value,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary,
            )
        }
    }
}

@Composable
private fun AboutSectionTitle(title: String) {
    Spacer(Modifier.height(24.dp))
    Text(
        text = title,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.semantics { heading() },
    )
    Spacer(Modifier.height(8.dp))
}

@Composable
private fun AboutBulletList(
    items: List<String>,
    icon: ImageVector,
    tint: Color,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        items.forEach { item ->
            Row(verticalAlignment = Alignment.Top) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = tint,
                    modifier = Modifier
                        .padding(top = 2.dp)
                        .size(16.dp),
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

private val licenseComponents: List<Pair<String, String>> = listOf(
    "Jetpack Compose / Material 3" to "Apache License 2.0",
    "AndroidX Core、Lifecycle、DataStore、Biometric" to "Apache License 2.0",
    "Kotlin 标准库、kotlinx.coroutines、kotlinx.serialization" to "Apache License 2.0",
    "libsu" to "Apache License 2.0",
    "Material Icons" to "Apache License 2.0",
)
