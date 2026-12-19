package com.campuseats.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver

// P1「现烤吐司」与橘饱（D1）共用的原色。亮橙配可可色图标，正文和文字按钮使用深浅适配色。
internal val ToastOrange = Color(0xFFFF592E)
internal val ToastCocoa = Color(0xFF302019)
internal val ToastGold = Color(0xFFFFCA39)
internal val ToastPea = Color(0xFF7CA664)

val WarmBackground = Color(0xFFFFF3D9)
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

val WarmSecondary = Color(0xFF40612F)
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

// Flip-card palette from prototypes/today: toasted-yellow cover, cream front card,
// lavender + pea-green back layers, all edged with a cocoa sticker outline.
val WarmDeckPaper = Color(0xFFFFDA71)
val WarmDeckFront = Color(0xFFFFF1CE)
val WarmDeckBackLeft = Color(0xFFCFC2FA)
val WarmDeckBackRight = Color(0xFFBBDF8A)
val WarmDeckInk = Color(0xFF33231C)
val WarmDeckMutedInk = Color(0xFF795018)
val WarmDeckTagInk = Color(0xFF5E412A)
val WarmDeckHairline = Color(0xFFE2C59C)
val WarmDeckChipBg = Color(0xFFF3EBDC)
val WarmDeckGrid = Color(0x55FFF5C9)
val DarkDeckPaper = Color(0xFF5C4A33)
val DarkDeckFront = Color(0xFF4A3B2E)
val DarkDeckBackLeft = Color(0xFF564A70)
val DarkDeckBackRight = Color(0xFF3F5135)
val DarkDeckBorder = Color(0xFFD8B58A)
val DarkDeckGrid = Color(0x2EFFF5C9)
val DarkDeckOnCard = Color(0xFFFFF1D6)
val DarkDeckMutedOnCard = Color(0xFFE9D2AE)
val DarkDeckStampInk = Color(0xFFF4D9A8)
val DarkDeckPaperButton = Color(0xFF3F3229)
val DarkDeckChipSelected = Color(0xFFFFD48A)
val DarkDeckChipSelectedInk = Color(0xFF3B2413)
