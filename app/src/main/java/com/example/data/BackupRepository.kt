package com.example.data

import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.OpenableColumns
import com.example.data.local.AppApprovalStatus
import com.example.data.local.AppDatabase
import com.example.data.local.AppPolicyEntity
import com.example.data.local.BackupRecord
import com.example.data.local.LocalVaultStorage
import com.example.data.local.TransferDirection
import com.example.data.local.TransferStatus
import com.example.data.prefs.StorageMode
import com.example.data.prefs.VaultSettingsRepository
import com.example.data.remote.WebDavClient
import com.example.data.remote.WebDavResource
import com.example.domain.BackupPathSpec
import com.example.worker.UploadWorker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.io.OutputStream

data class RemoteAppGroup(
    val packageId: String,
    val displayName: String,
    val systemName: String,
    val files: List<WebDavResource>,
) {
    val totalSizeBytes: Long get() = files.sumOf { it.sizeBytes }
}

class BackupRepository(
    private val context: Context,
    private val database: AppDatabase,
    private val settingsRepository: VaultSettingsRepository,
    val localVaultStorage: LocalVaultStorage,
    val webDavClient: WebDavClient,
) {
    private val backupDao = database.backupDao()
    private val policyDao = database.appPolicyDao()

    val pendingUploadsDir: File
        get() = File(context.filesDir, "pending_uploads").apply { mkdirs() }

    val restoredCacheDir: File
        get() = File(context.cacheDir, "restored").apply { mkdirs() }

    fun observeAllTransfers(): Flow<List<BackupRecord>> = backupDao.observeAllRecords()

    fun observeAppPolicies(): Flow<List<AppPolicyEntity>> = policyDao.observeAll()

    suspend fun getOrRegisterPolicy(callingPackage: String, appLabel: String): AppPolicyEntity {
        val existing = policyDao.getByPackage(callingPackage)
        if (existing != null) {
            policyDao.upsert(existing.copy(appLabel = appLabel, lastInteractionMillis = System.currentTimeMillis()))
            return existing
        }
        val autoApprove = settingsRepository.currentSettings().autoApproveNewApps
        val initialStatus = if (autoApprove) {
            AppApprovalStatus.ALLOWED
        } else {
            AppApprovalStatus.PENDING_APPROVAL
        }
        val created = AppPolicyEntity(
            packageName = callingPackage,
            appLabel = appLabel,
            status = initialStatus,
            lastInteractionMillis = System.currentTimeMillis(),
        )
        policyDao.upsert(created)
        return created
    }

    suspend fun setAppApproval(packageName: String, appLabel: String, status: AppApprovalStatus) {
        policyDao.upsert(
            AppPolicyEntity(
                packageName = packageName,
                appLabel = appLabel,
                status = status,
                lastInteractionMillis = System.currentTimeMillis(),
            ),
        )
    }

    suspend fun stageAndEnqueueDeposit(
        sourceUri: Uri,
        callingPackage: String,
        extraAppName: String?,
        extraExtension: String?,
        extraSystem: String?,
    ): Result<BackupRecord> = withContext(Dispatchers.IO) {
        runCatching {
            val safePackage = BackupPathSpec.sanitizePackageId(callingPackage)
            require(safePackage.isNotBlank()) { "Identifiant d'application appelante invalide." }

            val settings = settingsRepository.currentSettings()
            val timestampSeconds = System.currentTimeMillis() / 1000L
            val resolvedSystem = BackupPathSpec.sanitizeSystem(extraSystem)
            val resolvedLabel = extraAppName?.takeIf { it.isNotBlank() }
                ?: resolveInstalledAppLabel(callingPackage)
            val inferredExtension = extraExtension?.takeIf { it.isNotBlank() }
                ?: inferExtensionFromUri(sourceUri)
            val generatedFileName = BackupPathSpec.buildFileName(
                timestampSeconds = timestampSeconds,
                appName = resolvedLabel,
                fallbackPackage = safePackage,
                extension = inferredExtension,
            )

            val localFile = File(pendingUploadsDir, "${safePackage}_$generatedFileName")
            val copiedBytes = copyUriToFile(sourceUri, localFile)
            val remotePath = BackupPathSpec.buildRemoteFilePath(
                vaultUser = settings.vaultUser,
                system = resolvedSystem,
                packageId = safePackage,
                fileName = generatedFileName,
            )

            val record = BackupRecord(
                direction = TransferDirection.UPLOAD,
                status = TransferStatus.PENDING,
                fileName = generatedFileName,
                callingPackage = safePackage,
                appName = resolvedLabel,
                systemName = resolvedSystem,
                vaultUser = settings.vaultUser,
                remotePath = remotePath,
                localPath = localFile.absolutePath,
                fileSizeBytes = copiedBytes,
                timestampSeconds = timestampSeconds,
            )
            val insertedId = backupDao.insert(record)
            if (settings.storageMode == StorageMode.LOCAL) {
                val saveResult = localVaultStorage.saveBackup(
                    settings = settings,
                    vaultUser = settings.vaultUser,
                    systemName = resolvedSystem,
                    packageId = safePackage,
                    fileName = generatedFileName,
                    sourceFile = localFile,
                )
                if (saveResult.isSuccess) {
                    localFile.delete()
                    backupDao.updateTransferState(
                        id = insertedId,
                        status = TransferStatus.SYNCED,
                        errorMessage = null,
                        localPath = null,
                    )
                    record.copy(id = insertedId, status = TransferStatus.SYNCED, localPath = null)
                } else {
                    val err = saveResult.exceptionOrNull()?.message ?: "Échec d'écriture sur le téléphone."
                    backupDao.updateTransferState(
                        id = insertedId,
                        status = TransferStatus.ERROR,
                        errorMessage = err,
                        localPath = localFile.absolutePath,
                    )
                    record.copy(id = insertedId, status = TransferStatus.ERROR, errorMessage = err)
                }
            } else {
                val savedRecord = record.copy(id = insertedId)
                UploadWorker.enqueue(context, insertedId, settings.wifiOnly)
                savedRecord
            }
        }
    }

    suspend fun retryUpload(recordId: Long) {
        val record = backupDao.getById(recordId) ?: return
        if (record.direction != TransferDirection.UPLOAD) return
        val settings = settingsRepository.currentSettings()
        if (settings.storageMode == StorageMode.LOCAL) {
            val localFile = record.localPath?.let { File(it) }
            if (localFile == null || !localFile.exists()) {
                backupDao.updateTransferState(
                    id = recordId,
                    status = TransferStatus.ERROR,
                    errorMessage = "Fichier local temporaire introuvable.",
                    localPath = record.localPath,
                )
                return
            }
            backupDao.updateTransferState(
                id = recordId,
                status = TransferStatus.IN_PROGRESS,
                errorMessage = null,
                localPath = record.localPath,
            )
            val saveResult = localVaultStorage.saveBackup(
                settings = settings,
                vaultUser = record.vaultUser,
                systemName = record.systemName,
                packageId = record.callingPackage,
                fileName = record.fileName,
                sourceFile = localFile,
            )
            if (saveResult.isSuccess) {
                localFile.delete()
                backupDao.updateTransferState(
                    id = recordId,
                    status = TransferStatus.SYNCED,
                    errorMessage = null,
                    localPath = null,
                )
            } else {
                backupDao.updateTransferState(
                    id = recordId,
                    status = TransferStatus.ERROR,
                    errorMessage = saveResult.exceptionOrNull()?.message ?: "Échec d'écriture sur le téléphone.",
                    localPath = record.localPath,
                )
            }
        } else {
            backupDao.updateTransferState(
                id = recordId,
                status = TransferStatus.PENDING,
                errorMessage = null,
                localPath = record.localPath,
            )
            UploadWorker.enqueue(context, recordId, settings.wifiOnly)
        }
    }

    suspend fun deleteTransferRecord(record: BackupRecord) {
        record.localPath?.let { path ->
            runCatching { File(path).delete() }
        }
        backupDao.deleteById(record.id)
    }

    suspend fun listRemoteFilesForPackage(
        callingPackage: String,
        extraSystem: String?,
    ): Result<List<WebDavResource>> {
        val settings = settingsRepository.currentSettings()
        val safePackage = BackupPathSpec.sanitizePackageId(callingPackage)
        val safeSystem = BackupPathSpec.sanitizeSystem(extraSystem)
        if (settings.storageMode == StorageMode.LOCAL) {
            return localVaultStorage.listBackups(
                settings = settings,
                vaultUser = settings.vaultUser,
                systemName = safeSystem,
                packageId = safePackage,
            )
        }
        if (!settings.isServerConfigured) {
            return Result.failure(IllegalStateException("Serveur WebDAV non configuré."))
        }
        val remoteDir = BackupPathSpec.buildRemoteFolderPath(
            vaultUser = settings.vaultUser,
            system = safeSystem,
            packageId = safePackage,
        )
        return webDavClient.listDirectory(settings, remoteDir).map { resources ->
            resources
                .filter { !it.isDirectory }
                .sortedByDescending {
                    BackupPathSpec.extractUnixTimestampPrefix(it.name) ?: 0L
                }
        }
    }

    suspend fun fetchRemoteBackupForPackage(
        callingPackage: String,
        extraSystem: String?,
        targetFilename: String?,
    ): Result<File> {
        val settings = settingsRepository.currentSettings()
        if (!settings.isStorageConfigured) {
            return Result.failure(IllegalStateException("Serveur WebDAV non configuré."))
        }
        val safePackage = BackupPathSpec.sanitizePackageId(callingPackage)
        val safeSystem = BackupPathSpec.sanitizeSystem(extraSystem)
        val availableResult = listRemoteFilesForPackage(safePackage, safeSystem)
        if (availableResult.isFailure) {
            return Result.failure(availableResult.exceptionOrNull()!!)
        }
        val available = availableResult.getOrThrow()
        val chosen = if (!targetFilename.isNullOrBlank()) {
            if (!BackupPathSpec.isSafeFileName(targetFilename)) {
                return Result.failure(IllegalArgumentException("Nom de fichier demandé invalide."))
            }
            available.firstOrNull { it.name == targetFilename }
                ?: return Result.failure(IOException("Sauvegarde introuvable : $targetFilename"))
        } else {
            available.firstOrNull()
                ?: return Result.failure(IOException("Aucune sauvegarde disponible pour $safePackage"))
        }

        val remotePath = BackupPathSpec.buildRemoteFilePath(
            vaultUser = settings.vaultUser,
            system = safeSystem,
            packageId = safePackage,
            fileName = chosen.name,
        )
        val packageRestoredDir = File(restoredCacheDir, safePackage).apply { mkdirs() }
        val destinationFile = File(packageRestoredDir, chosen.name)

        val appLabel = resolveInstalledAppLabel(safePackage)
        val timestampSeconds = BackupPathSpec.extractUnixTimestampPrefix(chosen.name)
            ?: (System.currentTimeMillis() / 1000L)

        val recordId = backupDao.insert(
            BackupRecord(
                direction = TransferDirection.DOWNLOAD,
                status = TransferStatus.IN_PROGRESS,
                fileName = chosen.name,
                callingPackage = safePackage,
                appName = appLabel,
                systemName = safeSystem,
                vaultUser = settings.vaultUser,
                remotePath = remotePath,
                localPath = destinationFile.absolutePath,
                fileSizeBytes = chosen.sizeBytes,
                timestampSeconds = timestampSeconds,
            ),
        )

        val downloadResult = if (settings.storageMode == StorageMode.LOCAL) {
            localVaultStorage.readBackupToFile(
                settings = settings,
                vaultUser = settings.vaultUser,
                systemName = safeSystem,
                packageId = safePackage,
                fileName = chosen.name,
                destinationFile = destinationFile,
            )
        } else {
            webDavClient.downloadFile(settings, remotePath, destinationFile)
        }
        return if (downloadResult.isSuccess) {
            val size = downloadResult.getOrDefault(destinationFile.length())
            backupDao.insert(
                BackupRecord(
                    id = recordId,
                    direction = TransferDirection.DOWNLOAD,
                    status = TransferStatus.SYNCED,
                    fileName = chosen.name,
                    callingPackage = safePackage,
                    appName = appLabel,
                    systemName = safeSystem,
                    vaultUser = settings.vaultUser,
                    remotePath = remotePath,
                    localPath = destinationFile.absolutePath,
                    fileSizeBytes = size,
                    timestampSeconds = timestampSeconds,
                ),
            )
            Result.success(destinationFile)
        } else {
            val err = downloadResult.exceptionOrNull()?.message ?: "Échec du téléchargement"
            backupDao.updateTransferState(
                id = recordId,
                status = TransferStatus.ERROR,
                errorMessage = err,
                localPath = null,
            )
            Result.failure(downloadResult.exceptionOrNull()!!)
        }
    }

    suspend fun listVaultApps(systemName: String = BackupPathSpec.DEFAULT_SYSTEM): Result<List<RemoteAppGroup>> {
        val settings = settingsRepository.currentSettings()
        val safeSystem = BackupPathSpec.sanitizeSystem(systemName)
        if (settings.storageMode == StorageMode.LOCAL) {
            val appFoldersResult = localVaultStorage.listAppFolders(settings, settings.vaultUser, safeSystem)
            if (appFoldersResult.isFailure) {
                return Result.failure(appFoldersResult.exceptionOrNull()!!)
            }
            val groups = mutableListOf<RemoteAppGroup>()
            for (folderName in appFoldersResult.getOrThrow()) {
                val pkgId = BackupPathSpec.sanitizePackageId(folderName)
                if (pkgId.isBlank()) continue
                val files = localVaultStorage
                    .listBackups(settings, settings.vaultUser, safeSystem, pkgId)
                    .getOrDefault(emptyList())
                groups += RemoteAppGroup(
                    packageId = pkgId,
                    displayName = resolveInstalledAppLabel(pkgId),
                    systemName = safeSystem,
                    files = files,
                )
            }
            return Result.success(groups.sortedByDescending { it.files.size })
        }

        if (!settings.isServerConfigured) {
            return Result.failure(IllegalStateException("Serveur WebDAV non configuré."))
        }
        val systemDir = "${BackupPathSpec.ROOT_FOLDER}/${settings.vaultUser}/$safeSystem"
        val appDirsResult = webDavClient.listDirectory(settings, systemDir)
        if (appDirsResult.isFailure) {
            return Result.failure(appDirsResult.exceptionOrNull()!!)
        }
        val appDirs = appDirsResult.getOrThrow().filter { it.isDirectory }
        val groups = mutableListOf<RemoteAppGroup>()
        for (dir in appDirs) {
            val pkgId = BackupPathSpec.sanitizePackageId(dir.name)
            if (pkgId.isBlank()) continue
            val filesResult = webDavClient.listDirectory(settings, "$systemDir/$pkgId")
            val files = filesResult.getOrDefault(emptyList())
                .filter { !it.isDirectory }
                .sortedByDescending {
                    BackupPathSpec.extractUnixTimestampPrefix(it.name) ?: 0L
                }
            groups += RemoteAppGroup(
                packageId = pkgId,
                displayName = resolveInstalledAppLabel(pkgId),
                systemName = safeSystem,
                files = files,
            )
        }
        return Result.success(groups.sortedByDescending { it.files.size })
    }

    suspend fun deleteRemoteBackup(
        packageId: String,
        systemName: String,
        fileName: String,
    ): Result<Unit> {
        val settings = settingsRepository.currentSettings()
        if (settings.storageMode == StorageMode.LOCAL) {
            return localVaultStorage.deleteBackup(
                settings = settings,
                vaultUser = settings.vaultUser,
                systemName = systemName,
                packageId = packageId,
                fileName = fileName,
            )
        }
        val remotePath = BackupPathSpec.buildRemoteFilePath(
            vaultUser = settings.vaultUser,
            system = systemName,
            packageId = packageId,
            fileName = fileName,
        )
        return webDavClient.deleteResource(settings, remotePath)
    }

    suspend fun exportRemoteBackup(
        packageId: String,
        systemName: String,
        fileName: String,
        outputStream: OutputStream,
    ): Result<Long> {
        val settings = settingsRepository.currentSettings()
        if (settings.storageMode == StorageMode.LOCAL) {
            return localVaultStorage.exportBackupToStream(
                settings = settings,
                vaultUser = settings.vaultUser,
                systemName = systemName,
                packageId = packageId,
                fileName = fileName,
                outputStream = outputStream,
            )
        }
        val remotePath = BackupPathSpec.buildRemoteFilePath(
            vaultUser = settings.vaultUser,
            system = systemName,
            packageId = packageId,
            fileName = fileName,
        )
        return webDavClient.downloadToOutputStream(settings, remotePath, outputStream)
    }

    fun resolveInstalledAppLabel(packageName: String): String {
        return try {
            val pm = context.packageManager
            val appInfo = pm.getApplicationInfo(packageName, 0)
            pm.getApplicationLabel(appInfo).toString()
        } catch (_: PackageManager.NameNotFoundException) {
            packageName.substringAfterLast('.').replaceFirstChar { it.uppercaseChar() }
                .ifBlank { packageName }
        }
    }

    private fun copyUriToFile(uri: Uri, destination: File): Long {
        destination.parentFile?.mkdirs()
        var total = 0L
        val input = context.contentResolver.openInputStream(uri)
            ?: throw IOException("Impossible d'ouvrir le flux source : $uri")
        input.use { src ->
            destination.outputStream().use { dst ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val count = src.read(buffer)
                    if (count <= 0) break
                    dst.write(buffer, 0, count)
                    total += count
                }
                dst.flush()
            }
        }
        return total
    }

    private fun inferExtensionFromUri(uri: Uri): String? {
        runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        if (idx >= 0) {
                            val displayName = cursor.getString(idx)
                            if (displayName.contains('.')) {
                                return displayName.substringAfter('.').lowercase()
                            }
                        }
                    }
                }
        }
        val lastSeg = uri.lastPathSegment.orEmpty()
        return if (lastSeg.contains('.')) lastSeg.substringAfterLast('.').lowercase() else null
    }
}
