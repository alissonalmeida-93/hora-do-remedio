package com.horadoremedio.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

object AppColors {
    val TealPrimary = Color(0xFF0F766E)
    val TealDark = Color(0xFF115E59)
    val TealSoft = Color(0xFFCCFBF1)
    val CreamBg = Color(0xFFFAF8F4)
    val CardWhite = Color(0xFFFFFFFF)
    val Ink = Color(0xFF111827)
    val MutedInk = Color(0xFF4B5563)
    val BorderSoft = Color(0xFFE5E2DC)

    val EmeraldTaken = Color(0xFF15803D)
    val EmeraldSoft = Color(0xFFDCFCE7)
    val AmberWarn = Color(0xFFB45309)
    val AmberSoft = Color(0xFFFEF3C7)
    val CrimsonAlert = Color(0xFFB91C1C)
    val CrimsonSoft = Color(0xFFFEE2E2)
    val HospitalSlate = Color(0xFF1D4ED8)
    val HospitalSoft = Color(0xFFDBEAFE)
}

private val LightColors = lightColorScheme(
    primary = AppColors.TealPrimary,
    onPrimary = Color.White,
    primaryContainer = AppColors.TealSoft,
    onPrimaryContainer = AppColors.TealDark,
    secondary = AppColors.AmberWarn,
    onSecondary = Color.White,
    secondaryContainer = AppColors.AmberSoft,
    onSecondaryContainer = Color(0xFF78350F),
    background = AppColors.CreamBg,
    onBackground = AppColors.Ink,
    surface = AppColors.CardWhite,
    onSurface = AppColors.Ink,
    surfaceVariant = Color(0xFFF3EFE8),
    onSurfaceVariant = AppColors.MutedInk,
    error = AppColors.CrimsonAlert,
    onError = Color.White,
    errorContainer = AppColors.CrimsonSoft,
    onErrorContainer = Color(0xFF7F1D1D)
)

private val AppTypography = Typography(
    headlineLarge = TextStyle(fontSize = 28.sp, fontWeight = FontWeight.ExtraBold, color = AppColors.Ink),
    headlineMedium = TextStyle(fontSize = 24.sp, fontWeight = FontWeight.Bold, color = AppColors.Ink),
    titleLarge = TextStyle(fontSize = 21.sp, fontWeight = FontWeight.Bold, color = AppColors.Ink),
    titleMedium = TextStyle(fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = AppColors.Ink),
    bodyLarge = TextStyle(fontSize = 17.sp, fontWeight = FontWeight.Normal, color = AppColors.Ink),
    bodyMedium = TextStyle(fontSize = 15.sp, fontWeight = FontWeight.Normal, color = AppColors.MutedInk),
    labelLarge = TextStyle(fontSize = 16.sp, fontWeight = FontWeight.Bold)
)

@Composable
fun HoraDoRemedioTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = LightColors,
        typography = AppTypography,
        content = content
    )
}
