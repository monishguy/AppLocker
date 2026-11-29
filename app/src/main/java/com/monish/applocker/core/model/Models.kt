package com.monish.applocker.core.model

import kotlinx.serialization.Serializable

/** 应用锁密码类型：4 位 PIN / 6 位 PIN / 3×3 手势。 */
@Serializable
enum class CredentialType {
    PIN4,
    PIN6,
    PATTERN,
    ;

    val isPin: Boolean get() = this == PIN4 || this == PIN6
    val pinLength: Int get() = if (this == PIN6) 6 else 4
}

/** 列表排序方式。 */
@Serializable
enum class SortMode(val label: String) {
    NAME_ASC("名称 A→Z"),
    NAME_DESC("名称 Z→A"),
    LAST_UNLOCKED("最近解锁"),
    ADDED("添加时间"),
}

/** 深色模式。 */
@Serializable
enum class DarkModeOption(val label: String) {
    FOLLOW_SYSTEM("跟随系统"),
    LIGHT("浅色"),
    DARK("深色"),
}

/** 桌面伪装预设：只有本应用使用；别名类名与图标见 `core/disguise/DisguiseManager.kt`。 */
@Serializable
enum class DisguisePreset(val label: String) {
    NONE("应用锁"),
    CALCULATOR("计算器"),
    WEATHER("天气"),
    READER("阅读"),
    MESSAGES("短信"),
}

/**
 * 加盐哈希后的凭证。字段均为 Base64 字符串，绝不保存明文。
 *
 * [hash] = PBKDF2-HMAC-SHA256(secret, salt, iterations)
 */
@Serializable
data class Credential(
    val type: CredentialType,
    val saltB64: String,
    val hashB64: String,
    val iterations: Int,
)

/** 全局设置。 */
@Serializable
data class GlobalSettings(
    val credential: Credential? = null,
    val biometricEnabled: Boolean = false,
    val sortMode: SortMode = SortMode.NAME_ASC,
    val defaultRelockMinutes: Int = 0,
    val onboardingCompleted: Boolean = false,
    val rootFeatureEnabled: Boolean = false,
    /** Root 增强：开机/启动时用 root 自动恢复无障碍服务（省去手动重开）。 */
    val rootAutoRestoreEnabled: Boolean = false,
    /** Root 隐私增强：被锁应用离开前台时销毁其最近任务（防止缩略图泄露，代价是冷启动）。 */
    val rootClearRecentsOnLeave: Boolean = false,
    /** true：所有已开启功能的标签都显示；false：仅非默认功能显示标签。 */
    val tagDisplayAll: Boolean = true,
    val dynamicColor: Boolean = true,
    val darkMode: DarkModeOption = DarkModeOption.FOLLOW_SYSTEM,
    /** 主界面/设置是否允许截屏（解锁页永远禁止）。 */
    val allowScreenshotsInApp: Boolean = true,
    /** 桌面伪装：应用图标/名称（解锁页封面也会同步伪装）。 */
    val disguisePreset: DisguisePreset = DisguisePreset.NONE,
) {
    val hasCredential: Boolean get() = credential != null
}

/** 每个已添加应用的功能开关。 */
@Serializable
data class AppFeatures(
    /** 原名「显示通知」：开启后由本应用拦截该应用的通知。 */
    val interceptNotifications: Boolean = false,
    /** 不使用生物识别：该应用只能通过 PIN/手势解锁。 */
    val skipBiometric: Boolean = false,
    /** 允许卸载：开启后允许卸载被锁应用（需要 root 才能关闭的语义由 UI 门控）。 */
    val allowUninstall: Boolean = false,
    /** 关闭软件后上锁时间：0 = 立即上锁；1..10 = N 分钟后上锁。 */
    val relockMinutes: Int = 0,
) {
    val relockLabel: String
        get() = if (relockMinutes <= 0) "立即上锁" else "${relockMinutes}分钟后上锁"
}

/** 每个应用的持久化配置。 */
@Serializable
data class PerAppConfig(
    val packageName: String,
    val locked: Boolean = false,
    val features: AppFeatures = AppFeatures(),
    /** 独立密码（与全局密码不同）；null 表示未设置。 */
    val independentCredential: Credential? = null,
    val addedAt: Long = 0L,
    val lastUnlockAt: Long? = null,
    /** 应用被卸载后配置保留截止时间。 */
    val configKeptUntil: Long? = null,
) {
    val hasIndependentPassword: Boolean get() = independentCredential != null
}

/** 系统里可启动应用的静态信息（不含图标，图标由仓库按需加载/缓存）。 */
data class AppInfo(
    val packageName: String,
    val label: String,
    val isSystem: Boolean,
    val firstInstallTime: Long,
)

/** 列表条目：应用信息 + 本地配置。 */
data class AppEntry(
    val info: AppInfo,
    val config: PerAppConfig,
) {
    val packageName: String get() = info.packageName
    val label: String get() = info.label
    val isLocked: Boolean get() = config.locked
    val features: AppFeatures get() = config.features
}

/** 运行时会话：解锁后到重新上锁之间的免验证状态（仅内存，进程死亡即全部重锁）。 */
data class UnlockSession(
    val unlocked: Boolean = false,
    /** 最近一次确认离开该应用的时间（SystemClock.elapsedRealtime）。 */
    val leftAtUptime: Long? = null,
)

/** 保护状态总览。 */
data class ProtectionStatus(
    val accessibilityEnabled: Boolean = false,
    val overlayGranted: Boolean = false,
    val notificationAccessGranted: Boolean = false,
    val batteryOptimizationIgnored: Boolean = false,
    val rootGranted: Boolean = false,
) {
    val isActive: Boolean get() = accessibilityEnabled && overlayGranted
    val criticalMissing: List<String>
        get() = buildList {
            if (!accessibilityEnabled) add("无障碍服务")
            if (!overlayGranted) add("悬浮窗权限")
        }
}
