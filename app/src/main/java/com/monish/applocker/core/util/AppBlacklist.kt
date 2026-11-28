package com.monish.applocker.core.util

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.view.inputmethod.InputMethodManager

/**
 * 不可上锁的"红线应用"：锁住它们会导致用户无法恢复（设置/桌面/电话/安装器/输入法/本应用）。
 *
 * 同时在列表页把这些行置为不可操作，并在解锁引擎里直接放行。
 */
class AppBlacklist(private val context: Context) {

    private val hardcoded: Set<String> = buildSet {
        add(context.packageName) // 本应用
        add("com.android.settings")
        add("com.android.systemui")
        add("com.android.packageinstaller")
        add("com.google.android.packageinstaller")
        add("com.android.permissioncontroller")
        add("com.google.android.permissioncontroller")
        add("com.android.phone")
        add("com.android.dialer")
        add("com.google.android.dialer")
        add("com.android.incallui")
        add("com.android.server.telecom")
        add("com.android.emergency")
        add("com.miui.securitycenter") // 小米安全中心（含权限/应用管理入口）
    }

    private val homePackages: Set<String> by lazy {
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        context.packageManager
            .queryIntentActivities(intent, PackageManager.MATCH_ALL)
            .mapNotNull { it.activityInfo?.packageName }
            .toSet()
    }

    private val imePackages: Set<String> by lazy {
        val imm = context.getSystemService(InputMethodManager::class.java)
        imm?.inputMethodList?.mapNotNull { it.packageName }?.toSet().orEmpty()
    }

    fun isProtected(packageName: String): Boolean {
        if (packageName in hardcoded) return true
        if (packageName in homePackages) return true
        if (packageName in imePackages) return true
        return false
    }

    fun isSystemApp(applicationInfo: ApplicationInfo): Boolean =
        (applicationInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0 &&
            (applicationInfo.flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) == 0

    fun protectedHint(packageName: String): String? = when {
        packageName == context.packageName -> "不能锁定应用锁自身"
        packageName in homePackages -> "不能锁定桌面启动器"
        packageName in imePackages -> "不能锁定输入法"
        packageName in hardcoded -> "系统关键应用不可锁定"
        else -> null
    }
}
