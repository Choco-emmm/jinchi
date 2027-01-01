package com.campuseats.ui.meal

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import com.campuseats.storage.MealRecord
import com.campuseats.storage.MealRecordDraft
import com.campuseats.storage.MealSentiment
import com.campuseats.storage.MenuItem
import com.campuseats.storage.Merchant
import com.campuseats.storage.MerchantProfile
import com.campuseats.storage.MerchantStance
import com.campuseats.storage.SupplyMode
import com.google.common.truth.Truth.assertThat
import java.time.ZoneId
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** #561 多单品明细 + #564 单品短评与整餐评价分离的 UI 测试。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class MealLineDetailsUiTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val zone = ZoneId.of("Asia/Shanghai")
    private val now = 1_760_000_000_000L

    private fun profile(): MerchantProfile = MerchantProfile(
        merchant = Merchant(
            id = "m-1",
            name = "泰岛蛋",
            aliases = emptyList(),
            supplyMode = SupplyMode.ON_SITE,
            stance = MerchantStance.TO_EXPLORE,
            noteUrl = null,
            isArchived = false,
            deletedAtEpochMillis = null,
            createdAtEpochMillis = now,
            updatedAtEpochMillis = now,
        ),
        channels = emptyList(),
        groups = emptyList(),
    )

    private fun mount(
        onSave: (MealRecordDraft) -> Unit,
        existing: MealRecord? = null,
        prefill: MealRecordDraft? = null,
        menuItems: List<MenuItem> = listOf(
            MenuItem(
                id = "item-1",
                merchantId = "m-1",
                placeId = null,
                name = "泰式打抛饭",
                aliases = listOf("罗勒饭"),
                referencePriceCents = 1200L,
                createdAtEpochMillis = now,
                updatedAtEpochMillis = now,
            ),
        ),
        sources: MealSources = MealSources(),
        onCreateMenuItem: (suspend (String, String) -> MenuItem?)? = null,
    ) {
        composeRule.setContent {
            MealRecordEditorScreen(
                merchant = profile(),
                existing = existing,
                prefill = prefill,
                nowEpochMillis = now,
                zoneId = zone,
                menuItems = menuItems,
                loadSources = { sources },
                merchantNames = mapOf("m-1" to "泰岛蛋"),
                onCreateMenuItem = onCreateMenuItem,
                onBack = {},
                onSave = onSave,
            )
        }
    }

    @Test
    fun mixedPickerKeepsInventoryBatchSeparateAndPreservesEnteredTotal() {
        val item = com.campuseats.storage.PantryItem(
            "batch-01", null, "原味贝果", 2, "个", com.campuseats.storage.PantryStorageType.FREEZER,
            null, null, referencePriceCents = 800, sourceOrderId = null, note = null,
            depletedAtEpochMillis = null, createdAtEpochMillis = now, updatedAtEpochMillis = now,
        )
        var saved: MealRecordDraft? = null
        mount(onSave = { saved = it }, sources = MealSources(stock = listOf(item)))
        composeRule.onNodeWithTag("meal_price_input").performScrollTo().performTextReplacement("11.50")
        composeRule.onNodeWithTag("meal_add_products").performScrollTo().performClick()
        composeRule.onNodeWithTag("meal_source_search").performTextInput("罗勒饭")
        composeRule.onNodeWithText("泰式打抛饭").performClick()
        composeRule.onNodeWithTag("meal_source_囤货").performScrollTo().performClick()
        composeRule.onNodeWithText("原味贝果").performClick()
        composeRule.onNodeWithTag("meal_source_add").performClick()
        composeRule.onNodeWithTag("save_meal_button").performClick()
        assertThat(saved!!.paidPriceCents).isEqualTo(1150L)
        assertThat(saved!!.items.map { it.pantryBatchId }).containsExactly(null, "batch-01").inOrder()
        assertThat(saved!!.items.last().merchantId).isNull()
        assertThat(saved!!.items.last().consumeId).isNull()
    }

    @Test
    fun pickedProductsSurviveSwitchAndCancelDoesNotChangeMeal() {
        var saved: MealRecordDraft? = null
        mount(onSave = { saved = it }, menuItems = listOf(
            MenuItem("a", "m-1", name = "米饭", createdAtEpochMillis = now, updatedAtEpochMillis = now),
            MenuItem("b", "m-2", name = "果茶", createdAtEpochMillis = now, updatedAtEpochMillis = now),
        ))
        fun tap(tag: String) = composeRule.onNodeWithTag(tag).performScrollTo().performClick()
        tap("meal_add_products")
        composeRule.onNodeWithText("米饭").performClick()
        composeRule.onNodeWithTag("meal_source_全部").performClick()
        composeRule.onNodeWithText("果茶").performClick()
        composeRule.onNodeWithTag("meal_source_add").performClick()
        tap("meal_add_stock")
        composeRule.onNodeWithText("取消").performClick()
        composeRule.onNodeWithTag("save_meal_button").performClick()
        assertThat(saved!!.items.map { it.menuItemId }).containsExactly("a", "b")
        assertThat(saved!!.items.map { it.merchantId }).containsExactly("m-1", "m-2")
        assertThat(saved!!.paidPriceCents).isNull()
    }

    @Test
    fun menuPriceOnlyFillsReferenceWhenTheBatchHasNoPrice() {
        val line = com.campuseats.storage.MealLine(name = "贝果", consumeId = "c1")
        assertThat(mealLineSummary(line, 1150L)).isEqualTo("商品参考价 ¥11.50")
        assertThat(mealLineSummary(line.copy(consumeValueCents = 0L), 1150L)).isEqualTo("库存价 ¥0.00")
        assertThat(mealLineSummary(line.copy(variantName = "大份"), 1150L)).doesNotContain("¥11.50")
    }

    @Test
    fun inventorySubtotalTracksRemovalWithoutOverwritingAdditionalPayment() {
        var saved: MealRecordDraft? = null
        val stock = com.campuseats.storage.MealLine(
            name = "罗勒饭", merchantId = "m-1", menuItemId = "item-1",
            consumeId = "c1", consumeValueCents = 1150L,
        )
        mount(
            onSave = { saved = it },
            prefill = MealRecordDraft(merchantId = "m-1", items = listOf(
                stock, stock.copy(name = "汤", menuItemId = null, consumeId = "c2", consumeValueCents = null),
            )),
        )
        composeRule.onNodeWithText("已关联 · 泰式打抛饭").assertExists()
        composeRule.onNodeWithText("囤货已知小计 ¥11.50").assertExists()
        composeRule.onNodeWithTag("meal_price_input").performScrollTo().performTextReplacement("3.50")
        composeRule.onNodeWithTag("meal_item_chip_delete_1").performScrollTo().performClick()
        composeRule.onNodeWithText("囤货 ¥11.50").assertExists()
        composeRule.onNodeWithTag("save_meal_button").performClick()
        assertThat(requireNotNull(saved).paidPriceCents).isEqualTo(350L)
        assertThat(requireNotNull(saved).items.single().consumeValueCents).isEqualTo(1150L)
    }

    @Test
    fun lineRowAutoLinksMatchingMenuItem_andOffersDirectLinkForUnmatchedLine() {
        var saved: MealRecordDraft? = null
        mount({ saved = it })
        composeRule.onNodeWithTag("meal_items_input").performScrollTo().performTextInput("罗勒饭,")
        composeRule.onNodeWithTag("meal_items_input").performTextInput("冬阴功汤,")

        // 别名「罗勒饭」自动勾选关联到已有商品；未匹配的行在记一餐行内直接提供「关联商品 ›」入口。
        composeRule.onNodeWithTag("meal_line_link_0").performScrollTo().assertExists()
        composeRule.onNodeWithText("已关联 · 泰式打抛饭").assertExists()
        composeRule.onNodeWithTag("meal_line_link_1").performScrollTo().performClick()
        composeRule.onNodeWithTag("meal_line_link_search").assertExists()
        composeRule.onNodeWithTag("meal_line_link_cancel").performClick()
        composeRule.onNodeWithTag("save_meal_button").performClick()

        val items = requireNotNull(saved).items
        assertThat(items[0].menuItemId).isEqualTo("item-1")
        assertThat(items[1].menuItemId).isNull()
    }

    @Test
    fun lineRowAllowsTypingNewMenuItemNameToCreateAndLink() {
        var saved: MealRecordDraft? = null
        var createdName: String? = null
        mount(
            onSave = { saved = it },
            menuItems = emptyList(),
            onCreateMenuItem = { merchantId, name ->
                createdName = "$merchantId:$name"
                MenuItem(
                    id = "new-1",
                    merchantId = merchantId,
                    placeId = null,
                    name = name,
                    aliases = emptyList(),
                    referencePriceCents = null,
                    createdAtEpochMillis = now,
                    updatedAtEpochMillis = now,
                )
            },
        )
        composeRule.onNodeWithTag("meal_items_input").performScrollTo().performTextInput("可颂,")
        composeRule.onNodeWithTag("meal_line_link_0").performScrollTo().performClick()
        composeRule.onNodeWithTag("meal_line_link_search").performTextInput("可颂")
        composeRule.onNodeWithTag("meal_line_create_menu_item").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("meal_line_link_option_0").assertExists()
        composeRule.onNodeWithTag("meal_line_link_save").performClick()
        composeRule.onNodeWithTag("save_meal_button").performClick()

        assertThat(createdName).isEqualTo("m-1:可颂")
        assertThat(requireNotNull(saved).items.single().menuItemId).isEqualTo("new-1")
        assertThat(requireNotNull(saved).items.single().merchantId).isEqualTo("m-1")
    }

    @Test
    fun unrelatedMenuItemsStayHiddenUntilExplicitMatchingSearch() {
        var saved: MealRecordDraft? = null
        mount({ saved = it })
        composeRule.onNodeWithTag("meal_items_input").performScrollTo().performTextInput("青椒肉丝,")
        composeRule.onNodeWithTag("meal_line_edit_0").performScrollTo().performClick()
        composeRule.onNodeWithText("单品详情").assertExists()
        composeRule.onNodeWithTag("meal_line_menu_search").assertDoesNotExist()
        composeRule.onNodeWithTag("meal_line_menu_item_0").assertDoesNotExist()

        composeRule.onNodeWithTag("meal_line_menu_toggle").performScrollTo().performClick()
        composeRule.onNodeWithTag("meal_line_menu_item_0").assertDoesNotExist()
        val search = composeRule.onNodeWithTag("meal_line_menu_search")
        search.performScrollTo().performTextReplacement("  ")
        composeRule.onNodeWithTag("meal_line_menu_item_0").assertDoesNotExist()
        search.performTextReplacement("罗勒饭")
        composeRule.onNodeWithTag("meal_line_menu_item_0").performScrollTo().performClick()
        composeRule.onNodeWithTag("meal_line_menu_search").assertDoesNotExist()
        composeRule.onNodeWithTag("meal_line_unlink_menu_item").performScrollTo().performClick()
        composeRule.onNodeWithTag("meal_line_dialog_save").performClick()
        composeRule.onNodeWithTag("save_meal_button").performClick()
        val line = requireNotNull(saved).items.single()
        assertThat(line.menuItemId).isNull()
        assertThat(line.name).isEqualTo("泰式打抛饭")
    }

    @Test
    fun lineDialog_recordsLinkedItemPriceReviewSeparatelyFromWholeMealReview() {
        var saved: MealRecordDraft? = null
        mount({ saved = it })

        composeRule.onNodeWithTag("meal_items_input").performScrollTo().performTextInput("泰式打抛饭,")
        composeRule.onNodeWithTag("meal_items_input").performTextInput("冬阴功汤,")
        composeRule.onNodeWithTag("meal_line_edit_0").performScrollTo().performClick()

        composeRule.onNodeWithTag("meal_line_menu_toggle").performScrollTo().performClick()
        composeRule.onNodeWithTag("meal_line_menu_item_0").performScrollTo().performClick()
        composeRule.onNodeWithTag("meal_line_variant_input").performScrollTo().performTextInput("加辣")
        composeRule.onNodeWithTag("meal_line_quantity_input").performScrollTo().performTextReplacement("1")
        composeRule.onNodeWithTag("meal_line_price_input").performScrollTo().performTextInput("12")
        composeRule.onNodeWithTag("meal_line_sentiment_GOOD").performScrollTo().performClick()
        composeRule.onNodeWithTag("meal_line_review_input").performScrollTo().performTextInput("打抛叶很香")
        composeRule.onNodeWithTag("meal_line_dialog_save").performClick()

        // 第二条只选表情、不写文字，且不填单品实付。
        composeRule.onNodeWithTag("meal_line_edit_1").performScrollTo().performClick()
        composeRule.onNodeWithTag("meal_line_sentiment_BAD").performScrollTo().performClick()
        composeRule.onNodeWithTag("meal_line_dialog_save").performClick()

        composeRule.onNodeWithTag("meal_price_input").performScrollTo().performTextInput("30")
        composeRule.onNodeWithTag("meal_sentiment_NEUTRAL").performScrollTo().performClick()
        composeRule.onNodeWithTag("meal_review_input").performScrollTo().performTextInput("整餐一般")
        composeRule.onNodeWithTag("save_meal_button").performClick()

        val draft = requireNotNull(saved)
        assertThat(draft.items).hasSize(2)
        assertThat(draft.items[0].menuItemId).isEqualTo("item-1")
        assertThat(draft.items[0].variantName).isEqualTo("加辣")
        assertThat(draft.items[0].paidPriceCents).isEqualTo(1200L)
        assertThat(draft.items[0].sentiment).isEqualTo(MealSentiment.GOOD)
        assertThat(draft.items[0].reviewNote).isEqualTo("打抛叶很香")
        assertThat(draft.items[1].name).isEqualTo("冬阴功汤")
        assertThat(draft.items[1].menuItemId).isNull()
        assertThat(draft.items[1].paidPriceCents).isNull()
        assertThat(draft.items[1].sentiment).isEqualTo(MealSentiment.BAD)
        assertThat(draft.items[1].reviewNote).isNull()
        // 整餐体感与整餐短评保持整餐语义，不写入单品明细。
        assertThat(draft.sentiment).isEqualTo(MealSentiment.NEUTRAL)
        assertThat(draft.reviewNote).isEqualTo("整餐一般")
        assertThat(draft.paidPriceCents).isEqualTo(3000L)
    }

    @Test
    fun lineDialog_allowsSkippingItemReviewAndOnlyWritingText() {
        var saved: MealRecordDraft? = null
        mount({ saved = it })

        composeRule.onNodeWithTag("meal_items_input").performScrollTo().performTextInput("白米饭,")
        composeRule.onNodeWithTag("meal_line_edit_0").performScrollTo().performClick()
        composeRule.onNodeWithTag("meal_line_review_input").performScrollTo().performTextInput("米粒偏硬")
        composeRule.onNodeWithTag("meal_line_dialog_save").performClick()
        composeRule.onNodeWithTag("save_meal_button").performClick()

        val line = requireNotNull(saved).items.single()
        assertThat(line.name).isEqualTo("白米饭")
        assertThat(line.sentiment).isNull()
        assertThat(line.reviewNote).isEqualTo("米粒偏硬")
        assertThat(line.paidPriceCents).isNull()
    }

    @Test
    fun legacyRecord_withoutItems_doesNotInventLineReviewsOrPrices() {
        var saved: MealRecordDraft? = null
        val existing = MealRecord(
            id = "legacy-1",
            merchantId = "m-1",
            channelEntryId = null,
            eatenAtEpochMillis = now - 3_600_000L,
            mealSlot = null,
            itemNames = listOf("泰式打抛饭"),
            paidPriceCents = 1800,
            couponNote = null,
            sentiment = MealSentiment.GOOD,
            reviewNote = "整餐评价",
            photoPaths = emptyList(),
            createdAtEpochMillis = now - 3_600_000L,
            updatedAtEpochMillis = now - 3_600_000L,
        )
        mount({ saved = it }, existing = existing)

        composeRule.onNodeWithTag("meal_line_card_0").performScrollTo()
        composeRule.onNodeWithTag("save_meal_button").performClick()

        val draft = requireNotNull(saved)
        val line = draft.items.single()
        assertThat(line.name).isEqualTo("泰式打抛饭")
        assertThat(line.menuItemId).isNull()
        assertThat(line.paidPriceCents).isNull()
        assertThat(line.sentiment).isNull()
        assertThat(line.reviewNote).isNull()
        assertThat(draft.sentiment).isEqualTo(MealSentiment.GOOD)
        assertThat(draft.reviewNote).isEqualTo("整餐评价")
    }

    @Test
    fun editingMixedMealDoesNotInheritEntryShop() {
        var saved: MealRecordDraft? = null
        val existing = MealRecord(
            id = "legacy-1",
            merchantId = null,
            items = listOf(
                com.campuseats.storage.MealLine("饭", merchantId = "m-1"),
                com.campuseats.storage.MealLine("茶", merchantId = "m-2"),
            ),
            channelEntryId = null,
            eatenAtEpochMillis = now - 3_600_000L,
            mealSlot = null,
            itemNames = listOf("泰式打抛饭"),
            paidPriceCents = 1800,
            couponNote = null,
            sentiment = MealSentiment.GOOD,
            reviewNote = "整餐评价",
            photoPaths = emptyList(),
            createdAtEpochMillis = now - 3_600_000L,
            updatedAtEpochMillis = now - 3_600_000L,
        )
        mount({ saved = it }, existing = existing)

        composeRule.onNodeWithTag("save_meal_button").performClick()
        assertThat(requireNotNull(saved).merchantId).isNull()
        assertThat(requireNotNull(saved).items.map { it.merchantId }).containsExactly("m-1", "m-2")
    }
}
