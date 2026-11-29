package com.monish.applocker.debug

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.monish.applocker.App
import com.monish.applocker.core.disguise.DisguiseManager
import com.monish.applocker.core.model.DisguisePreset
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * 仅 debug 构建存在的调试命令接收器，用于 adb 做确定性 QA（release 不打包）。
 *
 * 用法示例：
 * adb shell am broadcast -a com.monish.applocker.DEBUG_COMMAND \
 *     --es cmd set_disguise --es preset CALCULATOR -p com.monish.applocker
 */
class DebugCommandReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context?, intent: Intent?) {
        if (context == null || intent == null) return
        if (intent.action != ACTION) return
        val app = context.applicationContext as? App ?: return
        val container = app.container
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                when (intent.getStringExtra("cmd")) {
                    "set_disguise" -> {
                        val preset = intent.getStringExtra("preset")
                            ?.let { name -> runCatching { DisguisePreset.valueOf(name) }.getOrNull() }
                            ?: DisguisePreset.NONE
                        container.settingsRepository.setDisguisePreset(preset)
                        val ok = DisguiseManager.apply(context, preset)
                        Log.i(TAG, "set_disguise preset=$preset ok=$ok")
                    }

                    "unlock_self" -> {
                        // 用于测试：把当前进程的自锁状态无法直接改，这里仅记录。
                        Log.i(TAG, "unlock_self ignored")
                    }

                    "reload" -> Log.i(TAG, "reload ignored")
                    else -> Log.w(TAG, "unknown cmd=${intent.getStringExtra("cmd")}")
                }
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        const val ACTION = "com.monish.applocker.DEBUG_COMMAND"
        private const val TAG = "DebugCommand"
    }
}
