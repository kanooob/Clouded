package com.example.ui.screens

import android.content.Intent
import android.net.Uri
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
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material3.Button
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
import com.example.data.prefs.VaultSettingsRepository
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

    val aiIntegrationPrompt = remember(cloudedPackage) {
        CloudedIntegrationPrompt.build(cloudedPackage)
    }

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

            <receiver
                android:name=".clouded.CloudedBackupRequestReceiver"
                android:exported="true">
                <intent-filter>
                    <action android:name="${BackupVaultContract.ACTION_REQUEST_BACKUP}" />
                </intent-filter>
            </receiver>
        </application>
        """.trimIndent()
    }

    val firstLaunchFetchSnippet = remember(cloudedPackage) {
        """
        // Restauration dès le premier lancement (mode strict respecté)
        val fetchIntent = Intent("${BackupVaultContract.ACTION_FETCH}").apply {
            setPackage("$cloudedPackage")
            putExtra("${BackupVaultContract.EXTRA_PROTOCOL_VERSION}", ${BackupVaultContract.PROTOCOL_VERSION})
            putExtra("${BackupVaultContract.EXTRA_APP_NAME}", "mon_app")
            putExtra("${BackupVaultContract.EXTRA_SYSTEM}", "android")
            putExtra("${BackupVaultContract.EXTRA_INCLUDE_BACKUP_LIST}", true)
        }
        fetchLauncher.launch(fetchIntent)

        // Dans le callback ActivityResult :
        if (result.resultCode == Activity.RESULT_OK) {
            val cert = result.data?.getStringExtra("${BackupVaultContract.EXTRA_CLOUDED_CERT_SHA256}")
            // Épingler cert localement (SharedPreferences / DataStore)
            val hasBackup = result.data?.getBooleanExtra("${BackupVaultContract.EXTRA_HAS_BACKUP}", false) == true
            if (hasBackup) {
                val uri = result.data?.data ?: return@registerForActivityResult
                val expectedSha = result.data?.getStringExtra("${BackupVaultContract.EXTRA_SHA256}")
                // Copier uri et vérifier son SHA-256 avant de restaurer
            }
            // Si hasBackup == false : appairage réussi, premier lancement vierge !
        } else {
            val code = result.data?.getStringExtra("${BackupVaultContract.EXTRA_ERROR_CODE}")
            val err = result.data?.getStringExtra("${BackupVaultContract.EXTRA_ERROR}")
        }
        """.trimIndent()
    }

    val depositSnippet = remember(cloudedPackage) {
        """
        // Envoyer une sauvegarde avec contrôle d'intégrité SHA-256
        val uri = FileProvider.getUriForFile(context, "${'$'}{context.packageName}.fileprovider", backupFile)
        val intent = Intent("${BackupVaultContract.ACTION_DEPOSIT}").apply {
            setPackage("$cloudedPackage")
            putExtra("${BackupVaultContract.EXTRA_PROTOCOL_VERSION}", ${BackupVaultContract.PROTOCOL_VERSION})
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra("${BackupVaultContract.EXTRA_APP_NAME}", "mon_app")
            putExtra("${BackupVaultContract.EXTRA_EXTENSION}", "zip")
            putExtra("${BackupVaultContract.EXTRA_SYSTEM}", "android")
            putExtra("${BackupVaultContract.EXTRA_SHA256}", sha256File(backupFile))
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        depositLauncher.launch(intent)
        """.trimIndent()
    }

    val checkFingerprintSnippet = remember(cloudedPackage) {
        """
        // Vérifier si l'app est à jour SANS télécharger le fichier complet
        // (fonctionne aussi via ACTION_CONNECT qui renvoie la dernière empreinte)
        val checkIntent = Intent("${BackupVaultContract.ACTION_FETCH}").apply {
            setPackage("$cloudedPackage")
            putExtra("${BackupVaultContract.EXTRA_PROTOCOL_VERSION}", ${BackupVaultContract.PROTOCOL_VERSION})
            putExtra("${BackupVaultContract.EXTRA_APP_NAME}", "mon_app")
            putExtra("${BackupVaultContract.EXTRA_SYSTEM}", "android")
            putExtra("${BackupVaultContract.EXTRA_LIST_ONLY}", true)
            // Optionnel : cibler un fichier précis
            // putExtra("${BackupVaultContract.EXTRA_TARGET_FILENAME}", "1700000000-mon_app.zip")
        }
        checkLauncher.launch(checkIntent)

        // Dans le callback ActivityResult (RESULT_OK) :
        val hasBackup = result.data?.getBooleanExtra("${BackupVaultContract.EXTRA_HAS_BACKUP}", false) == true
        val remoteFile = result.data?.getStringExtra("${BackupVaultContract.EXTRA_FILENAME}")
        val remoteSha256 = result.data?.getStringExtra("${BackupVaultContract.EXTRA_SHA256}") // 64 hex ou null
        val remoteSize = result.data?.getLongExtra("${BackupVaultContract.EXTRA_SIZE_BYTES}", 0L) ?: 0L
        val remoteTs = result.data?.getLongExtra("${BackupVaultContract.EXTRA_TIMESTAMP_SECONDS}", 0L) ?: 0L
        val isUpToDate = hasBackup && remoteSha256 != null &&
            remoteSha256.equals(localSha256, ignoreCase = true)
        // Si !isUpToDate -> lancer ACTION_FETCH sans EXTRA_LIST_ONLY pour télécharger
        """.trimIndent()
    }

    val autoRequestSnippet = remember(cloudedPackage) {
        """
        // A. Appairage léger optionnel (sinon fait au premier FETCH ou DEPOSIT)
        val connectIntent = Intent("${BackupVaultContract.ACTION_CONNECT}").apply {
            setPackage("$cloudedPackage")
            putExtra("${BackupVaultContract.EXTRA_PROTOCOL_VERSION}", ${BackupVaultContract.PROTOCOL_VERSION})
            putExtra("${BackupVaultContract.EXTRA_APP_NAME}", "mon_app")
        }
        connectLauncher.launch(connectIntent)

        // B. Répondre à ACTION_REQUEST_BACKUP (authentification mutuelle API 24–36)
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action != "${BackupVaultContract.ACTION_REQUEST_BACKUP}") return
            if (intent.getIntExtra("${BackupVaultContract.EXTRA_PROTOCOL_VERSION}", -1) != ${BackupVaultContract.PROTOCOL_VERSION}) return
            val cloudedProof = IntentCompat.getParcelableExtra(intent, "${BackupVaultContract.EXTRA_CLOUDED_PROOF}", PendingIntent::class.java) ?: return
            if (cloudedProof.creatorPackage != "$cloudedPackage") return
            // Vérifier aussi que le certificat SHA-256 actif de $cloudedPackage == empreinte épinglée
            val token = intent.getStringExtra("${BackupVaultContract.EXTRA_REQUEST_TOKEN}") ?: return

            val callerProof = PendingIntent.getBroadcast(context, 0, Intent(), PendingIntent.FLAG_IMMUTABLE)
            val uri = FileProvider.getUriForFile(context, "${'$'}{context.packageName}.fileprovider", backupFile)
            val reply = Intent("${BackupVaultContract.ACTION_BACKGROUND_DEPOSIT}").apply {
                setPackage("$cloudedPackage")
                putExtra("${BackupVaultContract.EXTRA_PROTOCOL_VERSION}", ${BackupVaultContract.PROTOCOL_VERSION})
                putExtra(Intent.EXTRA_STREAM, uri)
                putExtra("${BackupVaultContract.EXTRA_CALLER_PROOF}", callerProof)
                putExtra("${BackupVaultContract.EXTRA_REQUEST_TOKEN}", token)
                putExtra("${BackupVaultContract.EXTRA_APP_NAME}", "mon_app")
                putExtra("${BackupVaultContract.EXTRA_EXTENSION}", "zip")
                putExtra("${BackupVaultContract.EXTRA_SHA256}", sha256File(backupFile))
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.sendBroadcast(reply)
        }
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
                                text = "Guide d'intégration IPC v${BackupVaultContract.PROTOCOL_VERSION}",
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
                    text = "Protocole définitif v${BackupVaultContract.PROTOCOL_VERSION} avec authentification mutuelle (signatures SHA-256 épinglées, PendingIntent immuable, mode strict, empreinte compagnon .sha256).",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(modifier = Modifier.height(12.dp))
                Button(
                    onClick = {
                        clipboard.setText(AnnotatedString(aiIntegrationPrompt))
                        copiedBlockId = "ai_prompt"
                    },
                    shape = RoundedCornerShape(14.dp),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .minimumInteractiveComponentSize()
                        .testTag("copy_ai_integration_prompt_button"),
                ) {
                    Icon(
                        imageVector = if (copiedBlockId == "ai_prompt") {
                            Icons.Rounded.Check
                        } else {
                            Icons.Rounded.AutoAwesome
                        },
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = if (copiedBlockId == "ai_prompt") {
                            "Prompt copié dans le presse-papier !"
                        } else {
                            "Copier un prompt pour l'intégrer facilement"
                        },
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                    )
                }
                Spacer(modifier = Modifier.height(10.dp))
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f)),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Lien de téléchargement (GitHub)",
                                style = MaterialTheme.typography.labelMedium,
                            )
                            Text(
                                text = VaultSettingsRepository.GITHUB_RELEASES_URL,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                        OutlinedButton(
                            onClick = {
                                val intent = Intent(
                                    Intent.ACTION_VIEW,
                                    Uri.parse(VaultSettingsRepository.GITHUB_RELEASES_URL),
                                )
                                runCatching { context.startActivity(intent) }
                            },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("guide_open_github_button"),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.OpenInNew,
                                contentDescription = "Ouvrir GitHub",
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    }
                }
            }

            item {
                GuideStepBlock(
                    stepNumber = "1",
                    title = "Manifeste, FileProvider et Receiver",
                    description = "Sur Android 11+, déclarez <queries> pour Clouded, un FileProvider privé (aucune permission de stockage) et le récepteur ACTION_REQUEST_BACKUP.",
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
                    title = "Récupérer dès le 1er lancement (FETCH)",
                    description = "En mode strict, Clouded affiche la validation avec l'empreinte SHA-256 puis renvoie immédiatement la sauvegarde (ou EXTRA_HAS_BACKUP = false si vierge).",
                    code = firstLaunchFetchSnippet,
                    copied = copiedBlockId == "fetch",
                    onCopy = {
                        clipboard.setText(AnnotatedString(firstLaunchFetchSnippet))
                        copiedBlockId = "fetch"
                    },
                    copyTag = "copy_fetch_snippet",
                )
            }

            item {
                GuideStepBlock(
                    stepNumber = "3",
                    title = "Envoyer une sauvegarde (DEPOSIT)",
                    description = "Transmettez l'URI FileProvider en lecture seule avec EXTRA_SHA256 pour un contrôle d'intégrité garanti côté Clouded.",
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
                    stepNumber = "4",
                    title = "Vérifier l'empreinte sans télécharger",
                    description = "Utilisez EXTRA_LIST_ONLY = true (ou ACTION_CONNECT) pour lire l'empreinte SHA-256, la taille et l'horodatage de la sauvegarde depuis son fichier compagnon .sha256 sans rapatrier toute l'archive.",
                    code = checkFingerprintSnippet,
                    copied = copiedBlockId == "check_fingerprint",
                    onCopy = {
                        clipboard.setText(AnnotatedString(checkFingerprintSnippet))
                        copiedBlockId = "check_fingerprint"
                    },
                    copyTag = "copy_check_fingerprint_snippet",
                )
            }

            item {
                GuideStepBlock(
                    stepNumber = "5",
                    title = "Répondre aux demandes Clouded",
                    description = "Vérifiez le PendingIntent Clouded et le certificat épinglé avant de renvoyer le fichier via ACTION_BACKGROUND_DEPOSIT (jeton à usage unique).",
                    code = autoRequestSnippet,
                    copied = copiedBlockId == "auto_request",
                    onCopy = {
                        clipboard.setText(AnnotatedString(autoRequestSnippet))
                        copiedBlockId = "auto_request"
                    },
                    copyTag = "copy_auto_request_snippet",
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
                                text = "Isolation & Sécurité définitive (v${BackupVaultContract.PROTOCOL_VERSION})",
                                style = MaterialTheme.typography.titleMedium,
                            )
                        }
                        Text(
                            text = "Chaque application est strictement confinée à son dossier :",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            text = "backup/[utilisateur]/[système]/[package_vérifié]/[unix_ts]-[app].[ext]",
                            style = MaterialTheme.typography.labelSmall,
                        )
                        Text(
                            text = "Empreinte associée : [unix_ts]-[app].[ext].sha256 (64 caractères hexadécimaux, masquée de la liste des sauvegardes et supprimée automatiquement avec l'archive).",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        HorizontalDivider(
                            modifier = Modifier.padding(vertical = 4.dp),
                            color = MaterialTheme.colorScheme.outline.copy(alpha = 0.4f),
                        )
                        Text(
                            text = "Erreurs normalisées : EXTRA_ERROR_CODE (SIGNATURE_MISMATCH, ACCESS_DENIED, PROTOCOL_MISMATCH, INVALID_URI, INTEGRITY_FAILED, etc.).",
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
