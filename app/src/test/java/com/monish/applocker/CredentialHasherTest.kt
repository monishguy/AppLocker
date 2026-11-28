package com.monish.applocker

import com.monish.applocker.core.crypto.CredentialHasher
import com.monish.applocker.core.model.CredentialType
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CredentialHasherTest {

    @Test
    fun `pin4 round trip`() {
        val credential = CredentialHasher.create(CredentialType.PIN4, "1234")
        assertTrue(CredentialHasher.verify(credential, "1234"))
        assertFalse(CredentialHasher.verify(credential, "1235"))
        assertFalse(CredentialHasher.verify(credential, "123"))
        assertFalse(CredentialHasher.verify(credential, "12345"))
    }

    @Test
    fun `pin6 round trip`() {
        val credential = CredentialHasher.create(CredentialType.PIN6, "987654")
        assertTrue(CredentialHasher.verify(credential, "987654"))
        assertFalse(CredentialHasher.verify(credential, "987655"))
    }

    @Test
    fun `pattern round trip and no repeat rule`() {
        val secret = CredentialHasher.encodePattern(listOf(0, 1, 2, 5))
        val credential = CredentialHasher.create(CredentialType.PATTERN, secret)
        assertTrue(CredentialHasher.verify(credential, secret))
        assertFalse(CredentialHasher.verify(credential, CredentialHasher.encodePattern(listOf(0, 1, 2, 3))))
        // 只有 3 个点不合法
        assertFalse(CredentialHasher.validateSecret(CredentialType.PATTERN, "0-1-2"))
        // 重复点不合法
        assertFalse(CredentialHasher.validateSecret(CredentialType.PATTERN, "0-1-2-1"))
    }

    @Test
    fun `different salts produce different hashes`() {
        val a = CredentialHasher.create(CredentialType.PIN4, "0000")
        val b = CredentialHasher.create(CredentialType.PIN4, "0000")
        assertFalse(a.saltB64 == b.saltB64)
        assertFalse(a.hashB64 == b.hashB64)
    }
}
