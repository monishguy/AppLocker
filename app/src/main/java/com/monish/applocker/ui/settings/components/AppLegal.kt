package com.monish.applocker.ui.settings.components

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/**
 * 设置/关于页共用的应用法律信息：版本号、仓库地址、MIT 许可证与免责声明正文。
 *
 * 纯常量与无状态工具函数，不依赖业务仓库。
 */
object AppLegalInfo {

    /** 软件仓库地址。 */
    const val repositoryUrl: String = "https://github.com/monishguy/AppLocker"

    /** 许可证摘要行（设置/关于页副标题）。 */
    const val licenseLine: String = "MIT License · © 2026 Monishguy"

    /** 完整 MIT 许可证正文（英文原文）。 */
    val mitLicenseText: String = """
        MIT License

        Copyright (c) 2026 Monishguy

        Permission is hereby granted, free of charge, to any person obtaining a copy
        of this software and associated documentation files (the "Software"), to deal
        in the Software without restriction, including without limitation the rights
        to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
        copies of the Software, and to permit persons to whom the Software is
        furnished to do so, subject to the following conditions:

        The above copyright notice and this permission notice shall be included in all
        copies or substantial portions of the Software.

        THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
        IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
        FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
        AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
        LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
        OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
        SOFTWARE.
    """.trimIndent()

    /** 免责声明正文。 */
    val disclaimerText: String =
        "本软件为个人开发的本地工具，按「现状」提供，不附带任何明示或暗示的担保。" +
            "应用锁用于防止同设备他人随手打开应用，无法对抗 ADB 调试、Root、安全模式、强制停止、" +
            "卸载或系统级攻击，也不等同于数据加密。通知拦截、root 增强、伪装等功能可能随系统版本/OEM " +
            "策略变化而失效；因使用本软件造成的任何数据丢失、锁死、隐私泄露或其他损失，由使用者自行承担。" +
            "使用前请自行备份重要数据，并牢记解锁密码。" +
            "「极速卸载」为防误卸载的伪装流程，不会执行真实卸载。"

    /**
     * 版本信息行：「versionName (versionCode)」。
     *
     * API 33+ 使用非废弃的 [PackageManager.PackageInfoFlags]；低版本走兼容分支。
     */
    @Suppress("DEPRECATION")
    fun versionLine(context: Context): String = runCatching {
        val packageManager = context.packageManager
        val packageInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            packageManager.getPackageInfo(context.packageName, PackageManager.PackageInfoFlags.of(0L))
        } else {
            packageManager.getPackageInfo(context.packageName, 0)
        }
        val name = packageInfo.versionName?.takeIf { it.isNotBlank() } ?: "1.0"
        "$name (${packageInfo.longVersionCode})"
    }.getOrDefault("1.0 (1)")

    /** 用浏览器打开软件仓库；无浏览器等失败场景返回 false，不抛出异常。 */
    fun openRepository(context: Context): Boolean = runCatching {
        context.startActivity(
            Intent(Intent.ACTION_VIEW, Uri.parse(repositoryUrl)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            },
        )
        true
    }.getOrDefault(false)
}

/**
 * 法律文本展示对话框（许可证/免责声明）：正文可滚动，避免长文本被截断。
 */
@Composable
fun LegalTextDialog(
    title: String,
    text: String,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 400.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                Text(
                    text = text,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("关闭")
            }
        },
    )
}
