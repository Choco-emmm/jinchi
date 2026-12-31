package com.campuseats.ui.lists

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import com.campuseats.storage.MenuItem
import com.campuseats.storage.Place
import com.campuseats.storage.PlaceKind
import com.campuseats.storage.SupplyMode
import com.campuseats.storage.backup.CampusListDraftStore
import com.campuseats.storage.backup.RulePackCatalog
import com.campuseats.storage.backup.RulePackChoice
import com.campuseats.storage.backup.RulePackMerchant
import com.campuseats.testutil.UiResourceLifecycleRule
import com.campuseats.testutil.setThemedContent
import com.campuseats.testutil.waitForCondition
import com.campuseats.testutil.waitForTag
import com.campuseats.testutil.waitForText
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w360dp-h900dp")
class AddRecommendationUiTest {
    @get:Rule val tempFolder = TemporaryFolder()
    @get:Rule val compose = createComposeRule()
    @get:Rule val resources = UiResourceLifecycleRule()

    private val scopes = mutableListOf<CoroutineScope>()

    @After
    fun tearDown() {
        scopes.forEach { it.cancel() }
        scopes.clear()
    }

    private fun newScope(): CoroutineScope =
        CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate).also { scopes += it }

    private fun buildCatalog(count: Int): RulePackCatalog = RulePackCatalog(
        choices = (1..count).map { idx ->
            RulePackChoice(
                id = "m-$idx",
                merchant = RulePackMerchant(
                    name = "校园商家$idx",
                    supplyMode = if (idx % 2 == 0) SupplyMode.CAMPUS_GROUP_MEAL.code else SupplyMode.ON_SITE.code,
                    aliases = listOf("别名$idx", if (idx <= 5) "夜宵精选" else "午饭精选"),
                ),
                availablePoints = emptyList(),
            )
        },
        updatedAtEpochMillis = 1_760_000_000_000L,
    )

    private fun buildPlaces(): List<Place> = listOf(
        Place(
            id = "canteen-3",
            name = "三饭食堂",
            kind = PlaceKind.CANTEEN,
            aliases = listOf("第三饭堂"),
            createdAtEpochMillis = 1L,
            updatedAtEpochMillis = 1L,
        ),
        Place(
            id = "stall-3-1",
            name = "泰岛蛋",
            kind = PlaceKind.STALL,
            parentCanteenId = "canteen-3",
            floor = "二楼",
            aliases = listOf("打抛饭"),
            createdAtEpochMillis = 1L,
            updatedAtEpochMillis = 1L,
        ),
    )

    private fun buildMenuItems(): List<MenuItem> = listOf(
        MenuItem(
            id = "item-1",
            merchantId = "m-1",
            placeId = "stall-3-1",
            name = "招牌打抛饭",
            aliases = listOf("泰式肉碎"),
            referencePriceCents = 1500L,
            createdAtEpochMillis = 1L,
            updatedAtEpochMillis = 1L,
        ),
    )

    @Test
    fun batchPickAcrossAll4Sources_25Merchants_persistsAndReopens() {
        val draftsDir = tempFolder.newFolder("c03-drafts-25")
        val store = CampusListDraftStore(draftsDir)
        val catalog = buildCatalog(25)
        val places = buildPlaces()
        val menuItems = buildMenuItems()
        val initialDraft = newPrivateDraft("跨来源批量食单").copy(
            merchants = mapOf("m-2" to catalog.choices.first { it.id == "m-2" }.merchant),
        )
        val savedToLibrary = mutableListOf<ManualRecommendationEntry>()
        val controller = FoodListAutosaveController(
            initialDraft = initialDraft,
            scope = newScope(),
            saveFn = { store.save(it) },
            debounceMillis = 10L,
        )

        compose.setThemedContent {
            FoodListEditorScreen(
                controller = controller,
                catalog = catalog,
                places = places,
                menuItems = menuItems,
                onBack = {},
                onShareAndPublish = {},
                onSaveManualToMerchantLibrary = { savedToLibrary += it },
            )
        }

        // 打开添加推荐页
        compose.waitForTag("food_list_editor_add_recommendation").performClick()
        compose.waitForTag("add_recommendation_screen").assertIsDisplayed()

        // 已在食单中的 m-2 应明确标记
        compose.waitForText("已在食单中").assertIsDisplayed()
        compose.waitForTag("add_recommendation_confirm").assertIsNotEnabled()

        // 1. 按别名搜索商家并勾选 m-3
        compose.waitForTag("add_recommendation_search").performTextInput("别名3")
        compose.waitForTag("add_recommendation_merchant_m-3").performClick()
        compose.waitForText("本次将加入 1 项").assertIsDisplayed()

        // 2. 切到场所与档口并勾选具名档口
        compose.waitForTag("add_recommendation_tab_PLACES").performClick()
        compose.waitForTag("add_recommendation_search").performTextReplacement("打抛饭")
        compose.waitForTag("add_recommendation_place_stall-3-1").performClick()
        compose.waitForText("本次将加入 2 项").assertIsDisplayed()

        // 3. 切到现有单品并勾选单品
        compose.waitForTag("add_recommendation_tab_MENU_ITEMS").performClick()
        compose.waitForTag("add_recommendation_search").performTextReplacement("")
        compose.waitForTag("add_recommendation_menu_item_item-1").performClick()
        compose.waitForText("本次将加入 3 项").assertIsDisplayed()

        // 4. 切到手写未建档，添加一条未勾选保存到商家库的条目 + 一条勾选的条目
        compose.waitForTag("add_recommendation_tab_MANUAL").performClick()
        compose.waitForTag("add_recommendation_manual_name").performTextInput("临时夜宵摊")
        compose.waitForTag("add_recommendation_manual_add").performClick()
        compose.waitForText("本次将加入 4 项").assertIsDisplayed()

        compose.waitForTag("add_recommendation_manual_name").performTextInput("准备建档的店")
        compose.waitForTag("add_recommendation_manual_save_to_library").performClick()
        compose.waitForTag("add_recommendation_manual_add").performClick()
        compose.waitForText("本次将加入 5 项").assertIsDisplayed()

        // 确认加入并等待落盘
        compose.waitForTag("add_recommendation_confirm").performClick()
        compose.waitForCondition("draft saved after confirm") {
            controller.currentDraft.value.merchants.size == 4 &&
                controller.currentDraft.value.recommendations.size == 3 &&
                controller.saveState.value == FoodListSaveState.SAVED
        }

        // 校验本机商家库只收到显式勾选的那一条
        assertThat(savedToLibrary.map { it.name }).containsExactly("准备建档的店")

        // 重新从磁盘读取校验持久化与场所关联
        val reopened = runBlocking { store.list().single() }
        assertThat(reopened.merchants.keys).containsExactly("m-2", "m-3", "stall-3-1", "m-1")
        val stall = reopened.merchants["stall-3-1"]!!
        assertThat(stall.placeKind).isEqualTo(PlaceKind.STALL.code)
        assertThat(stall.parentCanteenId).isEqualTo("canteen-3")
        assertThat(reopened.recommendations.map { it.name })
            .containsExactly("招牌打抛饭", "临时夜宵摊", "准备建档的店")
    }

    @Test
    fun catalog50_selectAllClearCurrentAndCancelLeaveDraftUntouched() {
        val catalog = buildCatalog(50)
        val places = buildPlaces()
        val initialDraft = newPrivateDraft("取消与50家测试")
        var confirmedResult: AddRecommendationResult? = null
        var cancelled = false

        compose.setThemedContent {
            AddRecommendationScreen(
                draft = initialDraft,
                catalog = catalog,
                places = places,
                onCancel = { cancelled = true },
                onConfirm = { confirmedResult = it },
            )
        }

        // 筛选「夜宵精选」（5家）并全选当前结果
        compose.waitForTag("add_recommendation_search").performTextInput("夜宵精选")
        compose.waitForTag("add_recommendation_select_all_visible").performClick()
        compose.waitForText("本次将加入 5 项").assertIsDisplayed()

        // 切到场所选 1 家
        compose.waitForTag("add_recommendation_tab_PLACES").performClick()
        compose.waitForTag("add_recommendation_search").performTextReplacement("")
        compose.waitForTag("add_recommendation_place_canteen-3").performClick()
        compose.waitForText("本次将加入 6 项").assertIsDisplayed()

        // 回到商家筛选「别名1」（仅命中 m-1 和 m-10..m-19，不含 m-2..m-5），取消当前选择
        compose.waitForTag("add_recommendation_tab_MERCHANTS").performClick()
        compose.waitForTag("add_recommendation_search").performTextReplacement("别名1")
        compose.waitForTag("add_recommendation_clear_visible").performClick()

        // m-2..m-5（4家）+ canteen-3（1家）= 5 项保留
        compose.waitForText("本次将加入 5 项").assertIsDisplayed()

        // 点取消：不得修改草稿
        compose.waitForTag("add_recommendation_cancel").performClick()
        assertThat(cancelled).isTrue()
        assertThat(confirmedResult).isNull()
        assertThat(initialDraft.merchants).isEmpty()
    }
}
