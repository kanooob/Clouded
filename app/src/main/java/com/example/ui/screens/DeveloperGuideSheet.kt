package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.ipc.BackupVaultContract

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DeveloperGuideSheet(
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val context = LocalContext.current
    val cloudedPackage = context.packageName
    val clipboard = LocalClipboardManager.current
    var copiedBlockId by remember { mutableStateOf<String?>(null) }

    val manifestSnippet = remember(cloudedPackage) {
        """
        <!-- AndroidManifest.xml de votre application -->
        <queries>
            <package android:name="$cloudedPackage" />
        </queries>

        <application ...>
            <provider
                android:name="androidx.core.content.FileProvider"
                android:authorities="${'$'}{applicationId}.fileprovider"
                android:exported="false"
                android:grantUriPermissions="true">
                <meta-data
                    android:name="android.support.FILE_PROVIDER_PATHS"
                    android:resource="@xml/file_paths" />
            </provider>
        </application>

        <!-- res/xml/file_paths.xml -->
        <?xml version="1.0" encoding="utf-8"?>
        <paths>
            <cache-path name="backups" path="backups/" />
            <files-path name="backup_files" path="backups/" />
        </paths>
        """.trimIndent()
    }

    val depositSnippet = remember(cloudedPackage) {
        """
        // 1. Déclarer le launcher (obligatoire pour callingPackage)
        val depositLauncher = rememberLauncherForActivityResult(
            ActivityResultContracts.StartActivityForResult()
        ) { result ->
            if (result.resultCode == Activity.RESULT_OK) {
                val remoteName = result.data?.getStringExtra("${BackupVaultContract.EXTRA_FILENAME}")
                // Ex: 1734098210-mon_app.zip
            } else {
                val error = result.data?.getStringExtra("${BackupVaultContract.EXTRA_ERROR}")
            }
        }

        // 2. Envoyer le fichier via FileProvider
        val uri = FileProvider.getUriForFile(context, "${'$'}{context.packageName}.fileprovider", backupFile)
        val intent = Intent("${BackupVaultContract.ACTION_DEPOSIT_BACKUP}").apply {
            setPackage("$cloudedPackage")
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra("${BackupVaultContract.EXTRA_APP_NAME}", "mon_app")
            putExtra("${BackupVaultContract.EXTRA_EXTENSION}", "zip")
            putExtra("${BackupVaultContract.EXTRA_SYSTEM}", "android")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        depositLauncher.launch(intent)
        """.trimIndent()
    }

    val fetchSnippet = remember(cloudedPackage) {
        """
        // Lister ou récupérer la dernière sauvegarde (ou un fichier ciblé)
        val fetchLauncher = rememberLauncherForActivityResult(
            ActivityResultContracts.StartActivityForResult()
        ) { result ->
            if (result.resultCode == Activity.RESULT_OK) {
                val list = result.data?.getStringArrayListExtra("${BackupVaultContract.EXTRA_BACKUP_LIST}")
                val restoredUri = result.data?.data
                restoredUri?.let { uri ->
                    context.contentResolver.openInputStream(uri)?.use { input ->
                        // Copier vers votre fichier local restauré
                    }
                }
            }
        }

        val fetchIntent = Intent("${BackupVaultContract.ACTION_FETCH_BACKUP}").apply {
            setPackage("$cloudedPackage")
            putExtra("${BackupVaultContract.EXTRA_SYSTEM}", "android")
            // Optionnel : true pour lister sans télécharger
            // putExtra("${BackupVaultContract.EXTRA_LIST_ONLY}", true)
            // Optionnel : fichier précis (sinon le plus récent)
            // putExtra("${BackupVaultContract.EXTRA_TARGET_FILENAME}", "1734098210-mon_app.zip")
        }
        fetchLauncher.launch(fetchIntent)
        """.trimIndent()
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        modifier = Modifier.testTag("developer_guide_sheet"),
    ) {
        LazyColumn(
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Terminal,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.secondary,
                        )
                        Column {
                            Text(
                                text = "Guide développeur IPC",
                                style = MaterialTheme.typography.titleLarge,
                            )
                            Text(
                                text = "Package cible : $cloudedPackage",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    TextButton(
                        onClick = onDismiss,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("developer_guide_close_button"),
                    ) {
                        Text("Fermer")
                    }
                }
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "Permettez à n'importe quelle application Android de déposer et restaurer ses sauvegardes via Clouded (stockage local sur le téléphone ou WebDAV, sans rien changer côté app cliente).",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            item {
                GuideStepBlock(
                    stepNumber = "1",
                    title = "Déclarer la visibilité et FileProvider",
                    description = "Sur Android 11+, ajoutez <queries> pour voir Clouded, ainsi qu'un FileProvider pour partager vos fichiers sans permission de stockage.",
                    code = manifestSnippet,
                    copied = copiedBlockId == "manifest",
                    onCopy = {
                        clipboard.setText(AnnotatedString(manifestSnippet))
                        copiedBlockId = "manifest"
                    },
                    copyTag = "copy_manifest_snippet",
                )
            }

            item {
                GuideStepBlock(
                    stepNumber = "2",
                    title = "Déposer une sauvegarde (DEPOSIT_BACKUP)",
                    description = "Lancez l'Intent via ActivityResultLauncher (obligatoire pour que Clouded vérifie votre callingPackage) avec l'Uri en lecture seule.",
                    code = depositSnippet,
                    copied = copiedBlockId == "deposit",
                    onCopy = {
                        clipboard.setText(AnnotatedString(depositSnippet))
                        copiedBlockId = "deposit"
                    },
                    copyTag = "copy_deposit_snippet",
                )
            }

            item {
                GuideStepBlock(
                    stepNumber = "3",
                    title = "Lister ou restaurer (FETCH_BACKUP)",
                    description = "Récupérez automatiquement la dernière sauvegarde ou listez les versions disponibles avec EXTRA_LIST_ONLY = true.",
                    code = fetchSnippet,
                    copied = copiedBlockId == "fetch",
                    onCopy = {
                        clipboard.setText(AnnotatedString(fetchSnippet))
                        copiedBlockId = "fetch"
                    },
                    copyTag = "copy_fetch_snippet",
                )
            }

            item {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f)),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Code,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp),
                            )
                            Text(
                                text = "Isolation & Stockage (Local / WebDAV)",
                                style = MaterialTheme.typography.titleMedium,
                            )
                        }
                        Text(
                            text = "Chaque application est strictement confinée à son dossier :",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            text = "backup/[utilisateur]/[système]/[package_appelant]/[unix_ts]-[app].[ext]",
                            style = MaterialTheme.typography.labelSmall,
                        )
                        HorizontalDivider(
                            modifier = Modifier.padding(vertical = 4.dp),
                            color = MaterialTheme.colorScheme.outline.copy(alpha = 0.4f),
                        )
                        Text(
                            text = "Retours : Activity.RESULT_OK (EXTRA_FILENAME / data Uri / EXTRA_BACKUP_LIST) ou RESULT_CANCELED (EXTRA_ERROR).",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                Spacer(modifier = Modifier.height(24.dp))
            }
        }
    }
}

@Composable
private fun GuideStepBlock(
    stepNumber: String,
    title: String,
    description: String,
    code: String,
    copied: Boolean,
    onCopy: () -> Unit,
    copyTag: String,
) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.55f)),
        color = MaterialTheme.colorScheme.surface,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = MaterialTheme.colorScheme.primary,
                ) {
                    Text(
                        text = stepNumber,
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp),
                    )
                }
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                    modifier = Modifier.weight(1f),
                )
            }

            Text(
                text = description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = code,
                    style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier
                        .horizontalScroll(rememberScrollState())
                        .padding(12.dp),
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
            ) {
                OutlinedButton(
                    onClick = onCopy,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag(copyTag),
                ) {
                    Icon(
                        imageVector = if (copied) Icons.Rounded.Check else Icons.Rounded.ContentCopy,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(if (copied) "Copié" else "Copier le code")
                }
            }
        }
    }
}
