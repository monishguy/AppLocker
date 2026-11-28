package com.monish.applocker.data

import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.LauncherApps
import android.os.Process
import android.util.LruCache
import androidx.compose.ui.graphics.ImageBitmap
import com.monish.applocker.core.model.AppInfo
import com.monish.applocker.core.util.toAppIconBitmap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

/**
 * 已安装可启动应用的数据源。
 *
 * 使用 [LauncherApps]（系统启动器专用 API）枚举应用，避免申请 Play 风控严格的
 * QUERY_ALL_PACKAGES 权限。图标异步加载并缓存（列表滚动性能关键）。
 */
class InstalledAppsRepository(
    private val context: Context,
    @Suppress("unused") private val scope: CoroutineScope,
) {

    private val launcherApps: LauncherApps? = context.getSystemService(LauncherApps::class.java)
    private val packageManager = context.packageManager

    private val iconCache = LruCache<String, ImageBitmap>(64)
    private val labelCache = ConcurrentHashMap<String, String>()

    @Volatile
    private var cachedApps: List<AppInfo> = emptyList()

    fun cachedApps(): List<AppInfo> = cachedApps

    suspend fun loadApps(force: Boolean = false): List<AppInfo> = withContext(Dispatchers.IO) {
        if (!force && cachedApps.isNotEmpty()) return@withContext cachedApps
        val result = LinkedHashMap<String, AppInfo>()
        val user = Process.myUserHandle()
        val activities = runCatching { launcherApps?.getActivityList(null, user) }.getOrNull().orEmpty()
        for (activity in activities) {
            val appInfo = activity.applicationInfo ?: continue
            val pkg = appInfo.packageName ?: continue
            if (pkg in result) continue
            val pkgInfo = runCatching { packageManager.getPackageInfo(pkg, 0) }.getOrNull()
            val label = runCatching {
                activity.label?.toString()?.takeIf { it.isNotBlank() }
                    ?: appInfo.loadLabel(packageManager).toString()
            }.getOrNull()?.takeIf { it.isNotBlank() } ?: pkg
            labelCache[pkg] = label
            val isSystem = (appInfo.flags and android.content.pm.ApplicationInfo.FLAG_SYSTEM) != 0 &&
                (appInfo.flags and android.content.pm.ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) == 0
            result[pkg] = AppInfo(
                packageName = pkg,
                label = label,
                isSystem = isSystem,
                firstInstallTime = pkgInfo?.firstInstallTime ?: 0L,
            )
        }
        cachedApps = result.values.toList()
        cachedApps
    }

    suspend fun loadIcon(packageName: String, sizePx: Int = 144): ImageBitmap? =
        withContext(Dispatchers.IO) {
            iconCache.get(packageName)?.let { return@withContext it }
            val drawable = runCatching { packageManager.getApplicationIcon(packageName) }.getOrNull()
                ?: return@withContext null
            drawable.toAppIconBitmap(sizePx)?.also { iconCache.put(packageName, it) }
        }

    fun labelFor(packageName: String): String =
        labelCache[packageName]
            ?: cachedApps.firstOrNull { it.packageName == packageName }?.label
            ?: runCatching {
                packageManager.getApplicationLabel(packageManager.getApplicationInfo(packageName, 0)).toString()
            }.getOrNull()
            ?: packageName

    fun isInstalled(packageName: String): Boolean = runCatching {
        packageManager.getApplicationInfo(packageName, 0)
    }.isSuccess

    /** 打开该应用的主 Activity（用于解锁成功后把目标应用带回前台）。 */
    fun launchIntentFor(packageName: String): Intent? {
        val intent = packageManager.getLaunchIntentForPackage(packageName) ?: return null
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        return intent
    }

    /** 应用安装/卸载/更新事件流：列表页可据此刷新。 */
    fun packageChanges(): Flow<Unit> = callbackFlow {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                trySend(Unit)
            }
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_ADDED)
            addAction(Intent.ACTION_PACKAGE_REMOVED)
            addAction(Intent.ACTION_PACKAGE_REPLACED)
            addAction(Intent.ACTION_PACKAGE_CHANGED)
            addDataScheme("package")
        }
        context.registerReceiver(receiver, filter)
        awaitClose { runCatching { context.unregisterReceiver(receiver) } }
    }
}
