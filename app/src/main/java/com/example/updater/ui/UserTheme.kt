package com.example.updater.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

object UserColors {
    val Obsidian = Color(0xFF070B14)
    val SurfaceDark = Color(0xFF0F1624)
    val SurfaceElevated = Color(0xFF162034)
    val SurfaceBorder = Color(0xFF23324E)
    val Cyan = Color(0xFF38BDF8)
    val CyanSoft = Color(0xFF0C2B3F)
    val Emerald = Color(0xFF10B981)
    val EmeraldSoft = Color(0xFF0C2C22)
    val Amber = Color(0xFFF59E0B)
    val AmberSoft = Color(0xFF33240A)
    val Coral = Color(0xFFFB7185)
    val CoralSoft = Color(0xFF391420)
    val TextPrimary = Color(0xFFF1F5F9)
    val TextMuted = Color(0xFF94A3B8)
}

private val UserDarkColorScheme = darkColorScheme(
    primary = UserColors.Cyan,
    onPrimary = Color(0xFF041D2D),
    primaryContainer = UserColors.CyanSoft,
    onPrimaryContainer = Color(0xFFBAE6FD),
    secondary = UserColors.Emerald,
    onSecondary = Color(0xFF032117),
    secondaryContainer = UserColors.EmeraldSoft,
    onSecondaryContainer = Color(0xFFA7F3D0),
    tertiary = UserColors.Amber,
    onTertiary = Color(0xFF261800),
    tertiaryContainer = UserColors.AmberSoft,
    onTertiaryContainer = Color(0xFFFDE68A),
    background = UserColors.Obsidian,
    onBackground = UserColors.TextPrimary,
    surface = UserColors.SurfaceDark,
    onSurface = UserColors.TextPrimary,
    surfaceVariant = UserColors.SurfaceElevated,
    onSurfaceVariant = UserColors.TextMuted,
    outline = UserColors.SurfaceBorder,
    error = UserColors.Coral,
    onError = Color(0xFF2C0610),
    errorContainer = UserColors.CoralSoft,
    onErrorContainer = Color(0xFFFECDD3)
)

private val UserTypography = Typography(
    headlineMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.ExtraBold,
        fontSize = 26.sp,
        lineHeight = 32.sp,
        letterSpacing = (-0.5).sp
    ),
    headlineSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Bold,
        fontSize = 21.sp,
        lineHeight = 27.sp
    ),
    titleLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Bold,
        fontSize = 19.sp,
        lineHeight = 24.sp
    ),
    titleMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 15.sp,
        lineHeight = 21.sp
    ),
    bodyMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontSize = 14.sp,
        lineHeight = 20.sp
    ),
    bodySmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontSize = 12.sp,
        lineHeight = 16.sp
    ),
    labelMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 12.sp,
        letterSpacing = 0.4.sp
    ),
    labelSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Bold,
        fontSize = 10.sp,
        letterSpacing = 0.8.sp
    )
)

@Composable
fun PowerOsUserTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = UserDarkColorScheme,
        typography = UserTypography,
        content = content
    )
}
