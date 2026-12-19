package com.example.ui.viewmodel

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.CloudedApplication
import com.example.data.local.BackupRecord
import com.example.data.local.TransferDirection
import com.example.data.local.TransferStatus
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
    ERRORS("Erreurs"),
}

data class TransfersUiState(
    val records: List<BackupRecord> = emptyList(),
    val selectedFilter: TransferFilter = TransferFilter.ALL,
    val settings: VaultSettings = VaultSettings(),
    val syncedCount: Int = 0,
    val pendingOrActiveCount: Int = 0,
    val errorCount: Int = 0,
    val feedbackMessage: String? = null,
)

class TransfersViewModel(application: Application) : AndroidViewModel(application) {

    private val container = (application as CloudedApplication).container
    private val backupRepo = container.backupRepository
    private val settingsRepo = container.settingsRepository

    private val selectedFilter = MutableStateFlow(TransferFilter.ALL)
    private val feedbackMessage = MutableStateFlow<String?>(null)

    val uiState: StateFlow<TransfersUiState> = combine(
        backupRepo.observeAllTransfers(),
        selectedFilter,
        settingsRepo.settings,
        feedbackMessage,
    ) { allRecords, filter, settings, feedback ->
        val filtered = when (filter) {
            TransferFilter.ALL -> allRecords
            TransferFilter.UPLOADS -> allRecords.filter { it.direction == TransferDirection.UPLOAD }
            TransferFilter.DOWNLOADS -> allRecords.filter { it.direction == TransferDirection.DOWNLOAD }
            TransferFilter.ERRORS -> allRecords.filter { it.status == TransferStatus.ERROR }
        }
        TransfersUiState(
            records = filtered,
            selectedFilter = filter,
            settings = settings,
            syncedCount = allRecords.count { it.status == TransferStatus.SYNCED },
            pendingOrActiveCount = allRecords.count {
                it.status == TransferStatus.PENDING || it.status == TransferStatus.IN_PROGRESS
            },
            errorCount = allRecords.count { it.status == TransferStatus.ERROR },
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

    fun retryTransfer(recordId: Long) {
        viewModelScope.launch {
            backupRepo.retryUpload(recordId)
            feedbackMessage.value = "Nouvelle tentative planifiée."
        }
    }

    fun deleteRecord(record: BackupRecord) {
        viewModelScope.launch {
            backupRepo.deleteTransferRecord(record)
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
                "Fichier mis en file : ${result.getOrThrow().fileName}"
            } else {
                result.exceptionOrNull()?.message ?: "Impossible de déposer le fichier."
            }
        }
    }

    fun clearFeedback() {
        feedbackMessage.value = null
    }
}
