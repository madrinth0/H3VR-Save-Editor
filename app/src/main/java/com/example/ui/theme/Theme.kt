package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

private val VendosDarkColorScheme = darkColorScheme(
    primary = VendosAmber,
    onPrimary = VendosOnAmber,
    primaryContainer = Color(0xFF3D2B07),
    onPrimaryContainer = VendosAmberLight,
    secondary = SteelCyan,
    onSecondary = SteelOnCyan,
    secondaryContainer = Color(0xFF103138),
    onSecondaryContainer = Color(0xFF9BE4F0),
    tertiary = VaultEmerald,
    onTertiary = Color(0xFF002110),
    tertiaryContainer = VaultEmeraldContainer,
    onTertiaryContainer = Color(0xFF9DF2BD),
    error = BioCrimson,
    onError = Color.White,
    errorContainer = BioCrimsonContainer,
    onErrorContainer = BioOnCrimson,
    background = GunmetalVoid,
    onBackground = TextPrimaryDark,
    surface = GunmetalSurface,
    onSurface = TextPrimaryDark,
    surfaceVariant = GunmetalSurfaceRaised,
    onSurfaceVariant = TextSecondaryDark,
    surfaceContainerLowest = GunmetalVoid,
    surfaceContainerLow = GunmetalSurface,
    surfaceContainer = GunmetalSurfaceRaised,
    surfaceContainerHigh = GunmetalSurfaceHigh,
    surfaceContainerHighest = Color(0xFF2B3547),
    outline = GunmetalOutline,
    outlineVariant = GunmetalOutlineSubtle
)

private val VendosLightColorScheme = lightColorScheme(
    primary = Color(0xFFC27D00),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFFFE6B3),
    onPrimaryContainer = Color(0xFF3A2500),
    secondary = SteelCyanDark,
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFCDEEF4),
    onSecondaryContainer = Color(0xFF002D35),
    tertiary = Color(0xFF178748),
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFCFF5DC),
    onTertiaryContainer = Color(0xFF002912),
    error = Color(0xFFC2352B),
    onError = Color.White,
    errorContainer = Color(0xFFFFDAD6),
    onErrorContainer = Color(0xFF410002),
    background = PaperCanvas,
    onBackground = TextPrimaryLight,
    surface = PaperSurface,
    onSurface = TextPrimaryLight,
    surfaceVariant = PaperSurfaceRaised,
    onSurfaceVariant = TextSecondaryLight,
    surfaceContainerLowest = PaperSurface,
    surfaceContainerLow = PaperCanvas,
    surfaceContainer = PaperSurfaceRaised,
    surfaceContainerHigh = PaperSurfaceHigh,
    surfaceContainerHighest = Color(0xFFD0D7E2),
    outline = PaperOutline,
    outlineVariant = Color(0xFFD5DCE6)
)

private val VendosShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(18.dp),
    extraLarge = RoundedCornerShape(24.dp)
)

@Composable
fun VendosEditorTheme(
    darkTheme: Boolean = true,
    content: @Composable () -> Unit
) {
    val colorScheme = if (darkTheme) VendosDarkColorScheme else VendosLightColorScheme
    MaterialTheme(
        colorScheme = colorScheme,
        typography = VendosTypography,
        shapes = VendosShapes,
        content = content
    )
}
