package com.example.ui.viewmodel

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.CloudedApplication
import com.example.data.crypto.BackupCipher
import com.example.data.export.CloudedJsonExport
import com.example.data.export.JsonExportManager
import com.example.data.local.AppApprovalStatus
import com.example.data.local.AppPolicyEntity
import com.example.data.local.BackupRecord
import com.example.data.prefs.StorageMode
import com.example.data.prefs.VaultSettings
import com.example.domain.BackupPathSpec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

sealed interface ConnectionTestState {
    data object Idle : ConnectionTestState
    data object Testing : ConnectionTestState
    data class Success(val message: String) : ConnectionTestState
    data class Error(val message: String) : ConnectionTestState
}

data class RenameVaultUserPrompt(
    val oldUser: String,
    val newUser: String,
    val backupFolder: String,
    val saveAllSettingsAfter: Boolean = false,
)

data class DestinationChangeWarning(
    val title: String,
    val message: String,
    val pendingMode: StorageMode? = null,
    val pendingSaveAll: Boolean = false,
)

class SettingsViewModel(application: Application) : AndroidViewModel(application) {

    private val container = (application as CloudedApplication).container
    private val settingsRepo = container.settingsRepository
    private val backupRepo = container.backupRepository
    private val localVaultStorage = container.localVaultStorage
    private val webDavClient = container.webDavClient
    private val smbStorageClient = container.smbStorageClient
    private val nfsStorageClient = container.nfsStorageClient
    private val s3StorageClient = container.s3StorageClient

    private val _draftSettings = MutableStateFlow(settingsRepo.currentSettings())
    val draftSettings: StateFlow<VaultSettings> = _draftSettings.asStateFlow()

    private val _savedVaultUser = MutableStateFlow(settingsRepo.currentSettings().vaultUser)
    val savedVaultUser: StateFlow<String> = _savedVaultUser.asStateFlow()

    private val _pendingRenamePrompt = MutableStateFlow<RenameVaultUserPrompt?>(null)
    val pendingRenamePrompt: StateFlow<RenameVaultUserPrompt?> = _pendingRenamePrompt.asStateFlow()

    private val _isRenamingFolder = MutableStateFlow(false)
    val isRenamingFolder: StateFlow<Boolean> = _isRenamingFolder.asStateFlow()

    private val _connectionTest = MutableStateFlow<ConnectionTestState>(ConnectionTestState.Idle)
    val connectionTest: StateFlow<ConnectionTestState> = _connectionTest.asStateFlow()

    private val _savedConfirmation = MutableStateFlow<String?>(null)
    val savedConfirmation: StateFlow<String?> = _savedConfirmation.asStateFlow()

    val cryptoError: StateFlow<String?> = settingsRepo.cryptoError

    private val _pendingOneTimeRecoveryKey = MutableStateFlow<String?>(null)
    val pendingOneTimeRecoveryKey: StateFlow<String?> = _pendingOneTimeRecoveryKey.asStateFlow()

    private val _encryptionBusy = MutableStateFlow(false)
    val encryptionBusy: StateFlow<Boolean> = _encryptionBusy.asStateFlow()

    private val _encryptionError = MutableStateFlow<String?>(null)
    val encryptionError: StateFlow<String?> = _encryptionError.asStateFlow()

    private val _pendingImportPreview = MutableStateFlow<CloudedJsonExport?>(null)
    val pendingImportPreview: StateFlow<CloudedJsonExport?> = _pendingImportPreview.asStateFlow()

    private val _isImportingJson = MutableStateFlow(false)
    val isImportingJson: StateFlow<Boolean> = _isImportingJson.asStateFlow()

    private val _pendingDestinationWarning = MutableStateFlow<DestinationChangeWarning?>(null)
    val pendingDestinationWarning: StateFlow<DestinationChangeWarning?> = _pendingDestinationWarning.asStateFlow()

    val appPolicies: StateFlow<List<AppPolicyEntity>> = backupRepo.observeAppPolicies()
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptyList(),
        )

    val allTransfers: StateFlow<List<BackupRecord>> = backupRepo.observeAllTransfers()
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptyList(),
        )

    private fun persistKeepingSavedVaultUser(updatedDraft: VaultSettings) {
        _draftSettings.value = updatedDraft
        settingsRepo.updateSettings(updatedDraft.copy(vaultUser = _savedVaultUser.value))
    }

    fun updateVaultUser(value: String) {
        _draftSettings.value = _draftSettings.value.copy(vaultUser = value)
    }

    fun revertVaultUser() {
        _draftSettings.value = _draftSettings.value.copy(vaultUser = _savedVaultUser.value)
    }

    fun requestApplyVaultUser(saveAllSettingsAfter: Boolean = false) {
        val oldUser = BackupPathSpec.sanitizeUser(_savedVaultUser.value)
        val newUser = BackupPathSpec.sanitizeUser(_draftSettings.value.vaultUser)
        if (oldUser == newUser) {
            val cleaned = _draftSettings.value.copy(vaultUser = newUser)
            _draftSettings.value = cleaned
            if (saveAllSettingsAfter) {
                settingsRepo.updateSettings(cleaned)
                _draftSettings.value = settingsRepo.currentSettings()
                _savedVaultUser.value = settingsRepo.currentSettings().vaultUser
                _savedConfirmation.value = "Configuration chiffrée enregistrée."
            } else {
                settingsRepo.updateSettings(settingsRepo.currentSettings().copy(vaultUser = newUser))
                _savedVaultUser.value = newUser
                _savedConfirmation.value = "Nom d'utilisateur : @$newUser"
            }
            return
        }
        val activeBackupFolder = settingsRepo.currentSettings().effectiveBackupFolder
        _pendingRenamePrompt.value = RenameVaultUserPrompt(
            oldUser = oldUser,
            newUser = newUser,
            backupFolder = activeBackupFolder,
            saveAllSettingsAfter = saveAllSettingsAfter,
        )
    }

    fun confirmRenameVaultUserFolder() {
        val prompt = _pendingRenamePrompt.value ?: return
        if (_isRenamingFolder.value) return
        viewModelScope.launch {
            _isRenamingFolder.value = true
            val currentSaved = settingsRepo.currentSettings()
            val result = backupRepo.renameUserBackupFolder(
                settings = currentSaved,
                oldVaultUser = prompt.oldUser,
                newVaultUser = prompt.newUser,
            )
            _isRenamingFolder.value = false
            _pendingRenamePrompt.value = null
            if (result.isSuccess) {
                if (prompt.saveAllSettingsAfter) {
                    val toSave = _draftSettings.value.copy(vaultUser = prompt.newUser)
                    settingsRepo.updateSettings(toSave)
                }
                val refreshed = settingsRepo.currentSettings()
                _savedVaultUser.value = refreshed.vaultUser
                _draftSettings.value = refreshed
                _savedConfirmation.value = result.getOrThrow()
            } else {
                _savedConfirmation.value = result.exceptionOrNull()?.message
                    ?: "Impossible de renommer le dossier de sauvegarde."
            }
        }
    }

    fun confirmVaultUserWithoutRename() {
        val prompt = _pendingRenamePrompt.value ?: return
        _pendingRenamePrompt.value = null
        val updated = if (prompt.saveAllSettingsAfter) {
            _draftSettings.value.copy(vaultUser = prompt.newUser)
        } else {
            settingsRepo.currentSettings().copy(vaultUser = prompt.newUser)
        }
        settingsRepo.updateSettings(updated)
        val refreshed = settingsRepo.currentSettings()
        _savedVaultUser.value = refreshed.vaultUser
        _draftSettings.value = _draftSettings.value.copy(vaultUser = refreshed.vaultUser)
        _savedConfirmation.value = if (prompt.saveAllSettingsAfter) {
            "Configuration enregistrée (@${refreshed.vaultUser}, ancien dossier conservé)."
        } else {
            "Nom d'utilisateur changé vers @${refreshed.vaultUser} (ancien dossier conservé)."
        }
    }

    fun cancelVaultUserRename() {
        if (_isRenamingFolder.value) return
        _pendingRenamePrompt.value = null
    }

    fun updateBackupFolder(value: String) {
        _draftSettings.value = _draftSettings.value.copy(backupFolder = value)
        _connectionTest.value = ConnectionTestState.Idle
    }

    fun applyBackupFolder(value: String) {
        val sanitized = BackupPathSpec.sanitizeBackupFolder(value)
        persistKeepingSavedVaultUser(_draftSettings.value.copy(backupFolder = sanitized))
        _savedConfirmation.value = "Dossier de sauvegarde : $sanitized/"
    }

    fun updateDeviceName(name: String) {
        _draftSettings.value = _draftSettings.value.copy(deviceName = name)
    }

    fun applyDeviceName(name: String) {
        val cleaned = name.trim().ifBlank { VaultSettings.defaultDeviceName() }
        persistKeepingSavedVaultUser(_draftSettings.value.copy(deviceName = cleaned))
        _savedConfirmation.value = "Nom de l'appareil : $cleaned"
    }

    fun updateStorageMode(mode: StorageMode) {
        val currentSaved = settingsRepo.currentSettings()
        if (currentSaved.storageMode == mode) return
        val existingCount = allTransfers.value.size
        if (existingCount > 0) {
            val activeCount = allTransfers.value.count {
                it.status == com.example.data.local.TransferStatus.PENDING ||
                    it.status == com.example.data.local.TransferStatus.IN_PROGRESS
            }
            _pendingDestinationWarning.value = DestinationChangeWarning(
                title = "Changer de mode de stockage ?",
                message = buildString {
                    append("Vous passez de ${currentSaved.storageMode.displayName} à ${mode.displayName} alors que $existingCount sauvegarde(s) existent déjà.")
                    if (activeCount > 0) {
                        append(" $activeCount transfert(s) en attente resteront liés à leur destination d'origine.")
                    }
                    append(" Les sauvegardes déjà stockées ne sont pas déplacées automatiquement.")
                },
                pendingMode = mode,
            )
            return
        }
        persistKeepingSavedVaultUser(_draftSettings.value.copy(storageMode = mode))
        _connectionTest.value = ConnectionTestState.Idle
        _savedConfirmation.value = "Mode activé : ${mode.displayName}."
    }

    fun confirmDestinationChange() {
        val warning = _pendingDestinationWarning.value ?: return
        _pendingDestinationWarning.value = null
        val mode = warning.pendingMode
        if (mode != null) {
            persistKeepingSavedVaultUser(_draftSettings.value.copy(storageMode = mode))
            _connectionTest.value = ConnectionTestState.Idle
            _savedConfirmation.value = "Mode activé : ${mode.displayName}."
        } else if (warning.pendingSaveAll) {
            val newUser = BackupPathSpec.sanitizeUser(_draftSettings.value.vaultUser)
            val toSave = _draftSettings.value.copy(vaultUser = newUser)
            settingsRepo.updateSettings(toSave)
            val refreshed = settingsRepo.currentSettings()
            _draftSettings.value = refreshed
            _savedVaultUser.value = refreshed.vaultUser
            _savedConfirmation.value = "Configuration chiffrée enregistrée."
        }
    }

    fun cancelDestinationChange() {
        _pendingDestinationWarning.value = null
    }

    fun updateLocalTreeUri(uriString: String) {
        val targetMode = if (uriString.isBlank()) StorageMode.LOCAL else StorageMode.SAF_FOLDER
        persistKeepingSavedVaultUser(
            _draftSettings.value.copy(
                storageMode = targetMode,
                localTreeUri = uriString,
            ),
        )
        _connectionTest.value = ConnectionTestState.Idle
        _savedConfirmation.value = if (uriString.isBlank()) {
            "Retour au stockage interne privé de Clouded."
        } else {
            "Dossier externe configuré avec succès."
        }
    }

    fun getLocalDisplayLocation(settings: VaultSettings): String =
        localVaultStorage.getDisplayLocation(settings)

    fun updateWebDavUrl(value: String) {
        _draftSettings.value = _draftSettings.value.copy(webDavUrl = value)
        _connectionTest.value = ConnectionTestState.Idle
    }

    fun updateUsername(value: String) {
        _draftSettings.value = _draftSettings.value.copy(username = value)
        _connectionTest.value = ConnectionTestState.Idle
    }

    fun updatePassword(value: String) {
        _draftSettings.value = _draftSettings.value.copy(password = value)
        _connectionTest.value = ConnectionTestState.Idle
    }

    fun updateNextcloudUrl(value: String) {
        _draftSettings.value = _draftSettings.value.copy(nextcloudUrl = value)
        _connectionTest.value = ConnectionTestState.Idle
    }

    fun updateNextcloudUsername(value: String) {
        _draftSettings.value = _draftSettings.value.copy(nextcloudUsername = value)
        _connectionTest.value = ConnectionTestState.Idle
    }

    fun updateNextcloudPassword(value: String) {
        _draftSettings.value = _draftSettings.value.copy(nextcloudPassword = value)
        _connectionTest.value = ConnectionTestState.Idle
    }

    fun updateOwncloudUrl(value: String) {
        _draftSettings.value = _draftSettings.value.copy(owncloudUrl = value)
        _connectionTest.value = ConnectionTestState.Idle
    }

    fun updateOwncloudUsername(value: String) {
        _draftSettings.value = _draftSettings.value.copy(owncloudUsername = value)
        _connectionTest.value = ConnectionTestState.Idle
    }

    fun updateOwncloudPassword(value: String) {
        _draftSettings.value = _draftSettings.value.copy(owncloudPassword = value)
        _connectionTest.value = ConnectionTestState.Idle
    }

    fun updateSmbHost(value: String) {
        _draftSettings.value = _draftSettings.value.copy(smbHost = value)
        _connectionTest.value = ConnectionTestState.Idle
    }

    fun updateSmbPort(value: String) {
        val port = value.filter { it.isDigit() }.toIntOrNull() ?: 445
        _draftSettings.value = _draftSettings.value.copy(smbPort = port)
        _connectionTest.value = ConnectionTestState.Idle
    }

    fun updateSmbShare(value: String) {
        _draftSettings.value = _draftSettings.value.copy(smbShare = value)
        _connectionTest.value = ConnectionTestState.Idle
    }

    fun updateSmbDomain(value: String) {
        _draftSettings.value = _draftSettings.value.copy(smbDomain = value)
        _connectionTest.value = ConnectionTestState.Idle
    }

    fun updateSmbUsername(value: String) {
        _draftSettings.value = _draftSettings.value.copy(smbUsername = value)
        _connectionTest.value = ConnectionTestState.Idle
    }

    fun updateSmbPassword(value: String) {
        _draftSettings.value = _draftSettings.value.copy(smbPassword = value)
        _connectionTest.value = ConnectionTestState.Idle
    }

    fun updateNfsHost(value: String) {
        _draftSettings.value = _draftSettings.value.copy(nfsHost = value)
        _connectionTest.value = ConnectionTestState.Idle
    }

    fun updateNfsExport(value: String) {
        _draftSettings.value = _draftSettings.value.copy(nfsExport = value)
        _connectionTest.value = ConnectionTestState.Idle
    }

    fun updateNfsUid(value: String) {
        val uid = value.filter { it.isDigit() }.toIntOrNull() ?: 0
        _draftSettings.value = _draftSettings.value.copy(nfsUid = uid)
        _connectionTest.value = ConnectionTestState.Idle
    }

    fun updateNfsGid(value: String) {
        val gid = value.filter { it.isDigit() }.toIntOrNull() ?: 0
        _draftSettings.value = _draftSettings.value.copy(nfsGid = gid)
        _connectionTest.value = ConnectionTestState.Idle
    }

    fun updateS3Endpoint(value: String) {
        _draftSettings.value = _draftSettings.value.copy(s3Endpoint = value)
        _connectionTest.value = ConnectionTestState.Idle
    }

    fun updateS3Bucket(value: String) {
        _draftSettings.value = _draftSettings.value.copy(s3Bucket = value)
        _connectionTest.value = ConnectionTestState.Idle
    }

    fun updateS3Region(value: String) {
        _draftSettings.value = _draftSettings.value.copy(s3Region = value)
        _connectionTest.value = ConnectionTestState.Idle
    }

    fun updateS3AccessKey(value: String) {
        _draftSettings.value = _draftSettings.value.copy(s3AccessKey = value)
        _connectionTest.value = ConnectionTestState.Idle
    }

    fun updateS3SecretKey(value: String) {
        _draftSettings.value = _draftSettings.value.copy(s3SecretKey = value)
        _connectionTest.value = ConnectionTestState.Idle
    }

    fun updateS3SessionToken(value: String) {
        _draftSettings.value = _draftSettings.value.copy(s3SessionToken = value)
        _connectionTest.value = ConnectionTestState.Idle
    }

    fun updateS3Prefix(value: String) {
        _draftSettings.value = _draftSettings.value.copy(s3Prefix = value)
        _connectionTest.value = ConnectionTestState.Idle
    }

    fun updateS3ForcePathStyle(enabled: Boolean) {
        _draftSettings.value = _draftSettings.value.copy(s3ForcePathStyle = enabled)
        _connectionTest.value = ConnectionTestState.Idle
    }

    fun updateAutoApprove(enabled: Boolean) {
        persistKeepingSavedVaultUser(_draftSettings.value.copy(autoApproveNewApps = enabled))
    }

    fun updateWifiOnly(wifiOnly: Boolean) {
        persistKeepingSavedVaultUser(_draftSettings.value.copy(wifiOnly = wifiOnly))
    }

    fun updateAllowInsecureLocalHttp(allow: Boolean) {
        persistKeepingSavedVaultUser(_draftSettings.value.copy(allowInsecureLocalHttp = allow))
        _connectionTest.value = ConnectionTestState.Idle
    }

    fun updateAppLockEnabled(enabled: Boolean) {
        val app = getApplication<CloudedApplication>()
        if (enabled && !com.example.ui.components.AppLockHelper.canAuthenticate(app)) {
            _savedConfirmation.value = "Configurez d'abord une biométrie ou un code/PIN dans les paramètres Android."
            return
        }
        persistKeepingSavedVaultUser(_draftSettings.value.copy(appLockEnabled = enabled))
        _savedConfirmation.value = if (enabled) {
            "Verrouillage de l'application activé (biométrie / PIN)."
        } else {
            "Verrouillage de l'application désactivé."
        }
    }

    fun updateDefaultScheduleFrequency(frequency: com.example.data.local.BackupScheduleFrequency) {
        persistKeepingSavedVaultUser(_draftSettings.value.copy(defaultScheduleFrequency = frequency))
        _savedConfirmation.value = "Fréquence par défaut : ${frequency.label}."
    }

    fun updateMaxBackupsPerApp(count: Int) {
        val clamped = count.coerceIn(0, 1000)
        persistKeepingSavedVaultUser(_draftSettings.value.copy(maxBackupsPerApp = clamped))
        _savedConfirmation.value = if (clamped == 0) {
            "Conservation illimitée des sauvegardes."
        } else {
            "Conservation limitée à $clamped sauvegardes par application."
        }
    }

    fun reopenOnboarding() {
        persistKeepingSavedVaultUser(_draftSettings.value.copy(onboardingCompleted = false))
    }

    fun saveSettings() {
        val oldUser = BackupPathSpec.sanitizeUser(_savedVaultUser.value)
        val newUser = BackupPathSpec.sanitizeUser(_draftSettings.value.vaultUser)
        if (oldUser != newUser) {
            requestApplyVaultUser(saveAllSettingsAfter = true)
            return
        }
        val currentSaved = settingsRepo.currentSettings()
        val toSave = _draftSettings.value.copy(vaultUser = newUser)
        val existingCount = allTransfers.value.size
        if (existingCount > 0 && currentSaved.destinationFingerprint() != toSave.destinationFingerprint()) {
            _pendingDestinationWarning.value = DestinationChangeWarning(
                title = "Modifier la destination du serveur ?",
                message = "Vous modifiez l'adresse ou le dossier de destination alors que $existingCount sauvegarde(s) existent. Les transferts déjà déposés resteront liés à l'ancienne destination pour éviter tout mélange.",
                pendingSaveAll = true,
            )
            return
        }
        settingsRepo.updateSettings(toSave)
        val refreshed = settingsRepo.currentSettings()
        _draftSettings.value = refreshed
        _savedVaultUser.value = refreshed.vaultUser
        _savedConfirmation.value = "Configuration chiffrée enregistrée."
    }

    suspend fun listRemoteSubdirectories(path: String): Result<List<String>> {
        val safeDraft = _draftSettings.value.copy(
            vaultUser = _savedVaultUser.value,
            backupFolder = BackupPathSpec.sanitizeBackupFolder(_draftSettings.value.backupFolder),
        )
        return backupRepo.listRemoteSubdirectories(safeDraft, path)
    }

    suspend fun createRemoteDirectory(path: String): Result<Unit> {
        val safeDraft = _draftSettings.value.copy(
            vaultUser = _savedVaultUser.value,
            backupFolder = BackupPathSpec.sanitizeBackupFolder(_draftSettings.value.backupFolder),
        )
        return backupRepo.createRemoteDirectory(safeDraft, path)
    }

    fun testConnection() {
        val safeDraft = _draftSettings.value.copy(
            vaultUser = _savedVaultUser.value,
            backupFolder = BackupPathSpec.sanitizeBackupFolder(_draftSettings.value.backupFolder),
        )

        viewModelScope.launch {
            _connectionTest.value = ConnectionTestState.Testing
            val result = when (safeDraft.storageMode) {
                StorageMode.LOCAL, StorageMode.SAF_FOLDER -> localVaultStorage.verifyStorage(safeDraft)
                StorageMode.WEBDAV, StorageMode.NEXTCLOUD, StorageMode.OWNCLOUD ->
                    webDavClient.testConnection(safeDraft)
                StorageMode.SMB -> smbStorageClient.testConnection(safeDraft)
                StorageMode.NFS -> nfsStorageClient.testConnection(safeDraft)
                StorageMode.S3_COMPATIBLE -> s3StorageClient.testConnection(safeDraft)
            }
            _connectionTest.value = if (result.isSuccess) {
                ConnectionTestState.Success(result.getOrThrow())
            } else {
                ConnectionTestState.Error(
                    result.exceptionOrNull()?.message ?: "Vérification impossible.",
                )
            }
        }
    }

    fun setAppPolicyStatus(policy: AppPolicyEntity, newStatus: AppApprovalStatus) {
        viewModelScope.launch {
            backupRepo.setAppApproval(
                packageName = policy.packageName,
                appLabel = policy.appLabel,
                status = newStatus,
            )
        }
    }

    fun updateAppScopes(
        policy: AppPolicyEntity,
        allowDeposit: Boolean,
        allowRestore: Boolean,
        allowSchedule: Boolean,
    ) {
        viewModelScope.launch {
            backupRepo.updateAppScopes(
                packageName = policy.packageName,
                allowDeposit = allowDeposit,
                allowRestore = allowRestore,
                allowSchedule = allowSchedule,
            )
        }
    }

    fun updateAppSchedule(
        policy: AppPolicyEntity,
        frequency: com.example.data.local.BackupScheduleFrequency,
    ) {
        viewModelScope.launch {
            backupRepo.updateAppSchedule(policy.packageName, frequency)
            _savedConfirmation.value = if (frequency == com.example.data.local.BackupScheduleFrequency.MANUAL) {
                "Planification automatique désactivée pour ${policy.appLabel}."
            } else {
                "Clouded demandera une sauvegarde à ${policy.appLabel} (${frequency.label})."
            }
        }
    }

    fun requestBackupNow(policy: AppPolicyEntity) {
        viewModelScope.launch {
            val result = backupRepo.requestBackupNow(policy.packageName)
            _savedConfirmation.value = result.getOrElse {
                it.message ?: "Impossible d'envoyer la demande à ${policy.appLabel}."
            }
        }
    }

    fun resetAppPairing(policy: AppPolicyEntity) {
        viewModelScope.launch {
            backupRepo.resetAppPairing(policy.packageName)
            _savedConfirmation.value = "Empreinte de ${policy.appLabel} réinitialisée."
        }
    }

    fun showFeedback(message: String) {
        _savedConfirmation.value = message
    }

    fun clearSavedConfirmation() {
        _savedConfirmation.value = null
    }

    fun clearCryptoError() {
        settingsRepo.clearCryptoError()
    }

    fun clearEncryptionError() {
        _encryptionError.value = null
    }

    fun enableBackupEncryption(passphrase: String, confirmPassphrase: String) {
        if (_encryptionBusy.value) return
        if (passphrase.length < BackupCipher.MIN_PASSPHRASE_LENGTH) {
            _encryptionError.value = "La phrase secrète doit contenir au moins ${BackupCipher.MIN_PASSPHRASE_LENGTH} caractères."
            return
        }
        if (passphrase != confirmPassphrase) {
            _encryptionError.value = "Les deux phrases secrètes ne correspondent pas."
            return
        }
        viewModelScope.launch {
            _encryptionBusy.value = true
            _encryptionError.value = null
            val result = runCatching {
                val setup = withContext(Dispatchers.Default) {
                    BackupCipher.generateSetup(passphrase)
                }
                val updated = _draftSettings.value.copy(
                    vaultUser = _savedVaultUser.value,
                    backupEncryptionEnabled = true,
                    backupEncryptionSaltBase64 = setup.saltBase64,
                    backupEncryptionKdfIterations = setup.kdfIterations,
                    backupEncryptionWrappedKeyBase64 = setup.wrappedByPassphraseBase64,
                    backupEncryptionRecoveryWrappedKeyBase64 = setup.wrappedByRecoveryBase64,
                    backupEncryptionKeyCheckBase64 = setup.keyCheckBase64,
                    backupEncryptionMasterKeyCachedBase64 = setup.masterKeyBase64,
                )
                settingsRepo.updateSettings(updated)
                setup.recoveryKey
            }
            _encryptionBusy.value = false
            if (result.isSuccess) {
                val refreshed = settingsRepo.currentSettings()
                _draftSettings.value = refreshed
                _pendingOneTimeRecoveryKey.value = result.getOrThrow()
                _savedConfirmation.value = "Chiffrement des sauvegardes activé (AES-256-GCM)."
            } else {
                _encryptionError.value = result.exceptionOrNull()?.message
                    ?: "Impossible d'activer le chiffrement."
            }
        }
    }

    fun unlockBackupEncryption(secret: String, useRecoveryKey: Boolean) {
        if (_encryptionBusy.value) return
        val current = settingsRepo.currentSettings()
        if (!current.isBackupEncryptionConfigured) {
            _encryptionError.value = "Aucune configuration de chiffrement enregistrée."
            return
        }
        viewModelScope.launch {
            _encryptionBusy.value = true
            _encryptionError.value = null
            val result = runCatching {
                val masterKey = withContext(Dispatchers.Default) {
                    if (useRecoveryKey) {
                        BackupCipher.unlockWithRecoveryKey(
                            recoveryKey = secret,
                            saltBase64 = current.backupEncryptionSaltBase64,
                            kdfIterations = current.backupEncryptionKdfIterations,
                            wrappedRecoveryKeyBase64 = current.backupEncryptionRecoveryWrappedKeyBase64,
                            keyCheckBase64 = current.backupEncryptionKeyCheckBase64,
                        )
                    } else {
                        BackupCipher.unlockWithPassphrase(
                            passphrase = secret,
                            saltBase64 = current.backupEncryptionSaltBase64,
                            kdfIterations = current.backupEncryptionKdfIterations,
                            wrappedKeyBase64 = current.backupEncryptionWrappedKeyBase64,
                            keyCheckBase64 = current.backupEncryptionKeyCheckBase64,
                        )
                    }
                }
                settingsRepo.updateSettings(
                    current.copy(
                        backupEncryptionEnabled = true,
                        backupEncryptionMasterKeyCachedBase64 = masterKey,
                    ),
                )
            }
            _encryptionBusy.value = false
            if (result.isSuccess) {
                _draftSettings.value = settingsRepo.currentSettings()
                _savedConfirmation.value = "Clé de chiffrement déverrouillée."
            } else {
                _encryptionError.value = result.exceptionOrNull()?.message
                    ?: "Échec du déverrouillage."
            }
        }
    }

    fun changeBackupPassphrase(
        newPassphrase: String,
        confirmPassphrase: String,
    ) {
        if (_encryptionBusy.value) return
        val current = settingsRepo.currentSettings()
        if (current.backupEncryptionMasterKeyCachedBase64.isBlank()) {
            _encryptionError.value = "Déverrouillez d'abord la clé de chiffrement."
            return
        }
        if (newPassphrase.length < BackupCipher.MIN_PASSPHRASE_LENGTH) {
            _encryptionError.value = "La phrase secrète doit contenir au moins ${BackupCipher.MIN_PASSPHRASE_LENGTH} caractères."
            return
        }
        if (newPassphrase != confirmPassphrase) {
            _encryptionError.value = "Les deux phrases secrètes ne correspondent pas."
            return
        }
        viewModelScope.launch {
            _encryptionBusy.value = true
            _encryptionError.value = null
            val result = runCatching {
                val setup = withContext(Dispatchers.Default) {
                    BackupCipher.rewrapWithNewPassphrase(
                        masterKeyBase64 = current.backupEncryptionMasterKeyCachedBase64,
                        newPassphrase = newPassphrase,
                    )
                }
                settingsRepo.updateSettings(
                    current.copy(
                        backupEncryptionEnabled = true,
                        backupEncryptionSaltBase64 = setup.saltBase64,
                        backupEncryptionKdfIterations = setup.kdfIterations,
                        backupEncryptionWrappedKeyBase64 = setup.wrappedByPassphraseBase64,
                        backupEncryptionRecoveryWrappedKeyBase64 = setup.wrappedByRecoveryBase64,
                        backupEncryptionKeyCheckBase64 = setup.keyCheckBase64,
                        backupEncryptionMasterKeyCachedBase64 = setup.masterKeyBase64,
                    ),
                )
                setup.recoveryKey
            }
            _encryptionBusy.value = false
            if (result.isSuccess) {
                _draftSettings.value = settingsRepo.currentSettings()
                _pendingOneTimeRecoveryKey.value = result.getOrThrow()
                _savedConfirmation.value = "Phrase secrète mise à jour. Nouvelle clé de récupération générée."
            } else {
                _encryptionError.value = result.exceptionOrNull()?.message
                    ?: "Impossible de modifier la phrase secrète."
            }
        }
    }

    fun disableBackupEncryption() {
        val current = settingsRepo.currentSettings()
        val updated = current.copy(backupEncryptionEnabled = false)
        settingsRepo.updateSettings(updated)
        _draftSettings.value = settingsRepo.currentSettings()
        _encryptionError.value = null
        _savedConfirmation.value = "Chiffrement désactivé pour les prochaines sauvegardes."
    }

    fun acknowledgeOneTimeRecoveryKey() {
        _pendingOneTimeRecoveryKey.value = null
    }

    fun prepareImportFromUri(uri: Uri) {
        if (_isImportingJson.value) return
        viewModelScope.launch {
            _isImportingJson.value = true
            val app = getApplication<CloudedApplication>()
            val readResult = JsonExportManager.readJsonFromUri(app, uri)
            if (readResult.isFailure) {
                _isImportingJson.value = false
                _savedConfirmation.value = readResult.exceptionOrNull()?.message
                    ?: "Impossible de lire ce fichier."
                return@launch
            }
            val parseResult = JsonExportManager.parseExportJson(readResult.getOrThrow())
            _isImportingJson.value = false
            if (parseResult.isFailure) {
                _savedConfirmation.value = parseResult.exceptionOrNull()?.message
                    ?: "Fichier JSON invalide."
                return@launch
            }
            _pendingImportPreview.value = parseResult.getOrThrow()
        }
    }

    fun cancelPendingImport() {
        if (_isImportingJson.value) return
        _pendingImportPreview.value = null
    }

    fun confirmPendingImport() {
        val export = _pendingImportPreview.value ?: return
        if (_isImportingJson.value) return
        viewModelScope.launch {
            _isImportingJson.value = true
            val result = backupRepo.restoreFromJsonExport(export)
            _isImportingJson.value = false
            _pendingImportPreview.value = null
            if (result.isSuccess) {
                val refreshed = settingsRepo.currentSettings()
                _draftSettings.value = refreshed
                _savedVaultUser.value = refreshed.vaultUser
                _savedConfirmation.value = result.getOrThrow()
            } else {
                _savedConfirmation.value = result.exceptionOrNull()?.message
                    ?: "Échec de l'import JSON."
            }
        }
    }
}
