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

// 官网视觉（design/brand-review/round8.html 与 release/site 同一套设计系统）：
// 墨色描边、纸色底、硬偏移贴纸投影、亮红胶囊主按钮，以及黄油/牛油果/蜜桃色块。
val SiteInk = Color(0xFF291F16)
val SiteInkSoft = Color(0xFF594939)
val SiteInkMuted = Color(0xFF725F4E)
val SiteRed = Color(0xFFFF532E)
val SiteRedDeep = Color(0xFFD93D1B)
val SiteOnRed = Color(0xFFFFFFFF)
val SitePaper = Color(0xFFFFF9EB)
val SitePaperPure = Color(0xFFFFFCF5)
val SiteButter = Color(0xFFFFE4A8)
val SiteYellow = Color(0xFFFFCE47)
val SiteAvocado = Color(0xFFD5EAA9)
val SitePeach = Color(0xFFFFDFCE)
val SiteLineSoft = Color(0xFFE5D6BF)

// 深色模式下沿用官网色相，调整为夜间卡片与纸面按钮的明度。
val DarkSiteCard = Color(0xFF45372D)
val DarkSitePaper = Color(0xFF322821)
val DarkSiteButton = Color(0xFF3F3229)
val DarkSiteShadow = Color(0xFF17110D)
val DarkSiteBorder = Color(0xFFD8B58A)
val DarkSiteLineSoft = Color(0xFF6D5945)
val DarkSiteInk = Color(0xFFFFF1D6)
val DarkSiteInkMuted = Color(0xFFE3C9A4)
val DarkSiteRed = Color(0xFFFF8667)
val DarkSiteOnRed = Color(0xFF2A1209)
val DarkSiteRedDeep = Color(0xFFFFA085)
val DarkSiteButter = Color(0xFF6A4E1C)
val DarkSiteAvocado = Color(0xFF3F5232)
val DarkSitePeach = Color(0xFF6A4535)
val DarkSiteChipBg = Color(0xFF3F3229)
val DarkSiteChipSelected = Color(0xFFFFE4A8)
val DarkSiteChipSelectedInk = Color(0xFF3B2413)
