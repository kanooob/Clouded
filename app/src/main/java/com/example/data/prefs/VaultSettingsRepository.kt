package com.example.data.prefs

import android.content.Context
import android.content.SharedPreferences
import com.example.domain.BackupPathSpec
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class StorageMode(
    val shortLabel: String,
    val displayName: String,
    val description: String,
    val isRemote: Boolean,
) {
    LOCAL(
        shortLabel = "Interne",
        displayName = "Stockage interne privé",
        description = "Coffre isolé dans l'application, rapide et sans serveur ni permission.",
        isRemote = false,
    ),
    SAF_FOLDER(
        shortLabel = "Dossier SAF",
        displayName = "Dossier externe / Carte SD",
        description = "Documents, carte SD, clé USB OTG ou dossier synchronisé (Syncthing, Drive, Proton).",
        isRemote = false,
    ),
    WEBDAV(
        shortLabel = "WebDAV",
        displayName = "Serveur WebDAV",
        description = "Synchronise en arrière-plan vers votre NAS, Nextcloud ou ownCloud.",
        isRemote = true,
    ),
    S3_COMPATIBLE(
        shortLabel = "S3",
        displayName = "Stockage objet S3",
        description = "Compatible AWS S3, MinIO, Cloudflare R2, Backblaze B2 et Scaleway.",
        isRemote = true,
    ),
}

data class VaultSettings(
    val vaultUser: String = BackupPathSpec.DEFAULT_USER,
    val storageMode: StorageMode = StorageMode.LOCAL,
    val localTreeUri: String = "",
    val webDavUrl: String = "",
    val username: String = "",
    val password: String = "",
    val s3Endpoint: String = "",
    val s3Bucket: String = "",
    val s3Region: String = "us-east-1",
    val s3AccessKey: String = "",
    val s3SecretKey: String = "",
    val s3Prefix: String = "",
    val s3ForcePathStyle: Boolean = true,
    val autoApproveNewApps: Boolean = false,
    val wifiOnly: Boolean = true,
) {
    val isServerConfigured: Boolean
        get() = webDavUrl.isNotBlank() &&
            (webDavUrl.startsWith("https://", ignoreCase = true) ||
                webDavUrl.startsWith("http://", ignoreCase = true))

    val isSafConfigured: Boolean
        get() = localTreeUri.isNotBlank() && localTreeUri.startsWith("content://")

    val isS3Configured: Boolean
        get() = s3Endpoint.isNotBlank() &&
            (s3Endpoint.startsWith("https://", ignoreCase = true) ||
                s3Endpoint.startsWith("http://", ignoreCase = true)) &&
            s3Bucket.isNotBlank() &&
            s3AccessKey.isNotBlank() &&
            s3SecretKey.isNotBlank()

    fun isModeConfigured(mode: StorageMode): Boolean = when (mode) {
        StorageMode.LOCAL -> true
        StorageMode.SAF_FOLDER -> isSafConfigured
        StorageMode.WEBDAV -> isServerConfigured
        StorageMode.S3_COMPATIBLE -> isS3Configured
    }

    val isStorageConfigured: Boolean
        get() = isModeConfigured(storageMode)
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
        val normalizedS3Endpoint = newSettings.s3Endpoint.trim().trimEnd('/')
        val normalizedS3Bucket = newSettings.s3Bucket.trim().trim('/')
        val normalizedS3Region = newSettings.s3Region.trim().ifBlank { "us-east-1" }
        val normalizedS3Prefix = newSettings.s3Prefix.trim().trim('/')

        val encryptedUser = KeystoreCrypto.encrypt(newSettings.username.trim())
        val encryptedPass = KeystoreCrypto.encrypt(newSettings.password)
        val encryptedS3Access = KeystoreCrypto.encrypt(newSettings.s3AccessKey.trim())
        val encryptedS3Secret = KeystoreCrypto.encrypt(newSettings.s3SecretKey)

        prefs.edit()
            .putString(KEY_VAULT_USER, sanitizedUser)
            .putString(KEY_STORAGE_MODE, newSettings.storageMode.name)
            .putString(KEY_LOCAL_TREE_URI, newSettings.localTreeUri.trim())
            .putString(KEY_WEBDAV_URL, normalizedUrl)
            .putString(KEY_WEBDAV_USERNAME, encryptedUser)
            .putString(KEY_WEBDAV_PASSWORD, encryptedPass)
            .putString(KEY_S3_ENDPOINT, normalizedS3Endpoint)
            .putString(KEY_S3_BUCKET, normalizedS3Bucket)
            .putString(KEY_S3_REGION, normalizedS3Region)
            .putString(KEY_S3_ACCESS_KEY, encryptedS3Access)
            .putString(KEY_S3_SECRET_KEY, encryptedS3Secret)
            .putString(KEY_S3_PREFIX, normalizedS3Prefix)
            .putBoolean(KEY_S3_FORCE_PATH_STYLE, newSettings.s3ForcePathStyle)
            .putBoolean(KEY_AUTO_APPROVE, newSettings.autoApproveNewApps)
            .putBoolean(KEY_WIFI_ONLY, newSettings.wifiOnly)
            .apply()

        _settings.value = newSettings.copy(
            vaultUser = sanitizedUser,
            localTreeUri = newSettings.localTreeUri.trim(),
            webDavUrl = normalizedUrl,
            username = newSettings.username.trim(),
            s3Endpoint = normalizedS3Endpoint,
            s3Bucket = normalizedS3Bucket,
            s3Region = normalizedS3Region,
            s3AccessKey = newSettings.s3AccessKey.trim(),
            s3Prefix = normalizedS3Prefix,
        )
    }

    private fun readFromPrefs(): VaultSettings {
        val localTreeUri = prefs.getString(KEY_LOCAL_TREE_URI, "").orEmpty()
        val modeName = prefs.getString(KEY_STORAGE_MODE, StorageMode.WEBDAV.name)
        val rawMode = runCatching { StorageMode.valueOf(modeName.orEmpty()) }
            .getOrDefault(StorageMode.WEBDAV)

        // Seamless migration for legacy LOCAL configs that had a SAF tree URI selected
        val storageMode = if (rawMode == StorageMode.LOCAL && localTreeUri.isNotBlank()) {
            StorageMode.SAF_FOLDER
        } else {
            rawMode
        }

        return VaultSettings(
            vaultUser = BackupPathSpec.sanitizeUser(prefs.getString(KEY_VAULT_USER, BackupPathSpec.DEFAULT_USER)),
            storageMode = storageMode,
            localTreeUri = localTreeUri,
            webDavUrl = prefs.getString(KEY_WEBDAV_URL, "").orEmpty(),
            username = KeystoreCrypto.decrypt(prefs.getString(KEY_WEBDAV_USERNAME, "").orEmpty()),
            password = KeystoreCrypto.decrypt(prefs.getString(KEY_WEBDAV_PASSWORD, "").orEmpty()),
            s3Endpoint = prefs.getString(KEY_S3_ENDPOINT, "").orEmpty(),
            s3Bucket = prefs.getString(KEY_S3_BUCKET, "").orEmpty(),
            s3Region = prefs.getString(KEY_S3_REGION, "us-east-1").orEmpty().ifBlank { "us-east-1" },
            s3AccessKey = KeystoreCrypto.decrypt(prefs.getString(KEY_S3_ACCESS_KEY, "").orEmpty()),
            s3SecretKey = KeystoreCrypto.decrypt(prefs.getString(KEY_S3_SECRET_KEY, "").orEmpty()),
            s3Prefix = prefs.getString(KEY_S3_PREFIX, "").orEmpty(),
            s3ForcePathStyle = prefs.getBoolean(KEY_S3_FORCE_PATH_STYLE, true),
            autoApproveNewApps = prefs.getBoolean(KEY_AUTO_APPROVE, false),
            wifiOnly = prefs.getBoolean(KEY_WIFI_ONLY, true),
        )
    }

    companion object {
        private const val PREFS_NAME = "clouded_secure_prefs"
        private const val KEY_VAULT_USER = "vault_user"
        private const val KEY_STORAGE_MODE = "storage_mode"
        private const val KEY_LOCAL_TREE_URI = "local_tree_uri"
        private const val KEY_WEBDAV_URL = "webdav_url"
        private const val KEY_WEBDAV_USERNAME = "webdav_username_enc"
        private const val KEY_WEBDAV_PASSWORD = "webdav_password_enc"
        private const val KEY_S3_ENDPOINT = "s3_endpoint"
        private const val KEY_S3_BUCKET = "s3_bucket"
        private const val KEY_S3_REGION = "s3_region"
        private const val KEY_S3_ACCESS_KEY = "s3_access_key_enc"
        private const val KEY_S3_SECRET_KEY = "s3_secret_key_enc"
        private const val KEY_S3_PREFIX = "s3_prefix"
        private const val KEY_S3_FORCE_PATH_STYLE = "s3_force_path_style"
        private const val KEY_AUTO_APPROVE = "auto_approve_new_apps"
        private const val KEY_WIFI_ONLY = "wifi_only"
    }
}
