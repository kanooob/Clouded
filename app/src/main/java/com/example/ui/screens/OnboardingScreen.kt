package com.example.ui.screens

import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.AutoDelete
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.CloudDone
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.example.R
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.local.BackupScheduleFrequency
import com.example.data.prefs.StorageMode
import com.example.data.prefs.VaultSettings
import com.example.data.remote.TransportSecurity
import com.example.domain.BackupPathSpec
import com.example.ui.components.BackupFolderSelectorContent
import com.example.ui.components.CloudDavConfigForm
import com.example.ui.components.InsecureHttpWarningSection
import com.example.ui.components.JsonImportConfirmDialog
import com.example.ui.components.NfsConfigForm
import com.example.ui.components.RemoteFolderPickerDialog
import com.example.ui.components.S3ConfigForm
import com.example.ui.components.SmbConfigForm
import com.example.ui.components.StorageModeOptionTile
import com.example.ui.theme.LocalVaultStatusColors
import com.example.ui.viewmodel.ConnectionTestState
import com.example.ui.viewmodel.OnboardingViewModel

private val retentionChoices = listOf(3, 5, 10, 20, 50, 0)

@Composable
fun OnboardingScreen(
    viewModel: OnboardingViewModel,
    onCompleted: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var showRemoteFolderPicker by remember { mutableStateOf(false) }

    val restoreLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            viewModel.prepareImportFromBackupUri(uri)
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

    BackHandler(enabled = state.step > 0) {
        viewModel.previousStep()
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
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
                    .widthIn(max = 600.dp)
                    .padding(horizontal = 20.dp),
            ) {
                Spacer(modifier = Modifier.height(16.dp))

                // Header + Step indicator
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(36.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(MaterialTheme.colorScheme.primary),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.CloudDone,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onPrimary,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                        Text(
                            text = "Clouded",
                            style = MaterialTheme.typography.titleLarge,
                        )
                    }

                    Text(
                        text = "Étape ${state.step + 1} / 3",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                Spacer(modifier = Modifier.height(12.dp))

                // Clean segmented progress line
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    repeat(3) { index ->
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(4.dp)
                                .clip(RoundedCornerShape(50))
                                .background(
                                    if (index <= state.step) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.outline.copy(alpha = 0.45f)
                                    },
                                ),
                        )
                    }
                }

                Spacer(modifier = Modifier.height(20.dp))

                // Scrollable step content
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .verticalScroll(rememberScrollState()),
                ) {
                    AnimatedContent(
                        targetState = state.step,
                        transitionSpec = {
                            val dir = if (targetState > initialState) 1 else -1
                            (fadeIn() + slideInHorizontally { it / 5 * dir })
                                .togetherWith(fadeOut() + slideOutHorizontally { -it / 5 * dir })
                        },
                        label = "onboarding_step",
                    ) { step ->
                        when (step) {
                            0 -> WelcomeIdentityStep(
                                vaultUser = state.draft.vaultUser,
                                isRestoring = state.isRestoring,
                                onPseudoChange = viewModel::updatePseudo,
                                onRestoreClick = {
                                    restoreLauncher.launch(arrayOf("application/json", "text/*", "*/*"))
                                },
                            )

                            1 -> StorageSetupStep(
                                draft = state.draft,
                                testState = state.connectionTest,
                                localLocationLabel = viewModel.getLocalDisplayLocation(state.draft),
                                onSelectMode = viewModel::updateStorageMode,
                                onBackupFolderChange = viewModel::updateBackupFolder,
                                onBrowseRemoteFolder = { showRemoteFolderPicker = true },
                                onPickFolder = { folderPickerLauncher.launch(null) },
                                onResetFolder = { viewModel.updateLocalTreeUri("") },
                                onWebDavUrlChange = viewModel::updateWebDavUrl,
                                onUsernameChange = viewModel::updateUsername,
                                onPasswordChange = viewModel::updatePassword,
                                onNextcloudUrlChange = viewModel::updateNextcloudUrl,
                                onNextcloudUsernameChange = viewModel::updateNextcloudUsername,
                                onNextcloudPasswordChange = viewModel::updateNextcloudPassword,
                                onOwncloudUrlChange = viewModel::updateOwncloudUrl,
                                onOwncloudUsernameChange = viewModel::updateOwncloudUsername,
                                onOwncloudPasswordChange = viewModel::updateOwncloudPassword,
                                onSmbHostChange = viewModel::updateSmbHost,
                                onSmbPortChange = viewModel::updateSmbPort,
                                onSmbShareChange = viewModel::updateSmbShare,
                                onSmbDomainChange = viewModel::updateSmbDomain,
                                onSmbUsernameChange = viewModel::updateSmbUsername,
                                onSmbPasswordChange = viewModel::updateSmbPassword,
                                onNfsHostChange = viewModel::updateNfsHost,
                                onNfsExportChange = viewModel::updateNfsExport,
                                onNfsUidChange = viewModel::updateNfsUid,
                                onNfsGidChange = viewModel::updateNfsGid,
                                onS3EndpointChange = viewModel::updateS3Endpoint,
                                onS3BucketChange = viewModel::updateS3Bucket,
                                onS3RegionChange = viewModel::updateS3Region,
                                onS3AccessKeyChange = viewModel::updateS3AccessKey,
                                onS3SecretKeyChange = viewModel::updateS3SecretKey,
                                onS3SessionTokenChange = viewModel::updateS3SessionToken,
                                onS3PrefixChange = viewModel::updateS3Prefix,
                                onS3ForcePathStyleChange = viewModel::updateS3ForcePathStyle,
                                onWifiOnlyChange = viewModel::updateWifiOnly,
                                onAllowInsecureLocalHttpChange = viewModel::updateAllowInsecureLocalHttp,
                                onTestConnection = viewModel::testConnection,
                            )

                            else -> ScheduleAndRetentionStep(
                                frequency = state.draft.defaultScheduleFrequency,
                                maxBackupsPerApp = state.draft.maxBackupsPerApp,
                                onFrequencySelect = viewModel::updateDefaultFrequency,
                                onMaxBackupsSelect = viewModel::updateMaxBackupsPerApp,
                            )
                        }
                    }

                    state.errorMessage?.let { msg ->
                        Spacer(modifier = Modifier.height(14.dp))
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
                                    modifier = Modifier.size(18.dp),
                                )
                                Text(
                                    text = msg,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.error,
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(24.dp))
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f))

                // Bottom action bar
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    if (state.step > 0) {
                        OutlinedButton(
                            onClick = viewModel::previousStep,
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("onboarding_back_button"),
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Retour")
                        }
                    }

                    Button(
                        onClick = {
                            if (state.step < 2) {
                                viewModel.nextStep()
                            } else {
                                viewModel.finishOnboarding(onCompleted)
                            }
                        },
                        enabled = !state.isRestoring,
                        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 14.dp),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .weight(1f)
                            .minimumInteractiveComponentSize()
                            .testTag(if (state.step < 2) "onboarding_next_button" else "onboarding_finish_button"),
                    ) {
                        Text(
                            text = if (state.step < 2) "Continuer" else "Terminer",
                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Icon(
                            imageVector = if (state.step < 2) {
                                Icons.AutoMirrored.Rounded.ArrowForward
                            } else {
                                Icons.Rounded.Check
                            },
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }
        }
    }

    if (showRemoteFolderPicker) {
        RemoteFolderPickerDialog(
            initialPath = state.draft.effectiveBackupFolder,
            storageLabel = state.draft.storageMode.displayName,
            onListSubdirectories = viewModel::listRemoteSubdirectories,
            onCreateDirectory = viewModel::createRemoteDirectory,
            onSelectFolder = { chosen ->
                viewModel.updateBackupFolder(chosen)
                showRemoteFolderPicker = false
            },
            onDismiss = { showRemoteFolderPicker = false },
        )
    }

    state.pendingImportPreview?.let { preview ->
        JsonImportConfirmDialog(
            export = preview,
            isImporting = state.isRestoring,
            onConfirm = { viewModel.confirmPendingImport(onRestored = onCompleted) },
            onDismiss = viewModel::cancelPendingImport,
        )
    }
}

@Composable
private fun WelcomeIdentityStep(
    vaultUser: String,
    isRestoring: Boolean,
    onPseudoChange: (String) -> Unit,
    onRestoreClick: () -> Unit,
) {
    val sanitizedPreview = BackupPathSpec.sanitizeUser(vaultUser)

    Column(
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = "Bienvenue sur Clouded",
                style = MaterialTheme.typography.displaySmall,
            )
            Text(
                text = "Centralisez et protégez les sauvegardes de vos applications Android dans votre propre coffre.",
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        Surface(
            shape = RoundedCornerShape(18.dp),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.6f)),
            color = MaterialTheme.colorScheme.surface,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = "Choisir un pseudo",
                    style = MaterialTheme.typography.titleMedium,
                )
                Text(
                    text = "Il sert à organiser vos sauvegardes dans votre espace dédié.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = vaultUser,
                    onValueChange = onPseudoChange,
                    label = { Text("Pseudo du coffre") },
                    placeholder = { Text("ex. alex") },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("onboarding_pseudo_input"),
                )
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = "backup/$sanitizedPreview/android/",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                    )
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            HorizontalDivider(modifier = Modifier.weight(1f), color = MaterialTheme.colorScheme.outline.copy(alpha = 0.45f))
            Text(
                text = "ou",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            HorizontalDivider(modifier = Modifier.weight(1f), color = MaterialTheme.colorScheme.outline.copy(alpha = 0.45f))
        }

        Surface(
            onClick = onRestoreClick,
            enabled = !isRestoring,
            shape = RoundedCornerShape(18.dp),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.6f)),
            color = MaterialTheme.colorScheme.surface,
            modifier = Modifier
                .fillMaxWidth()
                .minimumInteractiveComponentSize()
                .testTag("onboarding_restore_button"),
        ) {
            Row(
                modifier = Modifier.padding(16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant),
                    contentAlignment = Alignment.Center,
                ) {
                    if (isRestoring) {
                        CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                    } else {
                        Icon(
                            imageVector = Icons.Rounded.Restore,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Rétablir une sauvegarde",
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Text(
                        text = "Importer un export JSON Clouded pour accéder directement à l'accueil.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun StorageSetupStep(
    draft: VaultSettings,
    testState: ConnectionTestState,
    localLocationLabel: String,
    onSelectMode: (StorageMode) -> Unit,
    onBackupFolderChange: (String) -> Unit,
    onBrowseRemoteFolder: () -> Unit,
    onPickFolder: () -> Unit,
    onResetFolder: () -> Unit,
    onWebDavUrlChange: (String) -> Unit,
    onUsernameChange: (String) -> Unit,
    onPasswordChange: (String) -> Unit,
    onNextcloudUrlChange: (String) -> Unit,
    onNextcloudUsernameChange: (String) -> Unit,
    onNextcloudPasswordChange: (String) -> Unit,
    onOwncloudUrlChange: (String) -> Unit,
    onOwncloudUsernameChange: (String) -> Unit,
    onOwncloudPasswordChange: (String) -> Unit,
    onSmbHostChange: (String) -> Unit,
    onSmbPortChange: (String) -> Unit,
    onSmbShareChange: (String) -> Unit,
    onSmbDomainChange: (String) -> Unit,
    onSmbUsernameChange: (String) -> Unit,
    onSmbPasswordChange: (String) -> Unit,
    onNfsHostChange: (String) -> Unit,
    onNfsExportChange: (String) -> Unit,
    onNfsUidChange: (String) -> Unit,
    onNfsGidChange: (String) -> Unit,
    onS3EndpointChange: (String) -> Unit,
    onS3BucketChange: (String) -> Unit,
    onS3RegionChange: (String) -> Unit,
    onS3AccessKeyChange: (String) -> Unit,
    onS3SecretKeyChange: (String) -> Unit,
    onS3SessionTokenChange: (String) -> Unit,
    onS3PrefixChange: (String) -> Unit,
    onS3ForcePathStyleChange: (Boolean) -> Unit,
    onWifiOnlyChange: (Boolean) -> Unit,
    onAllowInsecureLocalHttpChange: (Boolean) -> Unit,
    onTestConnection: () -> Unit,
) {
    var passwordVisible by remember { mutableStateOf(false) }

    Column(
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = "Où stocker vos sauvegardes ?",
                style = MaterialTheme.typography.headlineSmall,
            )
            Text(
                text = "Choisissez un emplacement local ou connectez votre serveur distant.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            StorageMode.entries.forEach { mode ->
                StorageModeOptionTile(
                    mode = mode,
                    selected = draft.storageMode == mode,
                    configured = draft.isModeConfigured(mode),
                    onClick = { onSelectMode(mode) },
                )
            }
        }

        when (draft.storageMode) {
            StorageMode.LOCAL -> {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = "Vos sauvegardes resteront isolées dans l'espace privé de Clouded sur cet appareil. Vous pourrez ajouter un serveur distant à tout moment dans les paramètres.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(14.dp),
                    )
                }
            }

            StorageMode.SAF_FOLDER -> {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.55f)),
                    color = MaterialTheme.colorScheme.surface,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text(
                            text = localLocationLabel,
                            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Button(
                                onClick = onPickFolder,
                                modifier = Modifier
                                    .weight(1f)
                                    .minimumInteractiveComponentSize()
                                    .testTag("onboarding_pick_folder_button"),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.FolderOpen,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Choisir")
                            }
                            if (draft.localTreeUri.isNotBlank()) {
                                OutlinedButton(
                                    onClick = onResetFolder,
                                    modifier = Modifier.minimumInteractiveComponentSize(),
                                ) {
                                    Text("Effacer")
                                }
                            }
                        }
                    }
                }
            }

            StorageMode.WEBDAV -> {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.55f)),
                    color = MaterialTheme.colorScheme.surface,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text(
                            text = "Connexion WebDAV",
                            style = MaterialTheme.typography.titleMedium,
                        )
                        OutlinedTextField(
                            value = draft.webDavUrl,
                            onValueChange = onWebDavUrlChange,
                            label = { Text("URL du serveur") },
                            placeholder = { Text("https://nas.local:5006/dav") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("onboarding_webdav_url_input"),
                        )
                        if (TransportSecurity.isInsecureHttpUrl(draft.webDavUrl) || draft.allowInsecureLocalHttp) {
                            InsecureHttpWarningSection(
                                urlValue = draft.webDavUrl,
                                checked = draft.allowInsecureLocalHttp,
                                onCheckedChange = onAllowInsecureLocalHttpChange,
                                tag = "onboarding_webdav_allow_http_switch",
                            )
                        }
                        OutlinedTextField(
                            value = draft.username,
                            onValueChange = onUsernameChange,
                            label = { Text("Utilisateur") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        OutlinedTextField(
                            value = draft.password,
                            onValueChange = onPasswordChange,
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
                                        imageVector = if (passwordVisible) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                        contentDescription = "Afficher ou masquer le mot de passe",
                                    )
                                }
                            },
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = "Synchroniser en Wi-Fi uniquement",
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.weight(1f),
                            )
                            Switch(
                                checked = draft.wifiOnly,
                                onCheckedChange = onWifiOnlyChange,
                            )
                        }
                        OutlinedButton(
                            onClick = onTestConnection,
                            enabled = testState !is ConnectionTestState.Testing,
                            modifier = Modifier
                                .fillMaxWidth()
                                .minimumInteractiveComponentSize()
                                .testTag("onboarding_test_connection_button"),
                        ) {
                            if (testState is ConnectionTestState.Testing) {
                                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                                Spacer(modifier = Modifier.width(8.dp))
                            }
                            Text(stringResource(R.string.action_test_connection))
                        }
                        OnboardingConnectionFeedback(testState)
                    }
                }
            }

            StorageMode.NEXTCLOUD -> {
                OnboardingRemoteCard(title = "Connexion Nextcloud") {
                    CloudDavConfigForm(
                        serviceName = "Nextcloud",
                        urlValue = draft.nextcloudUrl,
                        urlPlaceholder = "https://cloud.exemple.fr",
                        usernameValue = draft.nextcloudUsername,
                        passwordValue = draft.nextcloudPassword,
                        testState = testState,
                        onUrlChange = onNextcloudUrlChange,
                        onUsernameChange = onNextcloudUsernameChange,
                        onPasswordChange = onNextcloudPasswordChange,
                        onTestConnection = onTestConnection,
                        onSave = onTestConnection,
                        tagPrefix = "onboarding_nextcloud",
                        allowInsecureLocalHttp = draft.allowInsecureLocalHttp,
                        onAllowInsecureLocalHttpChange = onAllowInsecureLocalHttpChange,
                    )
                    OnboardingWifiSwitch(checked = draft.wifiOnly, onCheckedChange = onWifiOnlyChange)
                    OnboardingConnectionFeedback(testState)
                }
            }

            StorageMode.OWNCLOUD -> {
                OnboardingRemoteCard(title = "Connexion ownCloud") {
                    CloudDavConfigForm(
                        serviceName = "ownCloud",
                        urlValue = draft.owncloudUrl,
                        urlPlaceholder = "https://owncloud.exemple.fr",
                        usernameValue = draft.owncloudUsername,
                        passwordValue = draft.owncloudPassword,
                        testState = testState,
                        onUrlChange = onOwncloudUrlChange,
                        onUsernameChange = onOwncloudUsernameChange,
                        onPasswordChange = onOwncloudPasswordChange,
                        onTestConnection = onTestConnection,
                        onSave = onTestConnection,
                        tagPrefix = "onboarding_owncloud",
                        allowInsecureLocalHttp = draft.allowInsecureLocalHttp,
                        onAllowInsecureLocalHttpChange = onAllowInsecureLocalHttpChange,
                    )
                    OnboardingWifiSwitch(checked = draft.wifiOnly, onCheckedChange = onWifiOnlyChange)
                    OnboardingConnectionFeedback(testState)
                }
            }

            StorageMode.SMB -> {
                OnboardingRemoteCard(title = "Connexion SMB / Samba") {
                    SmbConfigForm(
                        draft = draft,
                        testState = testState,
                        onHostChange = onSmbHostChange,
                        onPortChange = onSmbPortChange,
                        onShareChange = onSmbShareChange,
                        onDomainChange = onSmbDomainChange,
                        onUsernameChange = onSmbUsernameChange,
                        onPasswordChange = onSmbPasswordChange,
                        onTestConnection = onTestConnection,
                        onSave = onTestConnection,
                    )
                    OnboardingWifiSwitch(checked = draft.wifiOnly, onCheckedChange = onWifiOnlyChange)
                    OnboardingConnectionFeedback(testState)
                }
            }

            StorageMode.NFS -> {
                OnboardingRemoteCard(title = "Connexion NFS (v3)") {
                    NfsConfigForm(
                        draft = draft,
                        testState = testState,
                        onHostChange = onNfsHostChange,
                        onExportChange = onNfsExportChange,
                        onUidChange = onNfsUidChange,
                        onGidChange = onNfsGidChange,
                        onTestConnection = onTestConnection,
                        onSave = onTestConnection,
                    )
                    OnboardingWifiSwitch(checked = draft.wifiOnly, onCheckedChange = onWifiOnlyChange)
                    OnboardingConnectionFeedback(testState)
                }
            }

            StorageMode.S3_COMPATIBLE -> {
                OnboardingRemoteCard(title = "Connexion S3 compatible") {
                    S3ConfigForm(
                        draft = draft,
                        testState = testState,
                        onEndpointChange = onS3EndpointChange,
                        onBucketChange = onS3BucketChange,
                        onRegionChange = onS3RegionChange,
                        onAccessKeyChange = onS3AccessKeyChange,
                        onSecretKeyChange = onS3SecretKeyChange,
                        onPrefixChange = onS3PrefixChange,
                        onForcePathStyleChange = onS3ForcePathStyleChange,
                        onTestConnection = onTestConnection,
                        onSave = onTestConnection,
                        onAllowInsecureLocalHttpChange = onAllowInsecureLocalHttpChange,
                        onSessionTokenChange = onS3SessionTokenChange,
                    )
                    OnboardingWifiSwitch(checked = draft.wifiOnly, onCheckedChange = onWifiOnlyChange)
                    OnboardingConnectionFeedback(testState)
                }
            }
        }

        Surface(
            shape = RoundedCornerShape(16.dp),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.55f)),
            color = MaterialTheme.colorScheme.surface,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = "Dossier de sauvegarde",
                    style = MaterialTheme.typography.titleMedium,
                )
                BackupFolderSelectorContent(
                    draft = draft,
                    onBackupFolderChange = onBackupFolderChange,
                    onBrowseClick = when {
                        draft.supportsRemoteFolderBrowser -> onBrowseRemoteFolder
                        draft.storageMode == StorageMode.SAF_FOLDER -> onPickFolder
                        else -> null
                    },
                )
            }
        }
    }
}

@Composable
private fun OnboardingRemoteCard(
    title: String,
    content: @Composable () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.55f)),
        color = MaterialTheme.colorScheme.surface,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
            )
            content()
        }
    }
}

@Composable
private fun OnboardingWifiSwitch(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = "Synchroniser en Wi-Fi uniquement",
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.weight(1f),
        )
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
        )
    }
}

@Composable
private fun OnboardingConnectionFeedback(testState: ConnectionTestState) {
    val statusColors = LocalVaultStatusColors.current
    when (testState) {
        ConnectionTestState.Idle, ConnectionTestState.Testing -> Unit
        is ConnectionTestState.Success -> {
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = statusColors.syncedContainer,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.padding(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.CheckCircle,
                        contentDescription = null,
                        tint = statusColors.synced,
                        modifier = Modifier.size(18.dp),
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
                        text = testState.message,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ScheduleAndRetentionStep(
    frequency: BackupScheduleFrequency,
    maxBackupsPerApp: Int,
    onFrequencySelect: (BackupScheduleFrequency) -> Unit,
    onMaxBackupsSelect: (Int) -> Unit,
) {
    Column(
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = "Fréquence & conservation",
                style = MaterialTheme.typography.headlineSmall,
            )
            Text(
                text = "Ces réglages s'appliquent par défaut aux nouvelles applications liées. Vous pourrez les ajuster plus tard.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        Surface(
            shape = RoundedCornerShape(18.dp),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.6f)),
            color = MaterialTheme.colorScheme.surface,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Schedule,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp),
                    )
                    Text(
                        text = "Fréquence de demande de sauvegarde",
                        style = MaterialTheme.typography.titleMedium,
                    )
                }
                Text(
                    text = "À quelle fréquence Clouded demandera une sauvegarde aux applications connectées.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    BackupScheduleFrequency.entries.forEach { option ->
                        FilterChip(
                            selected = frequency == option,
                            onClick = { onFrequencySelect(option) },
                            label = { Text(option.label) },
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("onboarding_freq_${option.name.lowercase()}"),
                        )
                    }
                }
            }
        }

        Surface(
            shape = RoundedCornerShape(18.dp),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.6f)),
            color = MaterialTheme.colorScheme.surface,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.AutoDelete,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp),
                    )
                    Text(
                        text = "Sauvegardes conservées par app",
                        style = MaterialTheme.typography.titleMedium,
                    )
                }
                Text(
                    text = if (maxBackupsPerApp <= 0) {
                        "Toutes les sauvegardes sont conservées sans suppression automatique."
                    } else {
                        "Clouded garde les $maxBackupsPerApp plus récentes par application et supprime les plus anciennes automatiquement."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    retentionChoices.forEach { count ->
                        val label = if (count == 0) "Illimité" else "$count max"
                        FilterChip(
                            selected = maxBackupsPerApp == count,
                            onClick = { onMaxBackupsSelect(count) },
                            label = { Text(label) },
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("onboarding_retention_$count"),
                        )
                    }
                }
            }
        }
    }
}
