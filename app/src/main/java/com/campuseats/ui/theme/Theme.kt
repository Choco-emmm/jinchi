package com.campuseats.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

// 保留系统字体、行高与字号缩放。标题和按钮用字重区分，短中文标签不额外拉开字距。
private val JinchiTypography = Typography().run {
    copy(
        headlineSmall = headlineSmall.copy(fontWeight = FontWeight.Bold),
        titleLarge = titleLarge.copy(fontWeight = FontWeight.Bold),
        titleMedium = titleMedium.copy(fontWeight = FontWeight.SemiBold, letterSpacing = 0.sp),
        titleSmall = titleSmall.copy(fontWeight = FontWeight.SemiBold, letterSpacing = 0.sp),
        labelLarge = labelLarge.copy(fontWeight = FontWeight.SemiBold, letterSpacing = 0.sp),
        labelMedium = labelMedium.copy(letterSpacing = 0.sp),
        labelSmall = labelSmall.copy(letterSpacing = 0.sp),
    )
}

@Immutable
data class CampusEatsSemanticColors(
    val brush: Color = ToastGold,
    val urgent: Color = AccentUrgent,
    val urgentContainer: Color = AccentUrgentContainer,
    val amber: Color = AccentAmber,
    val amberContainer: Color = AccentAmberContainer,
    val blue: Color = AccentBlue,
    val blueContainer: Color = AccentBlueContainer,
    val purple: Color = AccentPurple,
    val purpleContainer: Color = AccentPurpleContainer,
    val chalkboard: Color = ChalkboardBg,
    val onChalkboard: Color = ChalkboardInk,
    val chalkboardAccent: Color = ChalkboardAccent,
    val chalkboardBorder: Color = ChalkboardBorder,
)

val LocalSemanticColors = staticCompositionLocalOf { CampusEatsSemanticColors() }

private val WarmFoodDarkSemanticColors = CampusEatsSemanticColors(
    brush = Color(0xFFA65D20),
    urgent = DarkAccentUrgent,
    urgentContainer = DarkAccentUrgentContainer,
    amber = DarkAccentAmber,
    amberContainer = DarkAccentAmberContainer,
    blue = DarkAccentBlue,
    blueContainer = DarkAccentBlueContainer,
    purple = DarkAccentPurple,
    purpleContainer = DarkAccentPurpleContainer,
    chalkboard = DarkChalkboardBg,
    onChalkboard = DarkChalkboardInk,
    chalkboardAccent = DarkChalkboardAccent,
    chalkboardBorder = DarkChalkboardBorder,
)

private val WarmFoodLightColorScheme = lightColorScheme(
    primary = WarmPrimary,
    onPrimary = WarmOnPrimary,
    primaryContainer = WarmPrimaryContainer,
    onPrimaryContainer = WarmOnPrimaryContainer,
    secondary = WarmSecondary,
    onSecondary = WarmOnSecondary,
    secondaryContainer = WarmSecondaryContainer,
    onSecondaryContainer = WarmOnSecondaryContainer,
    tertiary = AccentAmber,
    onTertiary = WarmSurface,
    tertiaryContainer = ToastGold,
    onTertiaryContainer = ToastCocoa,
    background = WarmBackground,
    onBackground = WarmOnSurface,
    surface = WarmSurface,
    onSurface = WarmOnSurface,
    surfaceVariant = WarmSurfaceVariant,
    onSurfaceVariant = WarmOnSurfaceVariant,
    surfaceContainer = WarmSurfaceContainer,
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color(0xFFFFF6E6),
    surfaceContainerHigh = Color(0xFFF9E6CF),
    surfaceContainerHighest = WarmSurfaceVariant,
    surfaceBright = WarmSurface,
    surfaceDim = Color(0xFFECD6BE),
    surfaceTint = WarmPrimary,
    outline = WarmOutline,
    outlineVariant = Color(0xFFE5CDB5),
    inverseSurface = ToastCocoa,
    inverseOnSurface = WarmBackground,
    inversePrimary = DarkPrimary,
    error = AccentUrgent,
    onError = WarmSurface,
    errorContainer = AccentUrgentContainer,
    onErrorContainer = AccentUrgent,
)

private val WarmFoodDarkColorScheme = darkColorScheme(
    primary = DarkPrimary,
    onPrimary = DarkOnPrimary,
    primaryContainer = DarkPrimaryContainer,
    onPrimaryContainer = DarkOnPrimaryContainer,
    secondary = DarkSecondary,
    onSecondary = DarkOnSecondary,
    secondaryContainer = DarkSecondaryContainer,
    onSecondaryContainer = DarkOnSecondaryContainer,
    tertiary = ToastGold,
    onTertiary = ToastCocoa,
    tertiaryContainer = DarkAccentAmberContainer,
    onTertiaryContainer = ToastGold,
    background = DarkBackground,
    onBackground = DarkOnSurface,
    surface = DarkSurface,
    onSurface = DarkOnSurface,
    surfaceVariant = DarkSurfaceVariant,
    onSurfaceVariant = DarkOnSurfaceVariant,
    surfaceContainer = DarkSurfaceContainer,
    surfaceContainerLowest = Color(0xFF241C17),
    surfaceContainerLow = Color(0xFF362C26),
    surfaceContainerHigh = DarkSurfaceVariant,
    surfaceContainerHighest = Color(0xFF59493F),
    surfaceBright = Color(0xFF635147),
    surfaceDim = DarkBackground,
    surfaceTint = DarkPrimary,
    outline = DarkOutline,
    outlineVariant = Color(0xFF746052),
    inverseSurface = WarmBackground,
    inverseOnSurface = ToastCocoa,
    inversePrimary = WarmPrimary,
    error = DarkAccentUrgent,
    onError = DarkAccentUrgentContainer,
    errorContainer = DarkAccentUrgentContainer,
    onErrorContainer = DarkAccentUrgent,
)

/**
 * 暖食主题：默认跟随系统深浅色，[darkTheme] 供确定性测试固定主题。
 */
@Composable
fun CampusEatsTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    val colorScheme = if (darkTheme) WarmFoodDarkColorScheme else WarmFoodLightColorScheme
    val semanticColors = if (darkTheme) WarmFoodDarkSemanticColors else CampusEatsSemanticColors()
    CompositionLocalProvider(LocalSemanticColors provides semanticColors) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = JinchiTypography,
            content = content,
        )
    }
}
