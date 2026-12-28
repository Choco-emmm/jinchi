package com.campuseats.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import com.campuseats.storage.MealSlot

// P1「现烤吐司」原色。亮橙配可可色图标，正文和文字按钮使用深浅适配色。
internal val ToastOrange = Color(0xFFFF592E)
internal val ToastCocoa = Color(0xFF301E14)
internal val ToastGold = Color(0xFFFFCA39)
internal val ToastPea = Color(0xFF7CA664)

val WarmBackground = Color(0xFFFFF9EB)
val WarmSurface = Color(0xFFFFFAF0)
val WarmSurfaceVariant = Color(0xFFF3E1CB)
val WarmSurfaceContainer = Color(0xFFFFECCE)
val WarmOutline = Color(0xFF907563)
val WarmOnSurface = ToastCocoa
val WarmOnSurfaceVariant = Color(0xFF665044)

val WarmPrimary = Color(0xFFA9320D)
val WarmOnPrimary = WarmSurface
val WarmPrimaryContainer = Color(0xFFFFDCCD)
val WarmOnPrimaryContainer = Color(0xFF602007)

val WarmSecondary = Color(0xFF385731)
val WarmOnSecondary = WarmSurface
val WarmSecondaryContainer = ToastPea.copy(alpha = 0.20f).compositeOver(WarmSurface)
val WarmOnSecondaryContainer = Color(0xFF203B17)

// Semantic Accents
val AccentUrgent = Color(0xFFAE1C24)
val AccentUrgentContainer = Color(0xFFFFEBEE)
val AccentAmber = Color(0xFF854600)
val AccentAmberContainer = Color(0xFFFFF3E0)
val AccentBlue = Color(0xFF1565C0)
val AccentBlueContainer = Color(0xFFE3F2FD)
val AccentPurple = Color(0xFF6A1B9A)
val AccentPurpleContainer = Color(0xFFF3E5F5)

// 开团黑板（Q14）：深绿粉笔板配暖白粉笔字与淡黄高光，深浅色均保持高对比。
val ChalkboardBg = Color(0xFF214D38)
val ChalkboardInk = Color(0xFFFFF9EB)
val ChalkboardAccent = Color(0xFFFFE385)
val ChalkboardBorder = Color(0xFF392416)

// P1 深色预览的底色、文字与高层容器，普通卡片在底色和高层容器之间。
val DarkBackground = Color(0xFF302721)
val DarkSurface = Color(0xFF43362E)
val DarkSurfaceVariant = Color(0xFF51433A)
val DarkSurfaceContainer = Color(0xFF3B3029)
val DarkOutline = Color(0xFFB29B8B)
val DarkOnSurface = Color(0xFFFFF8E2)
val DarkOnSurfaceVariant = Color(0xFFE4D2C1)

val DarkPrimary = Color(0xFFFFB093)
val DarkOnPrimary = Color(0xFF3B1204)
val DarkPrimaryContainer = Color(0xFF6B2A11)
val DarkOnPrimaryContainer = Color(0xFFFFDCCB)

val DarkSecondary = Color(0xFFC0E2A5)
val DarkOnSecondary = Color(0xFF2A3320)
val DarkSecondaryContainer = ToastPea.copy(alpha = 0.26f).compositeOver(DarkBackground)
val DarkOnSecondaryContainer = Color(0xFFDBE7C6)

// Dark Semantic Accents
val DarkAccentUrgent = Color(0xFFFFB4AB)
val DarkAccentUrgentContainer = Color(0xFF5C1A14)
val DarkAccentAmber = Color(0xFFF5B971)
val DarkAccentAmberContainer = Color(0xFF4A2E0B)
val DarkAccentBlue = Color(0xFF9ECBFF)
val DarkAccentBlueContainer = Color(0xFF14405F)
val DarkAccentPurple = Color(0xFFD9B8F0)
val DarkAccentPurpleContainer = Color(0xFF3E1F55)

val DarkChalkboardBg = Color(0xFF1C3D2D)
val DarkChalkboardInk = Color(0xFFFFF8E2)
val DarkChalkboardAccent = Color(0xFFFFCA39)
val DarkChalkboardBorder = Color(0xFF59493F)

internal fun mealPosterAccent(slot: MealSlot?, fallback: Color): Color = when (slot) {
    MealSlot.BREAKFAST, MealSlot.BRUNCH -> Color(0xFFFFB538)
    MealSlot.LUNCH -> Color(0xFF41B68B)
    MealSlot.SNACK -> Color(0xFFDC83AB)
    MealSlot.DINNER -> Color(0xFFF27E51)
    MealSlot.LATE_NIGHT -> Color(0xFF8893ED)
    null -> fallback
}
