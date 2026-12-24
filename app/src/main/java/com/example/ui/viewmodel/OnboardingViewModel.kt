package com.example.ui.viewmodel

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.CloudedApplication
import com.example.data.export.CloudedJsonExport
import com.example.data.export.JsonExportManager
import com.example.data.local.BackupScheduleFrequency
import com.example.data.prefs.StorageMode
import com.example.data.prefs.VaultSettings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class OnboardingUiState(
    val step: Int = 0, // 0 = Pseudo / Restore, 1 = Storage, 2 = Frequency & Retention
    val draft: VaultSettings = VaultSettings(),
    val connectionTest: ConnectionTestState = ConnectionTestState.Idle,
    val isRestoring: Boolean = false,
    val pendingImportPreview: CloudedJsonExport? = null,
    val errorMessage: String? = null,
    val completedMessage: String? = null,
)

class OnboardingViewModel(application: Application) : AndroidViewModel(application) {

    private val container = (application as CloudedApplication).container
    private val settingsRepo = container.settingsRepository
    private val backupRepo = container.backupRepository
    private val localVaultStorage = container.localVaultStorage
    private val webDavClient = container.webDavClient
    private val smbStorageClient = container.smbStorageClient
    private val nfsStorageClient = container.nfsStorageClient
    private val s3StorageClient = container.s3StorageClient

    private val _uiState = MutableStateFlow(
        OnboardingUiState(
            draft = settingsRepo.currentSettings().let { current ->
                if (current.vaultUser == "default") current.copy(vaultUser = "") else current
            },
        ),
    )
    val uiState: StateFlow<OnboardingUiState> = _uiState.asStateFlow()

    fun updatePseudo(value: String) {
        _uiState.value = _uiState.value.copy(
            draft = _uiState.value.draft.copy(vaultUser = value),
            errorMessage = null,
        )
    }

    fun updateBackupFolder(value: String) {
        _uiState.value = _uiState.value.copy(
            draft = _uiState.value.draft.copy(backupFolder = value),
            connectionTest = ConnectionTestState.Idle,
        )
    }

    fun updateStorageMode(mode: StorageMode) {
        _uiState.value = _uiState.value.copy(
            draft = _uiState.value.draft.copy(storageMode = mode),
            connectionTest = ConnectionTestState.Idle,
            errorMessage = null,
        )
    }

    fun updateLocalTreeUri(uriString: String) {
        val targetMode = if (uriString.isBlank()) StorageMode.LOCAL else StorageMode.SAF_FOLDER
        _uiState.value = _uiState.value.copy(
            draft = _uiState.value.draft.copy(
                storageMode = targetMode,
                localTreeUri = uriString,
            ),
            connectionTest = ConnectionTestState.Idle,
            errorMessage = null,
        )
    }

    fun updateWebDavUrl(value: String) {
        _uiState.value = _uiState.value.copy(
            draft = _uiState.value.draft.copy(webDavUrl = value),
            connectionTest = ConnectionTestState.Idle,
            errorMessage = null,
        )
    }

    fun updateUsername(value: String) {
        _uiState.value = _uiState.value.copy(
            draft = _uiState.value.draft.copy(username = value),
            connectionTest = ConnectionTestState.Idle,
        )
    }

    fun updatePassword(value: String) {
        _uiState.value = _uiState.value.copy(
            draft = _uiState.value.draft.copy(password = value),
            connectionTest = ConnectionTestState.Idle,
        )
    }

    fun updateNextcloudUrl(value: String) {
        _uiState.value = _uiState.value.copy(
            draft = _uiState.value.draft.copy(nextcloudUrl = value),
            connectionTest = ConnectionTestState.Idle,
            errorMessage = null,
        )
    }

    fun updateNextcloudUsername(value: String) {
        _uiState.value = _uiState.value.copy(
            draft = _uiState.value.draft.copy(nextcloudUsername = value),
            connectionTest = ConnectionTestState.Idle,
        )
    }

    fun updateNextcloudPassword(value: String) {
        _uiState.value = _uiState.value.copy(
            draft = _uiState.value.draft.copy(nextcloudPassword = value),
            connectionTest = ConnectionTestState.Idle,
        )
    }

    fun updateOwncloudUrl(value: String) {
        _uiState.value = _uiState.value.copy(
            draft = _uiState.value.draft.copy(owncloudUrl = value),
            connectionTest = ConnectionTestState.Idle,
            errorMessage = null,
        )
    }

    fun updateOwncloudUsername(value: String) {
        _uiState.value = _uiState.value.copy(
            draft = _uiState.value.draft.copy(owncloudUsername = value),
            connectionTest = ConnectionTestState.Idle,
        )
    }

    fun updateOwncloudPassword(value: String) {
        _uiState.value = _uiState.value.copy(
            draft = _uiState.value.draft.copy(owncloudPassword = value),
            connectionTest = ConnectionTestState.Idle,
        )
    }

    fun updateSmbHost(value: String) {
        _uiState.value = _uiState.value.copy(
            draft = _uiState.value.draft.copy(smbHost = value),
            connectionTest = ConnectionTestState.Idle,
            errorMessage = null,
        )
    }

    fun updateSmbPort(value: String) {
        val port = value.filter { it.isDigit() }.toIntOrNull() ?: 445
        _uiState.value = _uiState.value.copy(
            draft = _uiState.value.draft.copy(smbPort = port),
            connectionTest = ConnectionTestState.Idle,
        )
    }

    fun updateSmbShare(value: String) {
        _uiState.value = _uiState.value.copy(
            draft = _uiState.value.draft.copy(smbShare = value),
            connectionTest = ConnectionTestState.Idle,
        )
    }

    fun updateSmbDomain(value: String) {
        _uiState.value = _uiState.value.copy(
            draft = _uiState.value.draft.copy(smbDomain = value),
            connectionTest = ConnectionTestState.Idle,
        )
    }

    fun updateSmbUsername(value: String) {
        _uiState.value = _uiState.value.copy(
            draft = _uiState.value.draft.copy(smbUsername = value),
            connectionTest = ConnectionTestState.Idle,
        )
    }

    fun updateSmbPassword(value: String) {
        _uiState.value = _uiState.value.copy(
            draft = _uiState.value.draft.copy(smbPassword = value),
            connectionTest = ConnectionTestState.Idle,
        )
    }

    fun updateNfsHost(value: String) {
        _uiState.value = _uiState.value.copy(
            draft = _uiState.value.draft.copy(nfsHost = value),
            connectionTest = ConnectionTestState.Idle,
            errorMessage = null,
        )
    }

    fun updateNfsExport(value: String) {
        _uiState.value = _uiState.value.copy(
            draft = _uiState.value.draft.copy(nfsExport = value),
            connectionTest = ConnectionTestState.Idle,
        )
    }

    fun updateNfsUid(value: String) {
        val uid = value.filter { it.isDigit() }.toIntOrNull() ?: 0
        _uiState.value = _uiState.value.copy(
            draft = _uiState.value.draft.copy(nfsUid = uid),
            connectionTest = ConnectionTestState.Idle,
        )
    }

    fun updateNfsGid(value: String) {
        val gid = value.filter { it.isDigit() }.toIntOrNull() ?: 0
        _uiState.value = _uiState.value.copy(
            draft = _uiState.value.draft.copy(nfsGid = gid),
            connectionTest = ConnectionTestState.Idle,
        )
    }

    fun updateS3Endpoint(value: String) {
        _uiState.value = _uiState.value.copy(
            draft = _uiState.value.draft.copy(s3Endpoint = value),
            connectionTest = ConnectionTestState.Idle,
            errorMessage = null,
        )
    }

    fun updateS3Bucket(value: String) {
        _uiState.value = _uiState.value.copy(
            draft = _uiState.value.draft.copy(s3Bucket = value),
            connectionTest = ConnectionTestState.Idle,
        )
    }

    fun updateS3Region(value: String) {
        _uiState.value = _uiState.value.copy(
            draft = _uiState.value.draft.copy(s3Region = value),
            connectionTest = ConnectionTestState.Idle,
        )
    }

    fun updateS3AccessKey(value: String) {
        _uiState.value = _uiState.value.copy(
            draft = _uiState.value.draft.copy(s3AccessKey = value),
            connectionTest = ConnectionTestState.Idle,
        )
    }

    fun updateS3SecretKey(value: String) {
        _uiState.value = _uiState.value.copy(
            draft = _uiState.value.draft.copy(s3SecretKey = value),
            connectionTest = ConnectionTestState.Idle,
        )
    }

    fun updateS3SessionToken(value: String) {
        _uiState.value = _uiState.value.copy(
            draft = _uiState.value.draft.copy(s3SessionToken = value),
            connectionTest = ConnectionTestState.Idle,
        )
    }

    fun updateS3Prefix(value: String) {
        _uiState.value = _uiState.value.copy(
            draft = _uiState.value.draft.copy(s3Prefix = value),
            connectionTest = ConnectionTestState.Idle,
        )
    }

    fun updateS3ForcePathStyle(enabled: Boolean) {
        _uiState.value = _uiState.value.copy(
            draft = _uiState.value.draft.copy(s3ForcePathStyle = enabled),
            connectionTest = ConnectionTestState.Idle,
        )
    }

    fun updateWifiOnly(wifiOnly: Boolean) {
        _uiState.value = _uiState.value.copy(
            draft = _uiState.value.draft.copy(wifiOnly = wifiOnly),
        )
    }

    fun updateAllowInsecureLocalHttp(allow: Boolean) {
        _uiState.value = _uiState.value.copy(
            draft = _uiState.value.draft.copy(allowInsecureLocalHttp = allow),
            connectionTest = ConnectionTestState.Idle,
            errorMessage = null,
        )
    }

    fun updateDefaultFrequency(frequency: BackupScheduleFrequency) {
        _uiState.value = _uiState.value.copy(
            draft = _uiState.value.draft.copy(defaultScheduleFrequency = frequency),
        )
    }

    fun updateMaxBackupsPerApp(count: Int) {
        _uiState.value = _uiState.value.copy(
            draft = _uiState.value.draft.copy(maxBackupsPerApp = count.coerceIn(0, 1000)),
        )
    }

    fun getLocalDisplayLocation(settings: VaultSettings): String =
        localVaultStorage.getDisplayLocation(settings)

    suspend fun listRemoteSubdirectories(path: String): Result<List<String>> =
        backupRepo.listRemoteSubdirectories(_uiState.value.draft, path)

    suspend fun createRemoteDirectory(path: String): Result<Unit> =
        backupRepo.createRemoteDirectory(_uiState.value.draft, path)

    fun nextStep() {
        val current = _uiState.value
        if (current.step == 0) {
            if (current.draft.vaultUser.trim().isBlank()) {
                _uiState.value = current.copy(errorMessage = "Choisissez un pseudo pour identifier votre coffre.")
                return
            }
        }
        if (current.step == 1) {
            val mode = current.draft.storageMode
            if (!current.draft.isModeConfigured(mode)) {
                val hint = when (mode) {
                    StorageMode.SAF_FOLDER -> "Choisissez un dossier externe ou sélectionnez Stockage interne."
                    StorageMode.NEXTCLOUD -> "Renseignez l'URL Nextcloud, l'utilisateur et le mot de passe d'application."
                    StorageMode.OWNCLOUD -> "Renseignez l'URL ownCloud, l'utilisateur et le mot de passe."
                    StorageMode.WEBDAV -> "Renseignez l'URL complète du serveur WebDAV (https://...)."
                    StorageMode.SMB -> "Renseignez l'hôte SMB et le nom du partage."
                    StorageMode.NFS -> "Renseignez l'hôte NFS et le chemin d'export (ex: /volume1/backups)."
                    StorageMode.S3_COMPATIBLE -> "Renseignez l'endpoint, le bucket et vos clés S3."
                    StorageMode.LOCAL -> ""
                }
                _uiState.value = current.copy(errorMessage = hint)
                return
            }
        }
        if (current.step < 2) {
            _uiState.value = current.copy(
                step = current.step + 1,
                errorMessage = null,
            )
        }
    }

    fun previousStep() {
        val current = _uiState.value
        if (current.step > 0) {
            _uiState.value = current.copy(
                step = current.step - 1,
                errorMessage = null,
            )
        }
    }

    fun testConnection() {
        val snapshot = _uiState.value.draft
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(
                connectionTest = ConnectionTestState.Testing,
                errorMessage = null,
            )
            val result = when (snapshot.storageMode) {
                StorageMode.LOCAL, StorageMode.SAF_FOLDER -> localVaultStorage.verifyStorage(snapshot)
                StorageMode.WEBDAV, StorageMode.NEXTCLOUD, StorageMode.OWNCLOUD ->
                    webDavClient.testConnection(snapshot)
                StorageMode.SMB -> smbStorageClient.testConnection(snapshot)
                StorageMode.NFS -> nfsStorageClient.testConnection(snapshot)
                StorageMode.S3_COMPATIBLE -> s3StorageClient.testConnection(snapshot)
            }
            _uiState.value = _uiState.value.copy(
                connectionTest = if (result.isSuccess) {
                    ConnectionTestState.Success(result.getOrThrow())
                } else {
                    ConnectionTestState.Error(
                        result.exceptionOrNull()?.message ?: "Connexion impossible.",
                    )
                },
            )
        }
    }

    fun prepareImportFromBackupUri(uri: Uri) {
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isRestoring = true, errorMessage = null)
            val app = getApplication<CloudedApplication>()
            val readResult = JsonExportManager.readJsonFromUri(app, uri)
            if (readResult.isFailure) {
                _uiState.value = _uiState.value.copy(
                    isRestoring = false,
                    errorMessage = readResult.exceptionOrNull()?.message ?: "Impossible de lire ce fichier.",
                )
                return@launch
            }
            val parseResult = JsonExportManager.parseExportJson(readResult.getOrThrow())
            if (parseResult.isFailure) {
                _uiState.value = _uiState.value.copy(
                    isRestoring = false,
                    errorMessage = parseResult.exceptionOrNull()?.message ?: "Sauvegarde JSON invalide.",
                )
                return@launch
            }
            _uiState.value = _uiState.value.copy(
                isRestoring = false,
                pendingImportPreview = parseResult.getOrThrow(),
            )
        }
    }

    fun cancelPendingImport() {
        if (_uiState.value.isRestoring) return
        _uiState.value = _uiState.value.copy(pendingImportPreview = null)
    }

    fun confirmPendingImport(onRestored: () -> Unit) {
        val export = _uiState.value.pendingImportPreview ?: return
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isRestoring = true, errorMessage = null)
            val restoreResult = backupRepo.restoreFromJsonExport(export)
            if (restoreResult.isSuccess) {
                _uiState.value = _uiState.value.copy(
                    isRestoring = false,
                    pendingImportPreview = null,
                    completedMessage = restoreResult.getOrThrow(),
                )
                onRestored()
            } else {
                _uiState.value = _uiState.value.copy(
                    isRestoring = false,
                    pendingImportPreview = null,
                    errorMessage = restoreResult.exceptionOrNull()?.message ?: "Échec de la restauration.",
                )
            }
        }
    }

    fun finishOnboarding(onCompleted: () -> Unit) {
        val finalSettings = _uiState.value.draft.copy(onboardingCompleted = true)
        settingsRepo.updateSettings(finalSettings)
        onCompleted()
    }
}
