package com.deep509.voxpilot.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

object VoxColors {
    val Obsidian = Color(0xFF090B12)
    val Surface = Color(0xFF111522)
    val SurfaceElevated = Color(0xFF171D2F)
    val Hairline = Color(0xFF232C46)

    val Cyan = Color(0xFF22D3EE)
    val Indigo = Color(0xFF6366F1)
    val Violet = Color(0xFF8B5CF6)
    val Emerald = Color(0xFF10B981)
    val Amber = Color(0xFFF59E0B)
    val Rose = Color(0xFFEF4444)

    val TextPrimary = Color(0xFFF3F6FC)
    val TextSecondary = Color(0xFF94A3B8)
    val TextMuted = Color(0xFF64748B)
}

private val VoxColorScheme = darkColorScheme(
    primary = VoxColors.Cyan,
    onPrimary = VoxColors.Obsidian,
    secondary = VoxColors.Violet,
    onSecondary = Color.White,
    tertiary = VoxColors.Emerald,
    background = VoxColors.Obsidian,
    onBackground = VoxColors.TextPrimary,
    surface = VoxColors.Surface,
    onSurface = VoxColors.TextPrimary,
    surfaceVariant = VoxColors.SurfaceElevated,
    onSurfaceVariant = VoxColors.TextSecondary,
    outline = VoxColors.Hairline,
    error = VoxColors.Rose
)

private val VoxTypography = Typography(
    headlineSmall = TextStyle(
        fontSize = 22.sp,
        fontWeight = FontWeight.Bold,
        letterSpacing = (-0.4).sp,
        color = VoxColors.TextPrimary
    ),
    titleMedium = TextStyle(
        fontSize = 16.sp,
        fontWeight = FontWeight.SemiBold,
        color = VoxColors.TextPrimary
    ),
    bodyMedium = TextStyle(
        fontSize = 14.sp,
        lineHeight = 20.sp,
        color = VoxColors.TextPrimary
    ),
    bodySmall = TextStyle(
        fontSize = 12.sp,
        lineHeight = 16.sp,
        color = VoxColors.TextSecondary
    ),
    labelMedium = TextStyle(
        fontSize = 12.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = 0.2.sp
    )
)

@Composable
fun VoxPilotTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = VoxColorScheme,
        typography = VoxTypography,
        content = content
    )
}
