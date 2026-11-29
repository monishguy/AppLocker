package com.monish.applocker.service

import android.app.admin.DeviceAdminReceiver

/**
 * 设备管理员接收器：仅用于「防止被卸载」。
 *
 * 不重写任何策略回调，也不申请敏感策略（见 res/xml/device_admin.xml 的空 uses-policies）。
 * 设备管理员激活期间系统会阻止本应用被直接卸载；用户需先在本应用设置中关闭，
 * 或到 系统设置 → 安全 → 设备管理 中停用「应用锁」，之后才能正常卸载。
 */
class AppLockDeviceAdminReceiver : DeviceAdminReceiver()
