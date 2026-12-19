package com.example.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.DataObject
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SearchOff
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Sort
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.ui.components.JsonExportSheet
import com.example.ui.components.StorageSwitcherSheet
import com.example.ui.components.TransferRecordCard
import com.example.ui.components.VaultOverviewBanner
import com.example.ui.viewmodel.TransferFilter
import com.example.ui.viewmodel.TransfersViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TransfersScreen(
    viewModel: TransfersViewModel,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }

    var showExportSheet by remember { mutableStateOf(false) }
    var showStorageSwitcher by remember { mutableStateOf(false) }
    var showClearSyncedDialog by remember { mutableStateOf(false) }
    var showSearchBar by remember { mutableStateOf(false) }

    val openDocumentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            viewModel.depositManualBackup(uri)
        }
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
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            text = "Clouded",
                            style = MaterialTheme.typography.headlineSmall,
                        )
                        Text(
                            text = "Transferts · ${uiState.settings.storageMode.displayName}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
                actions = {
                    IconButton(
                        onClick = {
                            if (showSearchBar && uiState.searchQuery.isNotEmpty()) {
                                viewModel.setSearchQuery("")
                            }
                            showSearchBar = !showSearchBar
                        },
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("transfers_search_toggle_button"),
                    ) {
                        Icon(
                            imageVector = if (showSearchBar) Icons.Rounded.Close else Icons.Rounded.Search,
                            contentDescription = "Rechercher dans les transferts",
                        )
                    }
                    IconButton(
                        onClick = { showExportSheet = true },
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("transfers_export_json_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.DataObject,
                            contentDescription = "Exporter les données en JSON",
                        )
                    }
                    IconButton(
                        onClick = onOpenSettings,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("transfers_settings_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Settings,
                            contentDescription = "Ouvrir la configuration",
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                ),
            )
        },
        floatingActionButton = {
            FloatingActionButton(
                onClick = { openDocumentLauncher.launch(arrayOf("*/*")) },
                containerColor = MaterialTheme.colorScheme.secondary,
                contentColor = MaterialTheme.colorScheme.onSecondary,
                modifier = Modifier.testTag("manual_deposit_fab"),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Add,
                    contentDescription = "Déposer un fichier manuellement",
                )
            }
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
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                item {
                    VaultOverviewBanner(
                        vaultUser = uiState.settings.vaultUser,
                        storageMode = uiState.settings.storageMode,
                        isConfigured = uiState.settings.isStorageConfigured,
                        syncedCount = uiState.syncedCount,
                        pendingCount = uiState.pendingOrActiveCount,
                        errorCount = uiState.errorCount,
                        totalBytes = uiState.totalBytesTransferred,
                        onStoragePillClick = { showStorageSwitcher = true },
                    )
                }

                item {
                    LazyRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        item {
                            FilledTonalButton(
                                onClick = { openDocumentLauncher.launch(arrayOf("*/*")) },
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("quick_action_deposit"),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.UploadFile,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Déposer")
                            }
                        }

                        item {
                            OutlinedButton(
                                onClick = { showExportSheet = true },
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("quick_action_export_json"),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.DataObject,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Export JSON")
                            }
                        }

                        if (uiState.errorCount > 0) {
                            item {
                                Button(
                                    onClick = { viewModel.retryAllErrors() },
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = MaterialTheme.colorScheme.error,
                                    ),
                                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                                    modifier = Modifier
                                        .minimumInteractiveComponentSize()
                                        .testTag("quick_action_retry_all"),
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Refresh,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp),
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Relancer (${uiState.errorCount})")
                                }
                            }
                        }

                        if (uiState.syncedCount > 0) {
                            item {
                                OutlinedButton(
                                    onClick = { showClearSyncedDialog = true },
                                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                                    modifier = Modifier
                                        .minimumInteractiveComponentSize()
                                        .testTag("quick_action_clear_synced"),
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.DeleteSweep,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp),
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Nettoyer")
                                }
                            }
                        }
                    }
                }

                item {
                    AnimatedVisibility(visible = showSearchBar || uiState.searchQuery.isNotBlank()) {
                        OutlinedTextField(
                            value = uiState.searchQuery,
                            onValueChange = viewModel::setSearchQuery,
                            placeholder = { Text("Rechercher une app, un package ou un fichier…") },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Rounded.Search,
                                    contentDescription = null,
                                )
                            },
                            trailingIcon = {
                                if (uiState.searchQuery.isNotBlank()) {
                                    IconButton(
                                        onClick = { viewModel.setSearchQuery("") },
                                        modifier = Modifier.minimumInteractiveComponentSize(),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.Close,
                                            contentDescription = "Effacer la recherche",
                                        )
                                    }
                                }
                            },
                            singleLine = true,
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(bottom = 8.dp)
                                .testTag("transfers_search_input"),
                        )
                    }
                }

                item {
                    LazyRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        items(TransferFilter.entries) { filter ->
                            val count = uiState.countFor(filter)
                            val labelText = if (filter == TransferFilter.ALL || count > 0) {
                                "${filter.label} ($count)"
                            } else {
                                filter.label
                            }
                            FilterChip(
                                selected = uiState.selectedFilter == filter,
                                onClick = { viewModel.setFilter(filter) },
                                label = { Text(labelText) },
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("filter_chip_${filter.name.lowercase()}"),
                            )
                        }
                    }
                }

                if (uiState.records.isNotEmpty()) {
                    item {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "${uiState.records.size} transfert(s) affiché(s)",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            TextButton(
                                onClick = { viewModel.cycleSort() },
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("transfers_sort_button"),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Sort,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("Tri : ${uiState.selectedSort.label}")
                            }
                        }
                    }
                }

                if (uiState.records.isEmpty()) {
                    item {
                        if (uiState.hasActiveFilterOrSearch && uiState.allRecords.isNotEmpty()) {
                            NoSearchResultsCard(
                                onResetFilters = { viewModel.clearFiltersAndSearch() },
                            )
                        } else {
                            EmptyTransfersCard(
                                isStorageConfigured = uiState.settings.isStorageConfigured,
                                onConfigureClick = onOpenSettings,
                                onManualDepositClick = { openDocumentLauncher.launch(arrayOf("*/*")) },
                            )
                        }
                    }
                } else {
                    items(uiState.records, key = { it.id }) { record ->
                        TransferRecordCard(
                            record = record,
                            onRetry = { viewModel.retryTransfer(record.id) },
                            onDelete = { viewModel.deleteRecord(record) },
                            onMessage = { viewModel.showMessage(it) },
                        )
                    }
                }

                item {
                    Spacer(modifier = Modifier.height(76.dp))
                }
            }
        }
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
private fun NoSearchResultsCard(
    onResetFilters: () -> Unit,
) {
    Card(
        shape = RoundedCornerShape(20.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f)),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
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
                imageVector = Icons.Rounded.SearchOff,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.secondary,
                modifier = Modifier.size(40.dp),
            )
            Text(
                text = "Aucun résultat",
                style = MaterialTheme.typography.titleLarge,
            )
            Text(
                text = "Aucun transfert ne correspond à vos filtres ou à votre recherche actuelle.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            OutlinedButton(
                onClick = onResetFilters,
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("reset_filters_button"),
            ) {
                Text("Réinitialiser les filtres")
            }
        }
    }
}

@Composable
private fun EmptyTransfersCard(
    isStorageConfigured: Boolean,
    onConfigureClick: () -> Unit,
    onManualDepositClick: () -> Unit,
) {
    Card(
        shape = RoundedCornerShape(20.dp),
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
                imageVector = Icons.Rounded.CloudOff,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.secondary,
                modifier = Modifier.size(44.dp),
            )
            Text(
                text = "Aucun transfert enregistré",
                style = MaterialTheme.typography.titleLarge,
            )
            Text(
                text = "Les applications autorisées peuvent déposer ou restaurer leurs sauvegardes via les Intents Clouded, ou vous pouvez déposer un fichier manuellement.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (!isStorageConfigured) {
                    Button(
                        onClick = onConfigureClick,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("empty_configure_button"),
                    ) {
                        Text("Configurer le stockage")
                    }
                }
                OutlinedButton(
                    onClick = onManualDepositClick,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("empty_manual_deposit_button"),
                ) {
                    Text("Déposer un fichier")
                }
            }
        }
    }
}
