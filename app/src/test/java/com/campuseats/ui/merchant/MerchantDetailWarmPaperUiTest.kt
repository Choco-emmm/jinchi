package com.campuseats.ui.merchant

import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.campuseats.storage.ChannelEntry
import com.campuseats.storage.ChannelPlatform
import com.campuseats.storage.GroupBuyActivity
import com.campuseats.storage.GroupBuyDisposition
import com.campuseats.storage.MerchantStance
import com.campuseats.storage.MenuItem
import com.campuseats.storage.MenuItemEntry
import com.campuseats.storage.SupplyMode
import com.campuseats.testutil.TestFixtures
import com.campuseats.testutil.setThemedContent
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Instant
import java.time.ZoneId

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class MerchantDetailWarmPaperUiTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun heroSummary_fallsBackIntroThenPlaceThenChannel_andOmitsWhenAllEmpty() {
        val base = TestFixtures.merchantProfile(
            id = "m-empty",
            name = "空白小店",
            stance = MerchantStance.TO_EXPLORE,
            supplyMode = SupplyMode.DELIVERY,
            channels = emptyList(),
        )
        composeRule.setThemedContent {
            MerchantDetailScreen(
                profile = base,
                onBack = {},
                onEdit = {},
                onUpdateStance = {},
                onToggleArchive = {},
                onSoftDelete = {},
                onLaunchChannel = {},
                onLaunchNoteUrl = {},
            )
        }
        composeRule.onNodeWithTag("merchant_hero_summary").assertDoesNotExist()
        composeRule.onNodeWithTag("merchant_hero_launch_channel").assertDoesNotExist()
        composeRule.onNodeWithTag("merchant_detail_log_meal").assertIsDisplayed()
    }

    @Test
    fun emptyMenu_defaultsToChannelsTab_andKeepsMenuSlotAccessible() {
        val base = TestFixtures.merchantProfile(
            id = "m-no-menu",
            name = "四川凉拌菜",
            stance = MerchantStance.TO_EXPLORE,
            supplyMode = SupplyMode.ON_SITE,
        )
        val profile = base.copy(
            channels = listOf(
                ChannelEntry(
                    id = "c-1",
                    merchantId = "m-no-menu",
                    platform = ChannelPlatform.MEITUAN,
                    label = "美团",
                    rawTarget = "四川凉拌菜",
                    isPreferred = true,
                    createdAtEpochMillis = 0L,
                ),
            ),
        )
        var logMealClicks = 0
        composeRule.setThemedContent {
            MerchantDetailScreen(
                profile = profile,
                onBack = {},
                onEdit = {},
                onUpdateStance = {},
                onToggleArchive = {},
                onSoftDelete = {},
                onLaunchChannel = {},
                onLaunchNoteUrl = {},
                hasMenuItems = false,
                onLogMeal = { logMealClicks += 1 },
                menuSlot = { Text("补充菜单按钮") },
            )
        }

        // 无菜单时默认落在渠道与位置 tab
        composeRule.onNodeWithTag("merchant_hero_summary").assertTextEquals("美团")
        composeRule.onNodeWithTag("detail_launch_channel_0").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("merchant_detail_tab_menu").performScrollTo().performClick()
        composeRule.onNodeWithText("补充菜单按钮").performScrollTo().assertIsDisplayed()

        composeRule.onNodeWithTag("merchant_detail_log_meal").performClick()
        assertThat(logMealClicks).isEqualTo(1)
    }

    @Test
    fun notesTab_mergesLegacyReview_opensReasonCopySheet_andTogglesAiNotes() {
        val base = TestFixtures.merchantProfile(
            id = "m-notes",
            name = "米里食堂",
            stance = MerchantStance.FAVORITE,
            supplyMode = SupplyMode.CAMPUS_GROUP_MEAL,
        )
        val profile = base.copy(
            merchant = base.merchant.copy(
                notes = "鸡腿酱汁分装",
                personalReview = "分量很足",
                menuText = "脆皮鸡腿饭 ¥15",
            ),
        )
        var aiEnabled = true
        var reasonPassed: String? = null
        composeRule.setThemedContent {
            MerchantDetailScreen(
                profile = profile,
                onBack = {},
                onEdit = {},
                onUpdateStance = {},
                onToggleArchive = {},
                onSoftDelete = {},
                onLaunchChannel = {},
                onLaunchNoteUrl = {},
                aiNotes = aiEnabled,
                onAiNotes = { aiEnabled = it },
                useAsListReasonSheet = { reason, dismiss ->
                    LaunchedEffect(reason) {
                        reasonPassed = reason
                        dismiss()
                    }
                },
            )
        }

        // 团餐商家第三 tab 文案为「备注与规律」
        composeRule.onNodeWithTag("merchant_detail_tab_notes")
            .performScrollTo()
            .assertTextEquals("备注与规律")
            .performClick()

        composeRule.onNodeWithTag("merchant_legacy_review_hint").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("merchant_notes_use_as_reason").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertThat(reasonPassed).contains("鸡腿酱汁分装")
        assertThat(reasonPassed).contains("分量很足")

        composeRule.onNodeWithText("可用于 AI 推荐 ›").performScrollTo().performClick()
        assertThat(aiEnabled).isFalse()
    }

    @Test
    fun activityStrips_renderMintCutoffSummary() {
        val zone = ZoneId.of("Asia/Shanghai")
        val now = Instant.parse("2026-12-29T02:20:00Z").toEpochMilli()
        val cutoff = Instant.parse("2026-12-29T00:10:00Z").toEpochMilli()
        val activity = GroupBuyActivity(
            id = "a-1",
            merchantId = "m-1",
            channelEntryId = null,
            openAtEpochMillis = null,
            cutoffAtEpochMillis = cutoff,
            cutoffIsEstimated = true,
            pickupAtEpochMillis = now,
            summary = "脆皮鸡腿饭",
            isClosed = true,
            disposition = GroupBuyDisposition.PENDING,
            manuallyEdited = false,
            createdAtEpochMillis = now,
            updatedAtEpochMillis = now,
        )
        composeRule.setThemedContent {
            MerchantActivityStrips(
                merchantId = "m-1",
                activities = listOf(activity),
                ordersByActivity = emptyMap(),
                nowEpochMillis = now,
                zoneId = zone,
                onOpenActivity = {},
            )
        }
        composeRule.onNodeWithTag("merchant_activity_strip_0").assertIsDisplayed()
        composeRule.onNodeWithText("按规律截单\n08:10").assertIsDisplayed()
    }

    @Test
    fun menuItemDetail_quickLogMealButtonInvokesCallback() {
        val entry = MenuItemEntry(
            item = MenuItem(
                id = "item-1",
                merchantId = "m-1",
                placeId = null,
                name = "脆皮鸡腿饭",
                aliases = emptyList(),
                referencePriceCents = 1500,
                createdAtEpochMillis = 0L,
                updatedAtEpochMillis = 0L,
            ),
            variants = emptyList(),
        )
        var clicks = 0
        composeRule.setThemedContent {
            MenuItemDetailScreen(
                entry = entry,
                history = emptyList(),
                merchantName = "米里食堂",
                placeName = null,
                zoneId = ZoneId.of("Asia/Shanghai"),
                onBack = {},
                onLogMeal = { clicks += 1 },
            )
        }
        composeRule.onNodeWithTag("menu_item_detail_log_meal").assertIsDisplayed().performClick()
        assertThat(clicks).isEqualTo(1)
    }
}
