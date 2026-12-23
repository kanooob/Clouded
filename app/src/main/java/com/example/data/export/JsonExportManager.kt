package com.example.data.export

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import com.example.BuildConfig
import com.example.data.local.AppPolicyEntity
import com.example.data.local.BackupRecord
import com.example.data.local.TransferDirection
import com.example.data.local.TransferStatus
import com.example.data.prefs.StorageMode
import com.example.data.prefs.VaultSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

@Serializable
data class CloudedJsonExport(
    val format: String = "clouded_export",
    val schemaVersion: Int = 1,
    val appVersion: String = BuildConfig.VERSION_NAME,
    val exportedAtMillis: Long,
    val exportedAtIso: String,
    val vaultUser: String,
    val storageSummary: StorageExportSummary,
    val summary: ExportMetricsSummary,
    val transfers: List<TransferExportItem> = emptyList(),
    val appPolicies: List<AppPolicyExportItem> = emptyList(),
)

@Serializable
data class StorageExportSummary(
    val activeMode: String,
    val activeModeLabel: String,
    val isConfigured: Boolean,
    val wifiOnly: Boolean,
    val autoApproveNewApps: Boolean,
    val webDavUrl: String? = null,
    val hasWebDavCredentials: Boolean = false,
    val backupFolder: String? = null,
    val nextcloudUrl: String? = null,
    val hasNextcloudCredentials: Boolean = false,
    val owncloudUrl: String? = null,
    val hasOwncloudCredentials: Boolean = false,
    val smbHost: String? = null,
    val smbPort: Int? = null,
    val smbShare: String? = null,
    val smbDomain: String? = null,
    val hasSmbCredentials: Boolean = false,
    val nfsHost: String? = null,
    val nfsExport: String? = null,
    val s3Endpoint: String? = null,
    val s3Bucket: String? = null,
    val s3Region: String? = null,
    val s3Prefix: String? = null,
    val s3ForcePathStyle: Boolean? = null,
    val hasS3Credentials: Boolean = false,
    val hasSafFolderConfigured: Boolean = false,
    val defaultScheduleFrequency: String? = null,
    val maxBackupsPerApp: Int? = null,
)

@Serializable
data class ExportMetricsSummary(
    val totalTransfers: Int,
    val syncedCount: Int,
    val pendingCount: Int,
    val inProgressCount: Int,
    val errorCount: Int,
    val uploadsCount: Int,
    val downloadsCount: Int,
    val totalBytesTransferred: Long,
    val totalAppPolicies: Int,
)

@Serializable
data class TransferExportItem(
    val id: Long,
    val direction: String,
    val status: String,
    val fileName: String,
    val callingPackage: String,
    val appName: String,
    val systemName: String,
    val vaultUser: String,
    val remotePath: String,
    val fileSizeBytes: Long,
    val timestampSeconds: Long,
    val timestampIso: String,
    val sha256: String? = null,
    val errorMessage: String? = null,
    val updatedAtMillis: Long,
)

@Serializable
data class AppPolicyExportItem(
    val packageName: String,
    val appLabel: String,
    val status: String,
    val signingCertSha256: String? = null,
    val scheduleFrequency: String,
    val lastInteractionMillis: Long,
    val lastAutoBackupAtMillis: Long? = null,
    val lastRequestStatus: String? = null,
    val securityAlertMessage: String? = null,
)

object JsonExportManager {

    private val prettyJson = Json {
        prettyPrint = true
        encodeDefaults = true
        explicitNulls = false
    }

    private val parseJson = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    const val CURRENT_SCHEMA_VERSION = 1
    const val MAX_IMPORT_BYTES = 5L * 1024L * 1024L

    fun suggestedFileName(prefix: String = "clouded-export"): String {
        val formatter = SimpleDateFormat("yyyyMMdd-HHmm", Locale.US)
        return "$prefix-${formatter.format(Date())}.json"
    }

    fun readJsonWithLimit(
        inputStream: InputStream,
        maxBytes: Long = MAX_IMPORT_BYTES,
    ): String {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(16 * 1024)
        var total = 0L
        while (true) {
            val read = inputStream.read(buffer)
            if (read <= 0) break
            total += read
            if (total > maxBytes) {
                throw IllegalArgumentException(
                    "Fichier JSON trop volumineux (limite : ${maxBytes / (1024 * 1024)} Mio).",
                )
            }
            out.write(buffer, 0, read)
        }
        return out.toString(Charsets.UTF_8.name())
    }

    fun parseExportJson(jsonContent: String): Result<CloudedJsonExport> = runCatching {
        val byteCount = jsonContent.toByteArray(Charsets.UTF_8).size.toLong()
        require(byteCount <= MAX_IMPORT_BYTES) {
            "Fichier JSON trop volumineux (limite : ${MAX_IMPORT_BYTES / (1024 * 1024)} Mio)."
        }
        val parsed = parseJson.decodeFromString<CloudedJsonExport>(jsonContent.trim())
        require(parsed.format == "clouded_export") {
            "Ce fichier n'est pas une sauvegarde JSON Clouded valide."
        }
        require(parsed.schemaVersion in 1..CURRENT_SCHEMA_VERSION) {
            "Version de schéma JSON non prise en charge (v${parsed.schemaVersion}, max supportée : v$CURRENT_SCHEMA_VERSION)."
        }
        require(parsed.vaultUser.isNotBlank()) {
            "Le fichier JSON ne contient pas de nom d'utilisateur de coffre valide."
        }
        require(StorageMode.entries.any { it.name == parsed.storageSummary.activeMode }) {
            "Mode de stockage inconnu dans l'export JSON : ${parsed.storageSummary.activeMode}."
        }
        parsed
    }

    suspend fun readJsonFromUri(
        context: Context,
        sourceUri: Uri,
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val stream = context.contentResolver.openInputStream(sourceUri)
                ?: throw IllegalStateException("Impossible d'ouvrir le fichier sélectionné.")
            stream.use { input ->
                readJsonWithLimit(input, MAX_IMPORT_BYTES)
            }
        }
    }

    /**
     * Génère le payload JSON structuré sans jamais exposer de mots de passe, clés S3 ou jetons IPC.
     */
    fun buildExportJson(
        settings: VaultSettings,
        transfers: List<BackupRecord>,
        policies: List<AppPolicyEntity>,
        includeTransfers: Boolean = true,
        includePolicies: Boolean = true,
    ): String {
        val now = System.currentTimeMillis()
        val exportTransfers = if (includeTransfers) {
            transfers.map { record ->
                TransferExportItem(
                    id = record.id,
                    direction = record.direction.name,
                    status = record.status.name,
                    fileName = record.fileName,
                    callingPackage = record.callingPackage,
                    appName = record.appName,
                    systemName = record.systemName,
                    vaultUser = record.vaultUser,
                    remotePath = record.remotePath,
                    fileSizeBytes = record.fileSizeBytes,
                    timestampSeconds = record.timestampSeconds,
                    timestampIso = formatIso(record.timestampSeconds * 1000L),
                    sha256 = record.sha256,
                    errorMessage = record.errorMessage,
                    updatedAtMillis = record.updatedAtMillis,
                )
            }
        } else {
            emptyList()
        }

        val exportPolicies = if (includePolicies) {
            policies.map { policy ->
                AppPolicyExportItem(
                    packageName = policy.packageName,
                    appLabel = policy.appLabel,
                    status = policy.status.name,
                    signingCertSha256 = policy.signingCertSha256,
                    scheduleFrequency = policy.scheduleFrequency.name,
                    lastInteractionMillis = policy.lastInteractionMillis,
                    lastAutoBackupAtMillis = policy.lastAutoBackupAtMillis,
                    lastRequestStatus = policy.lastRequestStatus,
                    securityAlertMessage = policy.securityAlertMessage,
                )
            }
        } else {
            emptyList()
        }

        val storageSummary = StorageExportSummary(
            activeMode = settings.storageMode.name,
            activeModeLabel = settings.storageMode.displayName,
            isConfigured = settings.isStorageConfigured,
            wifiOnly = settings.wifiOnly,
            autoApproveNewApps = settings.autoApproveNewApps,
            webDavUrl = settings.webDavUrl.takeIf { it.isNotBlank() },
            hasWebDavCredentials = settings.username.isNotBlank() || settings.password.isNotBlank(),
            backupFolder = settings.effectiveBackupFolder,
            nextcloudUrl = settings.nextcloudUrl.takeIf { it.isNotBlank() },
            hasNextcloudCredentials = settings.nextcloudUsername.isNotBlank() || settings.nextcloudPassword.isNotBlank(),
            owncloudUrl = settings.owncloudUrl.takeIf { it.isNotBlank() },
            hasOwncloudCredentials = settings.owncloudUsername.isNotBlank() || settings.owncloudPassword.isNotBlank(),
            smbHost = settings.smbHost.takeIf { it.isNotBlank() },
            smbPort = if (settings.smbHost.isNotBlank()) settings.smbPort else null,
            smbShare = settings.smbShare.takeIf { it.isNotBlank() },
            smbDomain = settings.smbDomain.takeIf { it.isNotBlank() },
            hasSmbCredentials = settings.smbUsername.isNotBlank() || settings.smbPassword.isNotBlank(),
            nfsHost = settings.nfsHost.takeIf { it.isNotBlank() },
            nfsExport = settings.nfsExport.takeIf { it.isNotBlank() },
            s3Endpoint = settings.s3Endpoint.takeIf { it.isNotBlank() },
            s3Bucket = settings.s3Bucket.takeIf { it.isNotBlank() },
            s3Region = settings.s3Region.takeIf { settings.storageMode == StorageMode.S3_COMPATIBLE || settings.s3Endpoint.isNotBlank() },
            s3Prefix = settings.s3Prefix.takeIf { it.isNotBlank() },
            s3ForcePathStyle = if (settings.s3Endpoint.isNotBlank()) settings.s3ForcePathStyle else null,
            hasS3Credentials = settings.s3AccessKey.isNotBlank() && settings.s3SecretKey.isNotBlank(),
            hasSafFolderConfigured = settings.isSafConfigured,
            defaultScheduleFrequency = settings.defaultScheduleFrequency.name,
            maxBackupsPerApp = settings.maxBackupsPerApp,
        )

        val summary = ExportMetricsSummary(
            totalTransfers = exportTransfers.size,
            syncedCount = if (includeTransfers) transfers.count { it.status == TransferStatus.SYNCED } else 0,
            pendingCount = if (includeTransfers) transfers.count { it.status == TransferStatus.PENDING } else 0,
            inProgressCount = if (includeTransfers) transfers.count { it.status == TransferStatus.IN_PROGRESS } else 0,
            errorCount = if (includeTransfers) transfers.count { it.status == TransferStatus.ERROR } else 0,
            uploadsCount = if (includeTransfers) transfers.count { it.direction == TransferDirection.UPLOAD } else 0,
            downloadsCount = if (includeTransfers) transfers.count { it.direction == TransferDirection.DOWNLOAD } else 0,
            totalBytesTransferred = if (includeTransfers) transfers.sumOf { it.fileSizeBytes } else 0L,
            totalAppPolicies = exportPolicies.size,
        )

        val payload = CloudedJsonExport(
            exportedAtMillis = now,
            exportedAtIso = formatIso(now),
            vaultUser = settings.vaultUser,
            storageSummary = storageSummary,
            summary = summary,
            transfers = exportTransfers,
            appPolicies = exportPolicies,
        )
        return prettyJson.encodeToString(payload)
    }

    suspend fun writeJsonToUri(
        context: Context,
        destinationUri: Uri,
        jsonContent: String,
    ): Result<Long> = withContext(Dispatchers.IO) {
        runCatching {
            val bytes = jsonContent.toByteArray(Charsets.UTF_8)
            val stream = context.contentResolver.openOutputStream(destinationUri, "wt")
                ?: throw IllegalStateException("Impossible d'ouvrir la destination choisie.")
            stream.use { output ->
                output.write(bytes)
                output.flush()
            }
            bytes.size.toLong()
        }
    }

    suspend fun createShareIntent(
        context: Context,
        jsonContent: String,
        fileName: String = suggestedFileName(),
    ): Result<Intent> = withContext(Dispatchers.IO) {
        runCatching {
            val exportDir = File(context.cacheDir, "exports").apply { mkdirs() }
            // Nettoyage des exports temporaires précédents
            exportDir.listFiles()?.forEach { file ->
                if (file.isFile && System.currentTimeMillis() - file.lastModified() > 24L * 60 * 60 * 1000L) {
                    file.delete()
                }
            }
            val safeName = if (fileName.endsWith(".json", ignoreCase = true)) fileName else "$fileName.json"
            val tempFile = File(exportDir, safeName)
            tempFile.writeText(jsonContent, Charsets.UTF_8)

            val uri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                tempFile,
            )
            Intent(Intent.ACTION_SEND).apply {
                type = "application/json"
                putExtra(Intent.EXTRA_STREAM, uri)
                putExtra(Intent.EXTRA_SUBJECT, "Export Clouded ($safeName)")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        }
    }

    private fun formatIso(epochMillis: Long): String {
        val formatter = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }
        return formatter.format(Date(epochMillis))
    }
}
