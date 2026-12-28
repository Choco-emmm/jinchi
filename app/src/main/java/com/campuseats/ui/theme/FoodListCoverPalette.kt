package com.campuseats.ui.theme

import androidx.compose.ui.graphics.Color

data class FoodListCoverPalette(
    val background: Color,
    val content: Color,
    val badgeBackground: Color,
    val badgeContent: Color,
    val stripeAccent: Color,
    val sparkle: Color,
    val border: Color,
) {
    companion object {
        fun menuChalkboard(darkTheme: Boolean) = FoodListCoverPalette(
            background = if (darkTheme) Color(0xFF1A4E3E) else Color(0xFF174638),
            content = Color(0xFFFFF4C8),
            badgeBackground = Color(0xFFFFF4C8),
            badgeContent = Color(0xFF174638),
            stripeAccent = Color(0x33FFF3C1),
            sparkle = Color(0xFFFFE063),
            border = if (darkTheme) Color(0x55FFF4C8) else Color(0x28102F25),
        )

        fun retroPoster(darkTheme: Boolean) = FoodListCoverPalette(
            background = if (darkTheme) Color(0xFFF07046) else Color(0xFFFF784C),
            content = Color(0xFF28130A),
            badgeBackground = Color(0xFFFFF6EE),
            badgeContent = Color(0xFF3A1C10),
            stripeAccent = Color(0x2E7A260D),
            sparkle = Color(0xFFFFF4D6),
            border = if (darkTheme) Color(0x44FFFFFF) else Color(0x24612710),
        )

        fun wrappingPaper(darkTheme: Boolean) = FoodListCoverPalette(
            background = if (darkTheme) Color(0xFFB9A6E8) else Color(0xFFC4B3EE),
            content = Color(0xFF241638),
            badgeBackground = Color(0xFFF9F6FF),
            badgeContent = Color(0xFF2C1D42),
            stripeAccent = Color(0x2B5B4099),
            sparkle = Color(0xFFFFF8E8),
            border = if (darkTheme) Color(0x44FFFFFF) else Color(0x24473270),
        )

        fun jubao(darkTheme: Boolean) = FoodListCoverPalette(
            background = if (darkTheme) Color(0xFFB0CA68) else Color(0xFFBCD477),
            content = Color(0xFF202C12),
            badgeBackground = Color(0xFFF9FDEE),
            badgeContent = Color(0xFF2A3818),
            stripeAccent = Color(0x2E4B6320),
            sparkle = Color(0xFFFFFBE0),
            border = if (darkTheme) Color(0x44FFFFFF) else Color(0x243B4F1C),
        )

        fun stickerCollage(darkTheme: Boolean) = FoodListCoverPalette(
            background = if (darkTheme) Color(0xFFF2BF35) else Color(0xFFFFCE3D),
            content = Color(0xFF2E1E12),
            badgeBackground = Color(0xFFFFF9E7),
            badgeContent = Color(0xFF38261B),
            stripeAccent = Color(0x2B9C3A26),
            sparkle = Color(0xFFFFF8D8),
            border = if (darkTheme) Color(0x44FFFFFF) else Color(0x2461350D),
        )
    }
}
