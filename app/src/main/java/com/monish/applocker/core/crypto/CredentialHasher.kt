package com.monish.applocker.core.crypto

import com.monish.applocker.core.model.Credential
import com.monish.applocker.core.model.CredentialType
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/**
 * 凭证哈希工具：PBKDF2-HMAC-SHA256 + 16 字节随机盐。
 *
 * 明文口令（PIN 串 / 手势点序列编码）只在内存中出现，落盘只有 Base64 的 salt/hash。
 */
object CredentialHasher {

    const val ITERATIONS = 310_000
    private const val KEY_LENGTH_BITS = 256
    private const val SALT_BYTES = 16

    private val secureRandom = SecureRandom()

    fun create(type: CredentialType, secret: String): Credential {
        require(validateSecret(type, secret)) { "invalid secret for $type" }
        val salt = ByteArray(SALT_BYTES).also { secureRandom.nextBytes(it) }
        val hash = derive(secret, salt, ITERATIONS)
        return Credential(
            type = type,
            saltB64 = Base64.getEncoder().encodeToString(salt),
            hashB64 = Base64.getEncoder().encodeToString(hash),
            iterations = ITERATIONS,
        )
    }

    fun verify(credential: Credential, secret: String): Boolean {
        if (!validateSecret(credential.type, secret)) return false
        val salt = runCatching { Base64.getDecoder().decode(credential.saltB64) }.getOrNull() ?: return false
        val expected = runCatching { Base64.getDecoder().decode(credential.hashB64) }.getOrNull() ?: return false
        val actual = derive(secret, salt, credential.iterations)
        return MessageDigest.isEqual(expected, actual)
    }

    /** PIN 必须是纯数字且长度匹配；手势为 "0-3-6-7" 形式、至少 4 个点、点不重复。 */
    fun validateSecret(type: CredentialType, secret: String): Boolean = when (type) {
        CredentialType.PIN4 -> secret.length == 4 && secret.all { it.isDigit() }
        CredentialType.PIN6 -> secret.length == 6 && secret.all { it.isDigit() }
        CredentialType.PATTERN -> {
            val points = secret.split('-').mapNotNull { it.toIntOrNull() }
            points.size >= 4 && points.all { it in 0..8 } && points.toSet().size == points.size
        }
    }

    fun encodePattern(points: List<Int>): String = points.joinToString("-")

    private fun derive(secret: String, salt: ByteArray, iterations: Int): ByteArray {
        val spec = PBEKeySpec(secret.toCharArray(), salt, iterations, KEY_LENGTH_BITS)
        return try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }
}
