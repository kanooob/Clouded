package com.example.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.AutoDelete
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.CloudQueue
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DataObject
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.Replay
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Send
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.BuildConfig
import com.example.R
import com.example.data.local.AppApprovalStatus
import com.example.data.local.AppPolicyEntity
import com.example.data.local.BackupScheduleFrequency
import com.example.data.prefs.StorageMode
import com.example.data.prefs.VaultSettingsRepository
import com.example.data.remote.TransportSecurity
import com.example.domain.BackupPathSpec
import com.example.ipc.IpcSecurity
import com.example.ui.components.AppIconBadge
import com.example.ui.components.BackupEncryptionCard
import com.example.ui.components.BackupFolderSelectorContent
import com.example.ui.components.CloudDavConfigForm
import com.example.ui.components.InsecureHttpWarningSection
import com.example.ui.components.JsonExportSheet
import com.example.ui.components.JsonImportConfirmDialog
import com.example.ui.components.NfsConfigForm
import com.example.ui.components.RemoteFolderPickerDialog
import com.example.ui.components.S3ConfigForm
import com.example.ui.components.SmbConfigForm
import com.example.ui.components.StorageModeOptionTile
import com.example.ui.theme.LocalVaultStatusColors
import com.example.ui.util.Formatters
import com.example.ui.viewmodel.ConnectionTestState
import com.example.ui.viewmodel.SettingsViewModel

private val settingsRetentionChoices = listOf(3, 5, 10, 20, 50, 0)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    viewModel: SettingsViewModel,
    onOpenAppPermissions: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val draft by viewModel.draftSettings.collectAsStateWithLifecycle()
    val savedVaultUser by viewModel.savedVaultUser.collectAsStateWithLifecycle()
    val pendingRenamePrompt by viewModel.pendingRenamePrompt.collectAsStateWithLifecycle()
    val isRenamingFolder by viewModel.isRenamingFolder.collectAsStateWithLifecycle()
    val testState by viewModel.connectionTest.collectAsStateWithLifecycle()
    val savedConfirmation by viewModel.savedConfirmation.collectAsStateWithLifecycle()
    val appPolicies by viewModel.appPolicies.collectAsStateWithLifecycle()
    val allTransfers by viewModel.allTransfers.collectAsStateWithLifecycle()
    val cryptoError by viewModel.cryptoError.collectAsStateWithLifecycle()
    val encryptionBusy by viewModel.encryptionBusy.collectAsStateWithLifecycle()
    val encryptionError by viewModel.encryptionError.collectAsStateWithLifecycle()
    val pendingRecoveryKey by viewModel.pendingOneTimeRecoveryKey.collectAsStateWithLifecycle()
    val pendingImportPreview by viewModel.pendingImportPreview.collectAsStateWithLifecycle()
    val isImportingJson by viewModel.isImportingJson.collectAsStateWithLifecycle()
    val pendingDestinationWarning by viewModel.pendingDestinationWarning.collectAsStateWithLifecycle()

    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }
    var passwordVisible by remember { mutableStateOf(false) }
    var showDeveloperGuide by remember { mutableStateOf(false) }
    var showExportSheet by remember { mutableStateOf(false) }
    var showRemoteFolderPicker by remember { mutableStateOf(false) }

    val importJsonLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            viewModel.prepareImportFromUri(uri)
        }
    }

    val folderPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree(),
    ) { uri ->
        if (uri != null) {
            runCatching {
                val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                context.contentResolver.takePersistableUriPermission(uri, flags)
            }
            viewModel.updateLocalTreeUri(uri.toString())
        }
    }

    LaunchedEffect(savedConfirmation) {
        if (!savedConfirmation.isNullOrBlank()) {
            snackbarHostState.showSnackbar(savedConfirmation!!)
            viewModel.clearSavedConfirmation()
        }
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            text = stringResource(R.string.settings_title),
                            style = MaterialTheme.typography.headlineSmall,
                        )
                        Text(
                            text = "${draft.storageMode.displayName} & sécurité IPC",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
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
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                if (!cryptoError.isNullOrBlank()) {
                    item {
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = MaterialTheme.colorScheme.errorContainer,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.5f)),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("settings_keystore_error_banner"),
                        ) {
                            Row(
                                modifier = Modifier.padding(14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.ErrorOutline,
                                    contentDescription = "Erreur Keystore",
                                    tint = MaterialTheme.colorScheme.error,
                                )
                                Text(
                                    text = cryptoError!!,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onErrorContainer,
                                    modifier = Modifier.weight(1f),
                                )
                                TextButton(
                                    onClick = viewModel::clearCryptoError,
                                    modifier = Modifier.minimumInteractiveComponentSize(),
                                ) {
                                    Text("OK")
                                }
                            }
                        }
                    }
                }

                item {
                    BackupEncryptionCard(
                        settings = draft,
                        isBusy = encryptionBusy,
                        errorMessage = encryptionError,
                        pendingOneTimeRecoveryKey = pendingRecoveryKey,
                        onEnable = viewModel::enableBackupEncryption,
                        onUnlock = viewModel::unlockBackupEncryption,
                        onChangePassphrase = viewModel::changeBackupPassphrase,
                        onDisable = viewModel::disableBackupEncryption,
                        onAcknowledgeRecoveryKey = viewModel::acknowledgeOneTimeRecoveryKey,
                        onClearError = viewModel::clearEncryptionError,
                        onCopyFeedback = viewModel::showFeedback,
                    )
                }

                item {
                    SectionCard(
                        icon = Icons.Rounded.Lock,
                        title = stringResource(R.string.settings_app_lock_title),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                                Text(
                                    text = stringResource(R.string.settings_app_lock_method),
                                    style = MaterialTheme.typography.titleMedium,
                                )
                                Text(
                                    text = if (draft.appLockEnabled) {
                                        stringResource(R.string.settings_app_lock_enabled_desc)
                                    } else {
                                        stringResource(R.string.settings_app_lock_disabled_desc)
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Switch(
                                checked = draft.appLockEnabled,
                                onCheckedChange = viewModel::updateAppLockEnabled,
                                modifier = Modifier.testTag("settings_app_lock_switch"),
                            )
                        }
                    }
                }

                item {
                    SectionCard(
                        icon = Icons.Rounded.Storage,
                        title = "Moyens de stockage",
                    ) {
                        StorageMode.entries.forEach { mode ->
                            StorageModeOptionTile(
                                mode = mode,
                                selected = draft.storageMode == mode,
                                configured = draft.isModeConfigured(mode),
                                onClick = { viewModel.updateStorageMode(mode) },
                            )
                        }
                    }
                }

                item {
                    SectionCard(
                        icon = Icons.Rounded.Person,
                        title = "Profil & dossier de sauvegarde",
                    ) {
                        val sanitizedSavedUser = BackupPathSpec.sanitizeUser(savedVaultUser)
                        val sanitizedDraftUser = BackupPathSpec.sanitizeUser(draft.vaultUser)
                        val hasPendingUserChange = sanitizedDraftUser != sanitizedSavedUser

                        OutlinedTextField(
                            value = draft.vaultUser,
                            onValueChange = viewModel::updateVaultUser,
                            label = { Text("Nom [utilisateur]") },
                            placeholder = { Text("default") },
                            singleLine = true,
                            enabled = !isRenamingFolder,
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                            keyboardActions = KeyboardActions(
                                onDone = {
                                    if (hasPendingUserChange) {
                                        viewModel.requestApplyVaultUser()
                                    }
                                },
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("settings_vault_user_input"),
                        )
                        if (hasPendingUserChange) {
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(
                                    modifier = Modifier.padding(12.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Text(
                                        text = "Changement : @$sanitizedSavedUser → @$sanitizedDraftUser",
                                        style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                                    )
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        OutlinedButton(
                                            onClick = viewModel::revertVaultUser,
                                            enabled = !isRenamingFolder,
                                            modifier = Modifier
                                                .weight(1f)
                                                .minimumInteractiveComponentSize()
                                                .testTag("settings_revert_vault_user_button"),
                                        ) {
                                            Text("Annuler")
                                        }
                                        Button(
                                            onClick = { viewModel.requestApplyVaultUser() },
                                            enabled = !isRenamingFolder,
                                            modifier = Modifier
                                                .weight(1f)
                                                .minimumInteractiveComponentSize()
                                                .testTag("settings_apply_vault_user_button"),
                                        ) {
                                            Text("Appliquer")
                                        }
                                    }
                                }
                            }
                        }
                        HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f))
                        OutlinedTextField(
                            value = draft.deviceName,
                            onValueChange = viewModel::updateDeviceName,
                            label = { Text("Nom de cet appareil") },
                            supportingText = {
                                Text("ID : ${draft.deviceShortId} · Même nom [utilisateur] sur plusieurs appareils = coffre partagé sans écrasement.")
                            },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                            keyboardActions = KeyboardActions(
                                onDone = { viewModel.applyDeviceName(draft.deviceName) },
                            ),
                            trailingIcon = {
                                TextButton(
                                    onClick = { viewModel.applyDeviceName(draft.deviceName) },
                                    modifier = Modifier
                                        .minimumInteractiveComponentSize()
                                        .testTag("settings_apply_device_name_button"),
                                ) {
                                    Text("OK")
                                }
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("settings_device_name_input"),
                        )
                        HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f))
                        BackupFolderSelectorContent(
                            draft = draft,
                            onBackupFolderChange = viewModel::updateBackupFolder,
                            onBrowseClick = when {
                                draft.supportsRemoteFolderBrowser -> ({ showRemoteFolderPicker = true })
                                draft.storageMode == StorageMode.SAF_FOLDER -> ({ folderPickerLauncher.launch(null) })
                                else -> null
                            },
                        )
                    }
                }

                when (draft.storageMode) {
                    StorageMode.LOCAL -> {
                        item {
                            SectionCard(
                                icon = Icons.Rounded.PhoneAndroid,
                                title = "Stockage interne privé",
                            ) {
                                Text(
                                    text = "Aucune permission de stockage n'est demandée. Les sauvegardes sont isolées dans le coffre privé interne de Clouded sur votre téléphone.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )

                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Column(
                                        modifier = Modifier.padding(12.dp),
                                        verticalArrangement = Arrangement.spacedBy(2.dp),
                                    ) {
                                        Text(
                                            text = "Emplacement actif",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                        Text(
                                            text = viewModel.getLocalDisplayLocation(draft),
                                            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                                        )
                                    }
                                }

                                OutlinedButton(
                                    onClick = viewModel::testConnection,
                                    enabled = testState !is ConnectionTestState.Testing,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .minimumInteractiveComponentSize()
                                        .testTag("settings_verify_local_button"),
                                ) {
                                    if (testState is ConnectionTestState.Testing) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(16.dp),
                                            strokeWidth = 2.dp,
                                        )
                                        Spacer(modifier = Modifier.width(8.dp))
                                    }
                                    Text("Vérifier l'espace interne")
                                }

                                ConnectionStatusFeedback(testState = testState)
                            }
                        }
                    }

                    StorageMode.SAF_FOLDER -> {
                        item {
                            SectionCard(
                                icon = Icons.Rounded.FolderOpen,
                                title = "Dossier externe / Carte SD (SAF)",
                            ) {
                                Text(
                                    text = "Choisissez un dossier via le sélecteur Android (Documents, carte SD, clé USB OTG ou dossier synchronisé par Syncthing, Drive ou Proton Drive). Aucune permission large requise.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )

                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Column(
                                        modifier = Modifier.padding(12.dp),
                                        verticalArrangement = Arrangement.spacedBy(2.dp),
                                    ) {
                                        Text(
                                            text = "Dossier externe actif",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                        Text(
                                            text = viewModel.getLocalDisplayLocation(draft),
                                            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                                        )
                                    }
                                }

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    Button(
                                        onClick = { folderPickerLauncher.launch(null) },
                                        modifier = Modifier
                                            .weight(1f)
                                            .minimumInteractiveComponentSize()
                                            .testTag("settings_pick_local_folder_button"),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.FolderOpen,
                                            contentDescription = null,
                                            modifier = Modifier.size(18.dp),
                                        )
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text("Choisir un dossier")
                                    }

                                    OutlinedButton(
                                        onClick = viewModel::testConnection,
                                        enabled = testState !is ConnectionTestState.Testing,
                                        modifier = Modifier
                                            .weight(1f)
                                            .minimumInteractiveComponentSize()
                                            .testTag("settings_verify_local_button"),
                                    ) {
                                        if (testState is ConnectionTestState.Testing) {
                                            CircularProgressIndicator(
                                                modifier = Modifier.size(16.dp),
                                                strokeWidth = 2.dp,
                                            )
                                            Spacer(modifier = Modifier.width(8.dp))
                                        }
                                        Text("Vérifier")
                                    }
                                }

                                if (draft.localTreeUri.isNotBlank()) {
                                    OutlinedButton(
                                        onClick = { viewModel.updateLocalTreeUri("") },
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .minimumInteractiveComponentSize()
                                            .testTag("settings_reset_internal_folder_button"),
                                    ) {
                                        Text("Dissocier et revenir au stockage interne")
                                    }
                                }

                                ConnectionStatusFeedback(testState = testState)
                            }
                        }
                    }

                    StorageMode.NEXTCLOUD -> {
                        item {
                            SectionCard(
                                icon = Icons.Rounded.CloudQueue,
                                title = "Serveur Nextcloud",
                            ) {
                                CloudDavConfigForm(
                                    serviceName = "Nextcloud",
                                    urlValue = draft.nextcloudUrl,
                                    urlPlaceholder = "https://cloud.exemple.fr",
                                    usernameValue = draft.nextcloudUsername,
                                    passwordValue = draft.nextcloudPassword,
                                    testState = testState,
                                    onUrlChange = viewModel::updateNextcloudUrl,
                                    onUsernameChange = viewModel::updateNextcloudUsername,
                                    onPasswordChange = viewModel::updateNextcloudPassword,
                                    onTestConnection = viewModel::testConnection,
                                    onSave = viewModel::saveSettings,
                                    tagPrefix = "settings_nextcloud",
                                    allowInsecureLocalHttp = draft.allowInsecureLocalHttp,
                                    onAllowInsecureLocalHttpChange = viewModel::updateAllowInsecureLocalHttp,
                                )
                                ConnectionStatusFeedback(testState = testState)
                            }
                        }
                    }

                    StorageMode.OWNCLOUD -> {
                        item {
                            SectionCard(
                                icon = Icons.Rounded.CloudQueue,
                                title = "Serveur ownCloud",
                            ) {
                                CloudDavConfigForm(
                                    serviceName = "ownCloud",
                                    urlValue = draft.owncloudUrl,
                                    urlPlaceholder = "https://owncloud.exemple.fr",
                                    usernameValue = draft.owncloudUsername,
                                    passwordValue = draft.owncloudPassword,
                                    testState = testState,
                                    onUrlChange = viewModel::updateOwncloudUrl,
                                    onUsernameChange = viewModel::updateOwncloudUsername,
                                    onPasswordChange = viewModel::updateOwncloudPassword,
                                    onTestConnection = viewModel::testConnection,
                                    onSave = viewModel::saveSettings,
                                    tagPrefix = "settings_owncloud",
                                    allowInsecureLocalHttp = draft.allowInsecureLocalHttp,
                                    onAllowInsecureLocalHttpChange = viewModel::updateAllowInsecureLocalHttp,
                                )
                                ConnectionStatusFeedback(testState = testState)
                            }
                        }
                    }

                    StorageMode.SMB -> {
                        item {
                            SectionCard(
                                icon = Icons.Rounded.Dns,
                                title = "Partage réseau SMB / Samba",
                            ) {
                                SmbConfigForm(
                                    draft = draft,
                                    testState = testState,
                                    onHostChange = viewModel::updateSmbHost,
                                    onPortChange = viewModel::updateSmbPort,
                                    onShareChange = viewModel::updateSmbShare,
                                    onDomainChange = viewModel::updateSmbDomain,
                                    onUsernameChange = viewModel::updateSmbUsername,
                                    onPasswordChange = viewModel::updateSmbPassword,
                                    onTestConnection = viewModel::testConnection,
                                    onSave = viewModel::saveSettings,
                                )
                                ConnectionStatusFeedback(testState = testState)
                            }
                        }
                    }

                    StorageMode.NFS -> {
                        item {
                            SectionCard(
                                icon = Icons.Rounded.Storage,
                                title = "Serveur NFS (v3)",
                            ) {
                                NfsConfigForm(
                                    draft = draft,
                                    testState = testState,
                                    onHostChange = viewModel::updateNfsHost,
                                    onExportChange = viewModel::updateNfsExport,
                                    onUidChange = viewModel::updateNfsUid,
                                    onGidChange = viewModel::updateNfsGid,
                                    onTestConnection = viewModel::testConnection,
                                    onSave = viewModel::saveSettings,
                                )
                                ConnectionStatusFeedback(testState = testState)
                            }
                        }
                    }

                    StorageMode.S3_COMPATIBLE -> {
                        item {
                            SectionCard(
                                icon = Icons.Rounded.CloudQueue,
                                title = "Stockage objet S3 compatible",
                            ) {
                                S3ConfigForm(
                                    draft = draft,
                                    testState = testState,
                                    onEndpointChange = viewModel::updateS3Endpoint,
                                    onBucketChange = viewModel::updateS3Bucket,
                                    onRegionChange = viewModel::updateS3Region,
                                    onAccessKeyChange = viewModel::updateS3AccessKey,
                                    onSecretKeyChange = viewModel::updateS3SecretKey,
                                    onPrefixChange = viewModel::updateS3Prefix,
                                    onForcePathStyleChange = viewModel::updateS3ForcePathStyle,
                                    onTestConnection = viewModel::testConnection,
                                    onSave = viewModel::saveSettings,
                                    onAllowInsecureLocalHttpChange = viewModel::updateAllowInsecureLocalHttp,
                                    onSessionTokenChange = viewModel::updateS3SessionToken,
                                )
                                ConnectionStatusFeedback(testState = testState)
                            }
                        }
                    }

                    StorageMode.WEBDAV -> {
                    item {
                        SectionCard(
                            icon = Icons.Rounded.Dns,
                            title = "Serveur WebDAV",
                        ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Lock,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.secondary,
                                modifier = Modifier.size(16.dp),
                            )
                            Text(
                                text = "Identifiants chiffrés via Android Keystore (AES-256-GCM)",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.secondary,
                            )
                        }

                        OutlinedTextField(
                            value = draft.webDavUrl,
                            onValueChange = viewModel::updateWebDavUrl,
                            label = { Text("URL du serveur WebDAV") },
                            placeholder = { Text("https://nas.local:5006/dav") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("settings_webdav_url_input"),
                        )

                        if (TransportSecurity.isInsecureHttpUrl(draft.webDavUrl) || draft.allowInsecureLocalHttp) {
                            InsecureHttpWarningSection(
                                urlValue = draft.webDavUrl,
                                checked = draft.allowInsecureLocalHttp,
                                onCheckedChange = viewModel::updateAllowInsecureLocalHttp,
                                tag = "settings_webdav_allow_http_switch",
                            )
                        }

                        OutlinedTextField(
                            value = draft.username,
                            onValueChange = viewModel::updateUsername,
                            label = { Text("Nom d'utilisateur") },
                            singleLine = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("settings_username_input"),
                        )

                        OutlinedTextField(
                            value = draft.password,
                            onValueChange = viewModel::updatePassword,
                            label = { Text("Mot de passe") },
                            singleLine = true,
                            visualTransformation = if (passwordVisible) {
                                VisualTransformation.None
                            } else {
                                PasswordVisualTransformation()
                            },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                            trailingIcon = {
                                IconButton(
                                    onClick = { passwordVisible = !passwordVisible },
                                    modifier = Modifier.minimumInteractiveComponentSize(),
                                ) {
                                    Icon(
                                        imageVector = if (passwordVisible) {
                                            Icons.Rounded.VisibilityOff
                                        } else {
                                            Icons.Rounded.Visibility
                                        },
                                        contentDescription = "Afficher ou masquer le mot de passe",
                                    )
                                }
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("settings_password_input"),
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            OutlinedButton(
                                onClick = viewModel::testConnection,
                                enabled = testState !is ConnectionTestState.Testing,
                                modifier = Modifier
                                    .weight(1f)
                                    .minimumInteractiveComponentSize()
                                    .testTag("settings_test_connection_button"),
                            ) {
                                if (testState is ConnectionTestState.Testing) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(16.dp),
                                        strokeWidth = 2.dp,
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                }
                                Text(stringResource(R.string.action_test_connection))
                            }

                            Button(
                                onClick = viewModel::saveSettings,
                                modifier = Modifier
                                    .weight(1f)
                                    .minimumInteractiveComponentSize()
                                    .testTag("settings_save_button"),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Save,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(stringResource(R.string.action_save))
                            }
                        }

                        ConnectionStatusFeedback(testState = testState)
                        }
                    }
                    }
                }

                item {
                    SectionCard(
                        icon = Icons.Rounded.Security,
                        title = "Autorisations des applications",
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                                Text(
                                    text = "Autoriser automatiquement toute nouvelle application",
                                    style = MaterialTheme.typography.titleMedium,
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
                                modifier = Modifier.testTag("settings_auto_approve_switch"),
                            )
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
                        val summaryLine = when {
                            appPolicies.isEmpty() -> "Aucune application enregistrée pour le moment"
                            else -> buildString {
                                append("$allowedCount autorisée(s) · $deniedCount refusée(s)")
                                if (pendingCount > 0) append(" · $pendingCount en attente")
                            }
                        }

                        HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))

                        Surface(
                            onClick = onOpenAppPermissions,
                            shape = RoundedCornerShape(14.dp),
                            border = BorderStroke(
                                1.dp,
                                if (alertCount > 0) {
                                    MaterialTheme.colorScheme.error.copy(alpha = 0.6f)
                                } else {
                                    MaterialTheme.colorScheme.outline.copy(alpha = 0.45f)
                                },
                            ),
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
                            modifier = Modifier
                                .fillMaxWidth()
                                .minimumInteractiveComponentSize()
                                .testTag("settings_open_app_permissions_button"),
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(2.dp),
                                ) {
                                    Text(
                                        text = "Gérer les applications (${appPolicies.size})",
                                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                    )
                                    Text(
                                        text = summaryLine,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                if (alertCount > 0) {
                                    Surface(
                                        shape = RoundedCornerShape(50),
                                        color = MaterialTheme.colorScheme.errorContainer,
                                    ) {
                                        Text(
                                            text = "$alertCount alerte(s)",
                                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                            color = MaterialTheme.colorScheme.error,
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                        )
                                    }
                                }
                                Icon(
                                    imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                                    contentDescription = "Ouvrir les autorisations des applications",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }

                item {
                    SectionCard(
                        icon = Icons.Rounded.AutoDelete,
                        title = "Fréquence & conservation par défaut",
                    ) {
                        Text(
                            text = "Fréquence de demande par défaut (nouvelles apps)",
                            style = MaterialTheme.typography.labelLarge,
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            BackupScheduleFrequency.entries.forEach { option ->
                                FilterChip(
                                    selected = draft.defaultScheduleFrequency == option,
                                    onClick = { viewModel.updateDefaultScheduleFrequency(option) },
                                    label = { Text(option.label) },
                                    modifier = Modifier
                                        .minimumInteractiveComponentSize()
                                        .testTag("settings_default_freq_${option.name.lowercase()}"),
                                )
                            }
                        }

                        HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f))

                        Text(
                            text = if (draft.maxBackupsPerApp <= 0) {
                                "Conservation : illimitée par application"
                            } else {
                                "Conservation : ${draft.maxBackupsPerApp} sauvegardes max par application"
                            },
                            style = MaterialTheme.typography.labelLarge,
                        )
                        Text(
                            text = "Au-delà de cette limite, les sauvegardes les plus anciennes sont supprimées automatiquement après un nouveau dépôt.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            settingsRetentionChoices.forEach { count ->
                                FilterChip(
                                    selected = draft.maxBackupsPerApp == count,
                                    onClick = { viewModel.updateMaxBackupsPerApp(count) },
                                    label = { Text(if (count == 0) "Illimité" else "$count max") },
                                    modifier = Modifier
                                        .minimumInteractiveComponentSize()
                                        .testTag("settings_retention_$count"),
                                )
                            }
                        }
                    }
                }

                if (draft.storageMode.isRemote) {
                    item {
                        SectionCard(
                            icon = Icons.Rounded.Wifi,
                            title = "Contrainte réseau WorkManager",
                        ) {
                            NetworkConstraintOption(
                                title = "Wi-Fi uniquement",
                                subtitle = "Évite la consommation de données mobiles pour les gros fichiers.",
                                selected = draft.wifiOnly,
                                onClick = { viewModel.updateWifiOnly(true) },
                                tag = "settings_network_wifi_only",
                            )
                            NetworkConstraintOption(
                                title = "Toutes connexions",
                                subtitle = "Synchronise dès qu'un réseau Wi-Fi ou cellulaire est disponible.",
                                selected = !draft.wifiOnly,
                                onClick = { viewModel.updateWifiOnly(false) },
                                tag = "settings_network_all",
                            )
                        }
                    }
                }

                item {
                    SectionCard(
                        icon = Icons.Rounded.DataObject,
                        title = "Export JSON & portabilité",
                    ) {
                        Text(
                            text = "Exportez l'historique des transferts, les métadonnées de stockage (sans mots de passe ni clés secrètes) et les règles des applications connectées au format JSON.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Button(
                            onClick = { showExportSheet = true },
                            modifier = Modifier
                                .fillMaxWidth()
                                .minimumInteractiveComponentSize()
                                .testTag("settings_export_json_button"),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.DataObject,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Exporter les données en JSON")
                        }
                        OutlinedButton(
                            onClick = {
                                importJsonLauncher.launch(arrayOf("application/json", "text/*", "*/*"))
                            },
                            enabled = !isImportingJson,
                            modifier = Modifier
                                .fillMaxWidth()
                                .minimumInteractiveComponentSize()
                                .testTag("settings_import_json_button"),
                        ) {
                            Text(if (isImportingJson) "Lecture du fichier…" else "Importer un export JSON")
                        }
                    }
                }

                item {
                    SectionCard(
                        icon = Icons.Rounded.Code,
                        title = "Intégration développeur (IPC)",
                    ) {
                        Text(
                            text = "Vous développez une application tierce ? Consultez le tutoriel pas-à-pas pour déposer et restaurer des sauvegardes via les Intents Clouded.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                text = "Protocole v3 : CONNECT · DEPOSIT · FETCH · REQUEST_BACKUP",
                                style = MaterialTheme.typography.labelSmall,
                                modifier = Modifier.padding(10.dp),
                            )
                        }
                        OutlinedButton(
                            onClick = { showDeveloperGuide = true },
                            modifier = Modifier
                                .fillMaxWidth()
                                .minimumInteractiveComponentSize()
                                .testTag("settings_open_developer_guide_button"),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Code,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Ouvrir le tutoriel d'intégration")
                        }

                        HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f))

                        Text(
                            text = "Lien de téléchargement GitHub (pour les apps tierces)",
                            style = MaterialTheme.typography.labelMedium,
                        )
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                text = VaultSettingsRepository.GITHUB_RELEASES_URL,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.padding(10.dp),
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            OutlinedButton(
                                onClick = {
                                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                    cm.setPrimaryClip(
                                        ClipData.newPlainText(
                                            "Clouded GitHub",
                                            VaultSettingsRepository.GITHUB_RELEASES_URL,
                                        ),
                                    )
                                    viewModel.showFeedback("Lien GitHub copié.")
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .minimumInteractiveComponentSize()
                                    .testTag("settings_copy_github_button"),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.ContentCopy,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Copier")
                            }
                            OutlinedButton(
                                onClick = {
                                    val intent = Intent(
                                        Intent.ACTION_VIEW,
                                        Uri.parse(VaultSettingsRepository.GITHUB_RELEASES_URL),
                                    )
                                    runCatching { context.startActivity(intent) }
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .minimumInteractiveComponentSize()
                                    .testTag("settings_open_github_button"),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.OpenInNew,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Ouvrir")
                            }
                        }
                    }
                }

                item {
                    Card(
                        shape = RoundedCornerShape(18.dp),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.45f)),
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                        ),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = "Clouded v${BuildConfig.VERSION_NAME} (SimVer)",
                                style = MaterialTheme.typography.titleMedium,
                            )
                            Text(
                                text = "Incrément mineur 3.5.0 : empreinte numérique .sha256 associée aux sauvegardes (vérification IPC sans téléchargement complet) et menu à 3 points dans les autorisations.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            OutlinedButton(
                                onClick = { viewModel.reopenOnboarding() },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .minimumInteractiveComponentSize()
                                    .testTag("settings_reopen_onboarding_button"),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Replay,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("Revoir l'écran de bienvenue")
                            }
                        }
                    }
                }
            }
        }
    }

    if (showDeveloperGuide) {
        DeveloperGuideSheet(
            onDismiss = { showDeveloperGuide = false },
        )
    }

    if (showExportSheet) {
        JsonExportSheet(
            settings = draft,
            allTransfers = allTransfers,
            filteredTransfers = allTransfers,
            policies = appPolicies,
            hasActiveFilter = false,
            onDismiss = { showExportSheet = false },
            onResultMessage = { viewModel.showFeedback(it) },
        )
    }

    if (showRemoteFolderPicker) {
        RemoteFolderPickerDialog(
            initialPath = draft.effectiveBackupFolder,
            storageLabel = draft.storageMode.displayName,
            onListSubdirectories = viewModel::listRemoteSubdirectories,
            onCreateDirectory = viewModel::createRemoteDirectory,
            onSelectFolder = { chosen ->
                viewModel.applyBackupFolder(chosen)
                showRemoteFolderPicker = false
            },
            onDismiss = { showRemoteFolderPicker = false },
        )
    }

    pendingDestinationWarning?.let { warning ->
        AlertDialog(
            onDismissRequest = viewModel::cancelDestinationChange,
            title = { Text(warning.title) },
            text = { Text(warning.message, style = MaterialTheme.typography.bodyMedium) },
            confirmButton = {
                Button(
                    onClick = viewModel::confirmDestinationChange,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("settings_confirm_destination_change_button"),
                ) {
                    Text("Continuer")
                }
            },
            dismissButton = {
                OutlinedButton(
                    onClick = viewModel::cancelDestinationChange,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("settings_cancel_destination_change_button"),
                ) {
                    Text("Annuler")
                }
            },
        )
    }

    pendingImportPreview?.let { preview ->
        JsonImportConfirmDialog(
            export = preview,
            isImporting = isImportingJson,
            onConfirm = viewModel::confirmPendingImport,
            onDismiss = viewModel::cancelPendingImport,
        )
    }

    pendingRenamePrompt?.let { prompt ->
        AlertDialog(
            onDismissRequest = {
                if (!isRenamingFolder) {
                    viewModel.cancelVaultUserRename()
                }
            },
            title = {
                Text("Renommer le dossier de sauvegarde ?")
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "Vous changez le nom d'utilisateur de « ${prompt.oldUser} » vers « ${prompt.newUser} ».",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = "${prompt.backupFolder}/${prompt.oldUser}/\n→ ${prompt.backupFolder}/${prompt.newUser}/",
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                            modifier = Modifier.padding(10.dp),
                        )
                    }
                    Text(
                        text = "Souhaitez-vous renommer le dossier de sauvegarde actuel pour conserver vos sauvegardes existantes ?",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (isRenamingFolder) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.padding(top = 4.dp),
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                            )
                            Text(
                                text = "Renommage du dossier en cours…",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                }
            },
            confirmButton = {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Button(
                        onClick = viewModel::confirmRenameVaultUserFolder,
                        enabled = !isRenamingFolder,
                        modifier = Modifier
                            .fillMaxWidth()
                            .minimumInteractiveComponentSize()
                            .testTag("rename_vault_user_folder_confirm_button"),
                    ) {
                        Text("Renommer le dossier")
                    }
                    OutlinedButton(
                        onClick = viewModel::confirmVaultUserWithoutRename,
                        enabled = !isRenamingFolder,
                        modifier = Modifier
                            .fillMaxWidth()
                            .minimumInteractiveComponentSize()
                            .testTag("keep_old_vault_user_folder_button"),
                    ) {
                        Text("Ne pas renommer")
                    }
                    TextButton(
                        onClick = viewModel::cancelVaultUserRename,
                        enabled = !isRenamingFolder,
                        modifier = Modifier
                            .fillMaxWidth()
                            .minimumInteractiveComponentSize()
                            .testTag("cancel_rename_vault_user_button"),
                    ) {
                        Text("Annuler")
                    }
                }
            },
        )
    }
}

@Composable
private fun SectionCard(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    content: @Composable () -> Unit,
) {
    Card(
        shape = RoundedCornerShape(20.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.55f)),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                )
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleLarge,
                )
            }
            content()
        }
    }
}

@Composable
private fun ConnectionStatusFeedback(testState: ConnectionTestState) {
    val statusColors = LocalVaultStatusColors.current
    when (testState) {
        ConnectionTestState.Idle, ConnectionTestState.Testing -> Unit
        is ConnectionTestState.Success -> {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = statusColors.syncedContainer,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.CheckCircle,
                        contentDescription = null,
                        tint = statusColors.synced,
                    )
                    Text(
                        text = testState.message,
                        style = MaterialTheme.typography.bodySmall,
                        color = statusColors.synced,
                    )
                }
            }
        }
        is ConnectionTestState.Error -> {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.errorContainer,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.ErrorOutline,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.error,
                    )
                    Text(
                        text = testState.message,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        }
    }
}

@Composable
private fun NetworkConstraintOption(
    title: String,
    subtitle: String,
    selected: Boolean,
    onClick: () -> Unit,
    tag: String,
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(
            1.dp,
            if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline.copy(alpha = 0.5f),
        ),
        color = if (selected) {
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f)
        } else {
            MaterialTheme.colorScheme.surface
        },
        modifier = Modifier
            .fillMaxWidth()
            .minimumInteractiveComponentSize()
            .testTag(tag),
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RadioButton(selected = selected, onClick = onClick)
            Spacer(modifier = Modifier.width(8.dp))
            Column {
                Text(text = title, style = MaterialTheme.typography.titleMedium)
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}
