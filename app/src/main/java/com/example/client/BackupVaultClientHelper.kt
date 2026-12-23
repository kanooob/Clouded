package com.example.client

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.core.content.FileProvider
import androidx.core.content.IntentCompat
import com.example.ipc.BackupVaultContract
import java.io.File
import java.nio.charset.StandardCharsets
import java.security.MessageDigest

/**
 * Référence définitive côté application cliente pour intégrer Clouded IPC v3.
 * Aucune permission de stockage large requise. Authentification mutuelle garantie sur API 24–36.
 */
object BackupVaultClientHelper {

    const val CLOUDED_PACKAGE = "fr.galaxie.clouded"
    const val PROTOCOL_VERSION = BackupVaultContract.PROTOCOL_VERSION

    data class VerifiedBackupRequest(
        val requestToken: String,
        val reason: String,
        val expiresAtMillis: Long,
        val cloudedPackage: String,
    )

    data class BackupMetadata(
        val hasBackup: Boolean,
        val fileName: String?,
        val sha256: String?,
        val sizeBytes: Long,
        val timestampSeconds: Long,
    )

    /**
     * 1. Appairage léger avec Clouded (recommandé dans les paramètres de votre app).
     */
    fun createConnectIntent(
        appName: String,
        system: String = "android",
    ): Intent = Intent(BackupVaultContract.ACTION_CONNECT).apply {
        setPackage(CLOUDED_PACKAGE)
        putExtra(BackupVaultContract.EXTRA_PROTOCOL_VERSION, PROTOCOL_VERSION)
        putExtra(BackupVaultContract.EXTRA_APP_NAME, appName)
        putExtra(BackupVaultContract.EXTRA_SYSTEM, system)
    }

    /**
     * 2. Récupération dès le premier lancement (mode strict respecté).
     * Retourne RESULT_OK avec EXTRA_HAS_BACKUP = false si aucune sauvegarde n'existe encore.
     */
    fun createFirstLaunchRestoreIntent(
        appName: String,
        system: String = "android",
        includeBackupList: Boolean = true,
    ): Intent = Intent(BackupVaultContract.ACTION_FETCH).apply {
        setPackage(CLOUDED_PACKAGE)
        putExtra(BackupVaultContract.EXTRA_PROTOCOL_VERSION, PROTOCOL_VERSION)
        putExtra(BackupVaultContract.EXTRA_APP_NAME, appName)
        putExtra(BackupVaultContract.EXTRA_SYSTEM, system)
        putExtra(BackupVaultContract.EXTRA_INCLUDE_BACKUP_LIST, includeBackupList)
    }

    /**
     * 2b. Récupération d'une sauvegarde précise (ou la plus récente si targetFilename == null).
     */
    fun createFetchIntent(
        appName: String,
        targetFilename: String? = null,
        system: String = "android",
    ): Intent = Intent(BackupVaultContract.ACTION_FETCH).apply {
        setPackage(CLOUDED_PACKAGE)
        putExtra(BackupVaultContract.EXTRA_PROTOCOL_VERSION, PROTOCOL_VERSION)
        putExtra(BackupVaultContract.EXTRA_APP_NAME, appName)
        putExtra(BackupVaultContract.EXTRA_SYSTEM, system)
        if (!targetFilename.isNullOrBlank()) {
            putExtra(BackupVaultContract.EXTRA_TARGET_FILENAME, targetFilename)
        }
    }

    /**
     * 2c. Liste les sauvegardes et renvoie les métadonnées + empreinte SHA-256
     * (de targetFilename ou de la plus récente) sans télécharger le fichier complet.
     */
    fun createListBackupsIntent(
        appName: String,
        system: String = "android",
        targetFilename: String? = null,
    ): Intent = Intent(BackupVaultContract.ACTION_FETCH).apply {
        setPackage(CLOUDED_PACKAGE)
        putExtra(BackupVaultContract.EXTRA_PROTOCOL_VERSION, PROTOCOL_VERSION)
        putExtra(BackupVaultContract.EXTRA_APP_NAME, appName)
        putExtra(BackupVaultContract.EXTRA_SYSTEM, system)
        putExtra(BackupVaultContract.EXTRA_LIST_ONLY, true)
        if (!targetFilename.isNullOrBlank()) {
            putExtra(BackupVaultContract.EXTRA_TARGET_FILENAME, targetFilename)
        }
    }

    /**
     * Extrait les métadonnées d'une sauvegarde renvoyées par ACTION_CONNECT ou ACTION_FETCH
     * (avec ou sans EXTRA_LIST_ONLY = true) pour vérifier si l'app est à jour sans téléchargement.
     */
    fun extractBackupMetadata(resultData: Intent?): BackupMetadata {
        if (resultData == null) {
            return BackupMetadata(false, null, null, 0L, 0L)
        }
        return BackupMetadata(
            hasBackup = resultData.getBooleanExtra(BackupVaultContract.EXTRA_HAS_BACKUP, false),
            fileName = resultData.getStringExtra(BackupVaultContract.EXTRA_FILENAME),
            sha256 = resultData.getStringExtra(BackupVaultContract.EXTRA_SHA256)
                ?.trim()
                ?.takeIf { it.length == 64 }
                ?.lowercase(),
            sizeBytes = resultData.getLongExtra(BackupVaultContract.EXTRA_SIZE_BYTES, 0L),
            timestampSeconds = resultData.getLongExtra(BackupVaultContract.EXTRA_TIMESTAMP_SECONDS, 0L),
        )
    }

    /**
     * Compare en temps constant l'empreinte SHA-256 distante (renvoyée sans télécharger le fichier)
     * avec l'empreinte locale pour savoir si la sauvegarde de l'application est déjà à jour.
     */
    fun isUpToDate(resultData: Intent?, localSha256: String?): Boolean {
        val remoteSha = extractBackupMetadata(resultData).sha256 ?: return false
        val cleanLocal = localSha256?.trim()?.takeIf { it.length == 64 } ?: return false
        return constantTimeEquals(remoteSha, cleanLocal)
    }

    /**
     * 3. Envoi d'une sauvegarde locale vers Clouded (avec contrôle d'intégrité SHA-256).
     */
    fun createDepositIntent(
        context: Context,
        callerFileProviderAuthority: String,
        backupFile: File,
        appName: String,
        extension: String = backupFile.extension.ifBlank { "zip" },
        system: String = "android",
    ): Intent {
        val contentUri: Uri = FileProvider.getUriForFile(
            context,
            callerFileProviderAuthority,
            backupFile,
        )
        val sha256 = sha256File(backupFile)
        return Intent(BackupVaultContract.ACTION_DEPOSIT).apply {
            setPackage(CLOUDED_PACKAGE)
            putExtra(BackupVaultContract.EXTRA_PROTOCOL_VERSION, PROTOCOL_VERSION)
            putExtra(Intent.EXTRA_STREAM, contentUri)
            putExtra(BackupVaultContract.EXTRA_APP_NAME, appName)
            putExtra(BackupVaultContract.EXTRA_EXTENSION, extension)
            putExtra(BackupVaultContract.EXTRA_SYSTEM, system)
            putExtra(BackupVaultContract.EXTRA_SHA256, sha256)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    /**
     * 4a. Vérifie une demande ACTION_REQUEST_BACKUP reçue dans votre BroadcastReceiver.
     * Exige que l'émetteur soit authentifié (PendingIntent + certificat SHA-256 épinglé).
     */
    fun verifyIncomingBackupRequest(
        context: Context,
        intent: Intent,
        pinnedCloudedCertSha256: String,
        sentFromPackageApi34: String? = null,
    ): VerifiedBackupRequest? {
        if (intent.action != BackupVaultContract.ACTION_REQUEST_BACKUP) return null
        if (intent.getIntExtra(BackupVaultContract.EXTRA_PROTOCOL_VERSION, -1) != PROTOCOL_VERSION) {
            return null
        }
        val proof = IntentCompat.getParcelableExtra(
            intent,
            BackupVaultContract.EXTRA_CLOUDED_PROOF,
            PendingIntent::class.java,
        ) ?: return null
        val creatorPackage = proof.creatorPackage ?: return null
        if (creatorPackage != CLOUDED_PACKAGE) return null
        if (!sentFromPackageApi34.isNullOrBlank() && sentFromPackageApi34 != CLOUDED_PACKAGE) {
            return null
        }
        val liveCert = computeSigningCertSha256(context, CLOUDED_PACKAGE) ?: return null
        if (!constantTimeEquals(pinnedCloudedCertSha256, liveCert)) return null

        val token = intent.getStringExtra(BackupVaultContract.EXTRA_REQUEST_TOKEN)?.takeIf { it.isNotBlank() }
            ?: return null
        val expiresAt = intent.getLongExtra(BackupVaultContract.EXTRA_EXPIRES_AT_MILLIS, 0L)
        if (expiresAt > 0L && System.currentTimeMillis() > expiresAt) return null
        val reason = intent.getStringExtra(BackupVaultContract.EXTRA_REASON).orEmpty()

        return VerifiedBackupRequest(
            requestToken = token,
            reason = reason,
            expiresAtMillis = expiresAt,
            cloudedPackage = creatorPackage,
        )
    }

    /**
     * 4b. Construit le broadcast explicite de réponse ACTION_BACKGROUND_DEPOSIT vers Clouded.
     */
    fun createBackgroundDepositReplyIntent(
        context: Context,
        callerFileProviderAuthority: String,
        backupFile: File,
        requestToken: String,
        appName: String,
        extension: String = backupFile.extension.ifBlank { "zip" },
        system: String = "android",
    ): Intent {
        val contentUri: Uri = FileProvider.getUriForFile(
            context,
            callerFileProviderAuthority,
            backupFile,
        )
        val callerProof = PendingIntent.getBroadcast(
            context,
            0,
            Intent(),
            PendingIntent.FLAG_IMMUTABLE,
        )
        return Intent(BackupVaultContract.ACTION_BACKGROUND_DEPOSIT).apply {
            setPackage(CLOUDED_PACKAGE)
            putExtra(BackupVaultContract.EXTRA_PROTOCOL_VERSION, PROTOCOL_VERSION)
            putExtra(Intent.EXTRA_STREAM, contentUri)
            putExtra(BackupVaultContract.EXTRA_CALLER_PROOF, callerProof)
            putExtra(BackupVaultContract.EXTRA_REQUEST_TOKEN, requestToken)
            putExtra(BackupVaultContract.EXTRA_APP_NAME, appName)
            putExtra(BackupVaultContract.EXTRA_EXTENSION, extension)
            putExtra(BackupVaultContract.EXTRA_SYSTEM, system)
            putExtra(BackupVaultContract.EXTRA_SHA256, sha256File(backupFile))
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    /**
     * Extrait et vérifie l'empreinte de Clouded renvoyée lors de CONNECT/DEPOSIT/FETCH
     * pour l'épingler côté application cliente (SharedPreferences / DataStore).
     */
    fun extractCloudedCertSha256(resultData: Intent?): String? =
        resultData?.getStringExtra(BackupVaultContract.EXTRA_CLOUDED_CERT_SHA256)
            ?.takeIf { it.length == 64 }

    /**
     * Copie un fichier restauré retourné par ACTION_FETCH et vérifie son intégrité SHA-256.
     */
    fun copyAndVerifyRestoredBackup(
        context: Context,
        resultData: Intent?,
        destinationFile: File,
    ): Boolean {
        val uri = resultData?.data ?: return false
        val expectedSha = resultData.getStringExtra(BackupVaultContract.EXTRA_SHA256)
        destinationFile.parentFile?.mkdirs()
        val tempFile = File(destinationFile.parentFile, "${destinationFile.name}.part")
        val md = MessageDigest.getInstance("SHA-256")
        try {
            val input = context.contentResolver.openInputStream(uri) ?: return false
            input.use { src ->
                tempFile.outputStream().use { dst ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val read = src.read(buf)
                        if (read <= 0) break
                        md.update(buf, 0, read)
                        dst.write(buf, 0, read)
                    }
                    dst.flush()
                }
            }
            val actualSha = md.digest().joinToString("") { "%02x".format(it) }
            if (!expectedSha.isNullOrBlank() && !constantTimeEquals(expectedSha, actualSha)) {
                tempFile.delete()
                return false
            }
            if (destinationFile.exists()) destinationFile.delete()
            if (!tempFile.renameTo(destinationFile)) {
                tempFile.copyTo(destinationFile, overwrite = true)
                tempFile.delete()
            }
            return true
        } catch (_: Exception) {
            tempFile.delete()
            return false
        }
    }

    fun sha256File(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { src ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val read = src.read(buf)
                if (read <= 0) break
                md.update(buf, 0, read)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    @Suppress("DEPRECATION")
    private fun computeSigningCertSha256(context: Context, packageName: String): String? {
        return try {
            val pm = context.packageManager
            val certs = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val info = pm.getPackageInfo(packageName, PackageManager.GET_SIGNING_CERTIFICATES)
                val si = info.signingInfo ?: return null
                (if (si.hasMultipleSigners()) si.apkContentsSigners else si.signingCertificateHistory)
                    ?.map { it.toByteArray() }.orEmpty()
            } else {
                pm.getPackageInfo(packageName, PackageManager.GET_SIGNATURES)
                    .signatures?.map { it.toByteArray() }.orEmpty()
            }
            if (certs.isEmpty()) return null
            val sorted = certs.map {
                MessageDigest.getInstance("SHA-256").digest(it).joinToString("") { b -> "%02x".format(b) }
            }.distinct().sorted()
            if (sorted.size == 1) sorted.first()
            else MessageDigest.getInstance("SHA-256")
                .digest(sorted.joinToString(":").toByteArray(StandardCharsets.UTF_8))
                .joinToString("") { "%02x".format(it) }
        } catch (_: Exception) {
            null
        }
    }

    private fun constantTimeEquals(a: String, b: String): Boolean = MessageDigest.isEqual(
        a.lowercase().toByteArray(StandardCharsets.UTF_8),
        b.lowercase().toByteArray(StandardCharsets.UTF_8),
    )
}
