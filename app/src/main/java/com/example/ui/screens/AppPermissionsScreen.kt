package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Send
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.local.AppApprovalStatus
import com.example.data.local.AppPolicyEntity
import com.example.data.local.BackupScheduleFrequency
import com.example.ipc.IpcSecurity
import com.example.ui.components.AppIconBadge
import com.example.ui.theme.LocalVaultStatusColors
import com.example.ui.util.Formatters
import com.example.ui.viewmodel.SettingsViewModel

private enum class PolicyFilter(val label: String) {
    ALL("Toutes"),
    ALLOWED("Autorisées"),
    DENIED("Refusées"),
    PENDING("En attente"),
    ALERTS("Alertes"),
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppPermissionsScreen(
    viewModel: SettingsViewModel,
    onNavigateBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val draft by viewModel.draftSettings.collectAsStateWithLifecycle()
    val appPolicies by viewModel.appPolicies.collectAsStateWithLifecycle()
    val savedConfirmation by viewModel.savedConfirmation.collectAsStateWithLifecycle()

    val snackbarHostState = remember { SnackbarHostState() }
    var searchQuery by remember { mutableStateOf("") }
    var selectedFilter by remember { mutableStateOf(PolicyFilter.ALL) }
    var selectedPolicyPackage by remember { mutableStateOf<String?>(null) }
    val selectedPolicyForMenu = remember(appPolicies, selectedPolicyPackage) {
        selectedPolicyPackage?.let { pkg -> appPolicies.firstOrNull { it.packageName == pkg } }
    }

    LaunchedEffect(savedConfirmation) {
        if (!savedConfirmation.isNullOrBlank()) {
            snackbarHostState.showSnackbar(savedConfirmation!!)
            viewModel.clearSavedConfirmation()
        }
    }

    val allowedCount = remember(appPolicies) {
        appPolicies.count { it.status == AppApprovalStatus.ALLOWED }
    }
    val deniedCount = remember(appPolicies) {
        appPolicies.count { it.status == AppApprovalStatus.DENIED }
    }
    val pendingCount = remember(appPolicies) {
        appPolicies.count { it.status == AppApprovalStatus.PENDING_APPROVAL }
    }
    val alertCount = remember(appPolicies) {
        appPolicies.count { !it.securityAlertMessage.isNullOrBlank() }
    }

    val filteredPolicies = remember(appPolicies, searchQuery, selectedFilter) {
        val query = searchQuery.trim().lowercase()
        appPolicies.filter { policy ->
            val matchesFilter = when (selectedFilter) {
                PolicyFilter.ALL -> true
                PolicyFilter.ALLOWED -> policy.status == AppApprovalStatus.ALLOWED
                PolicyFilter.DENIED -> policy.status == AppApprovalStatus.DENIED
                PolicyFilter.PENDING -> policy.status == AppApprovalStatus.PENDING_APPROVAL
                PolicyFilter.ALERTS -> !policy.securityAlertMessage.isNullOrBlank()
            }
            val matchesQuery = query.isEmpty() ||
                policy.appLabel.lowercase().contains(query) ||
                policy.packageName.lowercase().contains(query)
            matchesFilter && matchesQuery
        }
    }

    val subtitle = when {
        appPolicies.isEmpty() -> "Aucune application enregistrée"
        else -> "$allowedCount autorisée(s) · $deniedCount refusée(s)"
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            text = "Autorisations des applications",
                            style = MaterialTheme.typography.titleLarge,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                },
                navigationIcon = {
                    IconButton(
                        onClick = onNavigateBack,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("app_permissions_back_button"),
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = "Retour",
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
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 720.dp),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                item(key = "auto_approve_card") {
                    Card(
                        shape = RoundedCornerShape(18.dp),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.55f)),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(16.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(end = 12.dp),
                            ) {
                                Text(
                                    text = "Autoriser automatiquement toute nouvelle application",
                                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                )
                                Text(
                                    text = if (draft.autoApproveNewApps) {
                                        "Les nouvelles apps peuvent déposer sans validation manuelle."
                                    } else {
                                        "Mode strict : validation manuelle requise au premier dépôt."
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Switch(
                                checked = draft.autoApproveNewApps,
                                onCheckedChange = viewModel::updateAutoApprove,
                                modifier = Modifier.testTag("permissions_auto_approve_switch"),
                            )
                        }
                    }
                }

                if (appPolicies.isNotEmpty()) {
                    item(key = "search_and_filters") {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            OutlinedTextField(
                                value = searchQuery,
                                onValueChange = { searchQuery = it },
                                placeholder = { Text("Rechercher une application…") },
                                leadingIcon = {
                                    Icon(
                                        imageVector = Icons.Rounded.Search,
                                        contentDescription = null,
                                    )
                                },
                                trailingIcon = {
                                    if (searchQuery.isNotEmpty()) {
                                        IconButton(
                                            onClick = { searchQuery = "" },
                                            modifier = Modifier
                                                .minimumInteractiveComponentSize()
                                                .testTag("permissions_clear_search_button"),
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.Close,
                                                contentDescription = "Effacer la recherche",
                                            )
                                        }
                                    }
                                },
                                singleLine = true,
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("permissions_search_input"),
                            )

                            val availableFilters = remember(pendingCount, alertCount) {
                                buildList {
                                    add(PolicyFilter.ALL to appPolicies.size)
                                    add(PolicyFilter.ALLOWED to allowedCount)
                                    add(PolicyFilter.DENIED to deniedCount)
                                    if (pendingCount > 0) add(PolicyFilter.PENDING to pendingCount)
                                    if (alertCount > 0) add(PolicyFilter.ALERTS to alertCount)
                                }
                            }

                            LazyRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                items(availableFilters, key = { it.first.name }) { (filter, count) ->
                                    FilterChip(
                                        selected = selectedFilter == filter,
                                        onClick = { selectedFilter = filter },
                                        label = { Text("${filter.label} ($count)") },
                                        modifier = Modifier
                                            .minimumInteractiveComponentSize()
                                            .testTag("permissions_filter_${filter.name.lowercase()}"),
                                    )
                                }
                            }
                        }
                    }
                }

                if (appPolicies.isEmpty()) {
                    item(key = "empty_state") {
                        Surface(
                            shape = RoundedCornerShape(18.dp),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f)),
                            color = MaterialTheme.colorScheme.surface,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(28.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Security,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(36.dp),
                                )
                                Text(
                                    text = "Aucune application enregistrée",
                                    style = MaterialTheme.typography.titleMedium,
                                )
                                Text(
                                    text = "Dès qu'une app appelle REGISTER_APP ou dépose une première sauvegarde, elle apparaîtra ici pour gérer son autorisation et sa fréquence.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    textAlign = TextAlign.Center,
                                )
                            }
                        }
                    }
                } else if (filteredPolicies.isEmpty()) {
                    item(key = "no_results") {
                        Surface(
                            shape = RoundedCornerShape(18.dp),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f)),
                            color = MaterialTheme.colorScheme.surface,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(24.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(
                                    text = "Aucun résultat",
                                    style = MaterialTheme.typography.titleMedium,
                                )
                                Text(
                                    text = "Essayez un autre filtre ou un autre terme de recherche.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    textAlign = TextAlign.Center,
                                )
                                OutlinedButton(
                                    onClick = {
                                        searchQuery = ""
                                        selectedFilter = PolicyFilter.ALL
                                    },
                                    modifier = Modifier.minimumInteractiveComponentSize(),
                                ) {
                                    Text("Réinitialiser")
                                }
                            }
                        }
                    }
                } else {
                    items(
                        items = filteredPolicies,
                        key = { it.packageName },
                    ) { policy ->
                        AppPolicyCard(
                            policy = policy,
                            onUpdateStatus = { status ->
                                viewModel.setAppPolicyStatus(policy, status)
                            },
                            onOpenOptions = {
                                selectedPolicyPackage = policy.packageName
                            },
                        )
                    }
                }

                item(key = "bottom_spacer") {
                    Spacer(modifier = Modifier.height(16.dp))
                }
            }
        }
    }

    selectedPolicyForMenu?.let { policy ->
        PolicyOptionsSheet(
            policy = policy,
            onDismiss = { selectedPolicyPackage = null },
            onUpdateScopes = { allowDeposit, allowRestore, allowSchedule ->
                viewModel.updateAppScopes(policy, allowDeposit, allowRestore, allowSchedule)
            },
            onUpdateSchedule = { frequency ->
                viewModel.updateAppSchedule(policy, frequency)
            },
            onRequestNow = {
                viewModel.requestBackupNow(policy)
                selectedPolicyPackage = null
            },
            onResetPairing = {
                viewModel.resetAppPairing(policy)
                selectedPolicyPackage = null
            },
        )
    }
}

@Composable
fun AppPolicyCard(
    policy: AppPolicyEntity,
    onUpdateStatus: (AppApprovalStatus) -> Unit,
    onOpenOptions: () -> Unit,
) {
    val statusColors = LocalVaultStatusColors.current
    Surface(
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(
            1.dp,
            if (!policy.securityAlertMessage.isNullOrBlank()) {
                MaterialTheme.colorScheme.error.copy(alpha = 0.7f)
            } else {
                MaterialTheme.colorScheme.outline.copy(alpha = 0.45f)
            },
        ),
        color = MaterialTheme.colorScheme.surface,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                AppIconBadge(
                    packageName = policy.packageName,
                    appName = policy.appLabel,
                    size = 40.dp,
                    cornerRadius = 11.dp,
                )
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = policy.appLabel,
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = policy.packageName,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.VerifiedUser,
                            contentDescription = null,
                            tint = if (policy.signingCertSha256 != null) {
                                MaterialTheme.colorScheme.secondary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            modifier = Modifier.size(13.dp),
                        )
                        Text(
                            text = "SHA-256 : ${IpcSecurity.formatFingerprintShort(policy.signingCertSha256)}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                IconButton(
                    onClick = onOpenOptions,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("policy_more_${policy.packageName}"),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.MoreVert,
                        contentDescription = "Options pour ${policy.appLabel}",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            SingleChoiceSegmentedButtonRow(
                modifier = Modifier.fillMaxWidth(),
            ) {
                val isAllowed = policy.status == AppApprovalStatus.ALLOWED
                val isDenied = policy.status == AppApprovalStatus.DENIED
                SegmentedButton(
                    selected = isAllowed,
                    onClick = { onUpdateStatus(AppApprovalStatus.ALLOWED) },
                    shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2),
                    colors = SegmentedButtonDefaults.colors(
                        activeContainerColor = statusColors.syncedContainer,
                        activeContentColor = statusColors.synced,
                    ),
                    icon = {
                        SegmentedButtonDefaults.Icon(active = isAllowed) {
                            Icon(
                                imageVector = Icons.Rounded.Check,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    },
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("policy_allow_${policy.packageName}"),
                ) {
                    Text(
                        text = "Autorisée",
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                SegmentedButton(
                    selected = isDenied,
                    onClick = { onUpdateStatus(AppApprovalStatus.DENIED) },
                    shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2),
                    colors = SegmentedButtonDefaults.colors(
                        activeContainerColor = MaterialTheme.colorScheme.errorContainer,
                        activeContentColor = MaterialTheme.colorScheme.error,
                    ),
                    icon = {
                        SegmentedButtonDefaults.Icon(active = isDenied) {
                            Icon(
                                imageVector = Icons.Rounded.Block,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    },
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("policy_deny_${policy.packageName}"),
                ) {
                    Text(
                        text = "Refusée",
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            if (policy.status == AppApprovalStatus.ALLOWED) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ScopeBadge(label = "Déposer", active = policy.allowDeposit)
                    ScopeBadge(label = "Restaurer", active = policy.allowRestore)
                    ScopeBadge(label = "Planifier", active = policy.allowSchedule)
                }
            }

            if (!policy.securityAlertMessage.isNullOrBlank()) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.errorContainer,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.ErrorOutline,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(18.dp),
                        )
                        Text(
                            text = policy.securityAlertMessage,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ScopeBadge(
    label: String,
    active: Boolean,
) {
    Surface(
        shape = RoundedCornerShape(50),
        color = if (active) {
            MaterialTheme.colorScheme.secondaryContainer
        } else {
            MaterialTheme.colorScheme.surfaceVariant
        },
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = if (active) {
                MaterialTheme.colorScheme.onSecondaryContainer
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f)
            },
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun PolicyOptionsSheet(
    policy: AppPolicyEntity,
    onDismiss: () -> Unit,
    onUpdateScopes: (allowDeposit: Boolean, allowRestore: Boolean, allowSchedule: Boolean) -> Unit,
    onUpdateSchedule: (BackupScheduleFrequency) -> Unit,
    onRequestNow: () -> Unit,
    onResetPairing: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val canResetPairing = policy.signingCertSha256 != null || !policy.securityAlertMessage.isNullOrBlank()
    val isAllowed = policy.status == AppApprovalStatus.ALLOWED

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        modifier = Modifier.testTag("policy_options_sheet_${policy.packageName}"),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                AppIconBadge(
                    packageName = policy.packageName,
                    appName = policy.appLabel,
                    size = 42.dp,
                    cornerRadius = 11.dp,
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = policy.appLabel,
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = policy.packageName,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            if (isAllowed) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.3f))
                Text(
                    text = "Portées autorisées",
                    style = MaterialTheme.typography.labelLarge,
                )
                PolicyScopeSwitchRow(
                    title = "Déposer",
                    subtitle = "Envoyer de nouvelles sauvegardes vers le coffre.",
                    checked = policy.allowDeposit,
                    onCheckedChange = {
                        onUpdateScopes(it, policy.allowRestore, policy.allowSchedule)
                    },
                    tag = "scope_deposit_${policy.packageName}",
                )
                PolicyScopeSwitchRow(
                    title = "Restaurer",
                    subtitle = "Récupérer ses sauvegardes existantes.",
                    checked = policy.allowRestore,
                    onCheckedChange = {
                        onUpdateScopes(policy.allowDeposit, it, policy.allowSchedule)
                    },
                    tag = "scope_restore_${policy.packageName}",
                )
                PolicyScopeSwitchRow(
                    title = "Planifier",
                    subtitle = "Recevoir des demandes périodiques automatiques.",
                    checked = policy.allowSchedule,
                    onCheckedChange = {
                        onUpdateScopes(policy.allowDeposit, policy.allowRestore, it)
                    },
                    tag = "scope_schedule_${policy.packageName}",
                )

                HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.3f))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Schedule,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.secondary,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        text = "Fréquence des demandes par Clouded",
                        style = MaterialTheme.typography.labelLarge,
                    )
                }

                if (policy.allowSchedule) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        BackupScheduleFrequency.entries.forEach { frequency ->
                            FilterChip(
                                selected = policy.scheduleFrequency == frequency,
                                onClick = { onUpdateSchedule(frequency) },
                                label = { Text(frequency.label) },
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("schedule_chip_${policy.packageName}_${frequency.name.lowercase()}"),
                            )
                        }
                    }
                } else {
                    Text(
                        text = "Activez la portée « Planifier » ci-dessus pour programmer des demandes automatiques.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                val statusDetails = buildString {
                    policy.lastRequestStatus?.let { append(it) }
                    policy.lastAutoBackupAtMillis?.let { ms ->
                        if (isNotEmpty()) append("\n")
                        append("Dernière sauvegarde auto : ${Formatters.formatUnixTimestamp(ms / 1000L)}")
                    }
                }
                if (statusDetails.isNotBlank()) {
                    Text(
                        text = statusDetails,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                OutlinedButton(
                    onClick = onRequestNow,
                    modifier = Modifier
                        .fillMaxWidth()
                        .minimumInteractiveComponentSize()
                        .testTag("request_now_${policy.packageName}"),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Send,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Demander une sauvegarde maintenant")
                }
            }

            if (canResetPairing) {
                OutlinedButton(
                    onClick = onResetPairing,
                    modifier = Modifier
                        .fillMaxWidth()
                        .minimumInteractiveComponentSize()
                        .testTag("reset_pairing_${policy.packageName}"),
                ) {
                    Text("Réinitialiser l'empreinte (ré-appairer)")
                }
            }

            if (!isAllowed && !canResetPairing) {
                Text(
                    text = "Autorisez cette application pour configurer sa fréquence de sauvegarde et demander une sauvegarde manuelle.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun PolicyScopeSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    tag: String,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = Modifier.testTag(tag),
        )
    }
}
