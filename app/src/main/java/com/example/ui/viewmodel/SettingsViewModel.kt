package com.example.ui.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.CloudedApplication
import com.example.data.local.AppApprovalStatus
import com.example.data.local.AppPolicyEntity
import com.example.data.local.BackupRecord
import com.example.data.prefs.StorageMode
import com.example.data.prefs.VaultSettings
import com.example.domain.BackupPathSpec
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

sealed interface ConnectionTestState {
    data object Idle : ConnectionTestState
    data object Testing : ConnectionTestState
    data class Success(val message: String) : ConnectionTestState
    data class Error(val message: String) : ConnectionTestState
}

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

    private val _connectionTest = MutableStateFlow<ConnectionTestState>(ConnectionTestState.Idle)
    val connectionTest: StateFlow<ConnectionTestState> = _connectionTest.asStateFlow()

    private val _savedConfirmation = MutableStateFlow<String?>(null)
    val savedConfirmation: StateFlow<String?> = _savedConfirmation.asStateFlow()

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

    fun updateVaultUser(value: String) {
        _draftSettings.value = _draftSettings.value.copy(vaultUser = value)
    }

    fun updateBackupFolder(value: String) {
        _draftSettings.value = _draftSettings.value.copy(backupFolder = value)
        _connectionTest.value = ConnectionTestState.Idle
    }

    fun applyBackupFolder(value: String) {
        val sanitized = BackupPathSpec.sanitizeBackupFolder(value)
        val updated = _draftSettings.value.copy(backupFolder = sanitized)
        _draftSettings.value = updated
        settingsRepo.updateSettings(updated)
        _savedConfirmation.value = "Dossier de sauvegarde : $sanitized/"
    }

    fun updateStorageMode(mode: StorageMode) {
        val updated = _draftSettings.value.copy(storageMode = mode)
        _draftSettings.value = updated
        settingsRepo.updateSettings(updated)
        _connectionTest.value = ConnectionTestState.Idle
        _savedConfirmation.value = "Mode activé : ${mode.displayName}."
    }

    fun updateLocalTreeUri(uriString: String) {
        val targetMode = if (uriString.isBlank()) StorageMode.LOCAL else StorageMode.SAF_FOLDER
        val updated = _draftSettings.value.copy(
            storageMode = targetMode,
            localTreeUri = uriString,
        )
        _draftSettings.value = updated
        settingsRepo.updateSettings(updated)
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

    fun updateS3Prefix(value: String) {
        _draftSettings.value = _draftSettings.value.copy(s3Prefix = value)
        _connectionTest.value = ConnectionTestState.Idle
    }

    fun updateS3ForcePathStyle(enabled: Boolean) {
        _draftSettings.value = _draftSettings.value.copy(s3ForcePathStyle = enabled)
        _connectionTest.value = ConnectionTestState.Idle
    }

    fun updateAutoApprove(enabled: Boolean) {
        val updated = _draftSettings.value.copy(autoApproveNewApps = enabled)
        _draftSettings.value = updated
        settingsRepo.updateSettings(updated)
    }

    fun updateWifiOnly(wifiOnly: Boolean) {
        val updated = _draftSettings.value.copy(wifiOnly = wifiOnly)
        _draftSettings.value = updated
        settingsRepo.updateSettings(updated)
    }

    fun updateDefaultScheduleFrequency(frequency: com.example.data.local.BackupScheduleFrequency) {
        val updated = _draftSettings.value.copy(defaultScheduleFrequency = frequency)
        _draftSettings.value = updated
        settingsRepo.updateSettings(updated)
        _savedConfirmation.value = "Fréquence par défaut : ${frequency.label}."
    }

    fun updateMaxBackupsPerApp(count: Int) {
        val clamped = count.coerceIn(0, 1000)
        val updated = _draftSettings.value.copy(maxBackupsPerApp = clamped)
        _draftSettings.value = updated
        settingsRepo.updateSettings(updated)
        _savedConfirmation.value = if (clamped == 0) {
            "Conservation illimitée des sauvegardes."
        } else {
            "Conservation limitée à $clamped sauvegardes par application."
        }
    }

    fun reopenOnboarding() {
        val updated = _draftSettings.value.copy(onboardingCompleted = false)
        _draftSettings.value = updated
        settingsRepo.updateSettings(updated)
    }

    fun saveSettings() {
        settingsRepo.updateSettings(_draftSettings.value)
        _draftSettings.value = settingsRepo.currentSettings()
        _savedConfirmation.value = "Configuration chiffrée enregistrée."
    }

    suspend fun listRemoteSubdirectories(path: String): Result<List<String>> {
        settingsRepo.updateSettings(_draftSettings.value)
        val saved = settingsRepo.currentSettings()
        return backupRepo.listRemoteSubdirectories(saved, path)
    }

    suspend fun createRemoteDirectory(path: String): Result<Unit> {
        settingsRepo.updateSettings(_draftSettings.value)
        val saved = settingsRepo.currentSettings()
        return backupRepo.createRemoteDirectory(saved, path)
    }

    fun testConnection() {
        val current = _draftSettings.value
        settingsRepo.updateSettings(current)
        _draftSettings.value = settingsRepo.currentSettings()

        viewModelScope.launch {
            _connectionTest.value = ConnectionTestState.Testing
            val saved = settingsRepo.currentSettings()
            val result = when (saved.storageMode) {
                StorageMode.LOCAL, StorageMode.SAF_FOLDER -> localVaultStorage.verifyStorage(saved)
                StorageMode.WEBDAV, StorageMode.NEXTCLOUD, StorageMode.OWNCLOUD ->
                    webDavClient.testConnection(saved)
                StorageMode.SMB -> smbStorageClient.testConnection(saved)
                StorageMode.NFS -> nfsStorageClient.testConnection(saved)
                StorageMode.S3_COMPATIBLE -> s3StorageClient.testConnection(saved)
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
}
