package com.example.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.EnhancedEncryption
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.NoEncryption
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.example.data.crypto.BackupCipher
import com.example.data.prefs.VaultSettings
import com.example.ui.theme.LocalVaultStatusColors

@Composable
fun BackupEncryptionCard(
    settings: VaultSettings,
    isBusy: Boolean,
    errorMessage: String?,
    pendingOneTimeRecoveryKey: String?,
    onEnable: (passphrase: String, confirmPassphrase: String) -> Unit,
    onUnlock: (secret: String, useRecoveryKey: Boolean) -> Unit,
    onChangePassphrase: (newPassphrase: String, confirmPassphrase: String) -> Unit,
    onDisable: () -> Unit,
    onAcknowledgeRecoveryKey: () -> Unit,
    onClearError: () -> Unit,
    onCopyFeedback: (String) -> Unit,
) {
    val statusColors = LocalVaultStatusColors.current
    val context = LocalContext.current

    var showSetupDialog by remember { mutableStateOf(false) }
    var showUnlockDialog by remember { mutableStateOf(false) }
    var showChangePassphraseDialog by remember { mutableStateOf(false) }
    var showDisableConfirmDialog by remember { mutableStateOf(false) }

    Card(
        shape = RoundedCornerShape(20.dp),
        border = BorderStroke(
            1.dp,
            if (settings.backupEncryptionEnabled) {
                MaterialTheme.colorScheme.outline.copy(alpha = 0.55f)
            } else {
                MaterialTheme.colorScheme.error.copy(alpha = 0.45f)
            },
        ),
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
                    imageVector = if (settings.isBackupEncryptionReady) {
                        Icons.Rounded.EnhancedEncryption
                    } else if (settings.isBackupEncryptionLocked) {
                        Icons.Rounded.Lock
                    } else {
                        Icons.Rounded.NoEncryption
                    },
                    contentDescription = null,
                    tint = if (settings.isBackupEncryptionReady) {
                        statusColors.synced
                    } else {
                        MaterialTheme.colorScheme.error
                    },
                )
                Text(
                    text = "Chiffrement des sauvegardes",
                    style = MaterialTheme.typography.titleLarge,
                )
            }

            if (!settings.backupEncryptionEnabled) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.7f),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("settings_encryption_off_warning"),
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.Top,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.WarningAmber,
                            contentDescription = "Avertissement chiffrement désactivé",
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(20.dp),
                        )
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = "Chiffrement désactivé (par défaut)",
                                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                                color = MaterialTheme.colorScheme.error,
                            )
                            Text(
                                text = "Le serveur (WebDAV, Nextcloud, S3, SMB, NFS) ou toute personne ayant accès au dossier peut lire vos sauvegardes en clair.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                            )
                        }
                    }
                }
                Text(
                    text = "Activez le chiffrement client AES-256-GCM pour protéger chaque sauvegarde avant son envoi. Une clé de récupération unique vous sera affichée une seule fois.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (settings.isBackupEncryptionConfigured) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedButton(
                            onClick = {
                                onClearError()
                                showSetupDialog = true
                            },
                            enabled = !isBusy,
                            modifier = Modifier
                                .weight(1f)
                                .minimumInteractiveComponentSize()
                                .testTag("settings_encryption_new_button"),
                        ) {
                            Text("Nouvelle clé")
                        }
                        Button(
                            onClick = {
                                onClearError()
                                showUnlockDialog = true
                            },
                            enabled = !isBusy,
                            modifier = Modifier
                                .weight(1f)
                                .minimumInteractiveComponentSize()
                                .testTag("settings_encryption_reactivate_button"),
                        ) {
                            Text("Réactiver")
                        }
                    }
                } else {
                    Button(
                        onClick = {
                            onClearError()
                            showSetupDialog = true
                        },
                        enabled = !isBusy,
                        modifier = Modifier
                            .fillMaxWidth()
                            .minimumInteractiveComponentSize()
                            .testTag("settings_encryption_enable_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.EnhancedEncryption,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Activer le chiffrement AES-256-GCM")
                    }
                }
            } else if (settings.isBackupEncryptionLocked) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.7f),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = "Chiffrement activé mais verrouillé : saisissez votre phrase secrète ou votre clé de récupération pour sauvegarder ou restaurer.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.padding(12.dp),
                    )
                }
                Button(
                    onClick = {
                        onClearError()
                        showUnlockDialog = true
                    },
                    enabled = !isBusy,
                    modifier = Modifier
                        .fillMaxWidth()
                        .minimumInteractiveComponentSize()
                        .testTag("settings_encryption_unlock_button"),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.LockOpen,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Déverrouiller la clé")
                }
                OutlinedButton(
                    onClick = { showDisableConfirmDialog = true },
                    enabled = !isBusy,
                    modifier = Modifier
                        .fillMaxWidth()
                        .minimumInteractiveComponentSize()
                        .testTag("settings_encryption_disable_button"),
                ) {
                    Text("Désactiver pour les prochains envois")
                }
            } else {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = statusColors.syncedContainer,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("settings_encryption_on_banner"),
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Text(
                            text = "Chiffrement actif (AES-256-GCM)",
                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                            color = statusColors.synced,
                        )
                        Text(
                            text = "Chaque sauvegarde est chiffrée avant envoi (WebDAV, S3, SMB, NFS, SAF et interne) avec une clé unique par fichier.",
                            style = MaterialTheme.typography.bodySmall,
                            color = statusColors.synced,
                        )
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedButton(
                        onClick = {
                            onClearError()
                            showChangePassphraseDialog = true
                        },
                        enabled = !isBusy,
                        modifier = Modifier
                            .weight(1f)
                            .minimumInteractiveComponentSize()
                            .testTag("settings_encryption_change_passphrase_button"),
                    ) {
                        Text("Phrase secrète")
                    }
                    OutlinedButton(
                        onClick = { showDisableConfirmDialog = true },
                        enabled = !isBusy,
                        modifier = Modifier
                            .weight(1f)
                            .minimumInteractiveComponentSize()
                            .testTag("settings_encryption_disable_button"),
                    ) {
                        Text("Désactiver")
                    }
                }
            }

            if (isBusy) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                    Text(
                        text = "Dérivation sécurisée de la clé en cours…",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            if (!errorMessage.isNullOrBlank()) {
                Text(
                    text = errorMessage,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
    }

    if (showSetupDialog) {
        PassphraseDialog(
            title = "Activer le chiffrement",
            description = "Choisissez une phrase secrète forte (${BackupCipher.MIN_PASSPHRASE_LENGTH} caractères minimum). Une clé de récupération unique sera générée ensuite.",
            confirmLabel = "Activer",
            isBusy = isBusy,
            errorMessage = errorMessage,
            onConfirm = { p1, p2 ->
                onEnable(p1, p2)
                if (p1.length >= BackupCipher.MIN_PASSPHRASE_LENGTH && p1 == p2) {
                    showSetupDialog = false
                }
            },
            onDismiss = { if (!isBusy) showSetupDialog = false },
        )
    }

    if (showChangePassphraseDialog) {
        PassphraseDialog(
            title = "Changer la phrase secrète",
            description = "La même clé maître reste active pour vos sauvegardes existantes. Une nouvelle clé de récupération sera affichée une seule fois.",
            confirmLabel = "Mettre à jour",
            isBusy = isBusy,
            errorMessage = errorMessage,
            onConfirm = { p1, p2 ->
                onChangePassphrase(p1, p2)
                if (p1.length >= BackupCipher.MIN_PASSPHRASE_LENGTH && p1 == p2) {
                    showChangePassphraseDialog = false
                }
            },
            onDismiss = { if (!isBusy) showChangePassphraseDialog = false },
        )
    }

    if (showUnlockDialog) {
        UnlockEncryptionDialog(
            isBusy = isBusy,
            errorMessage = errorMessage,
            onUnlock = { secret, useRecovery ->
                onUnlock(secret, useRecovery)
                showUnlockDialog = false
            },
            onDismiss = { if (!isBusy) showUnlockDialog = false },
        )
    }

    if (showDisableConfirmDialog) {
        AlertDialog(
            onDismissRequest = { showDisableConfirmDialog = false },
            title = { Text("Désactiver le chiffrement ?") },
            text = {
                Text(
                    "Les prochaines sauvegardes seront envoyées en clair : le serveur pourra les lire. Les sauvegardes déjà chiffrées (.cldenc) resteront chiffrées et nécessiteront votre phrase secrète ou clé de récupération pour être restaurées.",
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showDisableConfirmDialog = false
                        onDisable()
                    },
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("settings_encryption_disable_confirm_button"),
                ) {
                    Text("Désactiver")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showDisableConfirmDialog = false },
                    modifier = Modifier.minimumInteractiveComponentSize(),
                ) {
                    Text("Annuler")
                }
            },
        )
    }

    pendingOneTimeRecoveryKey?.let { recoveryKey ->
        var acknowledged by remember(recoveryKey) { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = { /* Mandatory acknowledgment */ },
            icon = {
                Icon(
                    imageVector = Icons.Rounded.Key,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                )
            },
            title = { Text("Clé de récupération (affichée une seule fois)") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(
                        text = "Notez cette clé hors ligne dans un endroit sûr. Elle ne sera plus jamais affichée et permet de restaurer vos sauvegardes en cas d'oubli de la phrase secrète.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.4f)),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = recoveryKey,
                            style = MaterialTheme.typography.titleMedium.copy(
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.Bold,
                            ),
                            modifier = Modifier
                                .padding(12.dp)
                                .testTag("one_time_recovery_key_text"),
                        )
                    }
                    OutlinedButton(
                        onClick = {
                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            cm.setPrimaryClip(ClipData.newPlainText("Clé de récupération Clouded", recoveryKey))
                            onCopyFeedback("Clé de récupération copiée.")
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .minimumInteractiveComponentSize()
                            .testTag("copy_recovery_key_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.ContentCopy,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Copier la clé")
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Checkbox(
                            checked = acknowledged,
                            onCheckedChange = { acknowledged = it },
                            modifier = Modifier.testTag("acknowledge_recovery_key_checkbox"),
                        )
                        Text(
                            text = "J'ai enregistré cette clé en lieu sûr.",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = onAcknowledgeRecoveryKey,
                    enabled = acknowledged,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("confirm_recovery_key_saved_button"),
                ) {
                    Text("Fermer")
                }
            },
        )
    }
}

@Composable
private fun PassphraseDialog(
    title: String,
    description: String,
    confirmLabel: String,
    isBusy: Boolean,
    errorMessage: String?,
    onConfirm: (String, String) -> Unit,
    onDismiss: () -> Unit,
) {
    var pass1 by remember { mutableStateOf("") }
    var pass2 by remember { mutableStateOf("") }
    var visible by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(text = description, style = MaterialTheme.typography.bodySmall)
                OutlinedTextField(
                    value = pass1,
                    onValueChange = { pass1 = it },
                    label = { Text("Phrase secrète") },
                    singleLine = true,
                    visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    trailingIcon = {
                        IconButton(
                            onClick = { visible = !visible },
                            modifier = Modifier.minimumInteractiveComponentSize(),
                        ) {
                            Icon(
                                imageVector = if (visible) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                contentDescription = "Afficher ou masquer la phrase secrète",
                            )
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("backup_passphrase_input"),
                )
                OutlinedTextField(
                    value = pass2,
                    onValueChange = { pass2 = it },
                    label = { Text("Confirmer la phrase secrète") },
                    singleLine = true,
                    visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("backup_passphrase_confirm_input"),
                )
                if (!errorMessage.isNullOrBlank()) {
                    Text(
                        text = errorMessage,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(pass1, pass2) },
                enabled = !isBusy && pass1.length >= BackupCipher.MIN_PASSPHRASE_LENGTH && pass1 == pass2,
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("backup_passphrase_submit_button"),
            ) {
                Text(confirmLabel)
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                enabled = !isBusy,
                modifier = Modifier.minimumInteractiveComponentSize(),
            ) {
                Text("Annuler")
            }
        },
    )
}

@Composable
private fun UnlockEncryptionDialog(
    isBusy: Boolean,
    errorMessage: String?,
    onUnlock: (secret: String, useRecoveryKey: Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    var useRecovery by remember { mutableStateOf(false) }
    var secret by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Déverrouiller la clé") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = if (useRecovery) {
                        "Saisissez votre clé de récupération (format XXXX-XXXX-…)."
                    } else {
                        "Saisissez votre phrase secrète pour déverrouiller les sauvegardes."
                    },
                    style = MaterialTheme.typography.bodySmall,
                )
                OutlinedTextField(
                    value = secret,
                    onValueChange = { secret = it },
                    label = { Text(if (useRecovery) "Clé de récupération" else "Phrase secrète") },
                    singleLine = true,
                    visualTransformation = if (useRecovery) VisualTransformation.None else PasswordVisualTransformation(),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("backup_unlock_secret_input"),
                )
                TextButton(
                    onClick = {
                        useRecovery = !useRecovery
                        secret = ""
                    },
                    modifier = Modifier.minimumInteractiveComponentSize(),
                ) {
                    Text(
                        if (useRecovery) "Utiliser la phrase secrète" else "Utiliser la clé de récupération",
                    )
                }
                if (!errorMessage.isNullOrBlank()) {
                    Text(
                        text = errorMessage,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onUnlock(secret, useRecovery) },
                enabled = !isBusy && secret.isNotBlank(),
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("backup_unlock_submit_button"),
            ) {
                Text("Déverrouiller")
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                enabled = !isBusy,
                modifier = Modifier.minimumInteractiveComponentSize(),
            ) {
                Text("Annuler")
            }
        },
    )
}
