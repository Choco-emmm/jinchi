package com.campuseats.ui.theme

import androidx.compose.foundation.layout.Box
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class CampusEatsThemeTest {

    @get:Rule
    val composeRule = createComposeRule()

    private data class ThemeSnapshot(
        val colors: ColorScheme,
        val semantic: CampusEatsSemanticColors,
        val type: Typography,
    )

    private fun mountTheme(darkTheme: Boolean?): ThemeSnapshot {
        var snapshot: ThemeSnapshot? = null
        composeRule.setContent {
            val content: @Composable () -> Unit = {
                snapshot = ThemeSnapshot(MaterialTheme.colorScheme, LocalSemanticColors.current, MaterialTheme.typography)
                Box(Modifier.testTag("theme_probe"))
            }
            if (darkTheme == null) CampusEatsTheme(content = content) else CampusEatsTheme(darkTheme = darkTheme, content = content)
        }
        composeRule.onNodeWithTag("theme_probe").assertExists()
        return checkNotNull(snapshot)
    }

    @Test
    fun lightTheme_usesToastPaperAndCocoaWithReadableActionsAndDeadlines() {
        val light = mountTheme(darkTheme = false)

        assertThat(light.colors.background).isEqualTo(Color(0xFFFFF9EB))
        assertThat(light.colors.surface).isEqualTo(Color(0xFFFFFAF0))
        assertThat(light.colors.onSurface).isEqualTo(Color(0xFF301E14))
        assertThat(light.colors.tertiaryContainer).isEqualTo(Color(0xFFFFCA39))
        assertThat(light.colors.secondary).isEqualTo(Color(0xFF385731))
        assertReadableActions(light)

        // 表面比底色更亮，主卡才能从暖米白底上浮起来
        assertThat(relativeLuminance(light.colors.surface))
            .isGreaterThan(relativeLuminance(light.colors.background))
        assertThat(contrastRatio(light.colors.onSurface, light.colors.background)).isAtLeast(7.0)
    }

    @Test
    fun darkTheme_usesToastNightSurfacesWithReadableSemanticAccents() {
        val dark = mountTheme(darkTheme = true)

        assertThat(dark.colors.background).isEqualTo(Color(0xFF302721))
        assertThat(dark.colors.onSurface).isEqualTo(Color(0xFFFFF8E2))
        assertThat(dark.colors.surfaceContainerHigh).isEqualTo(Color(0xFF51433A))
        assertReadableActions(dark)

        // 暖烘焙深色：底色与主卡都足够暗，夜间不刺眼
        assertThat(relativeLuminance(dark.colors.background)).isLessThan(0.05)
        assertThat(relativeLuminance(dark.colors.surface)).isLessThan(0.08)
        // 层次仍在：主卡表面依旧比底色略亮
        assertThat(relativeLuminance(dark.colors.surface))
            .isGreaterThan(relativeLuminance(dark.colors.background))
        // 正文与强调文字在深色底上保持可读
        assertThat(contrastRatio(dark.colors.onSurface, dark.colors.surface)).isAtLeast(7.0)
        assertThat(contrastRatio(dark.colors.primary, dark.colors.background)).isAtLeast(4.5)

        // 与浅色方案不同源：深色语义强调色不能沿用浅色值
        assertThat(dark.semantic.urgent).isNotEqualTo(AccentUrgent)
        assertThat(dark.semantic.urgentContainer).isNotEqualTo(AccentUrgentContainer)
        assertThat(dark.colors.background).isNotEqualTo(WarmBackground)
    }

    @Test
    fun pageAndSectionTitlesAndButtonLabelsStandOutFromBodyCopy() {
        val type = mountTheme(darkTheme = false).type

        assertThat(type.titleLarge.fontSize).isEqualTo(22.sp)
        assertThat(type.titleLarge.fontWeight).isEqualTo(FontWeight.Bold)
        assertThat(type.titleMedium.fontSize.value).isGreaterThan(type.bodyMedium.fontSize.value)
        assertThat(type.titleSmall.fontWeight).isEqualTo(FontWeight.SemiBold)
        assertThat(type.labelLarge.fontWeight).isEqualTo(FontWeight.SemiBold)
        assertThat(type.labelLarge.letterSpacing).isEqualTo(0.sp)
    }

    @Test
    @Config(sdk = [35], qualifiers = "night")
    fun theme_followsSystemDarkModeWhenNoOverrideIsGiven() {
        val systemThemed = mountTheme(darkTheme = null)

        assertThat(relativeLuminance(systemThemed.colors.background)).isLessThan(0.05)
    }

    private fun assertReadableActions(theme: ThemeSnapshot) {
        val colors = theme.colors
        listOf(
            colors.onPrimary to colors.primary,
            colors.onSecondaryContainer to colors.secondaryContainer,
            colors.onTertiaryContainer to colors.tertiaryContainer,
            colors.onError to colors.error,
            theme.semantic.urgent to theme.semantic.urgentContainer,
            theme.semantic.amber to theme.semantic.amberContainer,
            theme.semantic.blue to theme.semantic.blueContainer,
            theme.semantic.purple to theme.semantic.purpleContainer,
        ).forEach { (text, fill) ->
            assertThat(contrastRatio(text, fill)).isAtLeast(4.5)
        }
        for (surface in listOf(colors.background, colors.surface, colors.surfaceContainer, colors.surfaceContainerHigh)) {
            for (text in listOf(colors.primary, colors.onSurfaceVariant, theme.semantic.urgent, theme.semantic.amber)) {
                assertThat(contrastRatio(text, surface)).isAtLeast(4.5)
            }
        }
    }

    private fun relativeLuminance(color: Color): Double {
        fun channel(value: Float): Double {
            val c = value.toDouble()
            return if (c <= 0.03928) c / 12.92 else Math.pow((c + 0.055) / 1.055, 2.4)
        }
        return 0.2126 * channel(color.red) + 0.7152 * channel(color.green) + 0.0722 * channel(color.blue)
    }

    private fun contrastRatio(foreground: Color, background: Color): Double {
        val a = relativeLuminance(foreground)
        val b = relativeLuminance(background)
        val lighter = maxOf(a, b)
        val darker = minOf(a, b)
        return (lighter + 0.05) / (darker + 0.05)
    }
}
