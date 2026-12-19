package com.example.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DataObject
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.data.export.JsonExportManager
import com.example.data.local.AppPolicyEntity
import com.example.data.local.BackupRecord
import com.example.data.prefs.VaultSettings
import com.example.ui.util.Formatters
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun JsonExportSheet(
    settings: VaultSettings,
    allTransfers: List<BackupRecord>,
    filteredTransfers: List<BackupRecord>,
    policies: List<AppPolicyEntity>,
    hasActiveFilter: Boolean,
    onDismiss: () -> Unit,
    onResultMessage: (String) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    var includeTransfers by remember { mutableStateOf(true) }
    var onlyFiltered by remember { mutableStateOf(false) }
    var includePolicies by remember { mutableStateOf(true) }
    var isWorking by remember { mutableStateOf(false) }

    val selectedTransfers = remember(allTransfers, filteredTransfers, onlyFiltered, hasActiveFilter) {
        if (hasActiveFilter && onlyFiltered) filteredTransfers else allTransfers
    }

    val generatedJson = remember(settings, selectedTransfers, policies, includeTransfers, includePolicies) {
        JsonExportManager.buildExportJson(
            settings = settings,
            transfers = selectedTransfers,
            policies = policies,
            includeTransfers = includeTransfers,
            includePolicies = includePolicies,
        )
    }

    val estimatedSizeBytes = remember(generatedJson) {
        generatedJson.toByteArray(Charsets.UTF_8).size.toLong()
    }

    val previewLines = remember(generatedJson) {
        generatedJson.lineSequence().take(16).joinToString("\n")
    }

    val createJsonLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json"),
    ) { uri: Uri? ->
        if (uri != null) {
            isWorking = true
            scope.launch {
                val res = JsonExportManager.writeJsonToUri(context, uri, generatedJson)
                isWorking = false
                if (res.isSuccess) {
                    onResultMessage("Export JSON enregistré (${Formatters.formatBytes(res.getOrDefault(0L))}).")
                    onDismiss()
                } else {
                    onResultMessage(res.exceptionOrNull()?.message ?: "Impossible d'enregistrer le JSON.")
                }
            }
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.secondaryContainer,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.DataObject,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.padding(10.dp),
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Exporter les données en JSON",
                        style = MaterialTheme.typography.titleLarge,
                    )
                    Text(
                        text = "Environ ${Formatters.formatBytes(estimatedSizeBytes)} · Format structuré v1",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.4f),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Lock,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        text = "Les mots de passe WebDAV, clés S3 et jetons IPC sont automatiquement exclus.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                    )
                }
            }

            Surface(
                shape = RoundedCornerShape(16.dp),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.45f)),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Historique des transferts",
                                style = MaterialTheme.typography.titleMedium,
                            )
                            Text(
                                text = "${selectedTransfers.size} entrée(s) incluse(s)",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(
                            checked = includeTransfers,
                            onCheckedChange = { includeTransfers = it },
                            modifier = Modifier.testTag("export_toggle_transfers"),
                        )
                    }

                    if (includeTransfers && hasActiveFilter) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            FilterChip(
                                selected = !onlyFiltered,
                                onClick = { onlyFiltered = false },
                                label = { Text("Tout (${allTransfers.size})") },
                                modifier = Modifier.minimumInteractiveComponentSize(),
                            )
                            FilterChip(
                                selected = onlyFiltered,
                                onClick = { onlyFiltered = true },
                                label = { Text("Filtrés (${filteredTransfers.size})") },
                                modifier = Modifier.minimumInteractiveComponentSize(),
                            )
                        }
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.3f))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Applications & règles IPC",
                                style = MaterialTheme.typography.titleMedium,
                            )
                            Text(
                                text = "${policies.size} application(s) enregistrée(s)",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(
                            checked = includePolicies,
                            onCheckedChange = { includePolicies = it },
                            modifier = Modifier.testTag("export_toggle_policies"),
                        )
                    }
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = "Aperçu du fichier JSON",
                    style = MaterialTheme.typography.labelLarge,
                )
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.4f)),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = previewLines + if (generatedJson.lines().size > 16) "\n  …" else "",
                        style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier
                            .padding(12.dp)
                            .horizontalScroll(rememberScrollState()),
                    )
                }
            }

            Button(
                onClick = { createJsonLauncher.launch(JsonExportManager.suggestedFileName()) },
                enabled = !isWorking,
                modifier = Modifier
                    .fillMaxWidth()
                    .minimumInteractiveComponentSize()
                    .testTag("export_json_save_button"),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Download,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "Enregistrer le fichier .json",
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedButton(
                    onClick = {
                        isWorking = true
                        scope.launch {
                            val shareRes = JsonExportManager.createShareIntent(context, generatedJson)
                            isWorking = false
                            if (shareRes.isSuccess) {
                                context.startActivity(
                                    android.content.Intent.createChooser(
                                        shareRes.getOrThrow(),
                                        "Partager l'export JSON Clouded",
                                    ),
                                )
                            } else {
                                onResultMessage(
                                    shareRes.exceptionOrNull()?.message ?: "Impossible de partager le JSON.",
                                )
                            }
                        }
                    },
                    enabled = !isWorking,
                    modifier = Modifier
                        .weight(1f)
                        .minimumInteractiveComponentSize()
                        .testTag("export_json_share_button"),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Share,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Partager")
                }

                OutlinedButton(
                    onClick = {
                        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        clipboard.setPrimaryClip(ClipData.newPlainText("Clouded Export JSON", generatedJson))
                        onResultMessage("JSON copié dans le presse-papiers.")
                    },
                    enabled = !isWorking,
                    modifier = Modifier
                        .weight(1f)
                        .minimumInteractiveComponentSize()
                        .testTag("export_json_copy_button"),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.ContentCopy,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Copier")
                }
            }

            Spacer(modifier = Modifier.height(4.dp))
        }
    }
}
