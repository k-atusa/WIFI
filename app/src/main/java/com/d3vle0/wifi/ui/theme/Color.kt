package com.d3vle0.wifi.ui.theme

import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color

// Clean Aviation-Slate & Sky-Azure Fallback Palette (Light & Dark)
val AzurePrimaryLight = Color(0xFF0B57D0)
val OnAzurePrimaryLight = Color(0xFFFFFFFF)
val AzurePrimaryContainerLight = Color(0xFFD3E3FD)
val OnAzurePrimaryContainerLight = Color(0xFF041E49)

val SlateSecondaryLight = Color(0xFF445E75)
val OnSlateSecondaryLight = Color(0xFFFFFFFF)
val SlateSecondaryContainerLight = Color(0xFFD8E6F5)
val OnSlateSecondaryContainerLight = Color(0xFF0D1D2B)

val TealTertiaryLight = Color(0xFF006874)
val OnTealTertiaryLight = Color(0xFFFFFFFF)
val TealTertiaryContainerLight = Color(0xFF9EEFFD)
val OnTealTertiaryContainerLight = Color(0xFF001F24)

val BackgroundLight = Color(0xFFF8FAFD)
val SurfaceLight = Color(0xFFF8FAFD)
val SurfaceContainerLowestLight = Color(0xFFFFFFFF)
val SurfaceContainerLowLight = Color(0xFFF2F5FA)
val SurfaceContainerLight = Color(0xFFECEFF6)
val SurfaceContainerHighLight = Color(0xFFE5E9F0)
val SurfaceContainerHighestLight = Color(0xFFDFE3EC)
val OnSurfaceLight = Color(0xFF141B24)
val OnSurfaceVariantLight = Color(0xFF444C56)
val OutlineLight = Color(0xFF747C87)
val OutlineVariantLight = Color(0xFFC4C9D4)

val AzurePrimaryDark = Color(0xFFA8C7FA)
val OnAzurePrimaryDark = Color(0xFF062E6F)
val AzurePrimaryContainerDark = Color(0xFF0842A0)
val OnAzurePrimaryContainerDark = Color(0xFFD3E3FD)

val SlateSecondaryDark = Color(0xFFACC7E3)
val OnSlateSecondaryDark = Color(0xFF163147)
val SlateSecondaryContainerDark = Color(0xFF2D485E)
val OnSlateSecondaryContainerDark = Color(0xFFD8E6F5)

val TealTertiaryDark = Color(0xFF82D3E0)
val OnTealTertiaryDark = Color(0xFF00363D)
val TealTertiaryContainerDark = Color(0xFF004F58)
val OnTealTertiaryContainerDark = Color(0xFF9EEFFD)

val BackgroundDark = Color(0xFF0E131A)
val SurfaceDark = Color(0xFF0E131A)
val SurfaceContainerLowestDark = Color(0xFF090D12)
val SurfaceContainerLowDark = Color(0xFF151B23)
val SurfaceContainerDark = Color(0xFF1A212B)
val SurfaceContainerHighDark = Color(0xFF242C38)
val SurfaceContainerHighestDark = Color(0xFF2F3846)
val OnSurfaceDark = Color(0xFFE2E6EE)
val OnSurfaceVariantDark = Color(0xFFC1C7D2)
val OutlineDark = Color(0xFF8B929E)
val OutlineVariantDark = Color(0xFF3E4652)

// Semantic status accents
val StatusOnlineGreen = Color(0xFF1E8E3E)
val StatusOnlineGreenDark = Color(0xFF81C995)
val StatusWarningAmber = Color(0xFFE37400)
val StatusWarningAmberDark = Color(0xFFFDD663)

val WifiLightColorScheme = lightColorScheme(
    primary = AzurePrimaryLight,
    onPrimary = OnAzurePrimaryLight,
    primaryContainer = AzurePrimaryContainerLight,
    onPrimaryContainer = OnAzurePrimaryContainerLight,
    secondary = SlateSecondaryLight,
    onSecondary = OnSlateSecondaryLight,
    secondaryContainer = SlateSecondaryContainerLight,
    onSecondaryContainer = OnSlateSecondaryContainerLight,
    tertiary = TealTertiaryLight,
    onTertiary = OnTealTertiaryLight,
    tertiaryContainer = TealTertiaryContainerLight,
    onTertiaryContainer = OnTealTertiaryContainerLight,
    background = BackgroundLight,
    onBackground = OnSurfaceLight,
    surface = SurfaceLight,
    onSurface = OnSurfaceLight,
    surfaceVariant = SurfaceContainerHighLight,
    onSurfaceVariant = OnSurfaceVariantLight,
    surfaceContainerLowest = SurfaceContainerLowestLight,
    surfaceContainerLow = SurfaceContainerLowLight,
    surfaceContainer = SurfaceContainerLight,
    surfaceContainerHigh = SurfaceContainerHighLight,
    surfaceContainerHighest = SurfaceContainerHighestLight,
    outline = OutlineLight,
    outlineVariant = OutlineVariantLight
)

val WifiDarkColorScheme = darkColorScheme(
    primary = AzurePrimaryDark,
    onPrimary = OnAzurePrimaryDark,
    primaryContainer = AzurePrimaryContainerDark,
    onPrimaryContainer = OnAzurePrimaryContainerDark,
    secondary = SlateSecondaryDark,
    onSecondary = OnSlateSecondaryDark,
    secondaryContainer = SlateSecondaryContainerDark,
    onSecondaryContainer = OnSlateSecondaryContainerDark,
    tertiary = TealTertiaryDark,
    onTertiary = OnTealTertiaryDark,
    tertiaryContainer = TealTertiaryContainerDark,
    onTertiaryContainer = OnTealTertiaryContainerDark,
    background = BackgroundDark,
    onBackground = OnSurfaceDark,
    surface = SurfaceDark,
    onSurface = OnSurfaceDark,
    surfaceVariant = SurfaceContainerHighDark,
    onSurfaceVariant = OnSurfaceVariantDark,
    surfaceContainerLowest = SurfaceContainerLowestDark,
    surfaceContainerLow = SurfaceContainerLowDark,
    surfaceContainer = SurfaceContainerDark,
    surfaceContainerHigh = SurfaceContainerHighDark,
    surfaceContainerHighest = SurfaceContainerHighestDark,
    outline = OutlineDark,
    outlineVariant = OutlineVariantDark
)
