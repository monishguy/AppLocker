package com.monish.applocker.ui.password

import com.monish.applocker.core.model.CredentialType

/** 密码设置页的用途。 */
enum class PasswordSetupMode {
    GLOBAL_CREATE,
    GLOBAL_CHANGE,
    INDEPENDENT,
}

data class PasswordSetupRequest(
    val mode: PasswordSetupMode,
    val targetPackage: String? = null,
)

/** 密码设置流程成功后交给调用方的结果（便于页面自行提示文案）。 */
data class PasswordSetupResult(
    val mode: PasswordSetupMode,
    val type: CredentialType,
)
