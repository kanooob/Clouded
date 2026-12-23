package com.example.ui.screens

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.CloudUpload
import androidx.compose.material.icons.rounded.History
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.local.TransferStatus
import com.example.ui.components.ActionHistorySheet
import com.example.ui.components.AppBackupsSheet
import com.example.ui.components.JsonExportSheet
import com.example.ui.components.LinkedAppRow
import com.example.ui.components.RecentActionRow
import com.example.ui.components.SendBackupSheet
import com.example.ui.components.StorageSwitcherSheet
import com.example.ui.components.VaultSummaryCard
import com.example.ui.viewmodel.TransfersViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TransfersScreen(
    viewModel: TransfersViewModel,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val shareIntent by viewModel.shareIntent.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }

    var showHistorySheet by remember { mutableStateOf(false) }
    var showExportSheet by remember { mutableStateOf(false) }
    var showSendSheet by remember { mutableStateOf(false) }
    var showStorageSwitcher by remember { mutableStateOf(false) }
    var showClearSyncedDialog by remember { mutableStateOf(false) }
    var selectedAppPackage by remember { mutableStateOf<String?>(null) }
    var pendingSendAppLabel by remember { mutableStateOf<String?>(null) }

    val selectedApp = remember(uiState.linkedApps, selectedAppPackage) {
        selectedAppPackage?.let { pkg ->
            uiState.linkedApps.firstOrNull { it.packageName == pkg }
        }
    }

    val openDocumentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        val label = pendingSendAppLabel
        pendingSendAppLabel = null
        if (uri != null) {
            viewModel.depositManualBackup(uri, label)
        }
    }

    LaunchedEffect(shareIntent) {
        val intent = shareIntent ?: return@LaunchedEffect
        runCatching {
            context.startActivity(Intent.createChooser(intent, "Envoyer la sauvegarde"))
        }.onFailure {
            viewModel.showMessage("Aucune application disponible pour partager ce fichier.")
        }
        viewModel.clearShareIntent()
    }

    LaunchedEffect(uiState.feedbackMessage) {
        val message = uiState.feedbackMessage
        if (!message.isNullOrBlank()) {
            snackbarHostState.showSnackbar(message)
            viewModel.clearFeedback()
        }
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = "Clouded",
                        style = MaterialTheme.typography.headlineSmall,
                    )
                },
                actions = {
                    TextButton(
                        onClick = { showHistorySheet = true },
                        modifier = Modifier
                            .padding(end = 6.dp)
                            .minimumInteractiveComponentSize()
                            .testTag("transfers_history_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.History,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Historique")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                ),
            )
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = { showSendSheet = true },
                icon = {
                    Icon(
                        imageVector = Icons.Rounded.CloudUpload,
                        contentDescription = null,
                    )
                },
                text = { Text("Envoyer") },
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
                modifier = Modifier.testTag("manual_deposit_fab"),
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
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 720.dp),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(18.dp),
            ) {
                // 1. Clean stats card (Apps synced, Backups, Errors, Sync health)
                item {
                    VaultSummaryCard(
                        vaultUser = uiState.settings.vaultUser,
                        storageMode = uiState.settings.storageMode,
                        isConfigured = uiState.settings.isStorageConfigured,
                        syncedAppsCount = uiState.syncedAppsCount,
                        backupCount = uiState.totalBackupsCount,
                        errorCount = uiState.errorCount,
                        syncHealthRatio = uiState.syncHealthRatio,
                        totalBytes = uiState.totalBytesTransferred,
                        onStorageClick = { showStorageSwitcher = true },
                        onRetryErrors = { viewModel.retryAllErrors() },
                    )
                }

                // 2. Recent actions at the top (compact preview + Historique button)
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "Dernières actions",
                                style = MaterialTheme.typography.titleMedium,
                            )
                            if (uiState.allRecords.isNotEmpty()) {
                                TextButton(
                                    onClick = { showHistorySheet = true },
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                                    modifier = Modifier
                                        .minimumInteractiveComponentSize()
                                        .testTag("recent_actions_see_all_button"),
                                ) {
                                    Text("Voir tout")
                                }
                            }
                        }

                        if (uiState.recentActions.isEmpty()) {
                            Surface(
                                shape = RoundedCornerShape(16.dp),
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f)),
                                color = MaterialTheme.colorScheme.surface,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(
                                    text = "Aucune action récente. Les dépôts et restaurations apparaîtront ici.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(16.dp),
                                )
                            }
                        } else {
                            Surface(
                                shape = RoundedCornerShape(16.dp),
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.55f)),
                                color = MaterialTheme.colorScheme.surface,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column {
                                    uiState.recentActions.forEachIndexed { index, record ->
                                        if (index > 0) {
                                            HorizontalDivider(
                                                color = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f),
                                                modifier = Modifier.padding(horizontal = 14.dp),
                                            )
                                        }
                                        RecentActionRow(
                                            record = record,
                                            onClick = { selectedAppPackage = record.callingPackage },
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // 3. Linked applications list with real app icon & name
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = "Applications liées (${uiState.linkedApps.size})",
                            style = MaterialTheme.typography.titleMedium,
                        )

                        if (uiState.linkedApps.isEmpty()) {
                            EmptyLinkedAppsCard(
                                isStorageConfigured = uiState.settings.isStorageConfigured,
                                onConfigureClick = onOpenSettings,
                                onManualDepositClick = { showSendSheet = true },
                            )
                        } else {
                            Surface(
                                shape = RoundedCornerShape(16.dp),
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.55f)),
                                color = MaterialTheme.colorScheme.surface,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column {
                                    uiState.linkedApps.forEachIndexed { index, app ->
                                        if (index > 0) {
                                            HorizontalDivider(
                                                color = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f),
                                                modifier = Modifier.padding(horizontal = 14.dp),
                                            )
                                        }
                                        LinkedAppRow(
                                            app = app,
                                            onClick = { selectedAppPackage = app.packageName },
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                item {
                    Spacer(modifier = Modifier.height(72.dp))
                }
            }
        }
    }

    selectedApp?.let { app ->
        AppBackupsSheet(
            app = app,
            onRequestBackupNow = { viewModel.requestBackupNow(app.packageName) },
            onRetry = { viewModel.retryTransfer(it) },
            onSendBackup = { viewModel.sendBackup(it) },
            onDelete = { viewModel.deleteRecord(it) },
            onMessage = { viewModel.showMessage(it) },
            onDismiss = { selectedAppPackage = null },
        )
    }

    if (showHistorySheet) {
        ActionHistorySheet(
            uiState = uiState,
            onFilterSelect = viewModel::setFilter,
            onSearchChange = viewModel::setSearchQuery,
            onCycleSort = viewModel::cycleSort,
            onRetry = viewModel::retryTransfer,
            onRetryAllErrors = viewModel::retryAllErrors,
            onSendBackup = viewModel::sendBackup,
            onDelete = viewModel::deleteRecord,
            onOpenExport = { showExportSheet = true },
            onRequestClearSynced = { showClearSyncedDialog = true },
            onMessage = viewModel::showMessage,
            onDismiss = { showHistorySheet = false },
        )
    }

    if (showSendSheet) {
        val latest = uiState.allRecords.firstOrNull { it.status == TransferStatus.SYNCED }
            ?: uiState.allRecords.firstOrNull()
        SendBackupSheet(
            settings = uiState.settings,
            latestRecord = latest,
            onPickFileToSend = { label ->
                pendingSendAppLabel = label
                openDocumentLauncher.launch(arrayOf("*/*"))
            },
            onShareLatestBackup = { viewModel.shareLatestSyncedBackup() },
            onOpenJsonExport = { showExportSheet = true },
            onOpenStorageSettings = onOpenSettings,
            onDismiss = { showSendSheet = false },
        )
    }

    if (showExportSheet) {
        JsonExportSheet(
            settings = uiState.settings,
            allTransfers = uiState.allRecords,
            filteredTransfers = uiState.records,
            policies = uiState.policies,
            hasActiveFilter = uiState.hasActiveFilterOrSearch,
            onDismiss = { showExportSheet = false },
            onResultMessage = { viewModel.showMessage(it) },
        )
    }

    if (showStorageSwitcher) {
        StorageSwitcherSheet(
            settings = uiState.settings,
            onSelectMode = { mode -> viewModel.switchStorageMode(mode) },
            onOpenSettings = onOpenSettings,
            onDismiss = { showStorageSwitcher = false },
        )
    }

    if (showClearSyncedDialog) {
        AlertDialog(
            onDismissRequest = { showClearSyncedDialog = false },
            title = { Text("Nettoyer l'historique synchronisé ?") },
            text = {
                Text(
                    text = "Les ${uiState.syncedCount} entrée(s) déjà synchronisée(s) seront retirées du journal local. Les fichiers sauvegardés dans votre coffre ne seront pas supprimés.",
                    style = MaterialTheme.typography.bodyMedium,
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.clearSyncedHistory()
                        showClearSyncedDialog = false
                    },
                    modifier = Modifier.testTag("confirm_clear_synced_button"),
                ) {
                    Text("Nettoyer")
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearSyncedDialog = false }) {
                    Text("Annuler")
                }
            },
        )
    }
}

@Composable
private fun EmptyLinkedAppsCard(
    isStorageConfigured: Boolean,
    onConfigureClick: () -> Unit,
    onManualDepositClick: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f)),
        color = MaterialTheme.colorScheme.surface,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(
                imageVector = Icons.Rounded.Apps,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(36.dp),
            )
            Text(
                text = "Aucune application liée",
                style = MaterialTheme.typography.titleMedium,
            )
            Text(
                text = "Dès qu'une application se connecte à Clouded ou envoie une sauvegarde, elle apparaîtra ici avec ses sauvegardes.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (!isStorageConfigured) {
                    Button(
                        onClick = onConfigureClick,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("empty_configure_button"),
                    ) {
                        Text("Configurer")
                    }
                }
                OutlinedButton(
                    onClick = onManualDepositClick,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("empty_manual_deposit_button"),
                ) {
                    Text("Envoyer un fichier")
                }
            }
        }
    }
}
