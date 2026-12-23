package com.example.data

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.OpenableColumns
import androidx.core.content.FileProvider
import com.example.data.export.CloudedJsonExport
import com.example.data.local.AppApprovalStatus
import com.example.data.local.AppDatabase
import com.example.data.local.AppPolicyEntity
import com.example.data.local.BackupRecord
import com.example.data.local.BackupScheduleFrequency
import com.example.data.local.LocalVaultStorage
import com.example.data.local.TransferDirection
import com.example.data.local.TransferStatus
import com.example.data.prefs.StorageMode
import com.example.data.prefs.VaultSettings
import com.example.data.prefs.VaultSettingsRepository
import com.example.data.remote.NfsStorageClient
import com.example.data.remote.S3StorageClient
import com.example.data.remote.SmbStorageClient
import com.example.data.remote.WebDavClient
import com.example.data.remote.WebDavResource
import com.example.domain.BackupPathSpec
import com.example.ipc.BackupVaultContract
import com.example.ipc.IpcSecurity
import com.example.worker.BackupRequestWorker
import com.example.worker.UploadWorker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.security.MessageDigest

data class RemoteAppGroup(
    val packageId: String,
    val displayName: String,
    val systemName: String,
    val files: List<WebDavResource>,
) {
    val totalSizeBytes: Long get() = files.sumOf { it.sizeBytes }
}

sealed interface CallerAuthResult {
    data class Allowed(val policy: AppPolicyEntity) : CallerAuthResult
    data class PendingApproval(
        val packageName: String,
        val appLabel: String,
        val signingCertSha256: String,
    ) : CallerAuthResult
    data class Denied(val message: String) : CallerAuthResult
    data class SignatureMismatch(
        val packageName: String,
        val appLabel: String,
        val expectedSha256: String,
        val actualSha256: String,
    ) : CallerAuthResult
}

data class FetchedBackup(
    val file: File,
    val sha256: String,
    val sizeBytes: Long,
    val timestampSeconds: Long,
)

data class BackupFingerprint(
    val fileName: String,
    val sha256: String?,
    val sizeBytes: Long,
    val timestampSeconds: Long,
)

class BackupNotFoundException(message: String) : IOException(message)
class BackupSizeLimitException(message: String) : IOException(message)
class BackupIntegrityException(message: String) : SecurityException(message)

class BackupRepository(
    private val context: Context,
    private val database: AppDatabase,
    private val settingsRepository: VaultSettingsRepository,
    val localVaultStorage: LocalVaultStorage,
    val webDavClient: WebDavClient,
    val s3StorageClient: S3StorageClient = S3StorageClient(),
    val smbStorageClient: SmbStorageClient = SmbStorageClient(),
    val nfsStorageClient: NfsStorageClient = NfsStorageClient(),
) {
    private val backupDao = database.backupDao()
    private val policyDao = database.appPolicyDao()

    val pendingUploadsDir: File
        get() = File(context.filesDir, "pending_uploads").apply { mkdirs() }

    val restoredCacheDir: File
        get() = File(context.cacheDir, "restored").apply { mkdirs() }

    fun observeAllTransfers(): Flow<List<BackupRecord>> = backupDao.observeAllRecords()

    fun observeAppPolicies(): Flow<List<AppPolicyEntity>> = policyDao.observeAll()

    /**
     * Vérifie l'identité et la signature d'une application appelante dans le respect du mode strict.
     * - Si l'application est inconnue : crée la politique (`PENDING_APPROVAL` en mode strict,
     *   ou `ALLOWED` avec empreinte épinglée si le mode permissif est activé explicitement).
     * - Si l'application est déjà `ALLOWED` : vérifie que le certificat SHA-256 actif correspond
     *   strictement à l'empreinte épinglée. En cas de divergence, bloque immédiatement et alerte.
     */
    suspend fun verifyCallerOrRegister(
        callingPackage: String,
        appLabel: String,
    ): CallerAuthResult = withContext(Dispatchers.IO) {
        if (!BackupPathSpec.isValidPackageId(callingPackage)) {
            return@withContext CallerAuthResult.Denied("Identifiant de package invalide : $callingPackage")
        }
        val liveCert = IpcSecurity.computeSigningCertSha256(context, callingPackage)
            ?: return@withContext CallerAuthResult.Denied(
                "Impossible de vérifier la signature cryptographique de $callingPackage.",
            )

        val now = System.currentTimeMillis()
        val existing = policyDao.getByPackage(callingPackage)
        if (existing != null) {
            when (existing.status) {
                AppApprovalStatus.DENIED -> {
                    return@withContext CallerAuthResult.Denied(
                        "Application bloquée par Clouded ($callingPackage).",
                    )
                }
                AppApprovalStatus.PENDING_APPROVAL -> {
                    val autoApprove = settingsRepository.currentSettings().autoApproveNewApps
                    return@withContext if (autoApprove) {
                        val updated = existing.copy(
                            appLabel = appLabel,
                            status = AppApprovalStatus.ALLOWED,
                            signingCertSha256 = liveCert,
                            securityAlertMessage = null,
                            lastInteractionMillis = now,
                        )
                        policyDao.upsert(updated)
                        CallerAuthResult.Allowed(updated)
                    } else {
                        CallerAuthResult.PendingApproval(
                            packageName = callingPackage,
                            appLabel = appLabel,
                            signingCertSha256 = liveCert,
                        )
                    }
                }
                AppApprovalStatus.ALLOWED -> {
                    val pinned = existing.signingCertSha256
                    if (pinned.isNullOrBlank()) {
                        // Aucune empreinte enregistrée (impossible en v3 normal) -> repasser en validation
                        return@withContext CallerAuthResult.PendingApproval(
                            packageName = callingPackage,
                            appLabel = appLabel,
                            signingCertSha256 = liveCert,
                        )
                    }
                    if (!IpcSecurity.constantTimeEquals(pinned, liveCert)) {
                        val alert = "Alerte sécurité : la signature de $appLabel a changé. Transfert bloqué."
                        policyDao.recordSecurityAlert(
                            packageName = callingPackage,
                            alert = alert,
                            statusText = "Bloqué : signature différente (${IpcSecurity.formatFingerprintShort(liveCert)})",
                            timestamp = now,
                        )
                        return@withContext CallerAuthResult.SignatureMismatch(
                            packageName = callingPackage,
                            appLabel = appLabel,
                            expectedSha256 = pinned,
                            actualSha256 = liveCert,
                        )
                    }
                    val updated = existing.copy(
                        appLabel = appLabel,
                        securityAlertMessage = null,
                        lastInteractionMillis = now,
                    )
                    policyDao.upsert(updated)
                    return@withContext CallerAuthResult.Allowed(updated)
                }
            }
        }

        val currentSettings = settingsRepository.currentSettings()
        val autoApprove = currentSettings.autoApproveNewApps
        val initialStatus = if (autoApprove) {
            AppApprovalStatus.ALLOWED
        } else {
            AppApprovalStatus.PENDING_APPROVAL
        }
        val created = AppPolicyEntity(
            packageName = callingPackage,
            appLabel = appLabel,
            status = initialStatus,
            signingCertSha256 = if (autoApprove) liveCert else null,
            lastInteractionMillis = now,
            scheduleFrequency = currentSettings.defaultScheduleFrequency,
        )
        policyDao.upsert(created)
        if (autoApprove) {
            BackupRequestWorker.schedule(context, callingPackage, created.scheduleFrequency)
        }

        if (autoApprove) {
            CallerAuthResult.Allowed(created)
        } else {
            CallerAuthResult.PendingApproval(
                packageName = callingPackage,
                appLabel = appLabel,
                signingCertSha256 = liveCert,
            )
        }
    }

    /**
     * Approuve et épingle le certificat SHA-256 actif de l'application appelante.
     */
    suspend fun setAppApproval(
        packageName: String,
        appLabel: String,
        status: AppApprovalStatus,
        pinnedCertSha256: String? = null,
    ) = withContext(Dispatchers.IO) {
        val effectiveCert = if (status == AppApprovalStatus.ALLOWED) {
            pinnedCertSha256 ?: IpcSecurity.computeSigningCertSha256(context, packageName)
        } else {
            null
        }
        val existing = policyDao.getByPackage(packageName)
        if (existing != null) {
            policyDao.updateStatusAndCert(
                packageName = packageName,
                status = status,
                certSha256 = effectiveCert,
                timestamp = System.currentTimeMillis(),
            )
            if (status == AppApprovalStatus.ALLOWED && !effectiveCert.isNullOrBlank()) {
                BackupRequestWorker.schedule(context, packageName, existing.scheduleFrequency)
            } else {
                BackupRequestWorker.cancel(context, packageName)
            }
        } else {
            policyDao.upsert(
                AppPolicyEntity(
                    packageName = packageName,
                    appLabel = appLabel,
                    status = status,
                    signingCertSha256 = effectiveCert,
                    lastInteractionMillis = System.currentTimeMillis(),
                ),
            )
        }
    }

    /**
     * Réinitialise l'appairage cryptographique d'une application (ex: clé debug changée).
     * L'application repasse en attente de validation stricte au prochain appel.
     */
    suspend fun resetAppPairing(packageName: String) = withContext(Dispatchers.IO) {
        BackupRequestWorker.cancel(context, packageName)
        policyDao.resetPairing(
            packageName = packageName,
            statusText = "Empreinte réinitialisée — nouvelle validation requise.",
        )
    }

    suspend fun updateAppSchedule(packageName: String, frequency: BackupScheduleFrequency) {
        val existing = policyDao.getByPackage(packageName) ?: return
        policyDao.updateScheduleFrequency(
            packageName = packageName,
            frequency = frequency,
            timestamp = System.currentTimeMillis(),
        )
        if (existing.status == AppApprovalStatus.ALLOWED && !existing.signingCertSha256.isNullOrBlank()) {
            BackupRequestWorker.schedule(context, packageName, frequency)
        } else {
            BackupRequestWorker.cancel(context, packageName)
        }
    }

    suspend fun requestBackupNow(packageName: String): Result<String> = withContext(Dispatchers.IO) {
        BackupRequestWorker.sendBackupRequest(
            context = context,
            policyDao = policyDao,
            targetPackage = packageName,
            reason = BackupVaultContract.REASON_MANUAL,
        )
    }

    /**
     * Valide et consomme de manière atomique un jeton de demande à usage unique (haché SHA-256)
     * lié strictement au package vérifié et à son certificat de signature épinglé.
     */
    suspend fun verifyAndConsumeBackgroundToken(
        verifiedCallerPackage: String,
        rawToken: String,
    ): AppPolicyEntity? = withContext(Dispatchers.IO) {
        if (!BackupPathSpec.isValidPackageId(verifiedCallerPackage)) return@withContext null
        val policy = policyDao.getByPackage(verifiedCallerPackage) ?: return@withContext null
        if (policy.status != AppApprovalStatus.ALLOWED) return@withContext null

        val pinnedCert = policy.signingCertSha256 ?: return@withContext null
        val liveCert = IpcSecurity.computeSigningCertSha256(context, verifiedCallerPackage)
            ?: return@withContext null
        if (!IpcSecurity.constantTimeEquals(pinnedCert, liveCert)) {
            policyDao.recordSecurityAlert(
                packageName = verifiedCallerPackage,
                alert = "Alerte sécurité : signature modifiée lors d'une réponse en arrière-plan.",
                statusText = "Bloqué : signature différente",
            )
            return@withContext null
        }

        val tokenHash = IpcSecurity.sha256String(rawToken)
        val storedHash = policy.pendingRequestTokenHash ?: return@withContext null
        if (!IpcSecurity.constantTimeEquals(storedHash, tokenHash)) return@withContext null

        val now = System.currentTimeMillis()
        val consumedRows = policyDao.consumeTokenAtomic(
            packageName = verifiedCallerPackage,
            tokenHash = storedHash,
            statusText = "Sauvegarde reçue, vérification en cours…",
            now = now,
        )
        if (consumedRows == 1) policy else null
    }

    suspend fun recordAutoBackupResult(
        packageName: String,
        statusText: String,
        completedAtMillis: Long?,
    ) {
        policyDao.updateAutoBackupResult(
            packageName = packageName,
            statusText = statusText,
            completedAtMillis = completedAtMillis,
            updatedAtMillis = System.currentTimeMillis(),
        )
    }

    suspend fun stageAndEnqueueDeposit(
        sourceUri: Uri,
        callingPackage: String,
        extraAppName: String?,
        extraExtension: String?,
        extraSystem: String?,
        expectedSha256: String? = null,
        verifyCallerOwnership: Boolean = true,
    ): Result<BackupRecord> = withContext(Dispatchers.IO) {
        runCatching {
            val safePackage = BackupPathSpec.sanitizePackageId(callingPackage)
            require(safePackage.isNotBlank()) { "Identifiant d'application appelante invalide." }

            if (verifyCallerOwnership) {
                IpcSecurity.validateCallerOwnedContentUri(context, sourceUri, callingPackage)
                    .getOrThrow()
            }

            val normalizedExpectedSha = if (!expectedSha256.isNullOrBlank()) {
                IpcSecurity.normalizeSha256(expectedSha256)
                    ?: throw BackupIntegrityException("Empreinte EXTRA_SHA256 invalide (64 hex attendus).")
            } else {
                null
            }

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
            val (copiedBytes, computedSha256) = try {
                copyUriToFileWithLimitAndSha256(
                    uri = sourceUri,
                    destination = localFile,
                    maxBytes = BackupVaultContract.MAX_BACKUP_BYTES,
                )
            } catch (e: Exception) {
                localFile.delete()
                throw e
            }

            if (normalizedExpectedSha != null &&
                !IpcSecurity.constantTimeEquals(normalizedExpectedSha, computedSha256)
            ) {
                localFile.delete()
                throw BackupIntegrityException(
                    "Vérification d'intégrité SHA-256 échouée : le fichier reçu est corrompu ou altéré.",
                )
            }

            val remotePath = BackupPathSpec.buildRemoteFilePath(
                vaultUser = settings.vaultUser,
                system = resolvedSystem,
                packageId = safePackage,
                fileName = generatedFileName,
                rootFolder = settings.effectiveBackupFolder,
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
                sha256 = computedSha256,
            )
            val insertedId = backupDao.insert(record)
            when (settings.storageMode) {
                StorageMode.LOCAL, StorageMode.SAF_FOLDER -> {
                    val saveResult = localVaultStorage.saveBackup(
                        settings = settings,
                        vaultUser = settings.vaultUser,
                        systemName = resolvedSystem,
                        packageId = safePackage,
                        fileName = generatedFileName,
                        sourceFile = localFile,
                    )
                    if (saveResult.isSuccess) {
                        runCatching {
                            localVaultStorage.saveSidecarSha256(
                                settings = settings,
                                vaultUser = settings.vaultUser,
                                systemName = resolvedSystem,
                                packageId = safePackage,
                                backupFileName = generatedFileName,
                                sha256Hex = computedSha256,
                            )
                        }
                        localFile.delete()
                        backupDao.updateTransferState(
                            id = insertedId,
                            status = TransferStatus.SYNCED,
                            errorMessage = null,
                            localPath = null,
                        )
                        enforceRetentionPolicy(
                            packageId = safePackage,
                            systemName = resolvedSystem,
                            vaultUser = settings.vaultUser,
                        )
                        record.copy(id = insertedId, status = TransferStatus.SYNCED, localPath = null)
                    } else {
                        val err = saveResult.exceptionOrNull()?.message ?: "Échec d'écriture sur le stockage local."
                        backupDao.updateTransferState(
                            id = insertedId,
                            status = TransferStatus.ERROR,
                            errorMessage = err,
                            localPath = localFile.absolutePath,
                        )
                        record.copy(id = insertedId, status = TransferStatus.ERROR, errorMessage = err)
                    }
                }
                StorageMode.WEBDAV,
                StorageMode.NEXTCLOUD,
                StorageMode.OWNCLOUD,
                StorageMode.SMB,
                StorageMode.NFS,
                StorageMode.S3_COMPATIBLE -> {
                    val savedRecord = record.copy(id = insertedId)
                    UploadWorker.enqueue(context, insertedId, settings.wifiOnly)
                    savedRecord
                }
            }
        }
    }

    suspend fun retryUpload(recordId: Long) {
        val record = backupDao.getById(recordId) ?: return
        if (record.direction != TransferDirection.UPLOAD) return
        val settings = settingsRepository.currentSettings()
        when (settings.storageMode) {
            StorageMode.LOCAL, StorageMode.SAF_FOLDER -> {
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
                    saveSidecarSha256BestEffort(settings, record)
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
                        errorMessage = saveResult.exceptionOrNull()?.message ?: "Échec d'écriture locale.",
                        localPath = record.localPath,
                    )
                }
            }
            StorageMode.WEBDAV,
            StorageMode.NEXTCLOUD,
            StorageMode.OWNCLOUD,
            StorageMode.SMB,
            StorageMode.NFS,
            StorageMode.S3_COMPATIBLE -> {
                backupDao.updateTransferState(
                    id = recordId,
                    status = TransferStatus.PENDING,
                    errorMessage = null,
                    localPath = record.localPath,
                )
                UploadWorker.enqueue(context, recordId, settings.wifiOnly)
            }
        }
    }

    suspend fun retryAllFailedUploads(): Int {
        val failed = backupDao.getRecordsByStatus(TransferStatus.ERROR)
            .filter { it.direction == TransferDirection.UPLOAD }
        failed.forEach { retryUpload(it.id) }
        return failed.size
    }

    suspend fun clearSyncedRecords(): Int {
        val synced = backupDao.getRecordsByStatus(TransferStatus.SYNCED)
        synced.forEach { record ->
            record.localPath?.let { path -> runCatching { File(path).delete() } }
        }
        backupDao.deleteByStatus(TransferStatus.SYNCED)
        return synced.size
    }

    suspend fun getAllTransfersSnapshot(): List<BackupRecord> = backupDao.getAllRecords()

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
        if (safePackage.isBlank()) {
            return Result.failure(IllegalArgumentException("Identifiant de package invalide."))
        }
        val safeSystem = BackupPathSpec.sanitizeSystem(extraSystem)
        val remoteDir = BackupPathSpec.buildRemoteFolderPath(
            vaultUser = settings.vaultUser,
            system = safeSystem,
            packageId = safePackage,
            rootFolder = settings.effectiveBackupFolder,
        )
        return when (settings.storageMode) {
            StorageMode.LOCAL, StorageMode.SAF_FOLDER -> localVaultStorage.listBackups(
                settings = settings,
                vaultUser = settings.vaultUser,
                systemName = safeSystem,
                packageId = safePackage,
            )
            StorageMode.S3_COMPATIBLE -> {
                if (!settings.isS3Configured) {
                    return Result.failure(IllegalStateException("Stockage S3 non configuré."))
                }
                s3StorageClient.listObjects(settings, remoteDir, delimiter = "/").map { res ->
                    res.files
                        .filter { BackupPathSpec.isSafeFileName(it.name) && !BackupPathSpec.isSidecarFile(it.name) }
                        .sortedByDescending { BackupPathSpec.extractUnixTimestampPrefix(it.name) ?: 0L }
                }
            }
            StorageMode.SMB -> {
                if (!settings.isSmbConfigured) {
                    return Result.failure(IllegalStateException("Partage SMB non configuré."))
                }
                smbStorageClient.listDirectory(settings, remoteDir).map { resources ->
                    resources
                        .filter {
                            !it.isDirectory &&
                                BackupPathSpec.isSafeFileName(it.name) &&
                                !BackupPathSpec.isSidecarFile(it.name)
                        }
                        .sortedByDescending { BackupPathSpec.extractUnixTimestampPrefix(it.name) ?: 0L }
                }
            }
            StorageMode.NFS -> {
                if (!settings.isNfsConfigured) {
                    return Result.failure(IllegalStateException("Serveur NFS non configuré."))
                }
                nfsStorageClient.listDirectory(settings, remoteDir).map { resources ->
                    resources
                        .filter {
                            !it.isDirectory &&
                                BackupPathSpec.isSafeFileName(it.name) &&
                                !BackupPathSpec.isSidecarFile(it.name)
                        }
                        .sortedByDescending { BackupPathSpec.extractUnixTimestampPrefix(it.name) ?: 0L }
                }
            }
            StorageMode.WEBDAV, StorageMode.NEXTCLOUD, StorageMode.OWNCLOUD -> {
                if (!settings.isStorageConfigured) {
                    return Result.failure(IllegalStateException("Serveur ${settings.storageMode.shortLabel} non configuré."))
                }
                webDavClient.listDirectory(settings, remoteDir).map { resources ->
                    resources
                        .filter {
                            !it.isDirectory &&
                                BackupPathSpec.isSafeFileName(it.name) &&
                                !BackupPathSpec.isSidecarFile(it.name)
                        }
                        .sortedByDescending {
                            BackupPathSpec.extractUnixTimestampPrefix(it.name) ?: 0L
                        }
                }
            }
        }
    }

    suspend fun saveSidecarSha256BestEffort(
        settings: VaultSettings,
        record: BackupRecord,
    ) = withContext(Dispatchers.IO) {
        val normalizedSha = BackupPathSpec.normalizeSha256Hex(record.sha256) ?: return@withContext
        val sidecarRemotePath = BackupPathSpec.sidecarSha256Name(record.remotePath)
        runCatching {
            when (settings.storageMode) {
                StorageMode.LOCAL, StorageMode.SAF_FOLDER -> localVaultStorage.saveSidecarSha256(
                    settings = settings,
                    vaultUser = record.vaultUser,
                    systemName = record.systemName,
                    packageId = record.callingPackage,
                    backupFileName = record.fileName,
                    sha256Hex = normalizedSha,
                )
                StorageMode.S3_COMPATIBLE -> s3StorageClient.uploadSmallText(settings, sidecarRemotePath, normalizedSha)
                StorageMode.SMB -> smbStorageClient.uploadSmallText(settings, sidecarRemotePath, normalizedSha)
                StorageMode.NFS -> nfsStorageClient.uploadSmallText(settings, sidecarRemotePath, normalizedSha)
                StorageMode.WEBDAV, StorageMode.NEXTCLOUD, StorageMode.OWNCLOUD ->
                    webDavClient.uploadSmallText(settings, sidecarRemotePath, normalizedSha)
            }
        }
    }

    /**
     * Retourne les métadonnées (dont l'empreinte SHA-256) d'une sauvegarde sans jamais
     * télécharger le fichier complet : consulte d'abord la base locale, puis lit uniquement
     * le petit fichier compagnon `<nom>.sha256` (~64 octets) sur le backend configuré.
     */
    suspend fun resolveBackupFingerprint(
        callingPackage: String,
        extraSystem: String?,
        targetFilename: String? = null,
        availableFiles: List<WebDavResource>? = null,
    ): Result<BackupFingerprint?> = withContext(Dispatchers.IO) {
        runCatching {
            val safePackage = BackupPathSpec.sanitizePackageId(callingPackage)
            require(safePackage.isNotBlank()) { "Identifiant de package invalide." }
            val safeSystem = BackupPathSpec.sanitizeSystem(extraSystem)
            val files = availableFiles ?: listRemoteFilesForPackage(safePackage, safeSystem).getOrThrow()

            val chosen = if (!targetFilename.isNullOrBlank()) {
                require(BackupPathSpec.isSafeFileName(targetFilename)) { "Nom de fichier demandé invalide." }
                files.firstOrNull { it.name == targetFilename }
            } else {
                files.firstOrNull()
            } ?: return@runCatching null

            val localMatchSha = backupDao.getRecordsForPackage(safePackage)
                .firstOrNull { it.fileName == chosen.name && !it.sha256.isNullOrBlank() }
                ?.let { BackupPathSpec.normalizeSha256Hex(it.sha256) }

            val resolvedSha = localMatchSha ?: readSidecarSha256BestEffort(
                settings = settingsRepository.currentSettings(),
                safeSystem = safeSystem,
                safePackage = safePackage,
                fileName = chosen.name,
            )

            val timestampSeconds = BackupPathSpec.extractUnixTimestampPrefix(chosen.name) ?: 0L
            BackupFingerprint(
                fileName = chosen.name,
                sha256 = resolvedSha,
                sizeBytes = chosen.sizeBytes,
                timestampSeconds = timestampSeconds,
            )
        }
    }

    private suspend fun readSidecarSha256BestEffort(
        settings: VaultSettings,
        safeSystem: String,
        safePackage: String,
        fileName: String,
    ): String? {
        val sidecarRemotePath = BackupPathSpec.sidecarSha256Name(
            BackupPathSpec.buildRemoteFilePath(
                vaultUser = settings.vaultUser,
                system = safeSystem,
                packageId = safePackage,
                fileName = fileName,
                rootFolder = settings.effectiveBackupFolder,
            ),
        )
        val raw = runCatching {
            when (settings.storageMode) {
                StorageMode.LOCAL, StorageMode.SAF_FOLDER -> localVaultStorage.readSidecarSha256(
                    settings = settings,
                    vaultUser = settings.vaultUser,
                    systemName = safeSystem,
                    packageId = safePackage,
                    backupFileName = fileName,
                ).getOrNull()
                StorageMode.S3_COMPATIBLE -> s3StorageClient.downloadSmallText(settings, sidecarRemotePath).getOrNull()
                StorageMode.SMB -> smbStorageClient.downloadSmallText(settings, sidecarRemotePath).getOrNull()
                StorageMode.NFS -> nfsStorageClient.downloadSmallText(settings, sidecarRemotePath).getOrNull()
                StorageMode.WEBDAV, StorageMode.NEXTCLOUD, StorageMode.OWNCLOUD ->
                    webDavClient.downloadSmallText(settings, sidecarRemotePath).getOrNull()
            }
        }.getOrNull()
        return BackupPathSpec.normalizeSha256Hex(raw)
    }

    suspend fun fetchRemoteBackupForPackage(
        callingPackage: String,
        extraSystem: String?,
        targetFilename: String?,
    ): Result<FetchedBackup> = withContext(Dispatchers.IO) {
        val settings = settingsRepository.currentSettings()
        if (!settings.isStorageConfigured) {
            return@withContext Result.failure(IllegalStateException("Stockage Clouded non configuré."))
        }
        val safePackage = BackupPathSpec.sanitizePackageId(callingPackage)
        if (safePackage.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("Identifiant de package invalide."))
        }
        val safeSystem = BackupPathSpec.sanitizeSystem(extraSystem)
        val availableResult = listRemoteFilesForPackage(safePackage, safeSystem)
        if (availableResult.isFailure) {
            return@withContext Result.failure(availableResult.exceptionOrNull()!!)
        }
        val available = availableResult.getOrThrow()
        val chosen = if (!targetFilename.isNullOrBlank()) {
            if (!BackupPathSpec.isSafeFileName(targetFilename)) {
                return@withContext Result.failure(IllegalArgumentException("Nom de fichier demandé invalide."))
            }
            available.firstOrNull { it.name == targetFilename }
                ?: return@withContext Result.failure(
                    BackupNotFoundException("Sauvegarde introuvable : $targetFilename"),
                )
        } else {
            available.firstOrNull()
                ?: return@withContext Result.failure(
                    BackupNotFoundException("Aucune sauvegarde disponible pour $safePackage"),
                )
        }

        cleanupStaleRestoredCache()

        val remotePath = BackupPathSpec.buildRemoteFilePath(
            vaultUser = settings.vaultUser,
            system = safeSystem,
            packageId = safePackage,
            fileName = chosen.name,
            rootFolder = settings.effectiveBackupFolder,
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

        val downloadResult = when (settings.storageMode) {
            StorageMode.LOCAL, StorageMode.SAF_FOLDER -> localVaultStorage.readBackupToFile(
                settings = settings,
                vaultUser = settings.vaultUser,
                systemName = safeSystem,
                packageId = safePackage,
                fileName = chosen.name,
                destinationFile = destinationFile,
            )
            StorageMode.S3_COMPATIBLE -> s3StorageClient.downloadFile(settings, remotePath, destinationFile)
            StorageMode.SMB -> smbStorageClient.downloadFile(settings, remotePath, destinationFile)
            StorageMode.NFS -> nfsStorageClient.downloadFile(settings, remotePath, destinationFile)
            StorageMode.WEBDAV, StorageMode.NEXTCLOUD, StorageMode.OWNCLOUD ->
                webDavClient.downloadFile(settings, remotePath, destinationFile)
        }
        return@withContext if (downloadResult.isSuccess) {
            val size = downloadResult.getOrDefault(destinationFile.length())
            val sha256 = IpcSecurity.sha256File(destinationFile)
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
                    sha256 = sha256,
                ),
            )
            Result.success(
                FetchedBackup(
                    file = destinationFile,
                    sha256 = sha256,
                    sizeBytes = size,
                    timestampSeconds = timestampSeconds,
                ),
            )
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
        val systemDir = BackupPathSpec.buildSystemFolderPath(
            vaultUser = settings.vaultUser,
            system = safeSystem,
            rootFolder = settings.effectiveBackupFolder,
        )
        when (settings.storageMode) {
            StorageMode.LOCAL, StorageMode.SAF_FOLDER -> {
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

            StorageMode.S3_COMPATIBLE -> {
                if (!settings.isS3Configured) {
                    return Result.failure(IllegalStateException("Stockage S3 non configuré."))
                }
                val appDirsResult = s3StorageClient.listObjects(settings, systemDir, delimiter = "/")
                if (appDirsResult.isFailure) {
                    return Result.failure(appDirsResult.exceptionOrNull()!!)
                }
                val groups = mutableListOf<RemoteAppGroup>()
                for (folderName in appDirsResult.getOrThrow().folders) {
                    val pkgId = BackupPathSpec.sanitizePackageId(folderName)
                    if (pkgId.isBlank()) continue
                    val files = s3StorageClient.listObjects(settings, "$systemDir/$pkgId", delimiter = "/")
                        .getOrNull()?.files
                        ?.filter { BackupPathSpec.isSafeFileName(it.name) && !BackupPathSpec.isSidecarFile(it.name) }
                        ?.sortedByDescending { BackupPathSpec.extractUnixTimestampPrefix(it.name) ?: 0L }
                        .orEmpty()
                    groups += RemoteAppGroup(
                        packageId = pkgId,
                        displayName = resolveInstalledAppLabel(pkgId),
                        systemName = safeSystem,
                        files = files,
                    )
                }
                return Result.success(groups.sortedByDescending { it.files.size })
            }

            StorageMode.SMB -> {
                if (!settings.isSmbConfigured) {
                    return Result.failure(IllegalStateException("Partage SMB non configuré."))
                }
                val appDirsResult = smbStorageClient.listDirectory(settings, systemDir)
                if (appDirsResult.isFailure) {
                    return Result.failure(appDirsResult.exceptionOrNull()!!)
                }
                val appDirs = appDirsResult.getOrThrow().filter { it.isDirectory }
                val groups = mutableListOf<RemoteAppGroup>()
                for (dir in appDirs) {
                    val pkgId = BackupPathSpec.sanitizePackageId(dir.name)
                    if (pkgId.isBlank()) continue
                    val files = smbStorageClient.listDirectory(settings, "$systemDir/$pkgId")
                        .getOrDefault(emptyList())
                        .filter {
                            !it.isDirectory &&
                                BackupPathSpec.isSafeFileName(it.name) &&
                                !BackupPathSpec.isSidecarFile(it.name)
                        }
                        .sortedByDescending { BackupPathSpec.extractUnixTimestampPrefix(it.name) ?: 0L }
                    groups += RemoteAppGroup(
                        packageId = pkgId,
                        displayName = resolveInstalledAppLabel(pkgId),
                        systemName = safeSystem,
                        files = files,
                    )
                }
                return Result.success(groups.sortedByDescending { it.files.size })
            }

            StorageMode.NFS -> {
                if (!settings.isNfsConfigured) {
                    return Result.failure(IllegalStateException("Serveur NFS non configuré."))
                }
                val appDirsResult = nfsStorageClient.listDirectory(settings, systemDir)
                if (appDirsResult.isFailure) {
                    return Result.failure(appDirsResult.exceptionOrNull()!!)
                }
                val appDirs = appDirsResult.getOrThrow().filter { it.isDirectory }
                val groups = mutableListOf<RemoteAppGroup>()
                for (dir in appDirs) {
                    val pkgId = BackupPathSpec.sanitizePackageId(dir.name)
                    if (pkgId.isBlank()) continue
                    val files = nfsStorageClient.listDirectory(settings, "$systemDir/$pkgId")
                        .getOrDefault(emptyList())
                        .filter {
                            !it.isDirectory &&
                                BackupPathSpec.isSafeFileName(it.name) &&
                                !BackupPathSpec.isSidecarFile(it.name)
                        }
                        .sortedByDescending { BackupPathSpec.extractUnixTimestampPrefix(it.name) ?: 0L }
                    groups += RemoteAppGroup(
                        packageId = pkgId,
                        displayName = resolveInstalledAppLabel(pkgId),
                        systemName = safeSystem,
                        files = files,
                    )
                }
                return Result.success(groups.sortedByDescending { it.files.size })
            }

            StorageMode.WEBDAV, StorageMode.NEXTCLOUD, StorageMode.OWNCLOUD -> {
                if (!settings.isStorageConfigured) {
                    return Result.failure(IllegalStateException("Serveur ${settings.storageMode.shortLabel} non configuré."))
                }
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
                        .filter {
                            !it.isDirectory &&
                                BackupPathSpec.isSafeFileName(it.name) &&
                                !BackupPathSpec.isSidecarFile(it.name)
                        }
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
        }
    }

    suspend fun deleteRemoteBackup(
        packageId: String,
        systemName: String,
        fileName: String,
    ): Result<Unit> {
        val settings = settingsRepository.currentSettings()
        val remotePath = BackupPathSpec.buildRemoteFilePath(
            vaultUser = settings.vaultUser,
            system = systemName,
            packageId = packageId,
            fileName = fileName,
            rootFolder = settings.effectiveBackupFolder,
        )
        val sidecarPath = BackupPathSpec.sidecarSha256Name(remotePath)
        val result = when (settings.storageMode) {
            StorageMode.LOCAL, StorageMode.SAF_FOLDER -> localVaultStorage.deleteBackup(
                settings = settings,
                vaultUser = settings.vaultUser,
                systemName = systemName,
                packageId = packageId,
                fileName = fileName,
            )
            StorageMode.S3_COMPATIBLE -> s3StorageClient.deleteObject(settings, remotePath)
            StorageMode.SMB -> smbStorageClient.deleteResource(settings, remotePath)
            StorageMode.NFS -> nfsStorageClient.deleteResource(settings, remotePath)
            StorageMode.WEBDAV, StorageMode.NEXTCLOUD, StorageMode.OWNCLOUD ->
                webDavClient.deleteResource(settings, remotePath)
        }
        if (result.isSuccess && settings.storageMode != StorageMode.LOCAL && settings.storageMode != StorageMode.SAF_FOLDER) {
            deleteSidecarBestEffort(settings, sidecarPath)
        }
        return result
    }

    private suspend fun deleteSidecarBestEffort(settings: VaultSettings, sidecarRemotePath: String) {
        runCatching {
            when (settings.storageMode) {
                StorageMode.LOCAL, StorageMode.SAF_FOLDER -> Unit
                StorageMode.S3_COMPATIBLE -> s3StorageClient.deleteObject(settings, sidecarRemotePath)
                StorageMode.SMB -> smbStorageClient.deleteResource(settings, sidecarRemotePath)
                StorageMode.NFS -> nfsStorageClient.deleteResource(settings, sidecarRemotePath)
                StorageMode.WEBDAV, StorageMode.NEXTCLOUD, StorageMode.OWNCLOUD ->
                    webDavClient.deleteResource(settings, sidecarRemotePath)
            }
        }
    }

    suspend fun exportRemoteBackup(
        packageId: String,
        systemName: String,
        fileName: String,
        outputStream: OutputStream,
    ): Result<Long> {
        val settings = settingsRepository.currentSettings()
        val remotePath = BackupPathSpec.buildRemoteFilePath(
            vaultUser = settings.vaultUser,
            system = systemName,
            packageId = packageId,
            fileName = fileName,
            rootFolder = settings.effectiveBackupFolder,
        )
        return when (settings.storageMode) {
            StorageMode.LOCAL, StorageMode.SAF_FOLDER -> localVaultStorage.exportBackupToStream(
                settings = settings,
                vaultUser = settings.vaultUser,
                systemName = systemName,
                packageId = packageId,
                fileName = fileName,
                outputStream = outputStream,
            )
            StorageMode.S3_COMPATIBLE -> s3StorageClient.downloadToOutputStream(settings, remotePath, outputStream)
            StorageMode.SMB -> smbStorageClient.downloadToOutputStream(settings, remotePath, outputStream)
            StorageMode.NFS -> nfsStorageClient.downloadToOutputStream(settings, remotePath, outputStream)
            StorageMode.WEBDAV, StorageMode.NEXTCLOUD, StorageMode.OWNCLOUD ->
                webDavClient.downloadToOutputStream(settings, remotePath, outputStream)
        }
    }

    /**
     * Prépare un Intent de partage Android (ACTION_SEND) via FileProvider pour envoyer
     * une sauvegarde stockée (ou encore en cache local) vers n'importe quelle application.
     */
    suspend fun prepareBackupShareIntent(
        packageId: String,
        systemName: String,
        fileName: String,
        localPathOverride: String? = null,
        remotePathOverride: String? = null,
    ): Result<Intent> = withContext(Dispatchers.IO) {
        runCatching {
            require(BackupPathSpec.isSafeFileName(fileName)) { "Nom de fichier invalide." }
            val exportDir = File(context.cacheDir, "exports").apply { mkdirs() }
            val cutoff = System.currentTimeMillis() - RESTORED_CACHE_TTL_MILLIS
            exportDir.listFiles()?.forEach { file ->
                if (file.isFile && file.lastModified() < cutoff) file.delete()
            }

            val shareFile = File(exportDir, fileName)
            val cachedLocal = localPathOverride?.let { File(it) }?.takeIf { it.exists() && it.isFile }
            if (cachedLocal != null) {
                cachedLocal.inputStream().use { src ->
                    shareFile.outputStream().use { dst ->
                        src.copyTo(dst)
                        dst.flush()
                    }
                }
            } else {
                val settings = settingsRepository.currentSettings()
                val remotePath = remotePathOverride?.takeIf { it.isNotBlank() }
                    ?: BackupPathSpec.buildRemoteFilePath(
                        vaultUser = settings.vaultUser,
                        system = systemName,
                        packageId = packageId,
                        fileName = fileName,
                        rootFolder = settings.effectiveBackupFolder,
                    )
                val downloadResult = when (settings.storageMode) {
                    StorageMode.LOCAL, StorageMode.SAF_FOLDER -> shareFile.outputStream().use { out ->
                        localVaultStorage.exportBackupToStream(
                            settings = settings,
                            vaultUser = settings.vaultUser,
                            systemName = systemName,
                            packageId = packageId,
                            fileName = fileName,
                            outputStream = out,
                        )
                    }
                    StorageMode.S3_COMPATIBLE -> s3StorageClient.downloadFile(settings, remotePath, shareFile)
                    StorageMode.SMB -> smbStorageClient.downloadFile(settings, remotePath, shareFile)
                    StorageMode.NFS -> nfsStorageClient.downloadFile(settings, remotePath, shareFile)
                    StorageMode.WEBDAV, StorageMode.NEXTCLOUD, StorageMode.OWNCLOUD ->
                        webDavClient.downloadFile(settings, remotePath, shareFile)
                }
                downloadResult.getOrThrow()
            }

            val uri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                shareFile,
            )
            Intent(Intent.ACTION_SEND).apply {
                type = "application/octet-stream"
                putExtra(Intent.EXTRA_STREAM, uri)
                putExtra(Intent.EXTRA_SUBJECT, "Sauvegarde Clouded : $fileName")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        }
    }

    suspend fun listRemoteSubdirectories(
        settings: VaultSettings,
        relativePath: String,
    ): Result<List<String>> {
        val clean = relativePath.replace('\\', '/').trim().trim('/')
        if (clean.split('/').any { it == ".." }) {
            return Result.failure(SecurityException("Chemin invalide."))
        }
        return when (settings.storageMode) {
            StorageMode.NEXTCLOUD, StorageMode.OWNCLOUD, StorageMode.WEBDAV ->
                webDavClient.listSubdirectories(settings, clean)
            StorageMode.SMB -> smbStorageClient.listSubdirectories(settings, clean)
            StorageMode.NFS -> nfsStorageClient.listSubdirectories(settings, clean)
            StorageMode.S3_COMPATIBLE -> s3StorageClient.listSubdirectories(settings, clean)
            StorageMode.LOCAL, StorageMode.SAF_FOLDER -> Result.success(emptyList())
        }
    }

    suspend fun createRemoteDirectory(
        settings: VaultSettings,
        relativePath: String,
    ): Result<Unit> {
        val segments = BackupPathSpec.backupFolderSegments(relativePath)
        return when (settings.storageMode) {
            StorageMode.NEXTCLOUD, StorageMode.OWNCLOUD, StorageMode.WEBDAV ->
                webDavClient.ensureDirectoryHierarchy(settings, segments)
            StorageMode.SMB -> smbStorageClient.ensureDirectoryHierarchy(settings, segments)
            StorageMode.NFS -> nfsStorageClient.ensureDirectoryHierarchy(settings, segments)
            StorageMode.S3_COMPATIBLE -> Result.success(Unit) // S3 crée les préfixes virtuellement à l'envoi
            StorageMode.LOCAL, StorageMode.SAF_FOLDER -> Result.success(Unit)
        }
    }

    suspend fun renameUserBackupFolder(
        settings: VaultSettings,
        oldVaultUser: String,
        newVaultUser: String,
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val safeOld = BackupPathSpec.sanitizeUser(oldVaultUser)
            val safeNew = BackupPathSpec.sanitizeUser(newVaultUser)
            val rootFolder = settings.effectiveBackupFolder
            if (safeOld == safeNew) {
                return@runCatching "Nom d'utilisateur inchangé (@$safeNew)."
            }

            val oldRelativeDir = "$rootFolder/$safeOld"
            val newRelativeDir = "$rootFolder/$safeNew"

            val renamed = when (settings.storageMode) {
                StorageMode.LOCAL, StorageMode.SAF_FOLDER ->
                    localVaultStorage.renameUserFolder(settings, safeOld, safeNew)
                StorageMode.WEBDAV, StorageMode.NEXTCLOUD, StorageMode.OWNCLOUD ->
                    webDavClient.renameDirectory(settings, oldRelativeDir, newRelativeDir)
                StorageMode.SMB ->
                    smbStorageClient.renameDirectory(settings, oldRelativeDir, newRelativeDir)
                StorageMode.NFS ->
                    nfsStorageClient.renameDirectory(settings, oldRelativeDir, newRelativeDir)
                StorageMode.S3_COMPATIBLE ->
                    s3StorageClient.renamePrefix(settings, oldRelativeDir, newRelativeDir)
            }.getOrThrow()

            val oldPrefix = "$oldRelativeDir/"
            val newPrefix = "$newRelativeDir/"
            val allRecords = backupDao.getAllRecords()
            var updatedCount = 0
            for (record in allRecords) {
                if (BackupPathSpec.sanitizeUser(record.vaultUser) == safeOld) {
                    val updatedRemote = if (record.remotePath.startsWith(oldPrefix)) {
                        newPrefix + record.remotePath.removePrefix(oldPrefix)
                    } else {
                        record.remotePath
                    }
                    backupDao.updateVaultUserAndRemotePath(
                        id = record.id,
                        vaultUser = safeNew,
                        remotePath = updatedRemote,
                    )
                    updatedCount++
                }
            }

            settingsRepository.updateSettings(settings.copy(vaultUser = safeNew))

            if (renamed) {
                val suffix = if (updatedCount > 0) " ($updatedCount entrée(s) mise(s) à jour)." else "."
                "Dossier renommé en « $newRelativeDir/ »$suffix"
            } else {
                "Nom d'utilisateur changé vers @$safeNew (aucun ancien dossier trouvé)."
            }
        }
    }

    suspend fun enforceRetentionPolicy(
        packageId: String,
        systemName: String = BackupPathSpec.DEFAULT_SYSTEM,
        vaultUser: String = settingsRepository.currentSettings().vaultUser,
    ): Int = withContext(Dispatchers.IO) {
        val settings = settingsRepository.currentSettings()
        val maxKeep = settings.maxBackupsPerApp
        if (maxKeep <= 0) return@withContext 0

        val safePackage = BackupPathSpec.sanitizePackageId(packageId)
        val safeSystem = BackupPathSpec.sanitizeSystem(systemName)
        if (safePackage.isBlank()) return@withContext 0

        val filesResult = listRemoteFilesForPackage(safePackage, safeSystem)
        val files = filesResult.getOrNull() ?: return@withContext 0
        if (files.size <= maxKeep) return@withContext 0

        val toDelete = files.drop(maxKeep)
        var deletedCount = 0
        for (file in toDelete) {
            val remotePath = BackupPathSpec.buildRemoteFilePath(
                vaultUser = vaultUser,
                system = safeSystem,
                packageId = safePackage,
                fileName = file.name,
                rootFolder = settings.effectiveBackupFolder,
            )
            val result = when (settings.storageMode) {
                StorageMode.LOCAL, StorageMode.SAF_FOLDER -> localVaultStorage.deleteBackup(
                    settings = settings,
                    vaultUser = vaultUser,
                    systemName = safeSystem,
                    packageId = safePackage,
                    fileName = file.name,
                )
                StorageMode.S3_COMPATIBLE -> s3StorageClient.deleteObject(settings, remotePath)
                StorageMode.SMB -> smbStorageClient.deleteResource(settings, remotePath)
                StorageMode.NFS -> nfsStorageClient.deleteResource(settings, remotePath)
                StorageMode.WEBDAV, StorageMode.NEXTCLOUD, StorageMode.OWNCLOUD ->
                    webDavClient.deleteResource(settings, remotePath)
            }
            if (result.isSuccess) {
                if (settings.storageMode != StorageMode.LOCAL && settings.storageMode != StorageMode.SAF_FOLDER) {
                    deleteSidecarBestEffort(settings, BackupPathSpec.sidecarSha256Name(remotePath))
                }
                deletedCount++
                backupDao.deleteByPackageAndFileName(safePackage, file.name)
            }
        }
        deletedCount
    }

    suspend fun restoreFromJsonExport(export: CloudedJsonExport): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val current = settingsRepository.currentSettings()
            val summary = export.storageSummary
            val restoredMode = runCatching { StorageMode.valueOf(summary.activeMode) }
                .getOrDefault(StorageMode.LOCAL)
            val restoredFreq = summary.defaultScheduleFrequency?.let {
                runCatching { BackupScheduleFrequency.valueOf(it) }.getOrNull()
            } ?: current.defaultScheduleFrequency

            val updatedSettings = current.copy(
                vaultUser = BackupPathSpec.sanitizeUser(export.vaultUser),
                backupFolder = summary.backupFolder?.let { BackupPathSpec.sanitizeBackupFolder(it) } ?: current.backupFolder,
                storageMode = restoredMode,
                webDavUrl = summary.webDavUrl ?: current.webDavUrl,
                nextcloudUrl = summary.nextcloudUrl ?: current.nextcloudUrl,
                owncloudUrl = summary.owncloudUrl ?: current.owncloudUrl,
                smbHost = summary.smbHost ?: current.smbHost,
                smbPort = summary.smbPort ?: current.smbPort,
                smbShare = summary.smbShare ?: current.smbShare,
                smbDomain = summary.smbDomain ?: current.smbDomain,
                nfsHost = summary.nfsHost ?: current.nfsHost,
                nfsExport = summary.nfsExport ?: current.nfsExport,
                s3Endpoint = summary.s3Endpoint ?: current.s3Endpoint,
                s3Bucket = summary.s3Bucket ?: current.s3Bucket,
                s3Region = summary.s3Region ?: current.s3Region,
                s3Prefix = summary.s3Prefix ?: current.s3Prefix,
                s3ForcePathStyle = summary.s3ForcePathStyle ?: current.s3ForcePathStyle,
                autoApproveNewApps = summary.autoApproveNewApps,
                wifiOnly = summary.wifiOnly,
                defaultScheduleFrequency = restoredFreq,
                maxBackupsPerApp = (summary.maxBackupsPerApp ?: current.maxBackupsPerApp).coerceIn(0, 1000),
                onboardingCompleted = true,
            )
            settingsRepository.updateSettings(updatedSettings)

            var restoredPolicies = 0
            for (item in export.appPolicies) {
                val safePkg = BackupPathSpec.sanitizePackageId(item.packageName)
                if (safePkg.isBlank()) continue
                val approval = runCatching { AppApprovalStatus.valueOf(item.status) }
                    .getOrDefault(AppApprovalStatus.PENDING_APPROVAL)
                val frequency = runCatching { BackupScheduleFrequency.valueOf(item.scheduleFrequency) }
                    .getOrDefault(restoredFreq)
                val entity = AppPolicyEntity(
                    packageName = safePkg,
                    appLabel = item.appLabel.ifBlank { resolveInstalledAppLabel(safePkg) },
                    status = approval,
                    signingCertSha256 = item.signingCertSha256,
                    lastInteractionMillis = item.lastInteractionMillis,
                    scheduleFrequency = frequency,
                    lastAutoBackupAtMillis = item.lastAutoBackupAtMillis,
                    lastRequestStatus = item.lastRequestStatus,
                    securityAlertMessage = item.securityAlertMessage,
                )
                policyDao.upsert(entity)
                if (approval == AppApprovalStatus.ALLOWED && !entity.signingCertSha256.isNullOrBlank()) {
                    BackupRequestWorker.schedule(context, safePkg, frequency)
                }
                restoredPolicies++
            }

            val existingKeys = backupDao.getAllRecords()
                .map { "${it.callingPackage}|${it.fileName}|${it.timestampSeconds}" }
                .toMutableSet()
            var restoredTransfers = 0
            for (item in export.transfers) {
                val key = "${item.callingPackage}|${item.fileName}|${item.timestampSeconds}"
                if (key in existingKeys) continue
                val direction = runCatching { TransferDirection.valueOf(item.direction) }
                    .getOrDefault(TransferDirection.UPLOAD)
                val status = runCatching { TransferStatus.valueOf(item.status) }
                    .getOrDefault(TransferStatus.SYNCED)
                backupDao.insert(
                    BackupRecord(
                        direction = direction,
                        status = status,
                        fileName = item.fileName,
                        callingPackage = item.callingPackage,
                        appName = item.appName,
                        systemName = item.systemName,
                        vaultUser = item.vaultUser,
                        remotePath = item.remotePath,
                        localPath = null,
                        fileSizeBytes = item.fileSizeBytes,
                        timestampSeconds = item.timestampSeconds,
                        sha256 = item.sha256,
                        errorMessage = item.errorMessage,
                        updatedAtMillis = item.updatedAtMillis,
                    ),
                )
                existingKeys.add(key)
                restoredTransfers++
            }

            "Profil @${updatedSettings.vaultUser} rétabli ($restoredPolicies app(s), $restoredTransfers entrée(s))."
        }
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

    private fun cleanupStaleRestoredCache() {
        val cutoff = System.currentTimeMillis() - RESTORED_CACHE_TTL_MILLIS
        runCatching {
            restoredCacheDir.walkBottomUp().forEach { file ->
                if (file.isFile && file.lastModified() < cutoff) {
                    file.delete()
                }
            }
        }
    }

    private fun copyUriToFileWithLimitAndSha256(
        uri: Uri,
        destination: File,
        maxBytes: Long,
    ): Pair<Long, String> {
        destination.parentFile?.mkdirs()
        var total = 0L
        val digest = MessageDigest.getInstance("SHA-256")
        val input = context.contentResolver.openInputStream(uri)
            ?: throw IOException("Impossible d'ouvrir le flux source.")
        input.use { src ->
            destination.outputStream().use { dst ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val count = src.read(buffer)
                    if (count <= 0) break
                    total += count
                    if (total > maxBytes) {
                        throw BackupSizeLimitException(
                            "Taille maximale dépassée (${maxBytes / (1024 * 1024)} Mio).",
                        )
                    }
                    digest.update(buffer, 0, count)
                    dst.write(buffer, 0, count)
                }
                dst.flush()
            }
        }
        val hex = digest.digest().joinToString("") { "%02x".format(it) }
        return total to hex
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

    companion object {
        private const val RESTORED_CACHE_TTL_MILLIS = 24 * 60 * 60 * 1000L
    }
}
