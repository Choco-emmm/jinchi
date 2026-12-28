package com.campuseats.ui.merchant

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import com.campuseats.storage.MerchantFilter
import com.campuseats.storage.MerchantStance
import com.campuseats.testutil.TestFixtures
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w320dp-h640dp")
class MerchantListVisualRefactorUiTest {
    @get:Rule val rule = createComposeRule()

    private val longName = "岚" + "云上小筑".repeat(12)
    private var action = ""

    private fun mount(scale: Float = 1f, dark: Boolean = false) {
        val first = TestFixtures.merchantProfile("a", longName, stance = MerchantStance.FAVORITE)
        val channel = first.channels.single()
        val second = TestFixtures.merchantProfile("b", "北苑", channels = emptyList())
        val merchants = listOf(
            first.copy(
                merchant = first.merchant.copy(menuText = "番茄面\n炒饭", notes = "额外备注"),
                channels = listOf(channel, channel.copy(id = "other", label = "备用渠道", isPreferred = false)),
            ),
            second.copy(merchant = second.merchant.copy(canteen = "二食堂", floor = "三楼")),
        ) + (3..8).map { TestFixtures.merchantProfile("$it", "小店$it") }
        rule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, scale)) {
                MaterialTheme(colorScheme = if (dark) darkColorScheme() else lightColorScheme()) {
                    MerchantListScreen(
                        merchants = merchants,
                        groups = emptyList(),
                        filter = MerchantFilter(),
                        onFilterChange = { action = it.stance?.name.orEmpty() },
                        onCreateMerchant = {},
                        onOpenDetail = { action = "detail:$it" },
                        onLaunchPreferred = { action = "launch:${it.merchant.id}" },
                        onEditMerchant = { action = "edit:$it" },
                        onCreateGroup = {},
                        onDeleteGroup = {},
                        onBatchDeleteMerchants = { action = it.joinToString() },
                        shareSelected = { ids, close ->
                            TextButton(onClick = close) { Text("分享 ${ids.joinToString()}") }
                        },
                        showTopBar = false,
                    )
                }
            }
        }
    }

    @Test
    fun fourFullRowsAndCompactFields() {
        mount()
        val viewport = rule.onNodeWithTag("merchant_list").getUnclippedBoundsInRoot()
        for (id in listOf("a", "b", "3", "4")) {
            val row = rule.onNodeWithTag("merchant_card_$id").assertIsDisplayed().getUnclippedBoundsInRoot()
            assertThat(row.top.value).isAtLeast(viewport.top.value)
            assertThat(row.bottom.value).isAtMost(viewport.bottom.value)
        }
        rule.onNodeWithText("番茄面").assertIsDisplayed()
        rule.onNodeWithText("炒饭", substring = true).assertDoesNotExist()
        rule.onNodeWithText("额外备注").assertDoesNotExist()
        rule.onNodeWithText("首选渠道", substring = true).assertDoesNotExist()
        rule.onNodeWithText("备用渠道", substring = true).assertDoesNotExist()
        rule.onNodeWithText("二食堂 三楼").assertIsDisplayed()
        rule.onNodeWithText("补资料", substring = true).assertDoesNotExist()
        rule.onNodeWithTag("merchant_card_b").performClick()
        assertThat(action).isEqualTo("detail:b")
        rule.onNodeWithContentDescription("为北苑添加入口").performClick()
        assertThat(action).isEqualTo("edit:b")
        rule.onNodeWithTag("merchant_favorite_only_toggle").performScrollTo().performClick()
        assertThat(action).isEqualTo(MerchantStance.FAVORITE.name)
    }

    @Test
    fun narrowLight() = verifyLargeFont(dark = false)

    @Test
    fun narrowDark() = verifyLargeFont(dark = true)

    private fun verifyLargeFont(dark: Boolean) {
        mount(scale = 1.4f, dark = dark)
        rule.onNodeWithText(longName).assertIsDisplayed()
        rule.onNodeWithText("岚", useUnmergedTree = true).assertIsDisplayed()
        rule.onNodeWithContentDescription("直达$longName").assertIsDisplayed().performClick()
        assertThat(action).isEqualTo("launch:a")
        rule.onNodeWithContentDescription("多选").assertIsDisplayed().performClick()
        rule.onNodeWithTag("merchant_card_a").performClick()
        rule.onNodeWithTag("merchant_card_b").performClick()
        rule.onNodeWithTag("merchant_selection_delete").assertDoesNotExist()
        rule.onNodeWithText("分享").assertIsDisplayed().performClick()
        rule.onNodeWithText("分享 a, b").performClick()
        rule.onNodeWithTag("merchant_batch_actions_menu").performClick()
        rule.onNodeWithTag("merchant_selection_delete").performClick()
        rule.onNodeWithTag("merchant_batch_delete_confirm").performClick()
        assertThat(action).isEqualTo("a, b")
    }
}
