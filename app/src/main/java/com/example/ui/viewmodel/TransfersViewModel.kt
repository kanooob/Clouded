package com.example.ui.viewmodel

import android.app.Application
import android.content.Intent
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.CloudedApplication
import com.example.data.local.AppApprovalStatus
import com.example.data.local.AppPolicyEntity
import com.example.data.local.BackupRecord
import com.example.data.local.TransferDirection
import com.example.data.local.TransferStatus
import com.example.data.prefs.StorageMode
import com.example.data.prefs.VaultSettings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

enum class TransferFilter(val label: String) {
    ALL("Tous"),
    SYNCED("Synchronisés"),
    ERRORS("Erreurs"),
    PENDING("En cours"),
    UPLOADS("Dépôts"),
    DOWNLOADS("Restau."),
}

enum class TransferSort(val label: String) {
    RECENT("Récents"),
    LARGEST("Taille"),
    APP_NAME("App"),
}

data class LinkedAppSummary(
    val packageName: String,
    val appName: String,
    val backupCount: Int,
    val syncedCount: Int,
    val errorCount: Int,
    val totalBytes: Long,
    val lastActivityMillis: Long,
    val lastSyncedAtMillis: Long = 0L,
    val policy: AppPolicyEntity?,
    val records: List<BackupRecord>,
) {
    val isAllowed: Boolean
        get() = policy?.status == AppApprovalStatus.ALLOWED

    val hasError: Boolean
        get() = errorCount > 0 || !policy?.securityAlertMessage.isNullOrBlank()

    fun daysSinceLastSuccess(nowMillis: Long = System.currentTimeMillis()): Long? {
        if (lastSyncedAtMillis <= 0L) return null
        val diff = (nowMillis - lastSyncedAtMillis).coerceAtLeast(0L)
        return diff / (24L * 60L * 60L * 1000L)
    }

    fun lastSyncedLabel(nowMillis: Long = System.currentTimeMillis()): String {
        val days = daysSinceLastSuccess(nowMillis) ?: return "Jamais sauvegardée"
        return when (days) {
            0L -> "Réussie aujourd'hui"
            1L -> "Réussie hier"
            else -> "Réussie il y a ${days}j"
        }
    }
}

data class TransfersUiState(
    val allRecords: List<BackupRecord> = emptyList(),
    val records: List<BackupRecord> = emptyList(),
    val linkedApps: List<LinkedAppSummary> = emptyList(),
    val policies: List<AppPolicyEntity> = emptyList(),
    val selectedFilter: TransferFilter = TransferFilter.ALL,
    val selectedSort: TransferSort = TransferSort.RECENT,
    val searchQuery: String = "",
    val settings: VaultSettings = VaultSettings(),
    val syncedAppsCount: Int = 0,
    val syncedCount: Int = 0,
    val pendingOrActiveCount: Int = 0,
    val errorCount: Int = 0,
    val uploadsCount: Int = 0,
    val downloadsCount: Int = 0,
    val totalBytesTransferred: Long = 0L,
    val feedbackMessage: String? = null,
) {
    val totalBackupsCount: Int
        get() = allRecords.size

    val syncHealthRatio: Float
        get() = if (allRecords.isNotEmpty()) syncedCount.toFloat() / allRecords.size.toFloat() else 1f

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
    private val _shareIntent = MutableStateFlow<Intent?>(null)
    val shareIntent: StateFlow<Intent?> = _shareIntent.asStateFlow()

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

        val recordsByRecent = allRecords.sortedWith(
            compareByDescending<BackupRecord> { it.timestampSeconds }.thenByDescending { it.id },
        )

        val recordsByPackage = recordsByRecent.groupBy { it.callingPackage }
        val policiesByPackage = policies.associateBy { it.packageName }
        val allPackages = (policiesByPackage.keys + recordsByPackage.keys)
            .filter { it.isNotBlank() }

        val linkedApps = allPackages.map { pkg ->
            val policy = policiesByPackage[pkg]
            val appRecords = recordsByPackage[pkg].orEmpty()
            val resolvedName = policy?.appLabel?.takeIf { it.isNotBlank() }
                ?: appRecords.firstOrNull()?.appName?.takeIf { it.isNotBlank() }
                ?: backupRepo.resolveInstalledAppLabel(pkg)
            val latestRecordMillis = appRecords.maxOfOrNull {
                maxOf(it.updatedAtMillis, it.timestampSeconds * 1000L)
            } ?: 0L
            val latestSyncedMillis = appRecords
                .filter { it.status == TransferStatus.SYNCED && it.direction == TransferDirection.UPLOAD }
                .maxOfOrNull { maxOf(it.updatedAtMillis, it.timestampSeconds * 1000L) } ?: 0L
            val latestMillis = maxOf(policy?.lastInteractionMillis ?: 0L, latestRecordMillis)

            LinkedAppSummary(
                packageName = pkg,
                appName = resolvedName,
                backupCount = appRecords.size,
                syncedCount = appRecords.count { it.status == TransferStatus.SYNCED },
                errorCount = appRecords.count { it.status == TransferStatus.ERROR },
                totalBytes = appRecords.sumOf { it.fileSizeBytes },
                lastActivityMillis = latestMillis,
                lastSyncedAtMillis = latestSyncedMillis,
                policy = policy,
                records = appRecords,
            )
        }.sortedWith(
            compareByDescending<LinkedAppSummary> { it.lastActivityMillis }
                .thenBy { it.appName.lowercase() },
        )

        val syncedAppsCount = linkedApps.count {
            it.syncedCount > 0 || it.policy?.status == AppApprovalStatus.ALLOWED
        }

        TransfersUiState(
            allRecords = recordsByRecent,
            records = sorted,
            linkedApps = linkedApps,
            policies = policies,
            selectedFilter = params.filter,
            selectedSort = params.sort,
            searchQuery = params.query,
            settings = settings,
            syncedAppsCount = syncedAppsCount,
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

    fun requestBackupNow(packageName: String) {
        viewModelScope.launch {
            val result = backupRepo.requestBackupNow(packageName)
            feedbackMessage.value = result.getOrElse {
                it.message ?: "Impossible d'envoyer la demande."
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

    fun sendBackup(record: BackupRecord) {
        viewModelScope.launch {
            feedbackMessage.value = "Préparation de l'envoi…"
            val result = backupRepo.prepareBackupShareIntent(
                packageId = record.callingPackage,
                systemName = record.systemName,
                fileName = record.fileName,
                localPathOverride = record.localPath,
                remotePathOverride = record.remotePath,
            )
            if (result.isSuccess) {
                _shareIntent.value = result.getOrThrow()
            } else {
                feedbackMessage.value = result.exceptionOrNull()?.message
                    ?: "Impossible de préparer la sauvegarde pour l'envoi."
            }
        }
    }

    fun shareLatestSyncedBackup() {
        val latest = uiState.value.allRecords.firstOrNull { it.status == TransferStatus.SYNCED }
            ?: uiState.value.allRecords.firstOrNull()
        if (latest == null) {
            feedbackMessage.value = "Aucune sauvegarde disponible à partager."
            return
        }
        sendBackup(latest)
    }

    fun clearShareIntent() {
        _shareIntent.value = null
    }

    fun depositManualBackup(uri: Uri, customAppName: String? = null) {
        viewModelScope.launch {
            val app = getApplication<CloudedApplication>()
            val resolvedAppName = customAppName?.trim()?.ifBlank { null } ?: "clouded_manual"
            val result = backupRepo.stageAndEnqueueDeposit(
                sourceUri = uri,
                callingPackage = app.packageName,
                extraAppName = resolvedAppName,
                extraExtension = null,
                extraSystem = "android",
                verifyCallerOwnership = false,
            )
            feedbackMessage.value = if (result.isSuccess) {
                val rec = result.getOrThrow()
                if (rec.status == TransferStatus.SYNCED) {
                    "Sauvegarde envoyée : ${rec.fileName}"
                } else if (rec.status == TransferStatus.ERROR) {
                    rec.errorMessage ?: "Erreur lors de l'envoi."
                } else {
                    "Fichier mis en file : ${rec.fileName}"
                }
            } else {
                result.exceptionOrNull()?.message ?: "Impossible d'envoyer le fichier."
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
