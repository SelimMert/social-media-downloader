package com.selimmert.medyaindirici.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

object MedyaColors {
    val Background = Color(0xFF0C0D12)
    val Surface = Color(0xFF14161F)
    val Card = Color(0xFF191C28)
    val CardElevated = Color(0xFF202434)
    val Border = Color(0xFF282C3E)
    val Violet = Color(0xFF7C3AED)
    val VioletLight = Color(0xFFA78BFA)
    val Pink = Color(0xFFEC4899)
    val TextPrimary = Color(0xFFF3F4F6)
    val TextSecondary = Color(0xFF9CA3AF)
    val TextMuted = Color(0xFF6B7280)
    val Success = Color(0xFF10B981)
    val Warning = Color(0xFFF59E0B)
    val Danger = Color(0xFFEF4444)
}

private val DarkColors = darkColorScheme(
    primary = MedyaColors.Violet,
    onPrimary = Color.White,
    secondary = MedyaColors.Pink,
    onSecondary = Color.White,
    background = MedyaColors.Background,
    onBackground = MedyaColors.TextPrimary,
    surface = MedyaColors.Surface,
    onSurface = MedyaColors.TextPrimary,
    surfaceVariant = MedyaColors.Card,
    onSurfaceVariant = MedyaColors.TextSecondary,
    outline = MedyaColors.Border,
    error = MedyaColors.Danger,
    onError = Color.White
)

private val AppTypography = Typography(
    headlineSmall = TextStyle(
        fontSize = 20.sp,
        fontWeight = FontWeight.Bold,
        color = MedyaColors.TextPrimary
    ),
    titleMedium = TextStyle(
        fontSize = 15.sp,
        fontWeight = FontWeight.SemiBold,
        color = MedyaColors.TextPrimary
    ),
    bodyMedium = TextStyle(
        fontSize = 14.sp,
        fontWeight = FontWeight.Normal,
        color = MedyaColors.TextPrimary
    ),
    bodySmall = TextStyle(
        fontSize = 12.sp,
        fontWeight = FontWeight.Normal,
        color = MedyaColors.TextSecondary
    ),
    labelMedium = TextStyle(
        fontSize = 12.sp,
        fontWeight = FontWeight.SemiBold,
        color = MedyaColors.TextPrimary
    )
)

@Composable
fun MedyaIndiriciTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = DarkColors,
        typography = AppTypography,
        content = content
    )
}
