package com.example.ipc

import android.app.Activity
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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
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
import com.example.data.local.AppApprovalStatus
import com.example.ui.theme.CloudedTheme
import kotlinx.coroutines.launch
import java.io.File

class BackupBridgeActivity : ComponentActivity() {

    private sealed interface BridgeUiState {
        data object Processing : BridgeUiState
        data class AwaitingApproval(
            val callerPackage: String,
            val appLabel: String,
        ) : BridgeUiState
    }

    private var uiState by mutableStateOf<BridgeUiState>(BridgeUiState.Processing)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val callerPackage = callingPackage ?: callingActivity?.packageName
        if (callerPackage.isNullOrBlank()) {
            finishWithError("Appelant non identifiable : utilisez startActivityForResult / ActivityResultLauncher.")
            return
        }

        val action = intent?.action
        if (action != BackupVaultContract.ACTION_DEPOSIT_BACKUP &&
            action != BackupVaultContract.ACTION_FETCH_BACKUP
        ) {
            finishWithError("Action d'Intent non supportée : $action")
            return
        }

        setContent {
            CloudedTheme {
                when (val state = uiState) {
                    BridgeUiState.Processing -> {
                        if (action == BackupVaultContract.ACTION_FETCH_BACKUP) {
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
                            onApprove = {
                                lifecycleScope.launch {
                                    val repo = (application as CloudedApplication).container.backupRepository
                                    repo.setAppApproval(
                                        packageName = state.callerPackage,
                                        appLabel = state.appLabel,
                                        status = AppApprovalStatus.ALLOWED,
                                    )
                                    uiState = BridgeUiState.Processing
                                    dispatchAction(state.callerPackage)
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
                                    finishWithError("Accès refusé par l'utilisateur pour ${state.callerPackage}.")
                                }
                            },
                        )
                    }
                }
            }
        }

        lifecycleScope.launch {
            val repo = (application as CloudedApplication).container.backupRepository
            val appLabel = intent.getStringExtra(BackupVaultContract.EXTRA_APP_NAME)
                ?.takeIf { it.isNotBlank() }
                ?: repo.resolveInstalledAppLabel(callerPackage)

            val policy = repo.getOrRegisterPolicy(callerPackage, appLabel)
            when (policy.status) {
                AppApprovalStatus.ALLOWED -> dispatchAction(callerPackage)
                AppApprovalStatus.DENIED -> finishWithError("Application bloquée par Clouded ($callerPackage).")
                AppApprovalStatus.PENDING_APPROVAL -> {
                    uiState = BridgeUiState.AwaitingApproval(
                        callerPackage = callerPackage,
                        appLabel = appLabel,
                    )
                }
            }
        }
    }

    private suspend fun dispatchAction(callerPackage: String) {
        when (intent?.action) {
            BackupVaultContract.ACTION_DEPOSIT_BACKUP -> handleDeposit(callerPackage)
            BackupVaultContract.ACTION_FETCH_BACKUP -> handleFetch(callerPackage)
            else -> finishWithError("Action inconnue.")
        }
    }

    private suspend fun handleDeposit(callerPackage: String) {
        val sourceUri = extractSourceUri(intent)
        if (sourceUri == null) {
            finishWithError("Aucun fichier (Uri / EXTRA_STREAM) fourni pour le dépôt.")
            return
        }

        val repo = (application as CloudedApplication).container.backupRepository
        val extraAppName = intent.getStringExtra(BackupVaultContract.EXTRA_APP_NAME)
        val extraExtension = intent.getStringExtra(BackupVaultContract.EXTRA_EXTENSION)
        val extraSystem = intent.getStringExtra(BackupVaultContract.EXTRA_SYSTEM)

        val result = repo.stageAndEnqueueDeposit(
            sourceUri = sourceUri,
            callingPackage = callerPackage,
            extraAppName = extraAppName,
            extraExtension = extraExtension,
            extraSystem = extraSystem,
        )

        if (result.isSuccess) {
            val record = result.getOrThrow()
            val resultIntent = Intent().apply {
                putExtra(BackupVaultContract.EXTRA_FILENAME, record.fileName)
            }
            setResult(Activity.RESULT_OK, resultIntent)
            finish()
        } else {
            finishWithError(result.exceptionOrNull()?.message ?: "Échec lors de la mise en file du dépôt.")
        }
    }

    private suspend fun handleFetch(callerPackage: String) {
        val repo = (application as CloudedApplication).container.backupRepository
        val extraSystem = intent.getStringExtra(BackupVaultContract.EXTRA_SYSTEM)
        val listOnly = intent.getBooleanExtra(BackupVaultContract.EXTRA_LIST_ONLY, false)

        if (listOnly) {
            val listResult = repo.listRemoteFilesForPackage(callerPackage, extraSystem)
            if (listResult.isSuccess) {
                val names = ArrayList(listResult.getOrThrow().map { it.name })
                val resultIntent = Intent().apply {
                    putStringArrayListExtra(BackupVaultContract.EXTRA_BACKUP_LIST, names)
                }
                setResult(Activity.RESULT_OK, resultIntent)
                finish()
            } else {
                finishWithError(listResult.exceptionOrNull()?.message ?: "Impossible de lister les sauvegardes.")
            }
            return
        }

        val targetFilename = intent.getStringExtra(BackupVaultContract.EXTRA_TARGET_FILENAME)
        val fetchResult = repo.fetchRemoteBackupForPackage(
            callingPackage = callerPackage,
            extraSystem = extraSystem,
            targetFilename = targetFilename,
        )

        if (fetchResult.isSuccess) {
            val downloadedFile = fetchResult.getOrThrow()
            val authority = "${BuildConfig.APPLICATION_ID}.fileprovider"
            val contentUri = FileProvider.getUriForFile(this, authority, downloadedFile)
            val mimeType = resolveMimeType(downloadedFile)

            grantUriPermission(
                callerPackage,
                contentUri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION,
            )

            val resultIntent = Intent().apply {
                setDataAndType(contentUri, mimeType)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                putExtra(BackupVaultContract.EXTRA_FILENAME, downloadedFile.name)
            }
            setResult(Activity.RESULT_OK, resultIntent)
            finish()
        } else {
            finishWithError(fetchResult.exceptionOrNull()?.message ?: "Impossible de récupérer la sauvegarde.")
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

    private fun finishWithError(message: String) {
        val errIntent = Intent().apply {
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
    onApprove: () -> Unit,
    onDeny: () -> Unit,
) {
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
                    text = "$appLabel souhaite déposer ou restaurer des sauvegardes via Clouded.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = callerPackage,
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                        modifier = Modifier.padding(10.dp),
                    )
                }
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = "L'application aura uniquement accès à son propre répertoire isolé dans votre coffre Clouded.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            Button(
                onClick = onApprove,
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
