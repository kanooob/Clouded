package com.example.data

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.OpenableColumns
import androidx.core.content.FileProvider
import com.example.data.crypto.BackupCipher
import com.example.data.crypto.BackupEncryptionLockedException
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
import com.example.domain.BackupManifest
import com.example.domain.BackupPathSpec
import com.example.ipc.BackupVaultContract
import com.example.ipc.IpcSecurity
import com.example.worker.BackupRequestWorker
import com.example.worker.UploadWorker
import androidx.work.WorkInfo
import androidx.work.WorkManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.security.MessageDigest
import java.util.UUID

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
class BackupQuotaExceededException(message: String) : IOException(message)
class InsufficientSpaceException(message: String) : IOException(message)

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
        allowDeposit: Boolean? = null,
        allowRestore: Boolean? = null,
        allowSchedule: Boolean? = null,
    ) = withContext(Dispatchers.IO) {
        val effectiveCert = if (status == AppApprovalStatus.ALLOWED) {
            pinnedCertSha256 ?: IpcSecurity.computeSigningCertSha256(context, packageName)
        } else {
            null
        }
        val existing = policyDao.getByPackage(packageName)
        if (existing != null) {
            val nextDeposit = allowDeposit ?: existing.allowDeposit
            val nextRestore = allowRestore ?: existing.allowRestore
            val nextSchedule = allowSchedule ?: existing.allowSchedule
            policyDao.updateStatusAndCert(
                packageName = packageName,
                status = status,
                certSha256 = effectiveCert,
                timestamp = System.currentTimeMillis(),
            )
            if (allowDeposit != null || allowRestore != null || allowSchedule != null) {
                policyDao.updateScopes(
                    packageName = packageName,
                    allowDeposit = nextDeposit,
                    allowRestore = nextRestore,
                    allowSchedule = nextSchedule,
                    timestamp = System.currentTimeMillis(),
                )
            }
            if (status == AppApprovalStatus.ALLOWED && !effectiveCert.isNullOrBlank() && nextSchedule) {
                BackupRequestWorker.schedule(context, packageName, existing.scheduleFrequency)
            } else {
                BackupRequestWorker.cancel(context, packageName)
            }
        } else {
            val nextDeposit = allowDeposit ?: true
            val nextRestore = allowRestore ?: true
            val nextSchedule = allowSchedule ?: true
            val created = AppPolicyEntity(
                packageName = packageName,
                appLabel = appLabel,
                status = status,
                signingCertSha256 = effectiveCert,
                lastInteractionMillis = System.currentTimeMillis(),
                allowDeposit = nextDeposit,
                allowRestore = nextRestore,
                allowSchedule = nextSchedule,
            )
            policyDao.upsert(created)
            if (status == AppApprovalStatus.ALLOWED && !effectiveCert.isNullOrBlank() && nextSchedule) {
                BackupRequestWorker.schedule(context, packageName, created.scheduleFrequency)
            }
        }
    }

    suspend fun updateAppScopes(
        packageName: String,
        allowDeposit: Boolean,
        allowRestore: Boolean,
        allowSchedule: Boolean,
    ) = withContext(Dispatchers.IO) {
        val existing = policyDao.getByPackage(packageName) ?: return@withContext
        policyDao.updateScopes(
            packageName = packageName,
            allowDeposit = allowDeposit,
            allowRestore = allowRestore,
            allowSchedule = allowSchedule,
            timestamp = System.currentTimeMillis(),
        )
        if (existing.status == AppApprovalStatus.ALLOWED &&
            !existing.signingCertSha256.isNullOrBlank() &&
            allowSchedule
        ) {
            BackupRequestWorker.schedule(context, packageName, existing.scheduleFrequency)
        } else {
            BackupRequestWorker.cancel(context, packageName)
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
        if (existing.status == AppApprovalStatus.ALLOWED &&
            !existing.signingCertSha256.isNullOrBlank() &&
            existing.allowSchedule
        ) {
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
            val nowMillis = System.currentTimeMillis()
            val timestampSeconds = nowMillis / 1000L
            val resolvedSystem = BackupPathSpec.sanitizeSystem(extraSystem)
            val resolvedLabel = extraAppName?.takeIf { it.isNotBlank() }
                ?: resolveInstalledAppLabel(callingPackage)
            val inferredExtension = extraExtension?.takeIf { it.isNotBlank() }
                ?: inferExtensionFromUri(sourceUri)
            val uniqueSuffix = UUID.randomUUID().toString().replace("-", "").take(4)
            val generatedFileName = BackupPathSpec.buildFileName(
                timestampSeconds = nowMillis,
                appName = resolvedLabel,
                fallbackPackage = safePackage,
                extension = inferredExtension,
                deviceShortId = settings.deviceShortId,
                uniqueSuffix = uniqueSuffix,
            )

            // Contrôle d'espace libre minimal avant staging
            val minFreeBytes = 16L * 1024L * 1024L
            if (pendingUploadsDir.usableSpace in 1L until minFreeBytes) {
                throw InsufficientSpaceException(
                    "Espace libre insuffisant sur l'appareil (moins de 16 Mio disponibles).",
                )
            }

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

            // Déduplication par hash SHA-256 (même app, même appareil, même destination)
            val destMode = settings.storageMode
            val destFingerprint = settings.destinationFingerprint(destMode)
            val existingDuplicate = backupDao.findSyncedDuplicate(
                packageName = safePackage,
                systemName = resolvedSystem,
                vaultUser = settings.vaultUser,
                deviceId = settings.deviceId,
                destinationFingerprint = destFingerprint,
                sha256 = computedSha256,
            )
            if (existingDuplicate != null) {
                localFile.delete()
                return@runCatching existingDuplicate
            }

            val effectiveFileName: String
            val effectiveFileSizeBytes: Long
            if (settings.backupEncryptionEnabled) {
                if (!settings.isBackupEncryptionReady) {
                    localFile.delete()
                    throw BackupEncryptionLockedException(
                        "Chiffrement activé mais verrouillé : déverrouillez votre clé dans les réglages avant de sauvegarder.",
                    )
                }
                val requiredEncSpace = maxOf(minFreeBytes, copiedBytes * 2L)
                if (pendingUploadsDir.usableSpace in 1L until requiredEncSpace) {
                    localFile.delete()
                    throw InsufficientSpaceException(
                        "Espace libre insuffisant pour chiffrer cette sauvegarde (${requiredEncSpace / (1024 * 1024)} Mio requis).",
                    )
                }
                val encryptedTemp = File(pendingUploadsDir, "${safePackage}_$generatedFileName.enc.tmp")
                try {
                    effectiveFileSizeBytes = BackupCipher.encryptFile(
                        sourceFile = localFile,
                        destinationFile = encryptedTemp,
                        masterKeyBase64 = settings.backupEncryptionMasterKeyCachedBase64,
                    )
                    effectiveFileName = if (BackupCipher.isEncryptedFileName(generatedFileName)) {
                        generatedFileName
                    } else {
                        generatedFileName + BackupCipher.ENCRYPTED_FILE_EXTENSION
                    }
                    val finalEncryptedFile = File(pendingUploadsDir, "${safePackage}_$effectiveFileName")
                    localFile.delete()
                    if (finalEncryptedFile.exists()) finalEncryptedFile.delete()
                    if (!encryptedTemp.renameTo(finalEncryptedFile)) {
                        encryptedTemp.copyTo(finalEncryptedFile, overwrite = true)
                        encryptedTemp.delete()
                    }
                } catch (e: Exception) {
                    encryptedTemp.delete()
                    localFile.delete()
                    throw e
                }
            } else {
                effectiveFileName = generatedFileName
                effectiveFileSizeBytes = copiedBytes
            }
            val stagedFile = File(pendingUploadsDir, "${safePackage}_$effectiveFileName")
            val storedSha256 = if (settings.backupEncryptionEnabled) {
                IpcSecurity.sha256File(stagedFile)
            } else {
                computedSha256
            }

            // Contrôle de quota par application
            val policy = policyDao.getByPackage(safePackage)
            val quotaBytes = policy?.maxQuotaBytes ?: 0L
            if (quotaBytes > 0L) {
                val usedBytes = backupDao.getUsedBytesForPackage(safePackage)
                if (usedBytes + effectiveFileSizeBytes > quotaBytes) {
                    stagedFile.delete()
                    throw BackupQuotaExceededException(
                        "Quota dépassé pour $resolvedLabel (${(usedBytes + effectiveFileSizeBytes) / (1024 * 1024)} / ${quotaBytes / (1024 * 1024)} Mio).",
                    )
                }
            }

            val remotePath = BackupPathSpec.buildRemoteFilePath(
                vaultUser = settings.vaultUser,
                system = resolvedSystem,
                packageId = safePackage,
                fileName = effectiveFileName,
                rootFolder = settings.effectiveBackupFolder,
            )

            val record = BackupRecord(
                direction = TransferDirection.UPLOAD,
                status = TransferStatus.PENDING,
                fileName = effectiveFileName,
                callingPackage = safePackage,
                appName = resolvedLabel,
                systemName = resolvedSystem,
                vaultUser = settings.vaultUser,
                remotePath = remotePath,
                localPath = stagedFile.absolutePath,
                fileSizeBytes = effectiveFileSizeBytes,
                timestampSeconds = timestampSeconds,
                sha256 = computedSha256,
                deviceId = settings.deviceId,
                deviceName = settings.effectiveDeviceName,
                destinationMode = destMode.name,
                destinationFingerprint = destFingerprint,
                storedSha256 = storedSha256,
                isEncrypted = settings.backupEncryptionEnabled,
            )
            val insertedId = backupDao.insert(record)
            when (destMode) {
                StorageMode.LOCAL, StorageMode.SAF_FOLDER -> {
                    val saveResult = localVaultStorage.saveBackup(
                        settings = settings,
                        vaultUser = settings.vaultUser,
                        systemName = resolvedSystem,
                        packageId = safePackage,
                        fileName = effectiveFileName,
                        sourceFile = stagedFile,
                    )
                    if (saveResult.isSuccess) {
                        val verifyResult = publishAndVerifyUploadedBackup(
                            settings = settings,
                            record = record.copy(id = insertedId),
                            stagedFile = stagedFile,
                        )
                        if (verifyResult.isSuccess) {
                            stagedFile.delete()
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
                            val err = verifyResult.exceptionOrNull()?.message
                                ?: "Vérification d'intégrité post-sauvegarde échouée."
                            backupDao.updateTransferState(
                                id = insertedId,
                                status = TransferStatus.ERROR,
                                errorMessage = err,
                                localPath = stagedFile.absolutePath,
                            )
                            record.copy(id = insertedId, status = TransferStatus.ERROR, errorMessage = err)
                        }
                    } else {
                        val err = saveResult.exceptionOrNull()?.message ?: "Échec d'écriture sur le stockage local."
                        backupDao.updateTransferState(
                            id = insertedId,
                            status = TransferStatus.ERROR,
                            errorMessage = err,
                            localPath = stagedFile.absolutePath,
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
        val targetMode = record.destinationMode.takeIf { it.isNotBlank() }?.let { modeName ->
            runCatching { StorageMode.valueOf(modeName) }.getOrNull()
        } ?: settings.storageMode
        if (record.destinationFingerprint.isNotBlank() &&
            record.destinationFingerprint != settings.destinationFingerprint(targetMode)
        ) {
            backupDao.updateTransferState(
                id = recordId,
                status = TransferStatus.ERROR,
                errorMessage = "La destination configurée a changé depuis le dépôt ($targetMode). Reconfigurez le serveur d'origine ou redéposez la sauvegarde.",
                localPath = record.localPath,
            )
            return
        }
        val effectiveSettings = if (settings.storageMode == targetMode) {
            settings
        } else {
            settings.copy(storageMode = targetMode)
        }
        when (targetMode) {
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
                    settings = effectiveSettings,
                    vaultUser = record.vaultUser,
                    systemName = record.systemName,
                    packageId = record.callingPackage,
                    fileName = record.fileName,
                    sourceFile = localFile,
                )
                if (saveResult.isSuccess) {
                    val verifyResult = publishAndVerifyUploadedBackup(effectiveSettings, record, localFile)
                    if (verifyResult.isSuccess) {
                        localFile.delete()
                        backupDao.updateTransferState(
                            id = recordId,
                            status = TransferStatus.SYNCED,
                            errorMessage = null,
                            localPath = null,
                        )
                        enforceRetentionPolicy(
                            packageId = record.callingPackage,
                            systemName = record.systemName,
                            vaultUser = record.vaultUser,
                        )
                    } else {
                        backupDao.updateTransferState(
                            id = recordId,
                            status = TransferStatus.ERROR,
                            errorMessage = verifyResult.exceptionOrNull()?.message
                                ?: "Vérification d'intégrité post-sauvegarde échouée.",
                            localPath = record.localPath,
                        )
                    }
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
                        .sortedByDescending { BackupPathSpec.extractTimestampMillis(it.name) }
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
                        .sortedByDescending { BackupPathSpec.extractTimestampMillis(it.name) }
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
                        .sortedByDescending { BackupPathSpec.extractTimestampMillis(it.name) }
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
                            BackupPathSpec.extractTimestampMillis(it.name)
                        }
                }
            }
        }
    }

    /**
     * Publie le manifeste JSON distant (`<fichier>.manifest.json`) et l'empreinte `.sha256`
     * de manière atomique, puis vérifie la présence, la taille et la relecture du manifeste
     * avant d'autoriser le passage à `SYNCED` et l'exécution de la rétention.
     */
    suspend fun publishAndVerifyUploadedBackup(
        settings: VaultSettings,
        record: BackupRecord,
        stagedFile: File,
    ): Result<BackupManifest> = withContext(Dispatchers.IO) {
        runCatching {
            val storedSize = stagedFile.length()
            val storedSha256 = IpcSecurity.sha256File(stagedFile)
            val isEncrypted = BackupCipher.isEncryptedFile(stagedFile)
            val plaintextSha256 = BackupPathSpec.normalizeSha256Hex(record.sha256)
                ?: if (!isEncrypted) storedSha256 else throw BackupIntegrityException(
                    "Empreinte SHA-256 en clair manquante pour la sauvegarde chiffrée.",
                )

            val manifest = BackupManifest(
                fileName = record.fileName,
                packageId = record.callingPackage,
                systemName = record.systemName,
                vaultUser = record.vaultUser,
                deviceId = record.deviceId.ifBlank { settings.deviceId },
                deviceName = record.deviceName.ifBlank { settings.effectiveDeviceName },
                timestampMillis = BackupPathSpec.extractTimestampMillis(record.fileName).takeIf { it > 0L }
                    ?: (record.timestampSeconds * 1000L),
                timestampSeconds = record.timestampSeconds,
                storedSizeBytes = storedSize,
                storedSha256 = storedSha256,
                plaintextSha256 = plaintextSha256,
                encrypted = isEncrypted,
                encryptionFormatVersion = if (isEncrypted) BackupCipher.HEADER_VERSION.toInt() else 0,
            )
            val manifestJson = manifest.toJson()
            val manifestRemotePath = BackupPathSpec.manifestFileName(record.remotePath)
            val sidecarRemotePath = BackupPathSpec.sidecarSha256Name(record.remotePath)

            // 1. Vérifier que le fichier stocké existe et possède la bonne taille (et SHA-256 réel en local/SAF)
            when (settings.storageMode) {
                StorageMode.LOCAL, StorageMode.SAF_FOLDER -> {
                    val (actualSize, actualSha) = localVaultStorage.computeStoredFileStats(
                        settings = settings,
                        vaultUser = record.vaultUser,
                        systemName = record.systemName,
                        packageId = record.callingPackage,
                        fileName = record.fileName,
                    ).getOrThrow()
                    manifest.verifyStored(actualSize, actualSha)
                }
                StorageMode.S3_COMPATIBLE -> {
                    val remoteSize = s3StorageClient.headObjectSize(settings, record.remotePath).getOrThrow()
                    if (remoteSize >= 0L && remoteSize != storedSize) {
                        throw BackupIntegrityException(
                            "Taille S3 vérifiée incohérente (attendu $storedSize, reçu $remoteSize).",
                        )
                    }
                }
                StorageMode.SMB -> {
                    val remoteSize = smbStorageClient.getFileSize(settings, record.remotePath).getOrThrow()
                    if (remoteSize != storedSize) {
                        throw BackupIntegrityException(
                            "Taille SMB vérifiée incohérente (attendu $storedSize, reçu $remoteSize).",
                        )
                    }
                }
                StorageMode.NFS -> {
                    val remoteSize = nfsStorageClient.getFileSize(settings, record.remotePath).getOrThrow()
                    if (remoteSize != storedSize) {
                        throw BackupIntegrityException(
                            "Taille NFS vérifiée incohérente (attendu $storedSize, reçu $remoteSize).",
                        )
                    }
                }
                StorageMode.WEBDAV, StorageMode.NEXTCLOUD, StorageMode.OWNCLOUD -> {
                    val remoteSize = webDavClient.headFileSize(settings, record.remotePath).getOrThrow()
                    if (remoteSize >= 0L && remoteSize != storedSize) {
                        throw BackupIntegrityException(
                            "Taille distante incohérente (attendu $storedSize, reçu $remoteSize).",
                        )
                    }
                }
            }

            // 2. Écrire le manifeste JSON atomiquement (et le .sha256 compagnon pour compatibilité IPC v3)
            when (settings.storageMode) {
                StorageMode.LOCAL, StorageMode.SAF_FOLDER -> {
                    localVaultStorage.saveManifestJson(
                        settings = settings,
                        vaultUser = record.vaultUser,
                        systemName = record.systemName,
                        packageId = record.callingPackage,
                        backupFileName = record.fileName,
                        manifestJson = manifestJson,
                    ).getOrThrow()
                    localVaultStorage.saveSidecarSha256(
                        settings = settings,
                        vaultUser = record.vaultUser,
                        systemName = record.systemName,
                        packageId = record.callingPackage,
                        backupFileName = record.fileName,
                        sha256Hex = plaintextSha256,
                    ).getOrThrow()
                }
                StorageMode.S3_COMPATIBLE -> {
                    s3StorageClient.uploadSmallText(settings, manifestRemotePath, manifestJson).getOrThrow()
                    runCatching { s3StorageClient.uploadSmallText(settings, sidecarRemotePath, plaintextSha256) }
                }
                StorageMode.SMB -> {
                    smbStorageClient.uploadSmallText(settings, manifestRemotePath, manifestJson).getOrThrow()
                    runCatching { smbStorageClient.uploadSmallText(settings, sidecarRemotePath, plaintextSha256) }
                }
                StorageMode.NFS -> {
                    nfsStorageClient.uploadSmallText(settings, manifestRemotePath, manifestJson).getOrThrow()
                    runCatching { nfsStorageClient.uploadSmallText(settings, sidecarRemotePath, plaintextSha256) }
                }
                StorageMode.WEBDAV, StorageMode.NEXTCLOUD, StorageMode.OWNCLOUD -> {
                    webDavClient.uploadSmallText(settings, manifestRemotePath, manifestJson).getOrThrow()
                    runCatching { webDavClient.uploadSmallText(settings, sidecarRemotePath, plaintextSha256) }
                }
            }

            // 3. Relire le manifeste distant et confirmer la concordance
            val readBackRaw = readRemoteManifestRaw(settings, record.vaultUser, record.systemName, record.callingPackage, record.fileName)
                ?: throw BackupIntegrityException("Impossible de relire le manifeste distant après envoi.")
            val readBackManifest = BackupManifest.fromJson(readBackRaw).getOrThrow()
            readBackManifest.verifyStored(storedSize, storedSha256)
            readBackManifest.verifyPlaintext(plaintextSha256)

            readBackManifest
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

    private suspend fun readRemoteManifestRaw(
        settings: VaultSettings,
        vaultUser: String,
        systemName: String,
        packageId: String,
        backupFileName: String,
    ): String? {
        val manifestRemotePath = BackupPathSpec.manifestFileName(
            BackupPathSpec.buildRemoteFilePath(
                vaultUser = vaultUser,
                system = systemName,
                packageId = packageId,
                fileName = backupFileName,
                rootFolder = settings.effectiveBackupFolder,
            ),
        )
        return runCatching {
            when (settings.storageMode) {
                StorageMode.LOCAL, StorageMode.SAF_FOLDER -> localVaultStorage.readManifestJson(
                    settings = settings,
                    vaultUser = vaultUser,
                    systemName = systemName,
                    packageId = packageId,
                    backupFileName = backupFileName,
                ).getOrNull()
                StorageMode.S3_COMPATIBLE -> s3StorageClient.downloadSmallText(settings, manifestRemotePath, maxBytes = 8192).getOrNull()
                StorageMode.SMB -> smbStorageClient.downloadSmallText(settings, manifestRemotePath, maxBytes = 8192).getOrNull()
                StorageMode.NFS -> nfsStorageClient.downloadSmallText(settings, manifestRemotePath, maxBytes = 8192).getOrNull()
                StorageMode.WEBDAV, StorageMode.NEXTCLOUD, StorageMode.OWNCLOUD ->
                    webDavClient.downloadSmallText(settings, manifestRemotePath, maxBytes = 8192).getOrNull()
            }
        }.getOrNull()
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
            val remoteManifest = readRemoteManifestRaw(
                settings = settings,
                vaultUser = settings.vaultUser,
                systemName = safeSystem,
                packageId = safePackage,
                backupFileName = chosen.name,
            )?.let { BackupManifest.fromJson(it).getOrNull() }

            val legacySidecarSha = if (remoteManifest == null) {
                readSidecarSha256BestEffort(
                    settings = settings,
                    safeSystem = safeSystem,
                    safePackage = safePackage,
                    fileName = chosen.name,
                )
            } else {
                null
            }

            // Vérification d'intégrité du fichier téléchargé (chiffré ou non) via le manifeste distant
            if (remoteManifest != null) {
                val downloadedSize = destinationFile.length()
                val downloadedSha = IpcSecurity.sha256File(destinationFile)
                val storedVerify = runCatching {
                    remoteManifest.verifyStored(downloadedSize, downloadedSha)
                }
                if (storedVerify.isFailure) {
                    destinationFile.delete()
                    val integrityErr = BackupIntegrityException(
                        storedVerify.exceptionOrNull()?.message
                            ?: "Vérification d'intégrité avant restauration échouée.",
                    )
                    backupDao.updateTransferState(
                        id = recordId,
                        status = TransferStatus.ERROR,
                        errorMessage = integrityErr.message,
                        localPath = null,
                    )
                    return@withContext Result.failure(integrityErr)
                }
            }

            val finalFile: File
            val finalSize: Long
            if (BackupCipher.isEncryptedFile(destinationFile)) {
                val masterKey = settings.backupEncryptionMasterKeyCachedBase64
                if (masterKey.isBlank()) {
                    destinationFile.delete()
                    val lockedErr = BackupEncryptionLockedException()
                    backupDao.updateTransferState(
                        id = recordId,
                        status = TransferStatus.ERROR,
                        errorMessage = lockedErr.message,
                        localPath = null,
                    )
                    return@withContext Result.failure(lockedErr)
                }
                val plainName = chosen.name.removeSuffix(BackupCipher.ENCRYPTED_FILE_EXTENSION)
                    .ifBlank { chosen.name }
                val decryptedFile = File(packageRestoredDir, plainName)
                val decryptResult = runCatching {
                    BackupCipher.decryptFile(
                        sourceFile = destinationFile,
                        destinationFile = decryptedFile,
                        masterKeyBase64 = masterKey,
                    )
                }
                destinationFile.delete()
                if (decryptResult.isFailure) {
                    val decErr = decryptResult.exceptionOrNull()!!
                    backupDao.updateTransferState(
                        id = recordId,
                        status = TransferStatus.ERROR,
                        errorMessage = decErr.message,
                        localPath = null,
                    )
                    return@withContext Result.failure(decErr)
                }
                finalFile = decryptedFile
                finalSize = decryptResult.getOrThrow()
            } else {
                finalFile = destinationFile
                finalSize = downloadResult.getOrDefault(destinationFile.length())
            }
            val sha256 = IpcSecurity.sha256File(finalFile)

            // Vérification d'intégrité du contenu en clair (manifeste distant ou .sha256 hérité)
            val plaintextCheck = runCatching {
                if (remoteManifest != null) {
                    remoteManifest.verifyPlaintext(sha256)
                } else if (legacySidecarSha != null && !IpcSecurity.constantTimeEquals(legacySidecarSha, sha256)) {
                    throw BackupIntegrityException(
                        "Vérification SHA-256 échouée avant restauration (empreinte .sha256 différente).",
                    )
                }
            }
            if (plaintextCheck.isFailure) {
                finalFile.delete()
                val err = plaintextCheck.exceptionOrNull()!!
                backupDao.updateTransferState(
                    id = recordId,
                    status = TransferStatus.ERROR,
                    errorMessage = err.message,
                    localPath = null,
                )
                return@withContext Result.failure(err)
            }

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
                    localPath = finalFile.absolutePath,
                    fileSizeBytes = finalSize,
                    timestampSeconds = timestampSeconds,
                    sha256 = sha256,
                ),
            )
            Result.success(
                FetchedBackup(
                    file = finalFile,
                    sha256 = sha256,
                    sizeBytes = finalSize,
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
        val manifestPath = BackupPathSpec.manifestFileName(remotePath)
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
            deleteSidecarBestEffort(settings, manifestPath)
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
    ): Result<Long> = withContext(Dispatchers.IO) {
        runCatching {
            val settings = settingsRepository.currentSettings()
            val remotePath = BackupPathSpec.buildRemoteFilePath(
                vaultUser = settings.vaultUser,
                system = systemName,
                packageId = packageId,
                fileName = fileName,
                rootFolder = settings.effectiveBackupFolder,
            )
            val tempDownload = File(restoredCacheDir, "export_${System.nanoTime()}_${fileName.replace('/', '_')}")
            try {
                val dl = when (settings.storageMode) {
                    StorageMode.LOCAL, StorageMode.SAF_FOLDER -> localVaultStorage.readBackupToFile(
                        settings = settings,
                        vaultUser = settings.vaultUser,
                        systemName = systemName,
                        packageId = packageId,
                        fileName = fileName,
                        destinationFile = tempDownload,
                    )
                    StorageMode.S3_COMPATIBLE -> s3StorageClient.downloadFile(settings, remotePath, tempDownload)
                    StorageMode.SMB -> smbStorageClient.downloadFile(settings, remotePath, tempDownload)
                    StorageMode.NFS -> nfsStorageClient.downloadFile(settings, remotePath, tempDownload)
                    StorageMode.WEBDAV, StorageMode.NEXTCLOUD, StorageMode.OWNCLOUD ->
                        webDavClient.downloadFile(settings, remotePath, tempDownload)
                }
                dl.getOrThrow()
                if (BackupCipher.isEncryptedFile(tempDownload)) {
                    val masterKey = settings.backupEncryptionMasterKeyCachedBase64
                    if (masterKey.isBlank()) throw BackupEncryptionLockedException()
                    val tempPlain = File(restoredCacheDir, "export_plain_${System.nanoTime()}")
                    try {
                        val plainSize = BackupCipher.decryptFile(tempDownload, tempPlain, masterKey)
                        tempPlain.inputStream().use { src ->
                            src.copyTo(outputStream, bufferSize = 64 * 1024)
                            outputStream.flush()
                        }
                        plainSize
                    } finally {
                        tempPlain.delete()
                    }
                } else {
                    tempDownload.inputStream().use { src ->
                        val copied = src.copyTo(outputStream, bufferSize = 64 * 1024)
                        outputStream.flush()
                        copied
                    }
                }
            } finally {
                tempDownload.delete()
            }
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

            val settings = settingsRepository.currentSettings()
            var shareFile = File(exportDir, fileName)
            val cachedLocal = localPathOverride?.let { File(it) }?.takeIf { it.exists() && it.isFile }
            if (cachedLocal != null) {
                cachedLocal.inputStream().use { src ->
                    shareFile.outputStream().use { dst ->
                        src.copyTo(dst)
                        dst.flush()
                    }
                }
            } else {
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

            if (BackupCipher.isEncryptedFile(shareFile)) {
                val masterKey = settings.backupEncryptionMasterKeyCachedBase64
                if (masterKey.isBlank()) {
                    shareFile.delete()
                    throw BackupEncryptionLockedException()
                }
                val plainName = fileName.removeSuffix(BackupCipher.ENCRYPTED_FILE_EXTENSION).ifBlank { fileName }
                val decryptedShare = File(exportDir, plainName)
                BackupCipher.decryptFile(shareFile, decryptedShare, masterKey)
                shareFile.delete()
                shareFile = decryptedShare
            }

            val uri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                shareFile,
            )
            Intent(Intent.ACTION_SEND).apply {
                type = "application/octet-stream"
                putExtra(Intent.EXTRA_STREAM, uri)
                putExtra(Intent.EXTRA_SUBJECT, "Sauvegarde Clouded : ${shareFile.name}")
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
        deviceId: String = settingsRepository.currentSettings().deviceId,
    ): Int = withContext(Dispatchers.IO) {
        val settings = settingsRepository.currentSettings()
        val maxKeep = settings.maxBackupsPerApp
        if (maxKeep <= 0) return@withContext 0

        val safePackage = BackupPathSpec.sanitizePackageId(packageId)
        val safeSystem = BackupPathSpec.sanitizeSystem(systemName)
        if (safePackage.isBlank()) return@withContext 0

        val ownerDeviceId = deviceId.trim().ifBlank { settings.deviceId }
        val ownerShortId = BackupPathSpec.sanitizeDeviceShortId(ownerDeviceId)

        val filesResult = listRemoteFilesForPackage(safePackage, safeSystem)
        val files = filesResult.getOrNull() ?: return@withContext 0

        // Rétention strictement par appareil : ne supprime jamais les sauvegardes d'un autre appareil du même coffre.
        val ownedFiles = files.filter { file ->
            val nameDeviceShort = BackupPathSpec.extractDeviceShortId(file.name)
            if (nameDeviceShort != null) {
                nameDeviceShort == ownerShortId
            } else {
                val manifestRaw = readRemoteManifestRaw(settings, vaultUser, safeSystem, safePackage, file.name)
                val manifestDeviceId = manifestRaw?.let {
                    BackupManifest.fromJson(it).getOrNull()?.deviceId
                }.orEmpty()
                manifestDeviceId.isNotBlank() && manifestDeviceId == ownerDeviceId
            }
        }
        if (ownedFiles.size <= maxKeep) return@withContext 0

        val toDelete = ownedFiles.drop(maxKeep)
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
                    deleteSidecarBestEffort(settings, BackupPathSpec.manifestFileName(remotePath))
                }
                deletedCount++
                backupDao.deleteByPackageAndFileName(safePackage, file.name)
            }
        }
        deletedCount
    }

    /**
     * Réconciliation au démarrage des transferts orphelins (PENDING / IN_PROGRESS)
     * qui n'ont plus de job WorkManager actif.
     */
    suspend fun reconcileOrphanedTransfers(): Int = withContext(Dispatchers.IO) {
        val activeRecords = backupDao.getActiveTransfers()
        if (activeRecords.isEmpty()) return@withContext 0

        val workManager = runCatching { WorkManager.getInstance(context) }.getOrNull()
        val settings = settingsRepository.currentSettings()
        var reconciled = 0

        for (record in activeRecords) {
            if (record.direction == TransferDirection.DOWNLOAD) {
                backupDao.updateTransferState(
                    id = record.id,
                    status = TransferStatus.ERROR,
                    errorMessage = "Téléchargement interrompu avant la fin.",
                    localPath = record.localPath,
                )
                reconciled++
                continue
            }

            val hasActiveWork = if (workManager != null) {
                runCatching {
                    workManager.getWorkInfosForUniqueWork("clouded_upload_work_${record.id}").get()
                        .any { info ->
                            info.state == WorkInfo.State.ENQUEUED ||
                                info.state == WorkInfo.State.RUNNING ||
                                info.state == WorkInfo.State.BLOCKED
                        }
                }.getOrDefault(false)
            } else {
                false
            }
            if (hasActiveWork) continue

            val localFile = record.localPath?.let { File(it) }
            if (localFile == null || !localFile.exists()) {
                backupDao.updateTransferState(
                    id = record.id,
                    status = TransferStatus.ERROR,
                    errorMessage = "Transfert interrompu : fichier temporaire introuvable.",
                    localPath = record.localPath,
                )
                reconciled++
            } else {
                backupDao.updateTransferState(
                    id = record.id,
                    status = TransferStatus.PENDING,
                    errorMessage = null,
                    localPath = record.localPath,
                )
                val targetMode = record.destinationMode.takeIf { it.isNotBlank() }?.let { modeName ->
                    runCatching { StorageMode.valueOf(modeName) }.getOrNull()
                } ?: settings.storageMode
                if (targetMode.isRemote) {
                    UploadWorker.enqueue(context, record.id, settings.wifiOnly)
                } else {
                    retryUpload(record.id)
                }
                reconciled++
            }
        }
        reconciled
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
