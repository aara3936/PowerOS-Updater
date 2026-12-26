package com.poweros.admin.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

object AdminColors {
    val Obsidian = Color(0xFF090D16)
    val SurfaceDark = Color(0xFF101624)
    val SurfaceElevated = Color(0xFF161F33)
    val SurfaceBorder = Color(0xFF24304A)
    val Indigo = Color(0xFF818CF8)
    val IndigoSoft = Color(0xFF1E2448)
    val Emerald = Color(0xFF10B981)
    val EmeraldSoft = Color(0xFF0D2E25)
    val Amber = Color(0xFFF59E0B)
    val AmberSoft = Color(0xFF33250B)
    val Teal = Color(0xFF2DD4BF)
    val TealSoft = Color(0xFF0C2E2B)
    val Rose = Color(0xFFFB7185)
    val RoseSoft = Color(0xFF3A1520)
    val TextPrimary = Color(0xFFF1F5F9)
    val TextMuted = Color(0xFF94A3B8)
}

private val AdminDarkColorScheme = darkColorScheme(
    primary = AdminColors.Indigo,
    onPrimary = Color(0xFF0B0E26),
    primaryContainer = AdminColors.IndigoSoft,
    onPrimaryContainer = Color(0xFFC7D2FE),
    secondary = AdminColors.Teal,
    onSecondary = Color(0xFF04201E),
    secondaryContainer = AdminColors.TealSoft,
    onSecondaryContainer = Color(0xFF99F6E4),
    tertiary = AdminColors.Amber,
    onTertiary = Color(0xFF271900),
    tertiaryContainer = AdminColors.AmberSoft,
    onTertiaryContainer = Color(0xFFFDE68A),
    background = AdminColors.Obsidian,
    onBackground = AdminColors.TextPrimary,
    surface = AdminColors.SurfaceDark,
    onSurface = AdminColors.TextPrimary,
    surfaceVariant = AdminColors.SurfaceElevated,
    onSurfaceVariant = AdminColors.TextMuted,
    outline = AdminColors.SurfaceBorder,
    error = AdminColors.Rose,
    onError = Color(0xFF2B0710),
    errorContainer = AdminColors.RoseSoft,
    onErrorContainer = Color(0xFFFECDD3)
)

private val AdminTypography = Typography(
    headlineSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Bold,
        fontSize = 22.sp,
        lineHeight = 28.sp,
        letterSpacing = (-0.3).sp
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
fun PowerOsAdminTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = AdminDarkColorScheme,
        typography = AdminTypography,
        content = content
    )
}
