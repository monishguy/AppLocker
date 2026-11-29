package com.monish.applocker.core.disguise

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import androidx.annotation.DrawableRes
import com.monish.applocker.R
import com.monish.applocker.core.model.DisguisePreset

/**
 * 预设伪装：桌面图标/名称（activity-alias）与解锁页封面。
 *
 * 方案：MainActivity 不再直接出现在桌面；5 个 activity-alias 各自带 MAIN/LAUNCHER，
 * 同一时刻只启用一个。切换即启用目标 alias、禁用其余 alias（DONT_KILL_APP）。
 */
object DisguisePresets {

    /** 所有 alias 的完整类名（相对包名展开）。 */
    fun aliasClassName(preset: DisguisePreset): String = when (preset) {
        DisguisePreset.NONE -> "com.monish.applocker.LauncherDefault"
        DisguisePreset.CALCULATOR -> "com.monish.applocker.DisguiseCalculator"
        DisguisePreset.WEATHER -> "com.monish.applocker.DisguiseWeather"
        DisguisePreset.READER -> "com.monish.applocker.DisguiseReader"
        DisguisePreset.MESSAGES -> "com.monish.applocker.DisguiseMessages"
    }

    fun componentName(context: Context, preset: DisguisePreset): ComponentName =
        ComponentName(context, aliasClassName(preset))

    /** 应用内展示用方形图标（带底色）。 */
    @DrawableRes
    fun iconRes(preset: DisguisePreset): Int = when (preset) {
        DisguisePreset.NONE -> R.mipmap.ic_launcher
        DisguisePreset.CALCULATOR -> R.drawable.ic_disguise_calculator
        DisguisePreset.WEATHER -> R.drawable.ic_disguise_weather
        DisguisePreset.READER -> R.drawable.ic_disguise_reader
        DisguisePreset.MESSAGES -> R.drawable.ic_disguise_messages
    }

    /** 伪装后的展示名称（解锁页封面也要用它，避免暴露）。 */
    fun label(preset: DisguisePreset): String = preset.label

    fun all(): List<DisguisePreset> = DisguisePreset.entries
}

/** 应用 alias 启停（切换伪装）。 */
object DisguiseManager {

    /**
     * 切换伪装到 [preset]。
     *
     * 先启用目标 alias 再禁用其它，保证任何失败情况下桌面都不会“一个图标都没有”。
     * 返回 false 时表示设置未生效（已尽量回滚到目标可用状态）。
     */
    fun apply(context: Context, preset: DisguisePreset): Boolean = runCatching {
        val pm = context.packageManager
        val target = DisguisePresets.componentName(context, preset)
        pm.setComponentEnabledSetting(
            target,
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
            PackageManager.DONT_KILL_APP,
        )
        DisguisePreset.entries.forEach { other ->
            if (other == preset) return@forEach
            val component = DisguisePresets.componentName(context, other)
            runCatching {
                pm.setComponentEnabledSetting(
                    component,
                    PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                    PackageManager.DONT_KILL_APP,
                )
            }
        }
        // 校验目标确实可用。
        pm.getComponentEnabledSetting(target) == PackageManager.COMPONENT_ENABLED_STATE_ENABLED
    }.getOrDefault(false)

    /**
     * 启动时自愈：若当前配置的 alias 不是唯一启用的，重新应用一次。
     * 避免系统/桌面升级导致桌面图标消失。
     */
    fun ensureApplied(context: Context, preset: DisguisePreset): Boolean {
        val pm = context.packageManager
        val target = DisguisePresets.componentName(context, preset)
        val targetEnabled = pm.getComponentEnabledSetting(target) ==
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED
        val anyOtherEnabled = DisguisePreset.entries.any { other ->
            other != preset &&
                pm.getComponentEnabledSetting(DisguisePresets.componentName(context, other)) ==
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED
        }
        return if (targetEnabled && !anyOtherEnabled) true else apply(context, preset)
    }
}
