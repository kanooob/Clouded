package com.example.data.prefs

import android.content.Context
import android.content.SharedPreferences
import com.example.data.local.BackupScheduleFrequency
import com.example.domain.BackupPathSpec
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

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
    NEXTCLOUD(
        shortLabel = "Nextcloud",
        displayName = "Nextcloud",
        description = "Connexion dédiée Nextcloud via WebDAV avec mot de passe d'application.",
        isRemote = true,
    ),
    OWNCLOUD(
        shortLabel = "ownCloud",
        displayName = "ownCloud",
        description = "Connexion dédiée ownCloud 10+ / oCIS via WebDAV.",
        isRemote = true,
    ),
    WEBDAV(
        shortLabel = "WebDAV",
        displayName = "Serveur WebDAV",
        description = "Synchronise en arrière-plan vers tout serveur WebDAV ou NAS.",
        isRemote = true,
    ),
    SMB(
        shortLabel = "SMB",
        displayName = "Partage SMB / Samba",
        description = "Stockage direct sur NAS, serveur Windows ou Samba (SMB2/SMB3).",
        isRemote = true,
    ),
    NFS(
        shortLabel = "NFS",
        displayName = "Serveur NFS (v3)",
        description = "Stockage direct sur export NFSv3 (Linux, TrueNAS, Synology, QNAP) sans root.",
        isRemote = true,
    ),
    S3_COMPATIBLE(
        shortLabel = "S3",
        displayName = "Stockage objet S3",
        description = "Compatible AWS S3, MinIO, Cloudflare R2, Backblaze B2 et Scaleway.",
        isRemote = true,
    ),
}

data class ResolvedWebDavConfig(
    val url: String,
    val username: String,
    val password: String,
)

data class VaultSettings(
    val vaultUser: String = BackupPathSpec.DEFAULT_USER,
    val backupFolder: String = BackupPathSpec.ROOT_FOLDER,
    val storageMode: StorageMode = StorageMode.LOCAL,
    val localTreeUri: String = "",
    val webDavUrl: String = "",
    val username: String = "",
    val password: String = "",
    val nextcloudUrl: String = "",
    val nextcloudUsername: String = "",
    val nextcloudPassword: String = "",
    val owncloudUrl: String = "",
    val owncloudUsername: String = "",
    val owncloudPassword: String = "",
    val smbHost: String = "",
    val smbPort: Int = 445,
    val smbShare: String = "",
    val smbDomain: String = "",
    val smbUsername: String = "",
    val smbPassword: String = "",
    val nfsHost: String = "",
    val nfsExport: String = "",
    val nfsUid: Int = 1000,
    val nfsGid: Int = 1000,
    val s3Endpoint: String = "",
    val s3Bucket: String = "",
    val s3Region: String = "us-east-1",
    val s3AccessKey: String = "",
    val s3SecretKey: String = "",
    val s3Prefix: String = "",
    val s3ForcePathStyle: Boolean = true,
    val autoApproveNewApps: Boolean = false,
    val wifiOnly: Boolean = true,
    val onboardingCompleted: Boolean = false,
    val defaultScheduleFrequency: BackupScheduleFrequency = BackupScheduleFrequency.DAILY,
    val maxBackupsPerApp: Int = 10,
) {
    val effectiveBackupFolder: String
        get() = BackupPathSpec.sanitizeBackupFolder(backupFolder)

    val isServerConfigured: Boolean
        get() = isHttpUrl(webDavUrl)

    val isNextcloudConfigured: Boolean
        get() = isHttpUrl(nextcloudUrl) && nextcloudUsername.isNotBlank() && nextcloudPassword.isNotBlank()

    val isOwncloudConfigured: Boolean
        get() = isHttpUrl(owncloudUrl) && owncloudUsername.isNotBlank() && owncloudPassword.isNotBlank()

    val isSmbConfigured: Boolean
        get() = smbHost.isNotBlank() && smbShare.isNotBlank() && smbPort in 1..65535

    val isNfsConfigured: Boolean
        get() = nfsHost.isNotBlank() && nfsExport.trim().startsWith("/")

    val isSafConfigured: Boolean
        get() = localTreeUri.isNotBlank() && localTreeUri.startsWith("content://")

    val isS3Configured: Boolean
        get() = isHttpUrl(s3Endpoint) &&
            s3Bucket.isNotBlank() &&
            s3AccessKey.isNotBlank() &&
            s3SecretKey.isNotBlank()

    fun isModeConfigured(mode: StorageMode): Boolean = when (mode) {
        StorageMode.LOCAL -> true
        StorageMode.SAF_FOLDER -> isSafConfigured
        StorageMode.NEXTCLOUD -> isNextcloudConfigured
        StorageMode.OWNCLOUD -> isOwncloudConfigured
        StorageMode.WEBDAV -> isServerConfigured
        StorageMode.SMB -> isSmbConfigured
        StorageMode.NFS -> isNfsConfigured
        StorageMode.S3_COMPATIBLE -> isS3Configured
    }

    val isStorageConfigured: Boolean
        get() = isModeConfigured(storageMode)

    fun resolvedWebDavConfig(): ResolvedWebDavConfig = when (storageMode) {
        StorageMode.NEXTCLOUD -> ResolvedWebDavConfig(
            url = buildCloudDavUrl(nextcloudUrl, nextcloudUsername),
            username = nextcloudUsername.trim(),
            password = nextcloudPassword,
        )
        StorageMode.OWNCLOUD -> ResolvedWebDavConfig(
            url = buildCloudDavUrl(owncloudUrl, owncloudUsername),
            username = owncloudUsername.trim(),
            password = owncloudPassword,
        )
        else -> ResolvedWebDavConfig(
            url = webDavUrl.trim().trimEnd('/'),
            username = username.trim(),
            password = password,
        )
    }

    val supportsRemoteFolderBrowser: Boolean
        get() = storageMode in setOf(
            StorageMode.NEXTCLOUD,
            StorageMode.OWNCLOUD,
            StorageMode.WEBDAV,
            StorageMode.SMB,
            StorageMode.NFS,
            StorageMode.S3_COMPATIBLE,
        )

    companion object {
        fun isHttpUrl(url: String): Boolean {
            val trimmed = url.trim()
            return trimmed.isNotBlank() &&
                (trimmed.startsWith("https://", ignoreCase = true) ||
                    trimmed.startsWith("http://", ignoreCase = true))
        }

        /**
         * Construit automatiquement l'URL WebDAV Nextcloud / ownCloud à partir de l'URL de base
         * (ex: https://cloud.exemple.fr -> https://cloud.exemple.fr/remote.php/dav/files/<user>).
         * Si l'utilisateur a déjà saisi un chemin /remote.php/ ou /dav/files/, il est conservé tel quel.
         */
        fun buildCloudDavUrl(baseUrl: String, username: String): String {
            val clean = baseUrl.trim().trimEnd('/')
            if (clean.isEmpty()) return ""
            val lower = clean.lowercase()
            if (lower.contains("/remote.php/dav/") ||
                lower.contains("/remote.php/webdav") ||
                lower.contains("/dav/files/")
            ) {
                return clean
            }
            val cleanUser = username.trim()
            return if (cleanUser.isNotEmpty()) {
                val encodedUser = URLEncoder.encode(cleanUser, StandardCharsets.UTF_8.name())
                    .replace("+", "%20")
                "$clean/remote.php/dav/files/$encodedUser"
            } else {
                "$clean/remote.php/dav/files"
            }
        }
    }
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
        val sanitizedFolder = BackupPathSpec.sanitizeBackupFolder(newSettings.backupFolder)
        val normalizedUrl = newSettings.webDavUrl.trim().trimEnd('/')
        val normalizedNextcloudUrl = newSettings.nextcloudUrl.trim().trimEnd('/')
        val normalizedOwncloudUrl = newSettings.owncloudUrl.trim().trimEnd('/')
        val normalizedSmbHost = newSettings.smbHost.trim()
        val normalizedSmbPort = newSettings.smbPort.coerceIn(1, 65535)
        val normalizedSmbShare = newSettings.smbShare.trim().trim('/', '\\')
        val normalizedSmbDomain = newSettings.smbDomain.trim()
        val normalizedNfsHost = newSettings.nfsHost.trim()
        val normalizedNfsExport = normalizeNfsExport(newSettings.nfsExport)
        val normalizedNfsUid = newSettings.nfsUid.coerceAtLeast(0)
        val normalizedNfsGid = newSettings.nfsGid.coerceAtLeast(0)
        val normalizedS3Endpoint = newSettings.s3Endpoint.trim().trimEnd('/')
        val normalizedS3Bucket = newSettings.s3Bucket.trim().trim('/')
        val normalizedS3Region = newSettings.s3Region.trim().ifBlank { "us-east-1" }
        val normalizedS3Prefix = newSettings.s3Prefix.trim().trim('/')
        val clampedRetention = newSettings.maxBackupsPerApp.coerceIn(0, 1000)

        val encryptedUser = KeystoreCrypto.encrypt(newSettings.username.trim())
        val encryptedPass = KeystoreCrypto.encrypt(newSettings.password)
        val encryptedNcUser = KeystoreCrypto.encrypt(newSettings.nextcloudUsername.trim())
        val encryptedNcPass = KeystoreCrypto.encrypt(newSettings.nextcloudPassword)
        val encryptedOcUser = KeystoreCrypto.encrypt(newSettings.owncloudUsername.trim())
        val encryptedOcPass = KeystoreCrypto.encrypt(newSettings.owncloudPassword)
        val encryptedSmbUser = KeystoreCrypto.encrypt(newSettings.smbUsername.trim())
        val encryptedSmbPass = KeystoreCrypto.encrypt(newSettings.smbPassword)
        val encryptedS3Access = KeystoreCrypto.encrypt(newSettings.s3AccessKey.trim())
        val encryptedS3Secret = KeystoreCrypto.encrypt(newSettings.s3SecretKey)

        prefs.edit()
            .putString(KEY_VAULT_USER, sanitizedUser)
            .putString(KEY_BACKUP_FOLDER, sanitizedFolder)
            .putString(KEY_STORAGE_MODE, newSettings.storageMode.name)
            .putString(KEY_LOCAL_TREE_URI, newSettings.localTreeUri.trim())
            .putString(KEY_WEBDAV_URL, normalizedUrl)
            .putString(KEY_WEBDAV_USERNAME, encryptedUser)
            .putString(KEY_WEBDAV_PASSWORD, encryptedPass)
            .putString(KEY_NEXTCLOUD_URL, normalizedNextcloudUrl)
            .putString(KEY_NEXTCLOUD_USERNAME, encryptedNcUser)
            .putString(KEY_NEXTCLOUD_PASSWORD, encryptedNcPass)
            .putString(KEY_OWNCLOUD_URL, normalizedOwncloudUrl)
            .putString(KEY_OWNCLOUD_USERNAME, encryptedOcUser)
            .putString(KEY_OWNCLOUD_PASSWORD, encryptedOcPass)
            .putString(KEY_SMB_HOST, normalizedSmbHost)
            .putInt(KEY_SMB_PORT, normalizedSmbPort)
            .putString(KEY_SMB_SHARE, normalizedSmbShare)
            .putString(KEY_SMB_DOMAIN, normalizedSmbDomain)
            .putString(KEY_SMB_USERNAME, encryptedSmbUser)
            .putString(KEY_SMB_PASSWORD, encryptedSmbPass)
            .putString(KEY_NFS_HOST, normalizedNfsHost)
            .putString(KEY_NFS_EXPORT, normalizedNfsExport)
            .putInt(KEY_NFS_UID, normalizedNfsUid)
            .putInt(KEY_NFS_GID, normalizedNfsGid)
            .putString(KEY_S3_ENDPOINT, normalizedS3Endpoint)
            .putString(KEY_S3_BUCKET, normalizedS3Bucket)
            .putString(KEY_S3_REGION, normalizedS3Region)
            .putString(KEY_S3_ACCESS_KEY, encryptedS3Access)
            .putString(KEY_S3_SECRET_KEY, encryptedS3Secret)
            .putString(KEY_S3_PREFIX, normalizedS3Prefix)
            .putBoolean(KEY_S3_FORCE_PATH_STYLE, newSettings.s3ForcePathStyle)
            .putBoolean(KEY_AUTO_APPROVE, newSettings.autoApproveNewApps)
            .putBoolean(KEY_WIFI_ONLY, newSettings.wifiOnly)
            .putBoolean(KEY_ONBOARDING_COMPLETED, newSettings.onboardingCompleted)
            .putString(KEY_DEFAULT_SCHEDULE_FREQUENCY, newSettings.defaultScheduleFrequency.name)
            .putInt(KEY_MAX_BACKUPS_PER_APP, clampedRetention)
            .apply()

        _settings.value = newSettings.copy(
            vaultUser = sanitizedUser,
            backupFolder = sanitizedFolder,
            localTreeUri = newSettings.localTreeUri.trim(),
            webDavUrl = normalizedUrl,
            username = newSettings.username.trim(),
            nextcloudUrl = normalizedNextcloudUrl,
            nextcloudUsername = newSettings.nextcloudUsername.trim(),
            owncloudUrl = normalizedOwncloudUrl,
            owncloudUsername = newSettings.owncloudUsername.trim(),
            smbHost = normalizedSmbHost,
            smbPort = normalizedSmbPort,
            smbShare = normalizedSmbShare,
            smbDomain = normalizedSmbDomain,
            smbUsername = newSettings.smbUsername.trim(),
            nfsHost = normalizedNfsHost,
            nfsExport = normalizedNfsExport,
            nfsUid = normalizedNfsUid,
            nfsGid = normalizedNfsGid,
            s3Endpoint = normalizedS3Endpoint,
            s3Bucket = normalizedS3Bucket,
            s3Region = normalizedS3Region,
            s3AccessKey = newSettings.s3AccessKey.trim(),
            s3Prefix = normalizedS3Prefix,
            maxBackupsPerApp = clampedRetention,
        )
    }

    private fun normalizeNfsExport(raw: String): String {
        val trimmed = raw.trim().replace('\\', '/')
        if (trimmed.isEmpty()) return ""
        val prefixed = if (trimmed.startsWith("/")) trimmed else "/$trimmed"
        return if (prefixed.length > 1) prefixed.trimEnd('/') else prefixed
    }

    private fun readFromPrefs(): VaultSettings {
        val localTreeUri = prefs.getString(KEY_LOCAL_TREE_URI, "").orEmpty()
        val webDavUrl = prefs.getString(KEY_WEBDAV_URL, "").orEmpty()
        val nextcloudUrl = prefs.getString(KEY_NEXTCLOUD_URL, "").orEmpty()
        val owncloudUrl = prefs.getString(KEY_OWNCLOUD_URL, "").orEmpty()
        val smbHost = prefs.getString(KEY_SMB_HOST, "").orEmpty()
        val nfsHost = prefs.getString(KEY_NFS_HOST, "").orEmpty()
        val s3Endpoint = prefs.getString(KEY_S3_ENDPOINT, "").orEmpty()
        val hasExplicitOnboardingKey = prefs.contains(KEY_ONBOARDING_COMPLETED)
        val hasExistingConfig = localTreeUri.isNotBlank() ||
            webDavUrl.isNotBlank() ||
            nextcloudUrl.isNotBlank() ||
            owncloudUrl.isNotBlank() ||
            smbHost.isNotBlank() ||
            nfsHost.isNotBlank() ||
            s3Endpoint.isNotBlank() ||
            prefs.contains(KEY_VAULT_USER)

        val modeName = prefs.getString(KEY_STORAGE_MODE, StorageMode.LOCAL.name)
        val rawMode = runCatching { StorageMode.valueOf(modeName.orEmpty()) }
            .getOrDefault(StorageMode.LOCAL)

        val storageMode = if (rawMode == StorageMode.LOCAL && localTreeUri.isNotBlank()) {
            StorageMode.SAF_FOLDER
        } else {
            rawMode
        }

        val onboardingCompleted = if (hasExplicitOnboardingKey) {
            prefs.getBoolean(KEY_ONBOARDING_COMPLETED, false)
        } else {
            hasExistingConfig
        }

        val freqName = prefs.getString(
            KEY_DEFAULT_SCHEDULE_FREQUENCY,
            BackupScheduleFrequency.DAILY.name,
        )
        val defaultFreq = runCatching { BackupScheduleFrequency.valueOf(freqName.orEmpty()) }
            .getOrDefault(BackupScheduleFrequency.DAILY)

        val maxBackupsPerApp = prefs.getInt(KEY_MAX_BACKUPS_PER_APP, 10).coerceIn(0, 1000)

        return VaultSettings(
            vaultUser = BackupPathSpec.sanitizeUser(prefs.getString(KEY_VAULT_USER, BackupPathSpec.DEFAULT_USER)),
            backupFolder = BackupPathSpec.sanitizeBackupFolder(prefs.getString(KEY_BACKUP_FOLDER, BackupPathSpec.ROOT_FOLDER)),
            storageMode = storageMode,
            localTreeUri = localTreeUri,
            webDavUrl = webDavUrl,
            username = KeystoreCrypto.decrypt(prefs.getString(KEY_WEBDAV_USERNAME, "").orEmpty()),
            password = KeystoreCrypto.decrypt(prefs.getString(KEY_WEBDAV_PASSWORD, "").orEmpty()),
            nextcloudUrl = nextcloudUrl,
            nextcloudUsername = KeystoreCrypto.decrypt(prefs.getString(KEY_NEXTCLOUD_USERNAME, "").orEmpty()),
            nextcloudPassword = KeystoreCrypto.decrypt(prefs.getString(KEY_NEXTCLOUD_PASSWORD, "").orEmpty()),
            owncloudUrl = owncloudUrl,
            owncloudUsername = KeystoreCrypto.decrypt(prefs.getString(KEY_OWNCLOUD_USERNAME, "").orEmpty()),
            owncloudPassword = KeystoreCrypto.decrypt(prefs.getString(KEY_OWNCLOUD_PASSWORD, "").orEmpty()),
            smbHost = smbHost,
            smbPort = prefs.getInt(KEY_SMB_PORT, 445).coerceIn(1, 65535),
            smbShare = prefs.getString(KEY_SMB_SHARE, "").orEmpty(),
            smbDomain = prefs.getString(KEY_SMB_DOMAIN, "").orEmpty(),
            smbUsername = KeystoreCrypto.decrypt(prefs.getString(KEY_SMB_USERNAME, "").orEmpty()),
            smbPassword = KeystoreCrypto.decrypt(prefs.getString(KEY_SMB_PASSWORD, "").orEmpty()),
            nfsHost = nfsHost,
            nfsExport = prefs.getString(KEY_NFS_EXPORT, "").orEmpty(),
            nfsUid = prefs.getInt(KEY_NFS_UID, 1000).coerceAtLeast(0),
            nfsGid = prefs.getInt(KEY_NFS_GID, 1000).coerceAtLeast(0),
            s3Endpoint = s3Endpoint,
            s3Bucket = prefs.getString(KEY_S3_BUCKET, "").orEmpty(),
            s3Region = prefs.getString(KEY_S3_REGION, "us-east-1").orEmpty().ifBlank { "us-east-1" },
            s3AccessKey = KeystoreCrypto.decrypt(prefs.getString(KEY_S3_ACCESS_KEY, "").orEmpty()),
            s3SecretKey = KeystoreCrypto.decrypt(prefs.getString(KEY_S3_SECRET_KEY, "").orEmpty()),
            s3Prefix = prefs.getString(KEY_S3_PREFIX, "").orEmpty(),
            s3ForcePathStyle = prefs.getBoolean(KEY_S3_FORCE_PATH_STYLE, true),
            autoApproveNewApps = prefs.getBoolean(KEY_AUTO_APPROVE, false),
            wifiOnly = prefs.getBoolean(KEY_WIFI_ONLY, true),
            onboardingCompleted = onboardingCompleted,
            defaultScheduleFrequency = defaultFreq,
            maxBackupsPerApp = maxBackupsPerApp,
        )
    }

    companion object {
        const val GITHUB_RELEASES_URL = "https://github.com/kanooob/Clouded/releases"

        private const val PREFS_NAME = "clouded_secure_prefs"
        private const val KEY_VAULT_USER = "vault_user"
        private const val KEY_BACKUP_FOLDER = "backup_folder"
        private const val KEY_STORAGE_MODE = "storage_mode"
        private const val KEY_LOCAL_TREE_URI = "local_tree_uri"
        private const val KEY_WEBDAV_URL = "webdav_url"
        private const val KEY_WEBDAV_USERNAME = "webdav_username_enc"
        private const val KEY_WEBDAV_PASSWORD = "webdav_password_enc"
        private const val KEY_NEXTCLOUD_URL = "nextcloud_url"
        private const val KEY_NEXTCLOUD_USERNAME = "nextcloud_username_enc"
        private const val KEY_NEXTCLOUD_PASSWORD = "nextcloud_password_enc"
        private const val KEY_OWNCLOUD_URL = "owncloud_url"
        private const val KEY_OWNCLOUD_USERNAME = "owncloud_username_enc"
        private const val KEY_OWNCLOUD_PASSWORD = "owncloud_password_enc"
        private const val KEY_SMB_HOST = "smb_host"
        private const val KEY_SMB_PORT = "smb_port"
        private const val KEY_SMB_SHARE = "smb_share"
        private const val KEY_SMB_DOMAIN = "smb_domain"
        private const val KEY_SMB_USERNAME = "smb_username_enc"
        private const val KEY_SMB_PASSWORD = "smb_password_enc"
        private const val KEY_NFS_HOST = "nfs_host"
        private const val KEY_NFS_EXPORT = "nfs_export"
        private const val KEY_NFS_UID = "nfs_uid"
        private const val KEY_NFS_GID = "nfs_gid"
        private const val KEY_S3_ENDPOINT = "s3_endpoint"
        private const val KEY_S3_BUCKET = "s3_bucket"
        private const val KEY_S3_REGION = "s3_region"
        private const val KEY_S3_ACCESS_KEY = "s3_access_key_enc"
        private const val KEY_S3_SECRET_KEY = "s3_secret_key_enc"
        private const val KEY_S3_PREFIX = "s3_prefix"
        private const val KEY_S3_FORCE_PATH_STYLE = "s3_force_path_style"
        private const val KEY_AUTO_APPROVE = "auto_approve_new_apps"
        private const val KEY_WIFI_ONLY = "wifi_only"
        private const val KEY_ONBOARDING_COMPLETED = "onboarding_completed"
        private const val KEY_DEFAULT_SCHEDULE_FREQUENCY = "default_schedule_frequency"
        private const val KEY_MAX_BACKUPS_PER_APP = "max_backups_per_app"
    }
}
