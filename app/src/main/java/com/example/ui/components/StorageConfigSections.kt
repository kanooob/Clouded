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
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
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
import com.example.ui.viewmodel.ConnectionTestState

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
) {
    var secretVisible by remember { mutableStateOf(false) }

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
            text = "Clés Access/Secret chiffrées via Android Keystore (AES-256-GCM)",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.secondary,
        )
    }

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
                .testTag("settings_s3_test_button"),
        ) {
            if (testState is ConnectionTestState.Testing) {
                CircularProgressIndicator(
                    modifier = Modifier.size(16.dp),
                    strokeWidth = 2.dp,
                )
                Spacer(modifier = Modifier.width(8.dp))
            }
            Text("Tester S3")
        }

        Button(
            onClick = onSave,
            modifier = Modifier
                .weight(1f)
                .minimumInteractiveComponentSize()
                .testTag("settings_s3_save_button"),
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
