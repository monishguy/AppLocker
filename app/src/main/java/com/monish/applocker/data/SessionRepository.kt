package com.monish.applocker.data

import com.monish.applocker.core.model.PerAppConfig
import com.monish.applocker.core.model.UnlockSession
import java.util.concurrent.ConcurrentHashMap

/**
 * 运行时会话仓库：仅内存保存「哪些应用已解锁、何时离开前台」。
 *
 * 设计上不做持久化：进程被杀/重启后全部会话丢失 = 全部重新上锁（安全默认）。
 * 会话中的计时用 SystemClock.elapsedRealtime（不受用户改系统时间影响）。
 */
class SessionRepository {

    private val sessions = ConcurrentHashMap<String, UnlockSession>()

    fun session(packageName: String): UnlockSession? = sessions[packageName]

    fun isUnlocked(packageName: String): Boolean = sessions[packageName]?.unlocked == true

    fun grant(packageName: String) {
        sessions[packageName] = UnlockSession(unlocked = true, leftAtUptime = null)
    }

    /** 应用离开前台：立即上锁策略直接清会话；否则记录离开时间供惰性判定。 */
    fun onLeftForeground(packageName: String, nowUptime: Long, immediate: Boolean) {
        if (immediate) {
            sessions.remove(packageName)
        } else {
            val existing = sessions[packageName] ?: return
            if (existing.unlocked) {
                sessions[packageName] = existing.copy(leftAtUptime = nowUptime)
            }
        }
    }

    fun clear(packageName: String) {
        sessions.remove(packageName)
    }

    fun clearAll() {
        sessions.clear()
    }

    fun snapshot(): Map<String, UnlockSession> = sessions.toMap()

    companion object {
        /** 纯函数：判断当前是否应要求解锁。便于单测。 */
        fun shouldLock(config: PerAppConfig, session: UnlockSession?, nowUptime: Long): Boolean {
            if (!config.locked) return false
            if (session == null || !session.unlocked) return true
            val leftAt = session.leftAtUptime ?: return false
            val minutes = config.features.relockMinutes
            if (minutes <= 0) return true
            return nowUptime - leftAt >= minutes * 60_000L
        }
    }
}
