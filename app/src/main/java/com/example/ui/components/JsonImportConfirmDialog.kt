package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.HourglassEmpty
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.data.export.CloudedJsonExport
import com.example.data.local.AppApprovalStatus
import com.example.data.remote.TransportSecurity

@Composable
fun JsonImportConfirmDialog(
    export: CloudedJsonExport,
    isImporting: Boolean,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val allowedPolicies = export.appPolicies.filter { it.status == AppApprovalStatus.ALLOWED.name }
    val deniedPolicies = export.appPolicies.filter { it.status == AppApprovalStatus.DENIED.name }
    val pendingPolicies = export.appPolicies.filter {
        it.status != AppApprovalStatus.ALLOWED.name && it.status != AppApprovalStatus.DENIED.name
    }
    val hasInsecureUrl = listOfNotNull(
        export.storageSummary.webDavUrl,
        export.storageSummary.nextcloudUrl,
        export.storageSummary.owncloudUrl,
        export.storageSummary.s3Endpoint,
    ).any { TransportSecurity.isInsecureHttpUrl(it) }

    AlertDialog(
        onDismissRequest = { if (!isImporting) onDismiss() },
        icon = {
            Icon(
                imageVector = if (export.storageSummary.autoApproveNewApps || allowedPolicies.isNotEmpty()) {
                    Icons.Rounded.Warning
                } else {
                    Icons.Rounded.Security
                },
                contentDescription = null,
                tint = if (export.storageSummary.autoApproveNewApps) {
                    MaterialTheme.colorScheme.error
                } else {
                    MaterialTheme.colorScheme.primary
                },
            )
        },
        title = {
            Text("Confirmer l'import JSON")
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 420.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = "Vérifiez attentivement ce qui va être restauré avant d'appliquer ce fichier (schéma v${export.schemaVersion}, Clouded ${export.appVersion}).",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = "Paramètres du coffre",
                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                        )
                        Text(
                            text = "Utilisateur : @${export.vaultUser}",
                            style = MaterialTheme.typography.bodySmall,
                        )
                        Text(
                            text = "Stockage : ${export.storageSummary.activeModeLabel}",
                            style = MaterialTheme.typography.bodySmall,
                        )
                        export.storageSummary.backupFolder?.let {
                            Text("Dossier : $it/", style = MaterialTheme.typography.bodySmall)
                        }
                        export.storageSummary.webDavUrl?.let {
                            Text("WebDAV : $it", style = MaterialTheme.typography.bodySmall)
                        }
                        export.storageSummary.nextcloudUrl?.let {
                            Text("Nextcloud : $it", style = MaterialTheme.typography.bodySmall)
                        }
                        export.storageSummary.owncloudUrl?.let {
                            Text("ownCloud : $it", style = MaterialTheme.typography.bodySmall)
                        }
                        export.storageSummary.s3Endpoint?.let {
                            Text(
                                "S3 : $it (bucket ${export.storageSummary.s3Bucket.orEmpty()})",
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                        export.storageSummary.smbHost?.let {
                            Text(
                                "SMB : $it/${export.storageSummary.smbShare.orEmpty()}",
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                        export.storageSummary.nfsHost?.let {
                            Text(
                                "NFS : $it:${export.storageSummary.nfsExport.orEmpty()}",
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                        Text(
                            text = "Transferts à importer : ${export.transfers.size} entrée(s)",
                            style = MaterialTheme.typography.bodySmall,
                        )
                        Text(
                            text = "Rétention : ${
                                export.storageSummary.maxBackupsPerApp?.let {
                                    if (it <= 0) "illimitée" else "$it / app"
                                } ?: "inchangée"
                            }",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }

                if (export.storageSummary.autoApproveNewApps) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.errorContainer,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.6f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("import_confirm_auto_approve_warning"),
                    ) {
                        Row(
                            modifier = Modifier.padding(10.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.Top,
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Warning,
                                contentDescription = "Avertissement auto-approbation",
                                tint = MaterialTheme.colorScheme.error,
                                modifier = Modifier.size(18.dp),
                            )
                            Text(
                                text = "Attention : cet export active l'approbation automatique des nouvelles applications (autoApprove = true). Toute nouvelle app pourra déposer sans validation manuelle.",
                                style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                                color = MaterialTheme.colorScheme.onErrorContainer,
                            )
                        }
                    }
                }

                if (hasInsecureUrl) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.errorContainer,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = "Une ou plusieurs URL importées utilisent HTTP en clair. Elles resteront bloquées tant que HTTPS n'est pas utilisé ou que le mode réseau local de confiance n'est pas activé.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.padding(10.dp),
                        )
                    }
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f))

                Text(
                    text = "Autorisations d'applications (${export.appPolicies.size})",
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                )

                if (export.appPolicies.isEmpty()) {
                    Text(
                        text = "Aucune règle d'application incluse.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    if (allowedPolicies.isNotEmpty()) {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.55f),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.tertiary.copy(alpha = 0.45f)),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("import_confirm_allowed_list"),
                        ) {
                            Column(
                                modifier = Modifier.padding(10.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Text(
                                    text = "${allowedPolicies.size} application(s) AUTORISÉE(S) (ALLOWED) :",
                                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                                    color = MaterialTheme.colorScheme.onTertiaryContainer,
                                )
                                allowedPolicies.forEach { app ->
                                    Row(
                                        verticalAlignment = Alignment.Top,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.CheckCircle,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.tertiary,
                                            modifier = Modifier.size(16.dp),
                                        )
                                        Column {
                                            Text(
                                                text = "${app.appLabel.ifBlank { app.packageName }} (${app.packageName})",
                                                style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold),
                                            )
                                            val fp = app.signingCertSha256?.take(16)?.plus("…") ?: "sans empreinte"
                                            Text(
                                                text = "Empreinte : $fp · ${app.scheduleFrequency}",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    if (deniedPolicies.isNotEmpty()) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Block,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.error,
                                modifier = Modifier.size(16.dp),
                            )
                            Text(
                                text = "${deniedPolicies.size} refusée(s) : ${deniedPolicies.joinToString { it.packageName }}",
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }

                    if (pendingPolicies.isNotEmpty()) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.HourglassEmpty,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(16.dp),
                            )
                            Text(
                                text = "${pendingPolicies.size} en attente : ${pendingPolicies.joinToString { it.packageName }}",
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                }

                Text(
                    text = "Les mots de passe et clés d'accès ne sont jamais inclus dans un export JSON et devront être ressaisis si nécessaire.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            Button(
                onClick = onConfirm,
                enabled = !isImporting,
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("import_confirm_apply_button"),
            ) {
                Text(if (isImporting) "Import…" else "Restaurer")
            }
        },
        dismissButton = {
            OutlinedButton(
                onClick = onDismiss,
                enabled = !isImporting,
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("import_confirm_cancel_button"),
            ) {
                Text("Annuler")
            }
        },
    )
}
