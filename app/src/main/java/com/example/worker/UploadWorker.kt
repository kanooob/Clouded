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
                return if (localSave.isSuccess) {
                    localFile.delete()
                    backupDao.updateTransferState(
                        id = recordId,
                        status = TransferStatus.SYNCED,
                        errorMessage = null,
                        localPath = null,
                    )
                    app.container.backupRepository.enforceRetentionPolicy(
                        packageId = record.callingPackage,
                        systemName = record.systemName,
                        vaultUser = record.vaultUser,
                    )
                    Result.success()
                } else {
                    val msg = localSave.exceptionOrNull()?.message ?: "Erreur d'écriture locale"
                    handleTransferFailure(backupDao, recordId, localPath, msg)
                }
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

                backupDao.updateTransferState(
                    id = recordId,
                    status = TransferStatus.IN_PROGRESS,
                    errorMessage = null,
                    localPath = localPath,
                )

                val uploadResult = s3Client.uploadFile(
                    settings = settings,
                    remoteRelativePath = record.remotePath,
                    localFile = localFile,
                )
                return if (uploadResult.isSuccess) {
                    localFile.delete()
                    backupDao.updateTransferState(
                        id = recordId,
                        status = TransferStatus.SYNCED,
                        errorMessage = null,
                        localPath = null,
                    )
                    app.container.backupRepository.enforceRetentionPolicy(
                        packageId = record.callingPackage,
                        systemName = record.systemName,
                        vaultUser = record.vaultUser,
                    )
                    Result.success()
                } else {
                    val msg = uploadResult.exceptionOrNull()?.message ?: "Erreur lors de l'envoi S3"
                    handleTransferFailure(backupDao, recordId, localPath, msg)
                }
            }

            StorageMode.WEBDAV -> {
                if (!settings.isServerConfigured) {
                    backupDao.updateTransferState(
                        id = recordId,
                        status = TransferStatus.ERROR,
                        errorMessage = "Serveur WebDAV non configuré.",
                        localPath = localPath,
                    )
                    return Result.failure()
                }

                backupDao.updateTransferState(
                    id = recordId,
                    status = TransferStatus.IN_PROGRESS,
                    errorMessage = null,
                    localPath = localPath,
                )

                val folderSegments = BackupPathSpec.buildRemoteFolderSegments(
                    vaultUser = record.vaultUser,
                    system = record.systemName,
                    packageId = record.callingPackage,
                )

                val mkcolResult = webDavClient.ensureDirectoryHierarchy(settings, folderSegments)
                if (mkcolResult.isFailure) {
                    val msg = mkcolResult.exceptionOrNull()?.message ?: "Erreur MKCOL WebDAV"
                    return handleTransferFailure(backupDao, recordId, localPath, msg)
                }

                val uploadResult = webDavClient.uploadFile(
                    settings = settings,
                    remoteRelativePath = record.remotePath,
                    localFile = localFile,
                )
                return if (uploadResult.isSuccess) {
                    localFile.delete()
                    backupDao.updateTransferState(
                        id = recordId,
                        status = TransferStatus.SYNCED,
                        errorMessage = null,
                        localPath = null,
                    )
                    app.container.backupRepository.enforceRetentionPolicy(
                        packageId = record.callingPackage,
                        systemName = record.systemName,
                        vaultUser = record.vaultUser,
                    )
                    Result.success()
                } else {
                    val msg = uploadResult.exceptionOrNull()?.message ?: "Erreur lors de l'envoi WebDAV"
                    handleTransferFailure(backupDao, recordId, localPath, msg)
                }
            }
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
