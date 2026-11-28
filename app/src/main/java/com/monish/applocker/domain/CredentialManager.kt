package com.monish.applocker.domain

import com.monish.applocker.core.crypto.CredentialHasher
import com.monish.applocker.core.model.Credential
import com.monish.applocker.core.model.CredentialType
import com.monish.applocker.data.AppConfigRepository
import com.monish.applocker.data.AttemptLimiter
import com.monish.applocker.data.SettingsRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 凭证门面：全局密码 / 每应用独立密码的校验、设置与限流。
 *
 * - 全局密码：设置页修改，需验证旧密码（调用方负责）。
 * - 独立密码：按应用覆盖全局密码；遗忘时可用全局密码重置（策略见设计文档 §7-5）。
 */
class CredentialManager(
    private val settingsRepository: SettingsRepository,
    private val configRepository: AppConfigRepository,
    private val attemptLimiter: AttemptLimiter,
) {

    fun globalCredential(): Credential? = settingsRepository.current.credential

    fun credentialFor(packageName: String): Credential? =
        configRepository.configFor(packageName).independentCredential ?: globalCredential()

    fun hasIndependentPassword(packageName: String): Boolean =
        configRepository.configFor(packageName).hasIndependentPassword

    fun credentialTypeFor(packageName: String): CredentialType? = credentialFor(packageName)?.type

    suspend fun verifyGlobal(secret: String): Boolean = withContext(Dispatchers.Default) {
        globalCredential()?.let { CredentialHasher.verify(it, secret) } ?: false
    }

    /** 校验某应用的密码：有独立密码则只认独立密码，否则认全局密码。 */
    suspend fun verifyForApp(packageName: String, secret: String): Boolean = withContext(Dispatchers.Default) {
        credentialFor(packageName)?.let { CredentialHasher.verify(it, secret) } ?: false
    }

    suspend fun setGlobal(type: CredentialType, secret: String) {
        val credential = withContext(Dispatchers.Default) { CredentialHasher.create(type, secret) }
        settingsRepository.setCredential(credential)
    }

    suspend fun setIndependent(packageName: String, type: CredentialType, secret: String) {
        val credential = withContext(Dispatchers.Default) { CredentialHasher.create(type, secret) }
        configRepository.setIndependentCredential(packageName, credential)
    }

    suspend fun clearIndependent(packageName: String) {
        configRepository.setIndependentCredential(packageName, null)
    }

    /**
     * 忘记独立密码时用全局密码兜底重置：调用方必须已经验证全局密码。
     */
    suspend fun resetIndependentWithGlobal(packageName: String, newType: CredentialType, newSecret: String) {
        setIndependent(packageName, newType, newSecret)
    }

    // ---- 失败限流（口令错误） ----

    suspend fun limiterState(packageName: String?): AttemptLimiter.State =
        attemptLimiter.state(scopeOf(packageName))

    suspend fun recordFailure(packageName: String?): AttemptLimiter.State =
        attemptLimiter.recordFailure(scopeOf(packageName))

    suspend fun resetFailures(packageName: String?) = attemptLimiter.reset(scopeOf(packageName))

    private fun scopeOf(packageName: String?): String =
        if (packageName == null) AttemptLimiter.SCOPE_GLOBAL else AttemptLimiter.scopeForApp(packageName)

    suspend fun failedAttempts(packageName: String?): Int = limiterState(packageName).failures
}
