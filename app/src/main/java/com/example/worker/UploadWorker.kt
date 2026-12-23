package com.example.worker

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.example.CloudedApplication
import com.example.data.local.TransferStatus
import com.example.data.prefs.StorageMode
import com.example.domain.BackupPathSpec
import java.io.File
import java.util.concurrent.TimeUnit

class UploadWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val recordId = inputData.getLong(KEY_RECORD_ID, -1L)
        if (recordId <= 0L) return Result.failure()

        val app = applicationContext as CloudedApplication
        val backupDao = app.container.database.backupDao()
        val settingsRepo = app.container.settingsRepository
        val webDavClient = app.container.webDavClient
        val smbClient = app.container.smbStorageClient
        val nfsClient = app.container.nfsStorageClient
        val s3Client = app.container.s3StorageClient

        val record = backupDao.getById(recordId) ?: return Result.failure()
        val localPath = record.localPath
        val localFile = localPath?.let { File(it) }
        if (localFile == null || !localFile.exists()) {
            backupDao.updateTransferState(
                id = recordId,
                status = TransferStatus.ERROR,
                errorMessage = "Fichier local temporaire introuvable.",
                localPath = localPath,
            )
            return Result.failure()
        }

        val settings = settingsRepo.currentSettings()
        val folderSegments = BackupPathSpec.extractParentFolderSegments(record.remotePath)
            .ifEmpty {
                BackupPathSpec.buildRemoteFolderSegments(
                    vaultUser = record.vaultUser,
                    system = record.systemName,
                    packageId = record.callingPackage,
                    rootFolder = settings.effectiveBackupFolder,
                )
            }

        when (settings.storageMode) {
            StorageMode.LOCAL, StorageMode.SAF_FOLDER -> {
                val localSave = app.container.localVaultStorage.saveBackup(
                    settings = settings,
                    vaultUser = record.vaultUser,
                    systemName = record.systemName,
                    packageId = record.callingPackage,
                    fileName = record.fileName,
                    sourceFile = localFile,
                )
                return finishOrRetry(
                    result = localSave,
                    backupDao = backupDao,
                    recordId = recordId,
                    localFile = localFile,
                    localPath = localPath,
                    callingPackage = record.callingPackage,
                    systemName = record.systemName,
                    vaultUser = record.vaultUser,
                    fallbackError = "Erreur d'écriture locale",
                )
            }

            StorageMode.S3_COMPATIBLE -> {
                if (!settings.isS3Configured) {
                    backupDao.updateTransferState(
                        id = recordId,
                        status = TransferStatus.ERROR,
                        errorMessage = "Stockage S3 non configuré.",
                        localPath = localPath,
                    )
                    return Result.failure()
                }
                markInProgress(backupDao, recordId, localPath)
                val uploadResult = s3Client.uploadFile(
                    settings = settings,
                    remoteRelativePath = record.remotePath,
                    localFile = localFile,
                )
                return finishOrRetry(
                    result = uploadResult,
                    backupDao = backupDao,
                    recordId = recordId,
                    localFile = localFile,
                    localPath = localPath,
                    callingPackage = record.callingPackage,
                    systemName = record.systemName,
                    vaultUser = record.vaultUser,
                    fallbackError = "Erreur lors de l'envoi S3",
                )
            }

            StorageMode.WEBDAV, StorageMode.NEXTCLOUD, StorageMode.OWNCLOUD -> {
                if (!settings.isStorageConfigured) {
                    backupDao.updateTransferState(
                        id = recordId,
                        status = TransferStatus.ERROR,
                        errorMessage = "Serveur ${settings.storageMode.shortLabel} non configuré.",
                        localPath = localPath,
                    )
                    return Result.failure()
                }
                markInProgress(backupDao, recordId, localPath)

                val mkcolResult = webDavClient.ensureDirectoryHierarchy(settings, folderSegments)
                if (mkcolResult.isFailure) {
                    val msg = mkcolResult.exceptionOrNull()?.message
                        ?: "Erreur MKCOL ${settings.storageMode.shortLabel}"
                    return handleTransferFailure(backupDao, recordId, localPath, msg)
                }

                val uploadResult = webDavClient.uploadFile(
                    settings = settings,
                    remoteRelativePath = record.remotePath,
                    localFile = localFile,
                )
                return finishOrRetry(
                    result = uploadResult,
                    backupDao = backupDao,
                    recordId = recordId,
                    localFile = localFile,
                    localPath = localPath,
                    callingPackage = record.callingPackage,
                    systemName = record.systemName,
                    vaultUser = record.vaultUser,
                    fallbackError = "Erreur lors de l'envoi ${settings.storageMode.shortLabel}",
                )
            }

            StorageMode.SMB -> {
                if (!settings.isSmbConfigured) {
                    backupDao.updateTransferState(
                        id = recordId,
                        status = TransferStatus.ERROR,
                        errorMessage = "Partage SMB non configuré.",
                        localPath = localPath,
                    )
                    return Result.failure()
                }
                markInProgress(backupDao, recordId, localPath)
                val uploadResult = smbClient.uploadFile(
                    settings = settings,
                    remoteRelativePath = record.remotePath,
                    localFile = localFile,
                )
                return finishOrRetry(
                    result = uploadResult,
                    backupDao = backupDao,
                    recordId = recordId,
                    localFile = localFile,
                    localPath = localPath,
                    callingPackage = record.callingPackage,
                    systemName = record.systemName,
                    vaultUser = record.vaultUser,
                    fallbackError = "Erreur lors de l'envoi SMB",
                )
            }

            StorageMode.NFS -> {
                if (!settings.isNfsConfigured) {
                    backupDao.updateTransferState(
                        id = recordId,
                        status = TransferStatus.ERROR,
                        errorMessage = "Serveur NFS non configuré.",
                        localPath = localPath,
                    )
                    return Result.failure()
                }
                markInProgress(backupDao, recordId, localPath)
                val uploadResult = nfsClient.uploadFile(
                    settings = settings,
                    remoteRelativePath = record.remotePath,
                    localFile = localFile,
                )
                return finishOrRetry(
                    result = uploadResult,
                    backupDao = backupDao,
                    recordId = recordId,
                    localFile = localFile,
                    localPath = localPath,
                    callingPackage = record.callingPackage,
                    systemName = record.systemName,
                    vaultUser = record.vaultUser,
                    fallbackError = "Erreur lors de l'envoi NFS",
                )
            }
        }
    }

    private suspend fun markInProgress(
        backupDao: com.example.data.local.BackupDao,
        recordId: Long,
        localPath: String,
    ) {
        backupDao.updateTransferState(
            id = recordId,
            status = TransferStatus.IN_PROGRESS,
            errorMessage = null,
            localPath = localPath,
        )
    }

    private suspend fun finishOrRetry(
        result: kotlin.Result<Unit>,
        backupDao: com.example.data.local.BackupDao,
        recordId: Long,
        localFile: File,
        localPath: String,
        callingPackage: String,
        systemName: String,
        vaultUser: String,
        fallbackError: String,
    ): Result {
        val app = applicationContext as CloudedApplication
        return if (result.isSuccess) {
            localFile.delete()
            backupDao.updateTransferState(
                id = recordId,
                status = TransferStatus.SYNCED,
                errorMessage = null,
                localPath = null,
            )
            app.container.backupRepository.enforceRetentionPolicy(
                packageId = callingPackage,
                systemName = systemName,
                vaultUser = vaultUser,
            )
            Result.success()
        } else {
            val msg = result.exceptionOrNull()?.message ?: fallbackError
            handleTransferFailure(backupDao, recordId, localPath, msg)
        }
    }

    private suspend fun handleTransferFailure(
        backupDao: com.example.data.local.BackupDao,
        recordId: Long,
        localPath: String,
        message: String,
    ): Result {
        val shouldRetry = runAttemptCount < MAX_AUTO_RETRIES
        backupDao.updateTransferState(
            id = recordId,
            status = if (shouldRetry) TransferStatus.PENDING else TransferStatus.ERROR,
            errorMessage = message,
            localPath = localPath,
        )
        return if (shouldRetry) Result.retry() else Result.failure()
    }

    companion object {
        const val KEY_RECORD_ID = "record_id"
        private const val MAX_AUTO_RETRIES = 2

        fun enqueue(context: Context, recordId: Long, wifiOnly: Boolean) {
            val networkType = if (wifiOnly) {
                NetworkType.UNMETERED
            } else {
                NetworkType.CONNECTED
            }
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(networkType)
                .build()

            val request = OneTimeWorkRequestBuilder<UploadWorker>()
                .setConstraints(constraints)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 15, TimeUnit.SECONDS)
                .setInputData(workDataOf(KEY_RECORD_ID to recordId))
                .addTag("clouded_upload_$recordId")
                .build()

            WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(
                "clouded_upload_work_$recordId",
                ExistingWorkPolicy.REPLACE,
                request,
            )
        }
    }
}
