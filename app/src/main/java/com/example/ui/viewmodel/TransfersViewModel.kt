package com.example.ui.viewmodel

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.CloudedApplication
import com.example.data.local.AppPolicyEntity
import com.example.data.local.BackupRecord
import com.example.data.local.TransferDirection
import com.example.data.local.TransferStatus
import com.example.data.prefs.StorageMode
import com.example.data.prefs.VaultSettings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

enum class TransferFilter(val label: String) {
    ALL("Tous"),
    UPLOADS("Dépôts"),
    DOWNLOADS("Récupérations"),
    PENDING("En file"),
    SYNCED("Synchronisés"),
    ERRORS("Erreurs"),
}

enum class TransferSort(val label: String) {
    RECENT("Plus récents"),
    LARGEST("Plus volumineux"),
    APP_NAME("Par app"),
}

data class TransfersUiState(
    val allRecords: List<BackupRecord> = emptyList(),
    val records: List<BackupRecord> = emptyList(),
    val policies: List<AppPolicyEntity> = emptyList(),
    val selectedFilter: TransferFilter = TransferFilter.ALL,
    val selectedSort: TransferSort = TransferSort.RECENT,
    val searchQuery: String = "",
    val settings: VaultSettings = VaultSettings(),
    val syncedCount: Int = 0,
    val pendingOrActiveCount: Int = 0,
    val errorCount: Int = 0,
    val uploadsCount: Int = 0,
    val downloadsCount: Int = 0,
    val totalBytesTransferred: Long = 0L,
    val feedbackMessage: String? = null,
) {
    val hasActiveFilterOrSearch: Boolean
        get() = selectedFilter != TransferFilter.ALL || searchQuery.isNotBlank()

    fun countFor(filter: TransferFilter): Int = when (filter) {
        TransferFilter.ALL -> allRecords.size
        TransferFilter.UPLOADS -> uploadsCount
        TransferFilter.DOWNLOADS -> downloadsCount
        TransferFilter.PENDING -> pendingOrActiveCount
        TransferFilter.SYNCED -> syncedCount
        TransferFilter.ERRORS -> errorCount
    }
}

class TransfersViewModel(application: Application) : AndroidViewModel(application) {

    private val container = (application as CloudedApplication).container
    private val backupRepo = container.backupRepository
    private val settingsRepo = container.settingsRepository

    private val selectedFilter = MutableStateFlow(TransferFilter.ALL)
    private val selectedSort = MutableStateFlow(TransferSort.RECENT)
    private val searchQuery = MutableStateFlow("")
    private val feedbackMessage = MutableStateFlow<String?>(null)

    private data class FilterParams(
        val filter: TransferFilter,
        val sort: TransferSort,
        val query: String,
    )

    private val filterParamsFlow = combine(selectedFilter, selectedSort, searchQuery) { f, s, q ->
        FilterParams(f, s, q)
    }

    val uiState: StateFlow<TransfersUiState> = combine(
        backupRepo.observeAllTransfers(),
        backupRepo.observeAppPolicies(),
        filterParamsFlow,
        settingsRepo.settings,
        feedbackMessage,
    ) { allRecords, policies, params, settings, feedback ->
        val byFilter = when (params.filter) {
            TransferFilter.ALL -> allRecords
            TransferFilter.UPLOADS -> allRecords.filter { it.direction == TransferDirection.UPLOAD }
            TransferFilter.DOWNLOADS -> allRecords.filter { it.direction == TransferDirection.DOWNLOAD }
            TransferFilter.PENDING -> allRecords.filter {
                it.status == TransferStatus.PENDING || it.status == TransferStatus.IN_PROGRESS
            }
            TransferFilter.SYNCED -> allRecords.filter { it.status == TransferStatus.SYNCED }
            TransferFilter.ERRORS -> allRecords.filter { it.status == TransferStatus.ERROR }
        }

        val trimmedQuery = params.query.trim().lowercase()
        val bySearch = if (trimmedQuery.isEmpty()) {
            byFilter
        } else {
            byFilter.filter { record ->
                record.appName.lowercase().contains(trimmedQuery) ||
                    record.callingPackage.lowercase().contains(trimmedQuery) ||
                    record.fileName.lowercase().contains(trimmedQuery) ||
                    record.remotePath.lowercase().contains(trimmedQuery)
            }
        }

        val sorted = when (params.sort) {
            TransferSort.RECENT -> bySearch.sortedWith(
                compareByDescending<BackupRecord> { it.timestampSeconds }.thenByDescending { it.id },
            )
            TransferSort.LARGEST -> bySearch.sortedByDescending { it.fileSizeBytes }
            TransferSort.APP_NAME -> bySearch.sortedWith(
                compareBy<BackupRecord> { it.appName.lowercase() }.thenByDescending { it.timestampSeconds },
            )
        }

        TransfersUiState(
            allRecords = allRecords,
            records = sorted,
            policies = policies,
            selectedFilter = params.filter,
            selectedSort = params.sort,
            searchQuery = params.query,
            settings = settings,
            syncedCount = allRecords.count { it.status == TransferStatus.SYNCED },
            pendingOrActiveCount = allRecords.count {
                it.status == TransferStatus.PENDING || it.status == TransferStatus.IN_PROGRESS
            },
            errorCount = allRecords.count { it.status == TransferStatus.ERROR },
            uploadsCount = allRecords.count { it.direction == TransferDirection.UPLOAD },
            downloadsCount = allRecords.count { it.direction == TransferDirection.DOWNLOAD },
            totalBytesTransferred = allRecords.sumOf { it.fileSizeBytes },
            feedbackMessage = feedback,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = TransfersUiState(),
    )

    fun setFilter(filter: TransferFilter) {
        selectedFilter.value = filter
    }

    fun cycleSort() {
        val entries = TransferSort.entries
        val nextIndex = (entries.indexOf(selectedSort.value) + 1) % entries.size
        selectedSort.value = entries[nextIndex]
    }

    fun setSearchQuery(query: String) {
        searchQuery.value = query
    }

    fun clearFiltersAndSearch() {
        selectedFilter.value = TransferFilter.ALL
        searchQuery.value = ""
    }

    fun retryTransfer(recordId: Long) {
        viewModelScope.launch {
            backupRepo.retryUpload(recordId)
            feedbackMessage.value = "Nouvelle tentative planifiée."
        }
    }

    fun retryAllErrors() {
        viewModelScope.launch {
            val count = backupRepo.retryAllFailedUploads()
            feedbackMessage.value = if (count > 0) {
                "$count transfert(s) en erreur relancé(s)."
            } else {
                "Aucun transfert à relancer."
            }
        }
    }

    fun clearSyncedHistory() {
        viewModelScope.launch {
            val count = backupRepo.clearSyncedRecords()
            feedbackMessage.value = if (count > 0) {
                "$count entrée(s) synchronisée(s) retirée(s) de l'historique."
            } else {
                "Aucune entrée synchronisée à nettoyer."
            }
        }
    }

    fun switchStorageMode(mode: StorageMode) {
        val current = settingsRepo.currentSettings()
        settingsRepo.updateSettings(current.copy(storageMode = mode))
        feedbackMessage.value = "Stockage actif : ${mode.displayName}."
    }

    fun deleteRecord(record: BackupRecord) {
        viewModelScope.launch {
            backupRepo.deleteTransferRecord(record)
            feedbackMessage.value = "Entrée retirée de l'historique."
        }
    }

    fun depositManualBackup(uri: Uri) {
        viewModelScope.launch {
            val app = getApplication<CloudedApplication>()
            val result = backupRepo.stageAndEnqueueDeposit(
                sourceUri = uri,
                callingPackage = app.packageName,
                extraAppName = "clouded_manual",
                extraExtension = null,
                extraSystem = "android",
                verifyCallerOwnership = false,
            )
            feedbackMessage.value = if (result.isSuccess) {
                val rec = result.getOrThrow()
                if (rec.status == TransferStatus.SYNCED) {
                    "Sauvegarde enregistrée : ${rec.fileName}"
                } else if (rec.status == TransferStatus.ERROR) {
                    rec.errorMessage ?: "Erreur lors du dépôt."
                } else {
                    "Fichier mis en file : ${rec.fileName}"
                }
            } else {
                result.exceptionOrNull()?.message ?: "Impossible de déposer le fichier."
            }
        }
    }

    fun showMessage(message: String) {
        feedbackMessage.value = message
    }

    fun clearFeedback() {
        feedbackMessage.value = null
    }
}
