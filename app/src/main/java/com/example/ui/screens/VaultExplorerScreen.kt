package com.example.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.CloudQueue
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.RemoteAppGroup
import com.example.data.prefs.StorageMode
import com.example.data.remote.WebDavResource
import com.example.domain.BackupPathSpec
import com.example.ui.util.Formatters
import com.example.ui.viewmodel.ExplorerUiState
import com.example.ui.viewmodel.VaultExplorerViewModel

private data class PendingExportTarget(
    val packageId: String,
    val systemName: String,
    val fileName: String,
)

private data class PendingDeleteTarget(
    val packageId: String,
    val systemName: String,
    val fileName: String,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VaultExplorerScreen(
    viewModel: VaultExplorerViewModel,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val actionMessage by viewModel.actionMessage.collectAsStateWithLifecycle()
    val isBusy by viewModel.isBusy.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()

    val snackbarHostState = remember { SnackbarHostState() }
    val expandedApps = remember { mutableStateMapOf<String, Boolean>() }
    var pendingExport by remember { mutableStateOf<PendingExportTarget?>(null) }
    var pendingDelete by remember { mutableStateOf<PendingDeleteTarget?>(null) }

    val createDocumentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/octet-stream"),
    ) { uri ->
        val target = pendingExport
        pendingExport = null
        if (uri != null && target != null) {
            viewModel.exportRemoteBackupToUri(
                packageId = target.packageId,
                systemName = target.systemName,
                fileName = target.fileName,
                destinationUri = uri,
            )
        }
    }

    LaunchedEffect(actionMessage) {
        if (!actionMessage.isNullOrBlank()) {
            snackbarHostState.showSnackbar(actionMessage!!)
            viewModel.clearActionMessage()
        }
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        topBar = {
            TopAppBar(
                title = {
                    val titleText = when (settings.storageMode) {
                        StorageMode.LOCAL -> "Coffre interne"
                        StorageMode.SAF_FOLDER -> "Coffre externe (SAF)"
                        StorageMode.WEBDAV -> "Coffre WebDAV"
                        StorageMode.S3_COMPATIBLE -> "Coffre S3"
                    }
                    Column {
                        Text(
                            text = titleText,
                            style = MaterialTheme.typography.headlineSmall,
                        )
                        Text(
                            text = "backup/${settings.vaultUser}/android/",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
                actions = {
                    IconButton(
                        onClick = { viewModel.refresh() },
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("explorer_refresh_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = "Actualiser le coffre",
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                ),
            )
        },
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentAlignment = Alignment.TopCenter,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 720.dp),
            ) {
                if (isBusy) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }

                when (val state = uiState) {
                    ExplorerUiState.Unconfigured -> {
                        val (title, body) = when (settings.storageMode) {
                            StorageMode.SAF_FOLDER -> "Dossier externe requis" to
                                "Sélectionnez un dossier sur votre téléphone, carte SD ou clé USB pour explorer vos sauvegardes."
                            StorageMode.S3_COMPATIBLE -> "Bucket S3 requis" to
                                "Configurez l'endpoint, le bucket et les clés d'accès S3 pour explorer et gérer vos sauvegardes."
                            else -> "Serveur WebDAV requis" to
                                "Configurez l'URL et les identifiants de votre serveur WebDAV pour explorer et gérer vos sauvegardes distantes."
                        }
                        ExplorerMessageCard(
                            icon = Icons.Rounded.CloudQueue,
                            title = title,
                            body = body,
                            buttonLabel = "Ouvrir la configuration",
                            onAction = onOpenSettings,
                        )
                    }

                    ExplorerUiState.Loading -> {
                        Box(
                            modifier = Modifier.fillMaxSize(),
                            contentAlignment = Alignment.Center,
                        ) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                CircularProgressIndicator()
                                Text(
                                    text = when (settings.storageMode) {
                                        StorageMode.LOCAL -> "Lecture du coffre interne…"
                                        StorageMode.SAF_FOLDER -> "Lecture du dossier externe…"
                                        StorageMode.WEBDAV -> "Interrogation PROPFIND en cours…"
                                        StorageMode.S3_COMPATIBLE -> "Interrogation ListObjectsV2 S3…"
                                    },
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }

                    is ExplorerUiState.Error -> {
                        ExplorerMessageCard(
                            icon = Icons.Rounded.WarningAmber,
                            title = "Connexion impossible",
                            body = state.message,
                            buttonLabel = "Réessayer",
                            onAction = { viewModel.refresh() },
                        )
                    }

                    is ExplorerUiState.Success -> {
                        if (state.groups.isEmpty()) {
                            ExplorerMessageCard(
                                icon = Icons.Rounded.FolderOpen,
                                title = "Coffre vide pour @${state.vaultUser}",
                                body = when (settings.storageMode) {
                                    StorageMode.LOCAL -> "Aucune application n'a encore déposé de sauvegarde dans le coffre interne backup/${state.vaultUser}/android/."
                                    StorageMode.SAF_FOLDER -> "Aucune application n'a encore déposé de sauvegarde dans votre dossier externe backup/${state.vaultUser}/android/."
                                    StorageMode.S3_COMPATIBLE -> "Aucun objet n'a encore été envoyé dans votre bucket S3 sous backup/${state.vaultUser}/android/."
                                    StorageMode.WEBDAV -> "Aucune application n'a encore synchronisé de sauvegarde dans backup/${state.vaultUser}/android/."
                                },
                                buttonLabel = "Actualiser",
                                onAction = { viewModel.refresh() },
                            )
                        } else {
                            LazyColumn(
                                contentPadding = PaddingValues(16.dp),
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                items(state.groups, key = { it.packageId }) { group ->
                                    val expanded = expandedApps[group.packageId] ?: true
                                    RemoteAppGroupCard(
                                        group = group,
                                        expanded = expanded,
                                        onToggleExpand = {
                                            expandedApps[group.packageId] = !expanded
                                        },
                                        onExportFile = { file ->
                                            pendingExport = PendingExportTarget(
                                                packageId = group.packageId,
                                                systemName = group.systemName,
                                                fileName = file.name,
                                            )
                                            createDocumentLauncher.launch(file.name)
                                        },
                                        onDeleteFile = { file ->
                                            pendingDelete = PendingDeleteTarget(
                                                packageId = group.packageId,
                                                systemName = group.systemName,
                                                fileName = file.name,
                                            )
                                        },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    pendingDelete?.let { target ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text("Supprimer cette sauvegarde ?") },
            text = {
                val storageLabel = when (settings.storageMode) {
                    StorageMode.LOCAL -> "du stockage interne privé"
                    StorageMode.SAF_FOLDER -> "du dossier externe sélectionné"
                    StorageMode.S3_COMPATIBLE -> "du bucket S3"
                    StorageMode.WEBDAV -> "du serveur WebDAV"
                }
                Text(
                    text = "Le fichier ${target.fileName} sera définitivement supprimé $storageLabel pour ${target.packageId}.",
                    style = MaterialTheme.typography.bodyMedium,
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.deleteRemoteBackup(
                            packageId = target.packageId,
                            systemName = target.systemName,
                            fileName = target.fileName,
                        )
                        pendingDelete = null
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                    ),
                    modifier = Modifier.testTag("confirm_delete_remote"),
                ) {
                    Text("Supprimer")
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = null }) {
                    Text("Annuler")
                }
            },
        )
    }
}

@Composable
private fun RemoteAppGroupCard(
    group: RemoteAppGroup,
    expanded: Boolean,
    onToggleExpand: () -> Unit,
    onExportFile: (WebDavResource) -> Unit,
    onDeleteFile: (WebDavResource) -> Unit,
) {
    Card(
        shape = RoundedCornerShape(18.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.55f)),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onToggleExpand)
                    .minimumInteractiveComponentSize()
                    .padding(16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(42.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(MaterialTheme.colorScheme.primaryContainer),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Apps,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                    )
                }

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = group.displayName,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = group.packageId,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                Surface(
                    shape = RoundedCornerShape(50),
                    color = MaterialTheme.colorScheme.secondaryContainer,
                ) {
                    Text(
                        text = "${group.files.size} (${Formatters.formatBytes(group.totalSizeBytes)})",
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                    )
                }

                Icon(
                    imageVector = if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                    contentDescription = if (expanded) "Réduire" else "Déplier",
                )
            }

            AnimatedVisibility(visible = expanded) {
                Column {
                    if (group.files.isEmpty()) {
                        HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))
                        Text(
                            text = "Dossier vide sur le serveur.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(16.dp),
                        )
                    } else {
                        group.files.forEach { file ->
                            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f))
                            RemoteFileRow(
                                file = file,
                                onExport = { onExportFile(file) },
                                onDelete = { onDeleteFile(file) },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RemoteFileRow(
    file: WebDavResource,
    onExport: () -> Unit,
    onDelete: () -> Unit,
) {
    val parsedTs = BackupPathSpec.extractUnixTimestampPrefix(file.name)
    val dateText = if (parsedTs != null) {
        Formatters.formatUnixTimestamp(parsedTs)
    } else {
        file.lastModified ?: "Date inconnue"
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = file.name,
                style = MaterialTheme.typography.labelSmall,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = "${Formatters.formatBytes(file.sizeBytes)} · $dateText",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        OutlinedButton(
            onClick = onExport,
            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
            modifier = Modifier.minimumInteractiveComponentSize(),
        ) {
            Icon(
                imageVector = Icons.Rounded.Download,
                contentDescription = "Exporter localement",
                modifier = Modifier.size(16.dp),
            )
            Spacer(modifier = Modifier.width(4.dp))
            Text("Exporter")
        }

        IconButton(
            onClick = onDelete,
            modifier = Modifier.minimumInteractiveComponentSize(),
        ) {
            Icon(
                imageVector = Icons.Rounded.DeleteOutline,
                contentDescription = "Supprimer du serveur",
                tint = MaterialTheme.colorScheme.error,
            )
        }
    }
}

@Composable
private fun ExplorerMessageCard(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    body: String,
    buttonLabel: String,
    onAction: () -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(20.dp),
        contentAlignment = Alignment.Center,
    ) {
        Card(
            shape = RoundedCornerShape(22.dp),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f)),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.secondary,
                    modifier = Modifier.size(44.dp),
                )
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleLarge,
                )
                Text(
                    text = body,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Button(
                    onClick = onAction,
                    modifier = Modifier.testTag("explorer_primary_action"),
                ) {
                    Text(buttonLabel)
                }
            }
        }
    }
}
