package com.monish.applocker.core.root

import android.content.ComponentName
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedReader

/**
 * root 能力探测与命令执行。
 *
 * 只做「请求已 root 设备（Magisk/KernelSU/APatch）授权」，不引导刷机、不修改系统分区。
 * 有 root 时才能启用「允许卸载」「开机自动恢复无障碍」等实验性增强能力。
 */
class RootBridge {

    @Volatile
    private var cachedGranted: Boolean? = null

    val lastKnown: Boolean? get() = cachedGranted

    /** 通过 `su -c id` 探测 root 授权（会触发系统 root 授权弹窗）。 */
    suspend fun detect(): Boolean = withContext(Dispatchers.IO) {
        val granted = runCatching {
            val process = ProcessBuilder("su", "-c", "id").redirectErrorStream(true).start()
            val output = process.inputStream.bufferedReader().use(BufferedReader::readText)
            val finished = process.waitFor()
            finished == 0 && output.contains("uid=0")
        }.getOrDefault(false)
        cachedGranted = granted
        granted
    }

    /** 在 root shell 中执行命令并返回输出；未授权时返回 null。 */
    suspend fun run(command: String): String? = withContext(Dispatchers.IO) {
        runCatching {
            val process = ProcessBuilder("su", "-c", command).redirectErrorStream(true).start()
            val output = process.inputStream.bufferedReader().use(BufferedReader::readText)
            process.waitFor()
            output
        }.getOrNull()
    }

    /**
     * Root 增强：把本应用的无障碍服务加入系统已启用列表，无需用户手动操作。
     *
     * 通过 `settings get/put secure` 追加（保留其它已启用的无障碍服务），并打开
     * accessibility_enabled 总开关。失败时返回 false，不影响应用正常使用。
     */
    suspend fun enableAccessibilityService(component: ComponentName): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            val comp = "${component.packageName}/${component.className}"
            val current = run("settings get secure enabled_accessibility_services")
                ?.trim()
                .orEmpty()
            val newValue = when {
                current.isBlank() || current == "null" -> comp
                current.split(':').any { it.trim().equals(comp, ignoreCase = true) } -> current
                else -> "$current:$comp"
            }
            run("settings put secure enabled_accessibility_services '$newValue'")
            run("settings put secure accessibility_enabled 1")
            val verify = run("settings get secure enabled_accessibility_services")?.trim().orEmpty()
            verify.split(':').any { it.trim().equals(comp, ignoreCase = true) }
        }.getOrDefault(false)
    }

    /**
     * Root 隐私增强：销毁某应用的最近任务（task），让最近任务缩略图一并消失。
     *
     * 实测（Android 17）：单删快照文件无效（内存 TaskSnapshotCache 命中）；
     * `cmd activity stack remove <taskId>` 可同时移除卡片 + 快照 + 进程（会冷启动）。
     */
    suspend fun removeRecentTask(packageName: String): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            val dump = run("dumpsys activity recents") ?: return@runCatching false
            val taskIds = TASK_REGEX.findAll(dump).mapNotNull { match ->
                val id = match.groupValues[1]
                val pkg = match.groupValues[2]
                if (pkg == packageName) id else null
            }.toList()
            if (taskIds.isEmpty()) return@runCatching false
            taskIds.forEach { id -> run("cmd activity stack remove $id") }
            true
        }.getOrDefault(false)
    }

    fun invalidate() {
        cachedGranted = null
    }

    private companion object {
        /** 匹配 dumpsys activity recents 中的 `Task{hash #123 type=... A=10086:pkg.name}`。 */
        val TASK_REGEX = Regex("""Task\{[^}]*#(\d+)[^}]*A=\d+:([^}\s]+)""")
    }
}
