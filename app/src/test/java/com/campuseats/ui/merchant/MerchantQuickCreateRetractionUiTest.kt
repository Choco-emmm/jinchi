package com.campuseats.ui.merchant

import android.content.Context
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeRight
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.campuseats.core.AppContainer
import com.campuseats.storage.MerchantDraft
import com.campuseats.storage.MerchantProfile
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
 * 面板内极简新建后的撤回：只挂非阻塞 Snackbar 动作，不打断创建流程；
 * 点「撤回」即把该商家归档，之后可在「含已归档」恢复。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class MerchantQuickCreateRetractionUiTest {

    private val composeRule = createComposeRule()
    private val resourceRule = UiResourceLifecycleRule()
    private val tempFolder = TemporaryFolder()

    @get:Rule
    val ruleChain = uiTestRuleChain(resourceRule, composeRule, tempFolder)

    private lateinit var database: CampusEatsDatabase
    private lateinit var clock: FakeClock
    private lateinit var prefsScope: CoroutineScope
    private lateinit var container: AppContainer

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        database = Room.inMemoryDatabaseBuilder(context, CampusEatsDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        clock = FakeClock(1_760_000_000_000L)
        prefsScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val dataStore = TestFixtures.newTestDataStore(tempFolder.newFolder("retract_prefs"), prefsScope)
        container = AppContainer(
            clock = clock,
            database = database,
            preferencesRepository = UserPreferencesRepository(dataStore),
            externalLaunchPort = FakeExternalLaunchPort(),
        )
        resourceRule.database = database
        resourceRule.prefsScope = prefsScope

        runBlocking {
            container.merchantRepository.createMerchant(
                MerchantDraft(
                    name = "面包房",
                    supplyMode = SupplyMode.ONLINE_BAKERY,
                    channels = emptyList(),
                ),
            )
        }
    }

    private fun merchantsNow(): List<MerchantProfile> =
        runBlocking { container.merchantRepository.observeMerchants().first() }

    private fun archivedMerchantNames(): List<String> = runBlocking {
        container.merchantRepository
            .observeMerchants(com.campuseats.storage.MerchantFilter(includeArchived = true))
            .first()
            .filter { it.merchant.isArchived }
            .map { it.merchant.name }
    }

    @Test
    fun quickCreate_showsNonBlockingSnackbar_andRetractingArchivesIt() {
        composeRule.setContent { CampusEatsApp(container = container) }
        composeRule.onNodeWithTag("tab_GROUP_BUYS").performClick()
        composeRule.waitForTag("group_subtab_PANTRY").performClick()
        composeRule.waitForTag("pantry_add_button").performScrollTo().performClick()
        composeRule.waitForIdle()

        composeRule.waitForTag("pantry_name_input").performTextInput("囤货贝果")
        composeRule.waitForTag("pantry_merchant_open").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.waitForTag("pantry_merchant_quick_create").performClick()
        composeRule.waitForTag("pantry_merchant_new_name").performTextInput("填错的奶茶店")
        composeRule.onNodeWithTag("pantry_merchant_new_confirm").performClick()
        // 快建走真实 IO 协程（创建商家 → 回传 id → 关弹窗 → 选中），waitForIdle 不等别的调度器，
        // 必须等真正落地的终态再断言，否则全量负载下会抢在回传之前。
        composeRule.waitForCondition("quick create dialog closed and merchant selected") {
            composeRule.onAllNodesWithTag("pantry_merchant_new_name").fetchSemanticsNodes().isEmpty() &&
                composeRule.onAllNodesWithTag("pantry_merchant_selected").fetchSemanticsNodes().isNotEmpty()
        }

        // 快建结束后没有阻塞式对话框，表单流程照常继续：快建弹窗关闭、新商家已选中、品名草稿还在。
        assertThat(
            composeRule.onAllNodesWithTag("quick_create_retract_dialog").fetchSemanticsNodes()
        ).isEmpty()
        assertThat(composeRule.onAllNodesWithTag("pantry_merchant_new_name").fetchSemanticsNodes()).isEmpty()
        composeRule.onNodeWithTag("pantry_merchant_selected").assertExists()
        assertThat(merchantsNow().map { it.merchant.name }).contains("填错的奶茶店")

        // 撤回入口是非阻塞 Snackbar：出现提示与「撤回」动作。
        composeRule.waitForNode(hasText("已添加“填错的奶茶店”"))
        composeRule.onNodeWithText("撤销").assertExists()
        composeRule.onNodeWithText("撤销").performClick()
        composeRule.waitForIdle()

        composeRule.waitUntil(timeoutMillis = 10_000L) {
            archivedMerchantNames().contains("填错的奶茶店")
        }
        assertThat(archivedMerchantNames()).contains("填错的奶茶店")

        // 撤回不影响已填表单：保存后囤货条目仍挂在刚选的商家下。
        composeRule.onNodeWithTag("pantry_save_button").performClick()
        composeRule.waitForCondition("saved pantry draft") {
            runBlocking { container.pantryRepository.observeStock().first().isNotEmpty() }
        }
        val stock = runBlocking { container.pantryRepository.observeStock().first() }
        assertThat(stock.map { it.itemName }).containsExactly("囤货贝果")
        val newMerchantId = runBlocking {
            container.merchantRepository
                .observeMerchants(com.campuseats.storage.MerchantFilter(includeArchived = true))
                .first()
                .first { it.merchant.name == "填错的奶茶店" }
                .merchant.id
        }
        assertThat(stock.single().merchantId).isEqualTo(newMerchantId)
    }

    @Test
    fun quickCreate_keepingMerchant_leavesItActive() {
        composeRule.setContent { CampusEatsApp(container = container) }
        composeRule.onNodeWithTag("tab_GROUP_BUYS").performClick()
        composeRule.waitForTag("group_subtab_PANTRY").performClick()
        composeRule.waitForTag("pantry_add_button").performScrollTo().performClick()
        composeRule.waitForIdle()

        composeRule.waitForTag("pantry_merchant_open").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.waitForTag("pantry_merchant_quick_create").performClick()
        composeRule.waitForTag("pantry_merchant_new_name").performTextInput("先建的面馆")
        composeRule.onNodeWithTag("pantry_merchant_new_confirm").performClick()
        composeRule.waitForNode(hasText("已添加“先建的面馆”"))

        // 连续第二次新建时替换第一条提示，不补播旧消息。
        composeRule.waitForTag("pantry_merchant_open").performScrollTo().performClick()
        composeRule.waitForTag("pantry_merchant_quick_create").performClick()
        composeRule.waitForTag("pantry_merchant_new_name").performTextInput("新建的面馆")
        composeRule.onNodeWithTag("pantry_merchant_new_confirm").performClick()
        composeRule.waitForCondition("latest quick create feedback replaces previous feedback") {
            composeRule.onAllNodesWithTag("pantry_merchant_new_name").fetchSemanticsNodes().isEmpty() &&
                composeRule.onAllNodesWithText("已添加“新建的面馆”").fetchSemanticsNodes().isNotEmpty()
        }
        assertThat(composeRule.onAllNodesWithText("已添加“先建的面馆”").fetchSemanticsNodes()).isEmpty()

        // 提示可通过横向滑动主动划掉；划掉不会归档新商家。
        composeRule.onNodeWithTag("global_operation_snackbar").performTouchInput { swipeRight() }
        composeRule.waitForCondition("swiped quick create feedback is dismissed") {
            composeRule.onAllNodesWithText("已添加“新建的面馆”").fetchSemanticsNodes().isEmpty()
        }

        // 后续新建提示自然超时也不会归档商家。
        composeRule.waitForTag("pantry_merchant_open").performScrollTo().performClick()
        composeRule.waitForTag("pantry_merchant_quick_create").performClick()
        composeRule.waitForTag("pantry_merchant_new_name").performTextInput("超时保留的面馆")
        composeRule.onNodeWithTag("pantry_merchant_new_confirm").performClick()
        composeRule.waitForNode(hasText("已添加“超时保留的面馆”"))
        composeRule.mainClock.advanceTimeBy(15_000L)
        composeRule.waitForIdle()

        assertThat(archivedMerchantNames()).doesNotContain("先建的面馆")
        assertThat(archivedMerchantNames()).doesNotContain("新建的面馆")
        assertThat(archivedMerchantNames()).doesNotContain("超时保留的面馆")
        assertThat(merchantsNow().map { it.merchant.name }).containsAtLeast(
            "先建的面馆", "新建的面馆", "超时保留的面馆",
        )
    }
}
