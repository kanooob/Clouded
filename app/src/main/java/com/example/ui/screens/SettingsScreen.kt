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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.BuildConfig
import com.example.data.local.AppApprovalStatus
import com.example.data.local.AppPolicyEntity
import com.example.data.local.BackupScheduleFrequency
import com.example.data.prefs.StorageMode
import com.example.data.prefs.VaultSettingsRepository
import com.example.domain.BackupPathSpec
import com.example.ipc.IpcSecurity
import com.example.ui.components.AppIconBadge
import com.example.ui.components.BackupFolderSelectorContent
import com.example.ui.components.CloudDavConfigForm
import com.example.ui.components.JsonExportSheet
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
    modifier: Modifier = Modifier,
) {
    val draft by viewModel.draftSettings.collectAsStateWithLifecycle()
    val testState by viewModel.connectionTest.collectAsStateWithLifecycle()
    val savedConfirmation by viewModel.savedConfirmation.collectAsStateWithLifecycle()
    val appPolicies by viewModel.appPolicies.collectAsStateWithLifecycle()
    val allTransfers by viewModel.allTransfers.collectAsStateWithLifecycle()

    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }
    var passwordVisible by remember { mutableStateOf(false) }
    var showDeveloperGuide by remember { mutableStateOf(false) }
    var showExportSheet by remember { mutableStateOf(false) }
    var showRemoteFolderPicker by remember { mutableStateOf(false) }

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
                            text = "Configuration",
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
                        OutlinedTextField(
                            value = draft.vaultUser,
                            onValueChange = viewModel::updateVaultUser,
                            label = { Text("Nom [utilisateur]") },
                            placeholder = { Text("default") },
                            singleLine = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("settings_vault_user_input"),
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
                                Text("Tester la connexion")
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
                                Text("Enregistrer")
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

                        HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))
                        Text(
                            text = "Applications connectées & planification",
                            style = MaterialTheme.typography.labelLarge,
                        )
                        if (appPolicies.isEmpty()) {
                            Text(
                                text = "Aucune application enregistrée pour le moment. Dès qu'une app appelle REGISTER_APP ou dépose une première sauvegarde, vous pourrez choisir sa fréquence automatique ici.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        } else {
                            appPolicies.forEach { policy ->
                                AppPolicyCard(
                                    policy = policy,
                                    onUpdateStatus = { status ->
                                        viewModel.setAppPolicyStatus(policy, status)
                                    },
                                    onUpdateSchedule = { frequency ->
                                        viewModel.updateAppSchedule(policy, frequency)
                                    },
                                    onRequestNow = {
                                        viewModel.requestBackupNow(policy)
                                    },
                                    onResetPairing = {
                                        viewModel.resetAppPairing(policy)
                                    },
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
                                text = "Incrément mineur 3.2.0 : envoi et partage direct de sauvegardes depuis Clouded, nouveaux backends Nextcloud, ownCloud, SMB2/3 et NFSv3, et choix personnalisé du dossier de sauvegarde avec navigateur distant.",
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
private fun AppPolicyCard(
    policy: AppPolicyEntity,
    onUpdateStatus: (AppApprovalStatus) -> Unit,
    onUpdateSchedule: (BackupScheduleFrequency) -> Unit,
    onRequestNow: () -> Unit,
    onResetPairing: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(
            1.dp,
            if (!policy.securityAlertMessage.isNullOrBlank()) {
                MaterialTheme.colorScheme.error.copy(alpha = 0.7f)
            } else {
                MaterialTheme.colorScheme.outline.copy(alpha = 0.45f)
            },
        ),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    modifier = Modifier.weight(1f).padding(end = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    AppIconBadge(
                        packageName = policy.packageName,
                        appName = policy.appLabel,
                        size = 36.dp,
                        cornerRadius = 10.dp,
                    )
                    Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = policy.appLabel,
                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                    )
                    Text(
                        text = policy.packageName,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        modifier = Modifier.padding(top = 2.dp),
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
                        )
                    }
                }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(
                        selected = policy.status == AppApprovalStatus.ALLOWED,
                        onClick = { onUpdateStatus(AppApprovalStatus.ALLOWED) },
                        label = { Text("Autorisée") },
                        modifier = Modifier.minimumInteractiveComponentSize(),
                    )
                    FilterChip(
                        selected = policy.status == AppApprovalStatus.DENIED,
                        onClick = { onUpdateStatus(AppApprovalStatus.DENIED) },
                        label = { Text("Refusée") },
                        modifier = Modifier.minimumInteractiveComponentSize(),
                    )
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

            if (policy.status == AppApprovalStatus.ALLOWED) {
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
                        style = MaterialTheme.typography.labelMedium,
                    )
                }

                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(BackupScheduleFrequency.entries) { frequency ->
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

            if (policy.signingCertSha256 != null || !policy.securityAlertMessage.isNullOrBlank()) {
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
