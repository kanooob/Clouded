package com.example.ui.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.CloudedApplication
import com.example.data.local.AppApprovalStatus
import com.example.data.local.AppPolicyEntity
import com.example.data.prefs.StorageMode
import com.example.data.prefs.VaultSettings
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

    fun updateVaultUser(value: String) {
        _draftSettings.value = _draftSettings.value.copy(vaultUser = value)
    }

    fun updateStorageMode(mode: StorageMode) {
        val updated = _draftSettings.value.copy(storageMode = mode)
        _draftSettings.value = updated
        settingsRepo.updateSettings(updated)
        _connectionTest.value = ConnectionTestState.Idle
        _savedConfirmation.value = if (mode == StorageMode.LOCAL) {
            "Stockage local sur le téléphone activé."
        } else {
            "Stockage distant WebDAV activé."
        }
    }

    fun updateLocalTreeUri(uriString: String) {
        val updated = _draftSettings.value.copy(
            storageMode = StorageMode.LOCAL,
            localTreeUri = uriString,
        )
        _draftSettings.value = updated
        settingsRepo.updateSettings(updated)
        _connectionTest.value = ConnectionTestState.Idle
        _savedConfirmation.value = if (uriString.isBlank()) {
            "Retour au stockage interne privé de Clouded."
        } else {
            "Dossier du téléphone configuré."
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

    fun saveSettings() {
        settingsRepo.updateSettings(_draftSettings.value)
        _draftSettings.value = settingsRepo.currentSettings()
        _savedConfirmation.value = "Configuration chiffrée enregistrée."
    }

    fun testConnection() {
        val current = _draftSettings.value
        settingsRepo.updateSettings(current)
        _draftSettings.value = settingsRepo.currentSettings()

        viewModelScope.launch {
            _connectionTest.value = ConnectionTestState.Testing
            val saved = settingsRepo.currentSettings()
            val result = if (saved.storageMode == StorageMode.LOCAL) {
                localVaultStorage.verifyStorage(saved)
            } else {
                webDavClient.testConnection(saved)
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

    fun clearSavedConfirmation() {
        _savedConfirmation.value = null
    }
}
