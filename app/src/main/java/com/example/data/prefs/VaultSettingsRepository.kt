package com.example.data.prefs

import android.content.Context
import android.content.SharedPreferences
import com.example.domain.BackupPathSpec
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class VaultSettings(
    val vaultUser: String = BackupPathSpec.DEFAULT_USER,
    val webDavUrl: String = "",
    val username: String = "",
    val password: String = "",
    val autoApproveNewApps: Boolean = false,
    val wifiOnly: Boolean = true,
) {
    val isServerConfigured: Boolean
        get() = webDavUrl.isNotBlank() &&
            (webDavUrl.startsWith("https://", ignoreCase = true) ||
                webDavUrl.startsWith("http://", ignoreCase = true))
}

class VaultSettingsRepository(context: Context) {

    private val prefs: SharedPreferences = context.applicationContext.getSharedPreferences(
        PREFS_NAME,
        Context.MODE_PRIVATE,
    )

    private val _settings = MutableStateFlow(readFromPrefs())
    val settings: StateFlow<VaultSettings> = _settings.asStateFlow()

    fun currentSettings(): VaultSettings = _settings.value

    fun updateSettings(newSettings: VaultSettings) {
        val sanitizedUser = BackupPathSpec.sanitizeUser(newSettings.vaultUser)
        val normalizedUrl = newSettings.webDavUrl.trim().trimEnd('/')
        val encryptedUser = KeystoreCrypto.encrypt(newSettings.username.trim())
        val encryptedPass = KeystoreCrypto.encrypt(newSettings.password)

        prefs.edit()
            .putString(KEY_VAULT_USER, sanitizedUser)
            .putString(KEY_WEBDAV_URL, normalizedUrl)
            .putString(KEY_WEBDAV_USERNAME, encryptedUser)
            .putString(KEY_WEBDAV_PASSWORD, encryptedPass)
            .putBoolean(KEY_AUTO_APPROVE, newSettings.autoApproveNewApps)
            .putBoolean(KEY_WIFI_ONLY, newSettings.wifiOnly)
            .apply()

        _settings.value = newSettings.copy(
            vaultUser = sanitizedUser,
            webDavUrl = normalizedUrl,
            username = newSettings.username.trim(),
        )
    }

    private fun readFromPrefs(): VaultSettings {
        return VaultSettings(
            vaultUser = BackupPathSpec.sanitizeUser(prefs.getString(KEY_VAULT_USER, BackupPathSpec.DEFAULT_USER)),
            webDavUrl = prefs.getString(KEY_WEBDAV_URL, "").orEmpty(),
            username = KeystoreCrypto.decrypt(prefs.getString(KEY_WEBDAV_USERNAME, "").orEmpty()),
            password = KeystoreCrypto.decrypt(prefs.getString(KEY_WEBDAV_PASSWORD, "").orEmpty()),
            autoApproveNewApps = prefs.getBoolean(KEY_AUTO_APPROVE, false),
            wifiOnly = prefs.getBoolean(KEY_WIFI_ONLY, true),
        )
    }

    companion object {
        private const val PREFS_NAME = "clouded_secure_prefs"
        private const val KEY_VAULT_USER = "vault_user"
        private const val KEY_WEBDAV_URL = "webdav_url"
        private const val KEY_WEBDAV_USERNAME = "webdav_username_enc"
        private const val KEY_WEBDAV_PASSWORD = "webdav_password_enc"
        private const val KEY_AUTO_APPROVE = "auto_approve_new_apps"
        private const val KEY_WIFI_ONLY = "wifi_only"
    }
}
