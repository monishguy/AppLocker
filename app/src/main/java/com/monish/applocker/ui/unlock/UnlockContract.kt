package com.monish.applocker.ui.unlock

import android.content.Context
import android.content.Intent

/** 引擎与 UnlockActivity 之间共享的 Intent 契约。 */
object UnlockContract {
    const val EXTRA_PACKAGE = "extra_locked_package"

    /** 应用锁自身的启动锁（以 ActivityResult 方式启动，必须与 MainActivity 同任务栈）。 */
    const val EXTRA_SELF_LOCK = "extra_self_lock"

    fun intent(context: Context, packageName: String): Intent =
        Intent(context, UnlockActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
            putExtra(EXTRA_PACKAGE, packageName)
        }

    fun selfLockIntent(context: Context): Intent =
        Intent(context, UnlockActivity::class.java).apply {
            putExtra(EXTRA_PACKAGE, context.packageName)
            putExtra(EXTRA_SELF_LOCK, true)
        }
}
