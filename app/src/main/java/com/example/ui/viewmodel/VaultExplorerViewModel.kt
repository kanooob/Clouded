package com.example.ui.viewmodel

import android.app.Application
import android.content.Intent
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.CloudedApplication
import com.example.data.RemoteAppGroup
import com.example.data.local.TransferStatus
import com.example.data.prefs.StorageMode
import com.example.data.prefs.VaultSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

sealed interface ExplorerUiState {
    data object Unconfigured : ExplorerUiState
    data object Loading : ExplorerUiState
    data class Success(
        val groups: List<RemoteAppGroup>,
        val vaultUser: String,
    ) : ExplorerUiState
    data class Error(val message: String) : ExplorerUiState
}

class VaultExplorerViewModel(application: Application) : AndroidViewModel(application) {

    private val container = (application as CloudedApplication).container
    private val backupRepo = container.backupRepository
    private val settingsRepo = container.settingsRepository

    private val _uiState = MutableStateFlow<ExplorerUiState>(ExplorerUiState.Loading)
    val uiState: StateFlow<ExplorerUiState> = _uiState.asStateFlow()

    private val _actionMessage = MutableStateFlow<String?>(null)
    val actionMessage: StateFlow<String?> = _actionMessage.asStateFlow()

    private val _isBusy = MutableStateFlow(false)
    val isBusy: StateFlow<Boolean> = _isBusy.asStateFlow()

    private val _shareIntent = MutableStateFlow<Intent?>(null)
    val shareIntent: StateFlow<Intent?> = _shareIntent.asStateFlow()

    val settings: StateFlow<VaultSettings> = settingsRepo.settings

    init {
        viewModelScope.launch {
            settingsRepo.settings
                .map {
                    listOf(
                        it.storageMode.name,
                        it.backupFolder,
                        it.localTreeUri,
                        it.vaultUser,
                        it.webDavUrl,
                        it.nextcloudUrl,
                        it.nextcloudUsername,
                        it.owncloudUrl,
                        it.owncloudUsername,
                        it.smbHost,
                        it.smbPort.toString(),
                        it.smbShare,
                        it.nfsHost,
                        it.nfsExport,
                        it.s3Endpoint,
                        it.s3Bucket,
                        it.s3Region,
                        it.s3Prefix,
                    )
                }
                .distinctUntilChanged()
                .collect {
                    refresh()
                }
        }
    }

    fun refresh() {
        val currentSettings = settingsRepo.currentSettings()
        if (!currentSettings.isStorageConfigured) {
            _uiState.value = ExplorerUiState.Unconfigured
            return
        }
        viewModelScope.launch {
            _uiState.value = ExplorerUiState.Loading
            val result = backupRepo.listVaultApps()
            _uiState.value = if (result.isSuccess) {
                ExplorerUiState.Success(
                    groups = result.getOrThrow(),
                    vaultUser = currentSettings.vaultUser,
                )
            } else {
                val fallback = when (currentSettings.storageMode) {
                    StorageMode.LOCAL -> "Impossible de lire le stockage interne."
                    StorageMode.SAF_FOLDER -> "Impossible de lire le dossier externe choisi."
                    StorageMode.NEXTCLOUD -> "Impossible de joindre le serveur Nextcloud."
                    StorageMode.OWNCLOUD -> "Impossible de joindre le serveur ownCloud."
                    StorageMode.WEBDAV -> "Impossible de joindre le serveur WebDAV."
                    StorageMode.SMB -> "Impossible de joindre le partage SMB."
                    StorageMode.NFS -> "Impossible de joindre l'export NFS."
                    StorageMode.S3_COMPATIBLE -> "Impossible de joindre le bucket S3."
                }
                ExplorerUiState.Error(
                    result.exceptionOrNull()?.message ?: fallback,
                )
            }
        }
    }

    fun deleteRemoteBackup(packageId: String, systemName: String, fileName: String) {
        viewModelScope.launch {
            _isBusy.value = true
            val result = backupRepo.deleteRemoteBackup(packageId, systemName, fileName)
            _isBusy.value = false
            if (result.isSuccess) {
                _actionMessage.value = "Sauvegarde supprimée : $fileName"
                refresh()
            } else {
                _actionMessage.value = result.exceptionOrNull()?.message ?: "Échec de suppression."
            }
        }
    }

    fun exportRemoteBackupToUri(
        packageId: String,
        systemName: String,
        fileName: String,
        destinationUri: Uri,
    ) {
        viewModelScope.launch {
            _isBusy.value = true
            val app = getApplication<CloudedApplication>()
            val result = withContext(Dispatchers.IO) {
                val stream = app.contentResolver.openOutputStream(destinationUri)
                    ?: return@withContext Result.failure<Long>(IllegalStateException("Impossible d'écrire le fichier local."))
                stream.use { output ->
                    backupRepo.exportRemoteBackup(packageId, systemName, fileName, output)
                }
            }
            _isBusy.value = false
            _actionMessage.value = if (result.isSuccess) {
                "Sauvegarde exportée localement ($fileName)."
            } else {
                result.exceptionOrNull()?.message ?: "Échec de l'export local."
            }
        }
    }

    fun sendRemoteBackup(packageId: String, systemName: String, fileName: String) {
        viewModelScope.launch {
            _isBusy.value = true
            val result = backupRepo.prepareBackupShareIntent(
                packageId = packageId,
                systemName = systemName,
                fileName = fileName,
            )
            _isBusy.value = false
            if (result.isSuccess) {
                _shareIntent.value = result.getOrThrow()
            } else {
                _actionMessage.value = result.exceptionOrNull()?.message
                    ?: "Impossible de préparer la sauvegarde pour l'envoi."
            }
        }
    }

    fun uploadManualBackup(uri: Uri) {
        viewModelScope.launch {
            _isBusy.value = true
            val app = getApplication<CloudedApplication>()
            val result = backupRepo.stageAndEnqueueDeposit(
                sourceUri = uri,
                callingPackage = app.packageName,
                extraAppName = "clouded_manual",
                extraExtension = null,
                extraSystem = "android",
                verifyCallerOwnership = false,
            )
            _isBusy.value = false
            if (result.isSuccess) {
                val rec = result.getOrThrow()
                _actionMessage.value = when (rec.status) {
                    TransferStatus.SYNCED -> {
                        refresh()
                        "Sauvegarde envoyée : ${rec.fileName}"
                    }
                    TransferStatus.ERROR -> rec.errorMessage ?: "Échec de l'envoi."
                    else -> "Fichier mis en file : ${rec.fileName}"
                }
            } else {
                _actionMessage.value = result.exceptionOrNull()?.message
                    ?: "Impossible d'envoyer le fichier."
            }
        }
    }

    fun clearShareIntent() {
        _shareIntent.value = null
    }

    fun clearActionMessage() {
        _actionMessage.value = null
    }
}
