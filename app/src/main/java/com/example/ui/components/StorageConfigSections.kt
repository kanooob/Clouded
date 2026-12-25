package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.example.data.prefs.StorageMode
import com.example.data.prefs.VaultSettings
import com.example.data.remote.TransportSecurity
import com.example.domain.BackupPathSpec
import com.example.ui.viewmodel.ConnectionTestState
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

@Composable
fun StorageModeOptionTile(
    mode: StorageMode,
    selected: Boolean,
    configured: Boolean,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(
            width = if (selected) 1.5.dp else 1.dp,
            color = if (selected) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.outline.copy(alpha = 0.5f)
            },
        ),
        color = if (selected) {
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f)
        } else {
            MaterialTheme.colorScheme.surface
        },
        modifier = Modifier
            .fillMaxWidth()
            .minimumInteractiveComponentSize()
            .testTag("settings_storage_${mode.name.lowercase()}"),
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(
                        if (selected) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.surfaceVariant
                        },
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = storageModeIcon(mode),
                    contentDescription = null,
                    tint = if (selected) {
                        MaterialTheme.colorScheme.onPrimary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    modifier = Modifier.size(20.dp),
                )
            }

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = mode.displayName,
                    style = MaterialTheme.typography.titleMedium,
                )
                Text(
                    text = mode.description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            Surface(
                shape = RoundedCornerShape(50),
                color = when {
                    selected -> MaterialTheme.colorScheme.primary
                    configured -> MaterialTheme.colorScheme.secondaryContainer
                    else -> MaterialTheme.colorScheme.surfaceVariant
                },
            ) {
                Text(
                    text = when {
                        selected -> "Actif"
                        configured -> "Prêt"
                        else -> "Config."
                    },
                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = when {
                        selected -> MaterialTheme.colorScheme.onPrimary
                        configured -> MaterialTheme.colorScheme.onSecondaryContainer
                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                )
            }
        }
    }
}

@Composable
fun BackupFolderSelectorContent(
    draft: VaultSettings,
    onBackupFolderChange: (String) -> Unit,
    onBrowseClick: (() -> Unit)? = null,
) {
    val sanitizedFolder = BackupPathSpec.sanitizeBackupFolder(draft.backupFolder)
    val sanitizedUser = BackupPathSpec.sanitizeUser(draft.vaultUser)
    val s3Prefix = if (draft.storageMode == StorageMode.S3_COMPATIBLE && draft.s3Prefix.isNotBlank()) {
        "${draft.s3Prefix.trim('/')}/"
    } else {
        ""
    }

    Text(
        text = "Personnalisez le dossier racine utilisé pour ranger vos sauvegardes (${draft.storageMode.shortLabel}).",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        OutlinedTextField(
            value = draft.backupFolder,
            onValueChange = onBackupFolderChange,
            label = { Text("Dossier de sauvegarde") },
            placeholder = { Text("backup") },
            singleLine = true,
            modifier = Modifier
                .weight(1f)
                .testTag("settings_backup_folder_input"),
        )
        if (onBrowseClick != null) {
            OutlinedButton(
                onClick = onBrowseClick,
                enabled = draft.isStorageConfigured,
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("settings_browse_backup_folder_button"),
            ) {
                Icon(
                    imageVector = Icons.Rounded.FolderOpen,
                    contentDescription = "Parcourir les dossiers",
                    modifier = Modifier.size(18.dp),
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text("Parcourir")
            }
        }
    }

    Surface(
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(
            text = "Chemin final : ${s3Prefix}$sanitizedFolder/$sanitizedUser/android/<app_id>/<ts>-<app>.<ext>",
            style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.padding(10.dp),
        )
    }
}

@Composable
fun CloudDavConfigForm(
    serviceName: String,
    urlValue: String,
    urlPlaceholder: String,
    usernameValue: String,
    passwordValue: String,
    testState: ConnectionTestState,
    onUrlChange: (String) -> Unit,
    onUsernameChange: (String) -> Unit,
    onPasswordChange: (String) -> Unit,
    onTestConnection: () -> Unit,
    onSave: () -> Unit,
    tagPrefix: String,
    allowInsecureLocalHttp: Boolean = false,
    onAllowInsecureLocalHttpChange: ((Boolean) -> Unit)? = null,
) {
    var passwordVisible by remember { mutableStateOf(false) }
    val resolvedEndpoint = remember(urlValue, usernameValue) {
        VaultSettings.buildCloudDavUrl(urlValue, usernameValue)
    }

    EncryptionNote("Identifiants & mot de passe d'application chiffrés via Android Keystore (AES-256-GCM)")

    OutlinedTextField(
        value = urlValue,
        onValueChange = onUrlChange,
        label = { Text("URL du serveur $serviceName") },
        placeholder = { Text(urlPlaceholder) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("${tagPrefix}_url_input"),
    )

    if (onAllowInsecureLocalHttpChange != null && (TransportSecurity.isInsecureHttpUrl(urlValue) || allowInsecureLocalHttp)) {
        InsecureHttpWarningSection(
            urlValue = urlValue,
            checked = allowInsecureLocalHttp,
            onCheckedChange = onAllowInsecureLocalHttpChange,
            tag = "${tagPrefix}_allow_http_switch",
        )
    }

    OutlinedTextField(
        value = usernameValue,
        onValueChange = onUsernameChange,
        label = { Text("Nom d'utilisateur $serviceName") },
        singleLine = true,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("${tagPrefix}_username_input"),
    )

    OutlinedTextField(
        value = passwordValue,
        onValueChange = onPasswordChange,
        label = { Text("Mot de passe d'application") },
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
                    contentDescription = "Afficher ou masquer le mot de passe $serviceName",
                )
            }
        },
        modifier = Modifier
            .fillMaxWidth()
            .testTag("${tagPrefix}_password_input"),
    )

    if (resolvedEndpoint.isNotBlank()) {
        Surface(
            shape = RoundedCornerShape(10.dp),
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                modifier = Modifier.padding(10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Info,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(16.dp),
                )
                Text(
                    text = "Endpoint WebDAV auto : $resolvedEndpoint",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }

    ActionTestSaveRow(
        testLabel = "Tester $serviceName",
        testState = testState,
        onTestConnection = onTestConnection,
        onSave = onSave,
        testTag = "${tagPrefix}_test_button",
        saveTag = "${tagPrefix}_save_button",
    )
}

@Composable
fun SmbConfigForm(
    draft: VaultSettings,
    testState: ConnectionTestState,
    onHostChange: (String) -> Unit,
    onPortChange: (String) -> Unit,
    onShareChange: (String) -> Unit,
    onDomainChange: (String) -> Unit,
    onUsernameChange: (String) -> Unit,
    onPasswordChange: (String) -> Unit,
    onTestConnection: () -> Unit,
    onSave: () -> Unit,
) {
    var passwordVisible by remember { mutableStateOf(false) }

    EncryptionNote("Identifiants SMB chiffrés via Android Keystore (AES-256-GCM)")

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        OutlinedTextField(
            value = draft.smbHost,
            onValueChange = onHostChange,
            label = { Text("Hôte / IP") },
            placeholder = { Text("192.168.1.50") },
            singleLine = true,
            modifier = Modifier
                .weight(1.7f)
                .testTag("settings_smb_host_input"),
        )
        OutlinedTextField(
            value = draft.smbPort.toString(),
            onValueChange = onPortChange,
            label = { Text("Port") },
            placeholder = { Text("445") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            modifier = Modifier
                .weight(0.8f)
                .testTag("settings_smb_port_input"),
        )
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        OutlinedTextField(
            value = draft.smbShare,
            onValueChange = onShareChange,
            label = { Text("Nom du partage") },
            placeholder = { Text("backups") },
            singleLine = true,
            modifier = Modifier
                .weight(1.3f)
                .testTag("settings_smb_share_input"),
        )
        OutlinedTextField(
            value = draft.smbDomain,
            onValueChange = onDomainChange,
            label = { Text("Domaine (opt.)") },
            placeholder = { Text("WORKGROUP") },
            singleLine = true,
            modifier = Modifier
                .weight(1f)
                .testTag("settings_smb_domain_input"),
        )
    }

    OutlinedTextField(
        value = draft.smbUsername,
        onValueChange = onUsernameChange,
        label = { Text("Utilisateur (vide = invité)") },
        singleLine = true,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("settings_smb_username_input"),
    )

    OutlinedTextField(
        value = draft.smbPassword,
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
                    contentDescription = "Afficher ou masquer le mot de passe SMB",
                )
            }
        },
        modifier = Modifier
            .fillMaxWidth()
            .testTag("settings_smb_password_input"),
    )

    ActionTestSaveRow(
        testLabel = "Tester SMB",
        testState = testState,
        onTestConnection = onTestConnection,
        onSave = onSave,
        testTag = "settings_smb_test_button",
        saveTag = "settings_smb_save_button",
    )
}

@Composable
fun NfsConfigForm(
    draft: VaultSettings,
    testState: ConnectionTestState,
    onHostChange: (String) -> Unit,
    onExportChange: (String) -> Unit,
    onUidChange: (String) -> Unit,
    onGidChange: (String) -> Unit,
    onTestConnection: () -> Unit,
    onSave: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector = Icons.Rounded.Info,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(16.dp),
            )
            Text(
                text = "Client NFSv3 sans root. Sur Linux/NAS, activez l'option « insecure » sur l'export car Android utilise des ports source > 1024.",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }

    OutlinedTextField(
        value = draft.nfsHost,
        onValueChange = onHostChange,
        label = { Text("Hôte / IP du serveur NFS") },
        placeholder = { Text("192.168.1.50") },
        singleLine = true,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("settings_nfs_host_input"),
    )

    OutlinedTextField(
        value = draft.nfsExport,
        onValueChange = onExportChange,
        label = { Text("Chemin d'export NFS") },
        placeholder = { Text("/volume1/backups") },
        singleLine = true,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("settings_nfs_export_input"),
    )

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        OutlinedTextField(
            value = draft.nfsUid.toString(),
            onValueChange = onUidChange,
            label = { Text("UID Unix") },
            placeholder = { Text("1000") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            modifier = Modifier
                .weight(1f)
                .testTag("settings_nfs_uid_input"),
        )
        OutlinedTextField(
            value = draft.nfsGid.toString(),
            onValueChange = onGidChange,
            label = { Text("GID Unix") },
            placeholder = { Text("1000") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            modifier = Modifier
                .weight(1f)
                .testTag("settings_nfs_gid_input"),
        )
    }

    ActionTestSaveRow(
        testLabel = "Tester NFS",
        testState = testState,
        onTestConnection = onTestConnection,
        onSave = onSave,
        testTag = "settings_nfs_test_button",
        saveTag = "settings_nfs_save_button",
    )
}

@Composable
fun S3ConfigForm(
    draft: VaultSettings,
    testState: ConnectionTestState,
    onEndpointChange: (String) -> Unit,
    onBucketChange: (String) -> Unit,
    onRegionChange: (String) -> Unit,
    onAccessKeyChange: (String) -> Unit,
    onSecretKeyChange: (String) -> Unit,
    onPrefixChange: (String) -> Unit,
    onForcePathStyleChange: (Boolean) -> Unit,
    onTestConnection: () -> Unit,
    onSave: () -> Unit,
    onAllowInsecureLocalHttpChange: ((Boolean) -> Unit)? = null,
    onSessionTokenChange: ((String) -> Unit)? = null,
) {
    var secretVisible by remember { mutableStateOf(false) }

    EncryptionNote("Clés Access/Secret chiffrées via Android Keystore (AES-256-GCM)")

    OutlinedTextField(
        value = draft.s3Endpoint,
        onValueChange = onEndpointChange,
        label = { Text("Endpoint S3") },
        placeholder = { Text("https://s3.eu-west-3.amazonaws.com") },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("settings_s3_endpoint_input"),
    )

    if (onAllowInsecureLocalHttpChange != null && (TransportSecurity.isInsecureHttpUrl(draft.s3Endpoint) || draft.allowInsecureLocalHttp)) {
        InsecureHttpWarningSection(
            urlValue = draft.s3Endpoint,
            checked = draft.allowInsecureLocalHttp,
            onCheckedChange = onAllowInsecureLocalHttpChange,
            tag = "settings_s3_allow_http_switch",
        )
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        OutlinedTextField(
            value = draft.s3Bucket,
            onValueChange = onBucketChange,
            label = { Text("Bucket") },
            placeholder = { Text("mon-coffre") },
            singleLine = true,
            modifier = Modifier
                .weight(1.3f)
                .testTag("settings_s3_bucket_input"),
        )
        OutlinedTextField(
            value = draft.s3Region,
            onValueChange = onRegionChange,
            label = { Text("Région") },
            placeholder = { Text("eu-west-3") },
            singleLine = true,
            modifier = Modifier
                .weight(1f)
                .testTag("settings_s3_region_input"),
        )
    }

    OutlinedTextField(
        value = draft.s3AccessKey,
        onValueChange = onAccessKeyChange,
        label = { Text("Access Key ID") },
        singleLine = true,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("settings_s3_access_key_input"),
    )

    OutlinedTextField(
        value = draft.s3SecretKey,
        onValueChange = onSecretKeyChange,
        label = { Text("Secret Access Key") },
        singleLine = true,
        visualTransformation = if (secretVisible) {
            VisualTransformation.None
        } else {
            PasswordVisualTransformation()
        },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
        trailingIcon = {
            IconButton(
                onClick = { secretVisible = !secretVisible },
                modifier = Modifier.minimumInteractiveComponentSize(),
            ) {
                Icon(
                    imageVector = if (secretVisible) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                    contentDescription = "Afficher ou masquer la clé secrète S3",
                )
            }
        },
        modifier = Modifier
            .fillMaxWidth()
            .testTag("settings_s3_secret_key_input"),
    )

    if (onSessionTokenChange != null) {
        OutlinedTextField(
            value = draft.s3SessionToken,
            onValueChange = onSessionTokenChange,
            label = { Text("Session Token STS (optionnel)") },
            placeholder = { Text("Requis pour identifiants temporaires STS") },
            singleLine = true,
            visualTransformation = if (secretVisible) {
                VisualTransformation.None
            } else {
                PasswordVisualTransformation()
            },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("settings_s3_session_token_input"),
        )
    }

    OutlinedTextField(
        value = draft.s3Prefix,
        onValueChange = onPrefixChange,
        label = { Text("Préfixe optionnel") },
        placeholder = { Text("clouded/mobile") },
        singleLine = true,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("settings_s3_prefix_input"),
    )

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(
                text = "Mode Path-Style (MinIO / NAS)",
                style = MaterialTheme.typography.titleMedium,
            )
            Text(
                text = "Utilise endpoint/bucket/clé (désactiver pour AWS virtuel-host).",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(
            checked = draft.s3ForcePathStyle,
            onCheckedChange = onForcePathStyleChange,
            modifier = Modifier.testTag("settings_s3_path_style_switch"),
        )
    }

    ActionTestSaveRow(
        testLabel = "Tester S3",
        testState = testState,
        onTestConnection = onTestConnection,
        onSave = onSave,
        testTag = "settings_s3_test_button",
        saveTag = "settings_s3_save_button",
    )
}

@Composable
fun InsecureHttpWarningSection(
    urlValue: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    tag: String,
) {
    val host = remember(urlValue) {
        val trimmed = urlValue.trim()
        trimmed.toHttpUrlOrNull()?.host ?: trimmed
            .replace(Regex("^https?://", RegexOption.IGNORE_CASE), "")
            .substringBefore('/')
            .substringBefore('?')
            .let { authority ->
                if (authority.startsWith("[")) {
                    authority.substringAfter('[').substringBefore(']')
                } else {
                    authority.substringBefore(':')
                }
            }
            .let(TransportSecurity::normalizeHost)
    }
    val isPublicHttp = remember(urlValue, host) {
        TransportSecurity.isInsecureHttpUrl(urlValue) &&
            host.isNotBlank() &&
            !TransportSecurity.isPrivateOrLocalHost(host)
    }
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.85f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.5f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Warning,
                    contentDescription = "Avertissement HTTP non chiffré",
                    tint = MaterialTheme.colorScheme.error,
                    modifier = Modifier.size(18.dp),
                )
                Text(
                    text = if (isPublicHttp) {
                        "HTTP non chiffré refusé vers un hôte public ($host). Utilisez https:// pour protéger vos identifiants et sauvegardes."
                    } else if (host.isNotBlank()) {
                        "Connexion HTTP non chiffrée vers « $host » : vos identifiants et le contenu transiteront en clair sur le réseau local. Autorisé uniquement pour cet hôte (réseau local de confiance) ; HTTPS est fortement recommandé."
                    } else {
                        "Connexion HTTP non chiffrée : vos identifiants et le contenu transiteront en clair sur le réseau local. Autorisé uniquement pour l'hôte configuré (réseau local de confiance) ; HTTPS est fortement recommandé."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = "Autoriser HTTP (réseau local de confiance)",
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium),
                    color = MaterialTheme.colorScheme.onErrorContainer,
                    modifier = Modifier.weight(1f).padding(end = 8.dp),
                )
                Switch(
                    checked = checked,
                    onCheckedChange = onCheckedChange,
                    modifier = Modifier.testTag(tag),
                )
            }
        }
    }
}

@Composable
private fun EncryptionNote(text: String) {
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
            text = text,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.secondary,
        )
    }
}

@Composable
private fun ActionTestSaveRow(
    testLabel: String,
    testState: ConnectionTestState,
    onTestConnection: () -> Unit,
    onSave: () -> Unit,
    testTag: String,
    saveTag: String,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        OutlinedButton(
            onClick = onTestConnection,
            enabled = testState !is ConnectionTestState.Testing,
            modifier = Modifier
                .weight(1f)
                .minimumInteractiveComponentSize()
                .testTag(testTag),
        ) {
            if (testState is ConnectionTestState.Testing) {
                CircularProgressIndicator(
                    modifier = Modifier.size(16.dp),
                    strokeWidth = 2.dp,
                )
                Spacer(modifier = Modifier.width(8.dp))
            }
            Text(testLabel)
        }

        Button(
            onClick = onSave,
            modifier = Modifier
                .weight(1f)
                .minimumInteractiveComponentSize()
                .testTag(saveTag),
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
}
