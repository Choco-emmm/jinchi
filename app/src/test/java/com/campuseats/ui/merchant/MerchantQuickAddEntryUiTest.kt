package com.campuseats.ui.merchant

import android.content.Context
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.Density
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.campuseats.core.AppContainer
import com.campuseats.storage.MerchantDraft
import com.campuseats.storage.MerchantFilter
import com.campuseats.storage.SupplyMode
import com.campuseats.storage.UserPreferencesRepository
import com.campuseats.storage.db.CampusEatsDatabase
import com.campuseats.testutil.FakeClock
import com.campuseats.testutil.FakeExternalLaunchPort
import com.campuseats.testutil.TestFixtures
import com.campuseats.testutil.UiResourceLifecycleRule
import com.campuseats.testutil.uiTestRuleChain
import com.campuseats.testutil.waitForCondition
import com.campuseats.testutil.waitForNode
import com.campuseats.testutil.waitForTag
import com.campuseats.ui.CampusEatsApp
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 整壳回归：商家页首屏在已有商家列表时「新增商家」入口仍可见可用；
 * 囤货入库面板内快建成功后新商家自动选中，可直接保存入库。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class MerchantQuickAddEntryUiTest {

    private val composeRule = createComposeRule()
    private val resourceRule = UiResourceLifecycleRule()
    private val tempFolder = TemporaryFolder()

    @get:Rule
    val ruleChain = uiTestRuleChain(resourceRule, composeRule, tempFolder)

    private lateinit var database: CampusEatsDatabase
    private lateinit var clock: FakeClock
    private lateinit var prefsScope: CoroutineScope
    private lateinit var container: AppContainer
    private lateinit var existingMerchantId: String

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        database = Room.inMemoryDatabaseBuilder(context, CampusEatsDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        clock = FakeClock(1_760_000_000_000L)
        prefsScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val dataStore = TestFixtures.newTestDataStore(tempFolder.newFolder("quick_entry_prefs"), prefsScope)
        container = AppContainer(
            clock = clock,
            database = database,
            preferencesRepository = UserPreferencesRepository(dataStore),
            externalLaunchPort = FakeExternalLaunchPort(),
        )
        resourceRule.database = database
        resourceRule.prefsScope = prefsScope

        runBlocking {
            container.preferencesRepository.completeMealPlanningOnboarding()
            existingMerchantId = container.merchantRepository.createMerchant(
                MerchantDraft(
                    name = "面包房",
                    supplyMode = SupplyMode.ONLINE_BAKERY,
                    channels = emptyList(),
                ),
            ).merchant.id
        }
    }

    private fun newMerchantIdByName(name: String): String = runBlocking {
        container.merchantRepository
            .observeMerchants(MerchantFilter(includeArchived = true))
            .first()
            .first { it.merchant.name == name }
            .merchant.id
    }

    @Test
    fun merchantTab_entryStaysVisible_withExistingMerchants_opensNewMerchantEditor() {
        composeRule.setContent { CampusEatsApp(container = container) }
        composeRule.waitForTag("tab_TODAY")

        composeRule.onNodeWithTag("tab_MERCHANTS").performClick()
        composeRule.waitForTag("merchant_card_$existingMerchantId").assertIsDisplayed()

        // 已有商家列表时「新增商家」入口仍可见可用：点击后打开同一建档表单。
        val createEntryTag = if (
            composeRule.onAllNodesWithTag("merchant_create_inline_action").fetchSemanticsNodes().isNotEmpty()
        ) "merchant_create_inline_action" else "fab_create_merchant"
        composeRule.onNodeWithTag(createEntryTag).assertIsDisplayed()
        composeRule.onNodeWithTag(createEntryTag).performClick()
        composeRule.waitForTag("merchant_name_input").assertIsDisplayed()
        composeRule.onNodeWithTag("merchant_name_input").performTextInput("新开店")
    }

    @Test
    fun merchantTab_largeTextMovesCreateActionOutOfTheFloatingLayer() {
        composeRule.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, 1.4f)) {
                CampusEatsApp(container = container)
            }
        }

        composeRule.waitForTag("tab_TODAY")
        composeRule.onNodeWithTag("tab_MERCHANTS").performClick()
        composeRule.waitForTag("merchant_card_$existingMerchantId").assertIsDisplayed()
        composeRule.waitForTag("merchant_create_inline_action").assertIsDisplayed().performClick()
        composeRule.waitForTag("merchant_name_input").assertIsDisplayed()
    }

    @Test
    fun pantryPanel_quickCreate_success_selectsNewMerchant_andSavesBoundItem() {
        composeRule.setContent { CampusEatsApp(container = container) }
        composeRule.waitForTag("tab_TODAY")

        composeRule.waitForTag("tab_PANTRY").performClick()
        composeRule.waitForTag("pantry_add_button").performScrollTo().performClick()
        composeRule.waitForIdle()

        composeRule.waitForTag("pantry_name_input").performTextInput("囤货贝果")

        composeRule.waitForTag("pantry_merchant_open").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.waitForTag("pantry_merchant_quick_create").performClick()
        composeRule.waitForTag("pantry_merchant_new_name").performTextInput("快建品牌")
        composeRule.onNodeWithTag("pantry_merchant_new_confirm").performClick()
        composeRule.waitForIdle()

        // 快建成功后新商家被选中，选择器标题回显新商家名。
        composeRule.waitForNode(hasTestTag("pantry_merchant_selected") and hasText("快建品牌"))
        composeRule.onNodeWithTag("pantry_merchant_selected").assertTextEquals("快建品牌")

        composeRule.onNodeWithTag("pantry_save_button").performClick()
        composeRule.waitForCondition("saved pantry draft") {
            runBlocking { container.pantryRepository.observeStock().first().isNotEmpty() }
        }

        val stock = runBlocking { container.pantryRepository.observeStock().first() }
        assertThat(stock).hasSize(1)
        val newMerchantId = newMerchantIdByName("快建品牌")
        assertThat(stock.single().merchantId).isEqualTo(newMerchantId)
        assertThat(stock.single().itemName).isEqualTo("囤货贝果")
    }

    @Test
    fun newMerchantForm_duplicateName_requiresExplicitConfirmation_beforeCreating() {
        composeRule.setContent { CampusEatsApp(container = container) }
        composeRule.waitForTag("tab_TODAY")

        composeRule.waitForTag("tab_MERCHANTS").performClick()
        composeRule.waitForTag("merchant_card_$existingMerchantId").assertIsDisplayed()
        val createEntryTag = if (
            composeRule.onAllNodesWithTag("merchant_create_inline_action").fetchSemanticsNodes().isNotEmpty()
        ) "merchant_create_inline_action" else "fab_create_merchant"
        composeRule.onNodeWithTag(createEntryTag).performClick()
        composeRule.waitForTag("merchant_name_input").performTextInput("面包房")

        // 完整新建表单也展示疑似重复提示；直接保存必须先确认另建。
        composeRule.waitForTag("merchant_duplicate_warning").assertIsDisplayed()
        composeRule.onNodeWithTag("save_merchant_button").performClick()
        composeRule.waitForTag("merchant_duplicate_save_anyway").assertIsDisplayed()
        val countBeforeConfirm = runBlocking {
            container.merchantRepository
                .observeMerchants(MerchantFilter(includeArchived = true))
                .first()
                .count { it.merchant.name == "面包房" }
        }
        assertThat(countBeforeConfirm).isEqualTo(1)

        composeRule.onNodeWithTag("merchant_duplicate_save_anyway").performClick()
        composeRule.waitForCondition("duplicate merchant saved after explicit choice") {
            runBlocking {
                container.merchantRepository
                    .observeMerchants(MerchantFilter(includeArchived = true))
                    .first()
                    .count { it.merchant.name == "面包房" } == 2
            }
        }
    }
}
