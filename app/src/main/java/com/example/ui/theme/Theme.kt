package com.example.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable

private val VitalDarkColorScheme = darkColorScheme(
    primary = VitalDarkPrimary,
    onPrimary = VitalDarkOnPrimary,
    primaryContainer = VitalPrimaryContainer,
    onPrimaryContainer = VitalOnPrimaryContainer,
    secondary = VitalSecondaryContainer,
    onSecondary = VitalOnSecondaryContainer,
    secondaryContainer = VitalSecondary,
    onSecondaryContainer = VitalSecondaryContainer,
    tertiary = VitalTertiaryFixedDim,
    onTertiary = VitalOnTertiaryFixed,
    tertiaryContainer = VitalTertiaryContainer,
    onTertiaryContainer = VitalTertiaryFixed,
    background = VitalDarkBackground,
    onBackground = VitalDarkOnSurface,
    surface = VitalDarkBackground,
    onSurface = VitalDarkOnSurface,
    surfaceVariant = VitalDarkSurfaceContainer,
    onSurfaceVariant = VitalDarkOnSurfaceVariant,
    surfaceContainerLowest = VitalDarkSurface,
    surfaceContainerLow = VitalDarkSurfaceContainer,
    surfaceContainer = VitalDarkSurfaceContainer,
    surfaceContainerHigh = VitalDarkSurfaceContainer,
    outline = VitalOutline,
    outlineVariant = VitalOutlineVariant,
    error = VitalErrorContainer,
    onError = VitalOnErrorContainer,
    errorContainer = VitalOnErrorContainer,
    onErrorContainer = VitalErrorContainer
)

private val VitalLightColorScheme = lightColorScheme(
    primary = VitalPrimary,
    onPrimary = VitalOnPrimary,
    primaryContainer = VitalPrimaryContainer,
    onPrimaryContainer = VitalOnPrimaryContainer,
    secondary = VitalSecondary,
    onSecondary = VitalOnSecondary,
    secondaryContainer = VitalSecondaryContainer,
    onSecondaryContainer = VitalOnSecondaryContainer,
    tertiary = VitalTertiary,
    onTertiary = VitalOnTertiary,
    tertiaryContainer = VitalTertiaryFixed,
    onTertiaryContainer = VitalOnTertiaryFixed,
    background = VitalBackground,
    onBackground = VitalOnSurface,
    surface = VitalBackground,
    onSurface = VitalOnSurface,
    surfaceVariant = VitalSurfaceHighest,
    onSurfaceVariant = VitalOnSurfaceVariant,
    surfaceContainerLowest = VitalSurfaceLowest,
    surfaceContainerLow = VitalSurfaceLow,
    surfaceContainer = VitalSurfaceContainer,
    surfaceContainerHigh = VitalSurfaceHigh,
    surfaceContainerHighest = VitalSurfaceHighest,
    outline = VitalOutline,
    outlineVariant = VitalOutlineVariant,
    error = VitalError,
    onError = VitalOnError,
    errorContainer = VitalErrorContainer,
    onErrorContainer = VitalOnErrorContainer
)

@Composable
fun VitalSenseTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    val colorScheme = if (darkTheme) VitalDarkColorScheme else VitalLightColorScheme

    MaterialTheme(
        colorScheme = colorScheme,
        typography = VitalSenseTypography,
        content = content
    )
}
