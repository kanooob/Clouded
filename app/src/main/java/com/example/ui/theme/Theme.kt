package com.example.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext

@Immutable
data class VaultStatusColors(
    val synced: Color,
    val syncedContainer: Color,
    val pending: Color,
    val pendingContainer: Color,
)

val LocalVaultStatusColors = staticCompositionLocalOf {
    VaultStatusColors(
        synced = StatusSyncedLight,
        syncedContainer = StatusSyncedContainerLight,
        pending = StatusPendingLight,
        pendingContainer = StatusPendingContainerLight,
    )
}

private val LightColorScheme = lightColorScheme(
    primary = SlateNavyPrimary,
    onPrimary = OnSlateNavy,
    primaryContainer = CyanContainerLight,
    onPrimaryContainer = OnCyanContainerLight,
    secondary = TealSecondary,
    onSecondary = OnTealSecondary,
    secondaryContainer = TealContainerLight,
    onSecondaryContainer = OnTealContainerLight,
    tertiary = IndigoTertiary,
    background = AlabasterBackground,
    onBackground = OnSlateText,
    surface = CrispWhiteSurface,
    onSurface = OnSlateText,
    surfaceVariant = SoftSlateSurfaceVariant,
    onSurfaceVariant = MutedSlateText,
    outline = CrispOutline,
    error = ErrorCrimson,
    errorContainer = ErrorContainerLight,
)

private val DarkColorScheme = darkColorScheme(
    primary = ElectricCyanDark,
    onPrimary = OnElectricCyanDark,
    primaryContainer = CyanContainerDark,
    onPrimaryContainer = OnCyanContainerDark,
    secondary = MintTealDark,
    onSecondary = OnMintTealDark,
    secondaryContainer = TealContainerDark,
    onSecondaryContainer = OnTealContainerDark,
    background = ObsidianBackground,
    onBackground = OnObsidianText,
    surface = ObsidianSurface,
    onSurface = OnObsidianText,
    surfaceVariant = ObsidianSurfaceVariant,
    onSurfaceVariant = MutedObsidianText,
    outline = ObsidianOutline,
    error = ErrorCrimsonDark,
    errorContainer = ErrorContainerDark,
)

@Composable
fun CloudedTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = false,
    content: @Composable () -> Unit,
) {
    val colorScheme = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            val context = LocalContext.current
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }
        darkTheme -> DarkColorScheme
        else -> LightColorScheme
    }

    val statusColors = if (darkTheme) {
        VaultStatusColors(
            synced = StatusSyncedDark,
            syncedContainer = StatusSyncedContainerDark,
            pending = StatusPendingDark,
            pendingContainer = StatusPendingContainerDark,
        )
    } else {
        VaultStatusColors(
            synced = StatusSyncedLight,
            syncedContainer = StatusSyncedContainerLight,
            pending = StatusPendingLight,
            pendingContainer = StatusPendingContainerLight,
        )
    }

    CompositionLocalProvider(LocalVaultStatusColors provides statusColors) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = CloudedTypography,
            content = content,
        )
    }
}
