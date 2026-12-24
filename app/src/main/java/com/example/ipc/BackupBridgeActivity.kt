package com.example.ipc

import android.app.Activity
import android.content.ClipData
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.webkit.MimeTypeMap
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.core.content.IntentCompat
import androidx.lifecycle.lifecycleScope
import com.example.BuildConfig
import com.example.CloudedApplication
import com.example.data.BackupIntegrityException
import com.example.data.BackupNotFoundException
import com.example.data.BackupSizeLimitException
import com.example.data.CallerAuthResult
import com.example.data.local.AppApprovalStatus
import com.example.data.local.AppPolicyEntity
import com.example.ui.theme.CloudedTheme
import kotlinx.coroutines.launch
import java.io.File

class BackupBridgeActivity : ComponentActivity() {

    private sealed interface BridgeUiState {
        data object Processing : BridgeUiState
        data class AwaitingApproval(
            val callerPackage: String,
            val appLabel: String,
            val signingCertSha256: String,
            val requestedActionLabel: String,
        ) : BridgeUiState
    }

    private var uiState by mutableStateOf<BridgeUiState>(BridgeUiState.Processing)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val callerPackage = callingPackage
        if (callerPackage.isNullOrBlank()) {
            finishWithError(
                code = BackupVaultContract.ERROR_CALLER_UNVERIFIED,
                message = "Appelant non identifiable : lancez l'Intent via ActivityResultLauncher / startActivityForResult.",
            )
            return
        }
        val activityPkg = callingActivity?.packageName
        if (!activityPkg.isNullOrBlank() && activityPkg != callerPackage) {
            finishWithError(
                code = BackupVaultContract.ERROR_CALLER_UNVERIFIED,
                message = "Incohérence d'identité entre callingPackage et callingActivity.",
            )
            return
        }

        val action = intent?.action
        if (action != BackupVaultContract.ACTION_CONNECT &&
            action != BackupVaultContract.ACTION_DEPOSIT &&
            action != BackupVaultContract.ACTION_FETCH
        ) {
            finishWithError(
                code = BackupVaultContract.ERROR_UNSUPPORTED_ACTION,
                message = "Action IPC v3 non supportée : $action",
            )
            return
        }

        val protocolVersion = intent?.getIntExtra(BackupVaultContract.EXTRA_PROTOCOL_VERSION, -1) ?: -1
        if (protocolVersion != BackupVaultContract.PROTOCOL_VERSION) {
            finishWithError(
                code = BackupVaultContract.ERROR_PROTOCOL_MISMATCH,
                message = "Protocole Clouded v${BackupVaultContract.PROTOCOL_VERSION} requis (reçu : $protocolVersion).",
            )
            return
        }

        setContent {
            CloudedTheme {
                when (val state = uiState) {
                    BridgeUiState.Processing -> {
                        if (action == BackupVaultContract.ACTION_FETCH) {
                            Box(
                                modifier = Modifier.fillMaxSize(),
                                contentAlignment = Alignment.Center,
                            ) {
                                Surface(
                                    shape = RoundedCornerShape(20.dp),
                                    tonalElevation = 6.dp,
                                    color = MaterialTheme.colorScheme.surface,
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 24.dp, vertical = 18.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(22.dp),
                                            strokeWidth = 2.5.dp,
                                        )
                                        Spacer(modifier = Modifier.width(14.dp))
                                        Text(
                                            text = "Récupération Clouded en cours…",
                                            style = MaterialTheme.typography.bodyMedium,
                                        )
                                    }
                                }
                            }
                        }
                    }

                    is BridgeUiState.AwaitingApproval -> {
                        ApprovalPromptDialog(
                            callerPackage = state.callerPackage,
                            appLabel = state.appLabel,
                            signingCertSha256 = state.signingCertSha256,
                            requestedActionLabel = state.requestedActionLabel,
                            onApprove = { allowDeposit, allowRestore, allowSchedule ->
                                lifecycleScope.launch {
                                    val repo = (application as CloudedApplication).container.backupRepository
                                    repo.setAppApproval(
                                        packageName = state.callerPackage,
                                        appLabel = state.appLabel,
                                        status = AppApprovalStatus.ALLOWED,
                                        pinnedCertSha256 = state.signingCertSha256,
                                        allowDeposit = allowDeposit,
                                        allowRestore = allowRestore,
                                        allowSchedule = allowSchedule,
                                    )
                                    uiState = BridgeUiState.Processing
                                    val appDb = (application as CloudedApplication).container.database
                                    val policy = appDb.appPolicyDao().getByPackage(state.callerPackage)
                                    dispatchAction(state.callerPackage, policy)
                                }
                            },
                            onDeny = {
                                lifecycleScope.launch {
                                    val repo = (application as CloudedApplication).container.backupRepository
                                    repo.setAppApproval(
                                        packageName = state.callerPackage,
                                        appLabel = state.appLabel,
                                        status = AppApprovalStatus.DENIED,
                                    )
                                    finishWithError(
                                        code = BackupVaultContract.ERROR_ACCESS_DENIED,
                                        message = "Accès refusé par l'utilisateur pour ${state.callerPackage}.",
                                    )
                                }
                            },
                        )
                    }
                }
            }
        }

        lifecycleScope.launch {
            val repo = (application as CloudedApplication).container.backupRepository
            // Libellé strictement issu de PackageManager, jamais de l'extra fourni par l'appelant.
            val appLabel = repo.resolveInstalledAppLabel(callerPackage)

            when (val auth = repo.verifyCallerOrRegister(callerPackage, appLabel)) {
                is CallerAuthResult.Allowed -> dispatchAction(callerPackage, auth.policy)
                is CallerAuthResult.Denied -> finishWithError(
                    code = BackupVaultContract.ERROR_ACCESS_DENIED,
                    message = auth.message,
                )
                is CallerAuthResult.SignatureMismatch -> finishWithError(
                    code = BackupVaultContract.ERROR_SIGNATURE_MISMATCH,
                    message = "Alerte sécurité : la signature de ${auth.appLabel} ne correspond plus à l'empreinte épinglée.",
                )
                is CallerAuthResult.PendingApproval -> {
                    uiState = BridgeUiState.AwaitingApproval(
                        callerPackage = auth.packageName,
                        appLabel = auth.appLabel,
                        signingCertSha256 = auth.signingCertSha256,
                        requestedActionLabel = describeAction(action),
                    )
                }
            }
        }
    }

    private fun describeAction(action: String?): String = when (action) {
        BackupVaultContract.ACTION_CONNECT -> "Connexion et sauvegarde automatique"
        BackupVaultContract.ACTION_DEPOSIT -> "Envoi d'une sauvegarde vers le coffre"
        BackupVaultContract.ACTION_FETCH -> {
            if (intent?.getBooleanExtra(BackupVaultContract.EXTRA_LIST_ONLY, false) == true) {
                "Vérification des sauvegardes (liste et empreinte SHA-256)"
            } else {
                "Restauration d'une sauvegarde (démarrage / sync)"
            }
        }
        else -> "Accès au coffre"
    }

    private suspend fun dispatchAction(callerPackage: String, policy: AppPolicyEntity?) {
        when (intent?.action) {
            BackupVaultContract.ACTION_CONNECT -> handleConnect(callerPackage)
            BackupVaultContract.ACTION_DEPOSIT -> {
                if (policy != null && !policy.allowDeposit) {
                    finishWithError(
                        code = BackupVaultContract.ERROR_ACCESS_DENIED,
                        message = "Portée « Déposer » désactivée pour ${policy.appLabel} dans Clouded.",
                    )
                    return
                }
                handleDeposit(callerPackage)
            }
            BackupVaultContract.ACTION_FETCH -> {
                val listOnly = intent.getBooleanExtra(BackupVaultContract.EXTRA_LIST_ONLY, false)
                if (!listOnly && policy != null && !policy.allowRestore) {
                    finishWithError(
                        code = BackupVaultContract.ERROR_ACCESS_DENIED,
                        message = "Portée « Restaurer » désactivée pour ${policy.appLabel} dans Clouded.",
                    )
                    return
                }
                handleFetch(callerPackage)
            }
            else -> finishWithError(
                code = BackupVaultContract.ERROR_UNSUPPORTED_ACTION,
                message = "Action inconnue.",
            )
        }
    }

    private suspend fun handleConnect(callerPackage: String) {
        val repo = (application as CloudedApplication).container.backupRepository
        val extraSystem = intent.getStringExtra(BackupVaultContract.EXTRA_SYSTEM)
        val backups = repo.listRemoteFilesForPackage(callerPackage, extraSystem).getOrDefault(emptyList())
        val latestFingerprint = if (backups.isNotEmpty()) {
            repo.resolveBackupFingerprint(
                callingPackage = callerPackage,
                extraSystem = extraSystem,
                availableFiles = backups,
            ).getOrNull()
        } else {
            null
        }

        val resultIntent = Intent().apply {
            putCommonSuccessExtras()
            putExtra(BackupVaultContract.EXTRA_CONNECTED, true)
            putExtra(BackupVaultContract.EXTRA_HAS_BACKUP, backups.isNotEmpty())
            putExtra(BackupVaultContract.EXTRA_BACKUP_COUNT, backups.size)
            latestFingerprint?.let { fp ->
                putExtra(BackupVaultContract.EXTRA_FILENAME, fp.fileName)
                fp.sha256?.let { putExtra(BackupVaultContract.EXTRA_SHA256, it) }
                putExtra(BackupVaultContract.EXTRA_SIZE_BYTES, fp.sizeBytes)
                putExtra(BackupVaultContract.EXTRA_TIMESTAMP_SECONDS, fp.timestampSeconds)
            }
        }
        setResult(Activity.RESULT_OK, resultIntent)
        finish()
    }

    private suspend fun handleDeposit(callerPackage: String) {
        val sourceUri = extractSourceUri(intent)
        if (sourceUri == null) {
            finishWithError(
                code = BackupVaultContract.ERROR_INVALID_URI,
                message = "Aucun flux content:// fourni pour le dépôt.",
            )
            return
        }

        val repo = (application as CloudedApplication).container.backupRepository
        val verifiedAppLabel = repo.resolveInstalledAppLabel(callerPackage)
        val extraExtension = intent.getStringExtra(BackupVaultContract.EXTRA_EXTENSION)
        val extraSystem = intent.getStringExtra(BackupVaultContract.EXTRA_SYSTEM)
        val extraSha256 = intent.getStringExtra(BackupVaultContract.EXTRA_SHA256)

        val result = repo.stageAndEnqueueDeposit(
            sourceUri = sourceUri,
            callingPackage = callerPackage,
            extraAppName = verifiedAppLabel,
            extraExtension = extraExtension,
            extraSystem = extraSystem,
            expectedSha256 = extraSha256,
            verifyCallerOwnership = true,
        )

        if (result.isSuccess) {
            val record = result.getOrThrow()
            val resultIntent = Intent().apply {
                putCommonSuccessExtras()
                putExtra(BackupVaultContract.EXTRA_FILENAME, record.fileName)
                putExtra(BackupVaultContract.EXTRA_SHA256, record.sha256)
                putExtra(BackupVaultContract.EXTRA_SIZE_BYTES, record.fileSizeBytes)
                putExtra(BackupVaultContract.EXTRA_TIMESTAMP_SECONDS, record.timestampSeconds)
            }
            setResult(Activity.RESULT_OK, resultIntent)
            finish()
        } else {
            val err = result.exceptionOrNull()
            val code = when (err) {
                is SecurityException -> BackupVaultContract.ERROR_INVALID_URI
                is BackupIntegrityException -> BackupVaultContract.ERROR_INTEGRITY_FAILED
                is BackupSizeLimitException -> BackupVaultContract.ERROR_SIZE_LIMIT_EXCEEDED
                else -> BackupVaultContract.ERROR_INTERNAL
            }
            finishWithError(
                code = code,
                message = err?.message ?: "Échec lors de la mise en file du dépôt.",
            )
        }
    }

    private suspend fun handleFetch(callerPackage: String) {
        val repo = (application as CloudedApplication).container.backupRepository
        val extraSystem = intent.getStringExtra(BackupVaultContract.EXTRA_SYSTEM)
        val listOnly = intent.getBooleanExtra(BackupVaultContract.EXTRA_LIST_ONLY, false)
        val includeList = intent.getBooleanExtra(BackupVaultContract.EXTRA_INCLUDE_BACKUP_LIST, false)

        val targetFilename = intent.getStringExtra(BackupVaultContract.EXTRA_TARGET_FILENAME)
        if (listOnly) {
            val listResult = repo.listRemoteFilesForPackage(callerPackage, extraSystem)
            if (listResult.isSuccess) {
                val files = listResult.getOrThrow()
                val names = ArrayList(files.map { it.name })
                val fingerprint = if (files.isNotEmpty()) {
                    repo.resolveBackupFingerprint(
                        callingPackage = callerPackage,
                        extraSystem = extraSystem,
                        targetFilename = targetFilename,
                        availableFiles = files,
                    ).getOrNull()
                } else {
                    null
                }
                val hasMatchingBackup = if (!targetFilename.isNullOrBlank()) {
                    fingerprint != null
                } else {
                    names.isNotEmpty()
                }
                val resultIntent = Intent().apply {
                    putCommonSuccessExtras()
                    putExtra(BackupVaultContract.EXTRA_HAS_BACKUP, hasMatchingBackup)
                    putExtra(BackupVaultContract.EXTRA_BACKUP_COUNT, names.size)
                    putStringArrayListExtra(BackupVaultContract.EXTRA_BACKUP_LIST, names)
                    fingerprint?.let { fp ->
                        putExtra(BackupVaultContract.EXTRA_FILENAME, fp.fileName)
                        fp.sha256?.let { putExtra(BackupVaultContract.EXTRA_SHA256, it) }
                        putExtra(BackupVaultContract.EXTRA_SIZE_BYTES, fp.sizeBytes)
                        putExtra(BackupVaultContract.EXTRA_TIMESTAMP_SECONDS, fp.timestampSeconds)
                    }
                }
                setResult(Activity.RESULT_OK, resultIntent)
                finish()
            } else {
                finishWithError(
                    code = BackupVaultContract.ERROR_STORAGE_UNAVAILABLE,
                    message = listResult.exceptionOrNull()?.message ?: "Impossible de lister les sauvegardes.",
                )
            }
            return
        }
        val fetchResult = repo.fetchRemoteBackupForPackage(
            callingPackage = callerPackage,
            extraSystem = extraSystem,
            targetFilename = targetFilename,
        )

        if (fetchResult.isSuccess) {
            val fetched = fetchResult.getOrThrow()
            val downloadedFile = fetched.file
            val authority = "${BuildConfig.APPLICATION_ID}.fileprovider"
            val contentUri = FileProvider.getUriForFile(this, authority, downloadedFile)
            val mimeType = resolveMimeType(downloadedFile)

            grantUriPermission(
                callerPackage,
                contentUri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION,
            )

            val optionalList = if (includeList) {
                ArrayList(
                    repo.listRemoteFilesForPackage(callerPackage, extraSystem)
                        .getOrDefault(emptyList())
                        .map { it.name },
                )
            } else {
                null
            }

            val resultIntent = Intent().apply {
                putCommonSuccessExtras()
                setDataAndType(contentUri, mimeType)
                clipData = ClipData.newRawUri("clouded_backup", contentUri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                putExtra(BackupVaultContract.EXTRA_HAS_BACKUP, true)
                putExtra(BackupVaultContract.EXTRA_FILENAME, downloadedFile.name)
                putExtra(BackupVaultContract.EXTRA_SHA256, fetched.sha256)
                putExtra(BackupVaultContract.EXTRA_SIZE_BYTES, fetched.sizeBytes)
                putExtra(BackupVaultContract.EXTRA_TIMESTAMP_SECONDS, fetched.timestampSeconds)
                if (optionalList != null) {
                    putExtra(BackupVaultContract.EXTRA_BACKUP_COUNT, optionalList.size)
                    putStringArrayListExtra(BackupVaultContract.EXTRA_BACKUP_LIST, optionalList)
                }
            }
            setResult(Activity.RESULT_OK, resultIntent)
            finish()
        } else {
            val err = fetchResult.exceptionOrNull()
            if (err is BackupNotFoundException && targetFilename.isNullOrBlank()) {
                // Premier lancement sans sauvegarde existante : succès propre avec EXTRA_HAS_BACKUP = false
                val resultIntent = Intent().apply {
                    putCommonSuccessExtras()
                    putExtra(BackupVaultContract.EXTRA_HAS_BACKUP, false)
                    putExtra(BackupVaultContract.EXTRA_BACKUP_COUNT, 0)
                    if (includeList) {
                        putStringArrayListExtra(BackupVaultContract.EXTRA_BACKUP_LIST, arrayListOf())
                    }
                }
                setResult(Activity.RESULT_OK, resultIntent)
                finish()
                return
            }

            val code = when (err) {
                is BackupNotFoundException -> BackupVaultContract.ERROR_BACKUP_NOT_FOUND
                is IllegalStateException -> BackupVaultContract.ERROR_STORAGE_UNAVAILABLE
                else -> BackupVaultContract.ERROR_INTERNAL
            }
            finishWithError(
                code = code,
                message = err?.message ?: "Impossible de récupérer la sauvegarde.",
            )
        }
    }

    private fun Intent.putCommonSuccessExtras() {
        putExtra(BackupVaultContract.EXTRA_PROTOCOL_VERSION, BackupVaultContract.PROTOCOL_VERSION)
        putExtra(BackupVaultContract.EXTRA_CLOUDED_PACKAGE, packageName)
        IpcSecurity.ownSigningCertSha256(this@BackupBridgeActivity)?.let { cert ->
            putExtra(BackupVaultContract.EXTRA_CLOUDED_CERT_SHA256, cert)
        }
    }

    private fun extractSourceUri(intent: Intent?): Uri? {
        if (intent == null) return null
        intent.data?.let { return it }
        IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)?.let { return it }
        val clip = intent.clipData
        if (clip != null && clip.itemCount > 0) {
            return clip.getItemAt(0).uri
        }
        return null
    }

    private fun resolveMimeType(file: File): String {
        val ext = file.extension.lowercase()
        return MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)
            ?: "application/octet-stream"
    }

    private fun finishWithError(code: String, message: String) {
        val errIntent = Intent().apply {
            putExtra(BackupVaultContract.EXTRA_PROTOCOL_VERSION, BackupVaultContract.PROTOCOL_VERSION)
            putExtra(BackupVaultContract.EXTRA_ERROR_CODE, code)
            putExtra(BackupVaultContract.EXTRA_ERROR, message)
        }
        setResult(Activity.RESULT_CANCELED, errIntent)
        finish()
    }
}

@Composable
private fun ApprovalPromptDialog(
    callerPackage: String,
    appLabel: String,
    signingCertSha256: String,
    requestedActionLabel: String,
    onApprove: (allowDeposit: Boolean, allowRestore: Boolean, allowSchedule: Boolean) -> Unit,
    onDeny: () -> Unit,
) {
    var allowDeposit by remember { mutableStateOf(true) }
    var allowRestore by remember { mutableStateOf(true) }
    var allowSchedule by remember { mutableStateOf(true) }

    AlertDialog(
        onDismissRequest = onDeny,
        icon = {
            Icon(
                imageVector = Icons.Rounded.Shield,
                contentDescription = "Autorisation de coffre",
                tint = MaterialTheme.colorScheme.primary,
            )
        },
        title = {
            Text(
                text = "Autoriser l'accès au coffre ?",
                style = MaterialTheme.typography.titleLarge,
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "$appLabel demande l'autorisation suivante :",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = requestedActionLabel,
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.padding(10.dp),
                    )
                }
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = callerPackage,
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                        )
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.VerifiedUser,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.secondary,
                                modifier = Modifier.size(14.dp),
                            )
                            Text(
                                text = "SHA-256 : ${IpcSecurity.formatFingerprintShort(signingCertSha256)}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
                Text(
                    text = "Portées autorisées :",
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                )
                ScopeToggleRow(
                    label = "Déposer des sauvegardes",
                    checked = allowDeposit,
                    onCheckedChange = { allowDeposit = it },
                    tag = "bridge_scope_deposit_switch",
                )
                ScopeToggleRow(
                    label = "Restaurer des sauvegardes",
                    checked = allowRestore,
                    onCheckedChange = { allowRestore = it },
                    tag = "bridge_scope_restore_switch",
                )
                ScopeToggleRow(
                    label = "Planifier des demandes auto",
                    checked = allowSchedule,
                    onCheckedChange = { allowSchedule = it },
                    tag = "bridge_scope_schedule_switch",
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = "Mode strict actif : la signature cryptographique sera épinglée et l'application n'aura accès qu'à son propre dossier isolé.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onApprove(allowDeposit, allowRestore, allowSchedule) },
                enabled = allowDeposit || allowRestore || allowSchedule,
                modifier = Modifier.testTag("bridge_approve_button"),
            ) {
                Text("Autoriser")
            }
        },
        dismissButton = {
            OutlinedButton(
                onClick = onDeny,
                modifier = Modifier.testTag("bridge_deny_button"),
            ) {
                Text("Refuser")
            }
        },
    )
}

@Composable
private fun ScopeToggleRow(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    tag: String,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.weight(1f).padding(end = 8.dp),
        )
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = Modifier.testTag(tag),
        )
    }
}
