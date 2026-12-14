package com.example.ui.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.CloudedApplication
import com.example.data.local.AppApprovalStatus
import com.example.data.local.AppPolicyEntity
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
            val result = webDavClient.testConnection(settingsRepo.currentSettings())
            _connectionTest.value = if (result.isSuccess) {
                ConnectionTestState.Success(result.getOrThrow())
            } else {
                ConnectionTestState.Error(
                    result.exceptionOrNull()?.message ?: "Connexion WebDAV impossible.",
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

    fun clearSavedConfirmation() {
        _savedConfirmation.value = null
    }
}
