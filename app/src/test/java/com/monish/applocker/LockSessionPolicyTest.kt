package com.monish.applocker

import com.monish.applocker.core.model.AppFeatures
import com.monish.applocker.core.model.PerAppConfig
import com.monish.applocker.core.model.UnlockSession
import com.monish.applocker.data.SessionRepository
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LockSessionPolicyTest {

    private fun config(locked: Boolean = true, relockMinutes: Int = 0) = PerAppConfig(
        packageName = "com.example.app",
        locked = locked,
        features = AppFeatures(relockMinutes = relockMinutes),
    )

    @Test
    fun `unlocked app never locks by session policy`() {
        assertFalse(SessionRepository.shouldLock(config(locked = false), null, nowUptime = 1000))
    }

    @Test
    fun `locked app with no session must lock`() {
        assertTrue(SessionRepository.shouldLock(config(), null, nowUptime = 1000))
    }

    @Test
    fun `unlocked with no leave is allowed`() {
        val session = UnlockSession(unlocked = true, leftAtUptime = null)
        assertFalse(SessionRepository.shouldLock(config(relockMinutes = 5), session, nowUptime = 1000))
        assertFalse(SessionRepository.shouldLock(config(relockMinutes = 0), session, nowUptime = 1000))
    }

    @Test
    fun `immediate relock locks after leaving`() {
        val session = UnlockSession(unlocked = true, leftAtUptime = 1000)
        assertTrue(SessionRepository.shouldLock(config(relockMinutes = 0), session, nowUptime = 1001))
    }

    @Test
    fun `delayed relock allows inside window and locks after`() {
        val session = UnlockSession(unlocked = true, leftAtUptime = 1000)
        val config = config(relockMinutes = 5)
        val window = 5 * 60_000L
        assertFalse(SessionRepository.shouldLock(config, session, nowUptime = 1000 + window - 1))
        assertTrue(SessionRepository.shouldLock(config, session, nowUptime = 1000 + window))
    }

    @Test
    fun `expired delayed session stays locked even without leftAt`() {
        val session = UnlockSession(unlocked = false, leftAtUptime = null)
        assertTrue(SessionRepository.shouldLock(config(relockMinutes = 10), session, nowUptime = 1000))
    }
}
