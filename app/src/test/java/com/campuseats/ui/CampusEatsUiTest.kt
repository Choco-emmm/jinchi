package com.campuseats.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Density
import org.robolectric.annotation.GraphicsMode
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.datastore.core.DataStoreFactory
import androidx.datastore.core.okio.OkioStorage
import androidx.datastore.preferences.core.PreferencesSerializer
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.campuseats.core.AppContainer
import com.campuseats.core.NetworkAvailabilityPort
import com.campuseats.core.PlatformPackages
import com.campuseats.core.VisionSupport
import com.campuseats.storage.ChannelEntryDraft
import com.campuseats.storage.GroupBuyActivityDraft
import com.campuseats.storage.MealPlanningPreferences
import com.campuseats.storage.ChannelPlatform
import com.campuseats.storage.MerchantDraft
import com.campuseats.storage.MerchantContact
import com.campuseats.storage.MerchantStance
import com.campuseats.storage.PriceCheckPlanDraft
import com.campuseats.storage.SupplyMode
import com.campuseats.storage.UserPreferencesRepository
import com.campuseats.storage.db.CampusEatsDatabase
import com.campuseats.testutil.FakeClock
import com.campuseats.testutil.FakeExternalLaunchPort
import com.campuseats.testutil.FakeL2ParserClient
import com.campuseats.testutil.FakeSecretStore
import com.campuseats.testutil.UiResourceLifecycleRule
import com.campuseats.testutil.uiTestRuleChain
import com.campuseats.testutil.setScrollableThemedContent
import com.campuseats.ui.merchant.MerchantContactsSection
import com.campuseats.testutil.waitForCondition
import com.campuseats.testutil.waitForTag
import com.campuseats.testutil.waitForNode
import com.campuseats.testutil.waitForText
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import okio.FileSystem
import okio.Path.Companion.toOkioPath
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h1900dp")
class CampusEatsUiTest {

    private val composeRule = createComposeRule()
    private val resourceRule = UiResourceLifecycleRule()
    private val tempFolder = TemporaryFolder()

    @get:Rule
    val ruleChain = uiTestRuleChain(resourceRule, composeRule, tempFolder)

    private lateinit var database: CampusEatsDatabase
    private lateinit var clock: FakeClock
    private lateinit var launchPort: FakeExternalLaunchPort
    private lateinit var prefsScope: CoroutineScope
    private lateinit var container: AppContainer

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        database = Room.inMemoryDatabaseBuilder(context, CampusEatsDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        clock = FakeClock(1_760_000_000_000L)
        launchPort = FakeExternalLaunchPort()
        prefsScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val prefsDir = tempFolder.newFolder("ui_prefs")
        val dataStore = DataStoreFactory.create(
            storage = OkioStorage(
                fileSystem = FileSystem.SYSTEM,
                serializer = PreferencesSerializer,
                producePath = { File(prefsDir, "prefs.preferences_pb").toOkioPath() },
            ),
            scope = prefsScope,
        )
        container = AppContainer(
            clock = clock,
            database = database,
            preferencesRepository = UserPreferencesRepository(dataStore),
            externalLaunchPort = launchPort,
        )
        resourceRule.database = database
        resourceRule.prefsScope = prefsScope
    }

    /**
     * 装配 AI 直传前提：偏好开启视觉 + 已确认隐私 + 已配置模型；探测标记固定 SUPPORTED，
     * 注入脚本化 L2 客户端。[online] 只控制联网端口：离线时决策落到 OFFLINE，用于断言引导。
     */
    private fun buildAiContainer(online: Boolean, script: List<Result<String>>): AppContainer {
        val client = FakeL2ParserClient(script = script)
        val aiContainer = AppContainer(
            clock = clock,
            database = database,
            preferencesRepository = container.preferencesRepository,
            externalLaunchPort = launchPort,
            l2ClientOverride = client,
            secretStoreOverride = FakeSecretStore("test-key"),
            imageDataUrlProvider = { "data:image/jpeg;base64,TEST" },
            networkAvailabilityPort = object : NetworkAvailabilityPort {
                override fun isOnline(): Boolean = online
            },
        )
        runBlocking {
            aiContainer.preferencesRepository.updateL2Config("https://example.test", "demo-vision")
            aiContainer.preferencesRepository.markVisionPrivacyAcknowledged()
            aiContainer.preferencesRepository.setAiVisionEnabled(true)
            aiContainer.preferencesRepository.setAiTextParseEnabled(true)
            aiContainer.modelSettingsProbeService.setVisionOverride(
                baseUrl = "https://example.test",
                modelName = "demo-vision",
                apiKey = "test-key",
                support = VisionSupport.SUPPORTED,
            )
        }
        return aiContainer
    }

    private fun seedListMerchant() = runBlocking {
        container.merchantRepository.createMerchant(
            MerchantDraft(
                name = "柳园早茶", aliases = emptyList(), supplyMode = SupplyMode.CAMPUS_GROUP_MEAL,
                stance = MerchantStance.FAVORITE, noteUrl = null, channels = emptyList(),
                ruleNote = "本机规则",
            ),
        )
    }

    @Test
    fun squareWriteShortcutOpensEditorOnlyOnce() {
        seedListMerchant()
        composeRule.setContent { CampusEatsApp(container) }
        composeRule.waitForTag("tab_MERCHANTS").performClick()
        composeRule.waitForTag("directory_food_lists").performClick()
        composeRule.waitForTag("directory_write_list").performClick()
        composeRule.waitForTag("food_list_editor_list").assertIsDisplayed()
        composeRule.waitForTag("merchant_primary").performClick()
        composeRule.waitForTag("directory_food_lists").performClick()
        // The square restores the creator section, without replaying the creation request.
        composeRule.waitForTag("my_food_lists_list").assertIsDisplayed()
        composeRule.onNodeWithTag("food_list_editor_list").assertDoesNotExist()
    }

    @Test
    fun guestCanStartCampusListFromMerchantsAndResumeLocalDraftFromProfile() {
        val local = seedListMerchant()
        composeRule.setContent { CampusEatsApp(container) }
        composeRule.waitForTag("tab_MERCHANTS").performClick()
        composeRule.waitForTag("directory_food_lists").performClick()
        composeRule.waitForTag("directory_write_list").assertIsDisplayed()
        composeRule.onNodeWithTag("home_top_bar_title").assertDoesNotExist()
        composeRule.waitForTag("home_my_lists").performClick()
        composeRule.waitForTag("my_food_lists_list").assertIsDisplayed()
        fun click(text: String) = composeRule.waitForText(text).performScrollTo().performClick()
        fun openRulePack() {
            composeRule.waitForTag("food_list_editor_share_publish").performClick()
            composeRule.waitForTag("publish_private_share_btn").performScrollTo().performClick()
        }
        composeRule.waitForTag("my_food_lists_create").performClick()
        composeRule.waitForTag("my_food_lists_quick_create_skip").performClick()
        composeRule.waitForTag("food_list_editor_title").performClick()
        composeRule.waitForTag("food_list_editor_title_input").performTextReplacement("早餐合集")
        composeRule.waitForTag("food_list_editor_meta_confirm").performClick()
        composeRule.waitForTag("food_list_editor_list")
            .performScrollToNode(hasTestTag("food_list_editor_add_recommendation"))
        composeRule.onNodeWithTag("food_list_editor_add_recommendation").performClick()
        composeRule.waitForTag("add_recommendation_tab_MERCHANTS").performClick()
        composeRule.waitForTag("add_recommendation_merchant_${local.merchant.id}").performClick()
        composeRule.waitForTag("add_recommendation_confirm").performClick()

        // 对外发团规则在分享页单独编辑，保存后回到食单编辑器，不触发分享。
        openRulePack()
        composeRule.waitForTag("pack_merchant_summary_${local.merchant.id}").performScrollTo().performClick()
        composeRule.waitForTag("pack_edit_${local.merchant.id}").performScrollTo().performClick()
        composeRule.waitForTag("pack_rule_note").performScrollTo().performTextReplacement("周三截单")
        click("保存草稿")
        composeRule.waitForTag("food_list_editor_back").performClick()
        composeRule.waitForTag("my_food_lists_open_drafts").performClick()
        composeRule.waitForText("早餐合集").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("关闭").performClick()
        val saved = runBlocking { container.campusListDraftStore.list() }.single()
        assertThat(saved.merchants[local.merchant.id]?.ruleNote).isEqualTo("周三截单")

        composeRule.waitForTag("merchant_primary").performClick()
        composeRule.waitForTag("tab_PROFILE").performClick()
        composeRule.waitForTag("profile_creator").performScrollTo().performClick()
        composeRule.waitForTag("my_food_lists_open_drafts").performClick()
        click("早餐合集")
        openRulePack()
        click("预览规则包")
        composeRule.waitForText("发团规律说明 周三截单").performScrollTo().assertIsDisplayed()
        assertThat(runBlocking { container.merchantRepository.getMerchant(local.merchant.id) }?.merchant?.ruleNote)
            .isEqualTo("本机规则")
    }

    @Test
    fun merchantContactCanBeSkippedThenUsedInWechatWithoutBindingAnySource() {
        val merchant = runBlocking {
            container.merchantRepository.createMerchant(
                MerchantDraft(
                    name = "春园饭团", supplyMode = SupplyMode.CAMPUS_GROUP_MEAL,
                    notes = "少盐", channels = emptyList(),
                ),
            )
        }
        var showing by mutableStateOf(true)
        composeRule.setScrollableThemedContent {
            if (showing) MerchantContactsSection(merchant.merchant.id, container.merchantContactRepository, launchPort, showMessage = {})
        }
        fun click(text: String) = composeRule.waitForText(text).performScrollTo().assertIsDisplayed().performClick()
        fun field(tag: String, value: String) =
            composeRule.waitForTag(tag).performScrollTo().performTextReplacement(value)
        composeRule.waitForText("暂无联系人").assertExists()
        click("添加联系人")
        field("contact_wechat", "test_spring")
        field("contact_phone", "5550001")
        field("contact_join", "请注明东校区")
        composeRule.onNodeWithText("保存联系人").performClick()
        composeRule.waitForText("请注明东校区")
        click("先跳过")
        composeRule.runOnIdle { showing = false }
        composeRule.runOnIdle { showing = true }
        click("查看联系人（1）")
        click("复制微信号")
        click("复制电话")
        click("打开微信")
        assertThat(launchPort.clipboardCopies.map { it.text }).containsExactly("test_spring", "5550001").inOrder()
        assertThat(launchPort.launchedPackages).containsExactly(PlatformPackages.WECHAT)
        assertThat(runBlocking { container.watchSourceRepository.observeAll().first() }).isEmpty()
        assertThat(runBlocking { container.merchantRepository.observeMerchant(merchant.merchant.id).first() })
            .isEqualTo(merchant)
        click("编辑联系人")
        field("contact_phone", "5550002")
        composeRule.onNodeWithText("保存联系人").performClick()
        composeRule.waitForText("电话  5550002")
        click("移除联系人")
        composeRule.onNodeWithText("确认移除").performClick()
        composeRule.waitForText("暂无联系人")
    }

    @Test
    fun merchantContactIsTextOnlyAndLegacyQrIsNotShownOrRestored() {
        val id = runBlocking {
            val id = container.merchantRepository.createMerchant(
                MerchantDraft(name = "团餐", supplyMode = SupplyMode.CAMPUS_GROUP_MEAL, channels = emptyList()),
            ).merchant.id
            container.merchantContactRepository.save(
                MerchantContact(id, phone = "5551234", qrBase64 = "bGVnYWN5LXFy"),
            )
            id
        }
        composeRule.setScrollableThemedContent {
            MerchantContactsSection(id, container.merchantContactRepository, launchPort, showMessage = {})
        }
        fun click(label: String) = composeRule.waitForText(label).performScrollTo().assertIsDisplayed().performClick()
        click("查看联系人（1）")
        composeRule.onNodeWithText("查看二维码").assertDoesNotExist()
        click("编辑联系人")
        composeRule.onNodeWithText("选择二维码").assertDoesNotExist()
        composeRule.onNodeWithText("保存联系人").performClick()
        composeRule.waitForCondition("保存后仅保留文字联系方式") {
            val saved = runBlocking { container.merchantContactRepository.listForMerchant(id).single() }
            saved.qrBase64.isEmpty() && saved.phone == "5551234"
        }
    }

    @Test
    fun freshDeliveryOnlyHasManualNextStepAndPermanentDismissal() {
        runBlocking {
            container.preferencesRepository.beginStartup()
            container.preferencesRepository.updateMealPlanningPreferences(
                com.campuseats.storage.MealPlanningPreferences(
                    enabledScenes = setOf(com.campuseats.storage.MealPlanningScene.DELIVERY),
                ),
            )
        }
        composeRule.setContent { CampusEatsApp(container) }
        composeRule.waitForTag("startup_record_meal")
        composeRule.onNodeWithTag("startup_notify").assertDoesNotExist()
        composeRule.onNodeWithTag("startup_bind").assertDoesNotExist()
        composeRule.onNodeWithTag("startup_dismiss").performClick()
        composeRule.waitUntil(5000) {
            !runBlocking { container.preferencesRepository.observeStartupPending().first() }
        }
    }

    @Test
    fun freshInstallCanSkipOnboardingAndHomeSettingsStayAvailable() {
        composeRule.setContent { CampusEatsApp(container = container) }
        composeRule.waitForText("先逛逛").assertIsDisplayed()
        composeRule.onNodeWithTag("tab_PROFILE").assertDoesNotExist()
        composeRule.waitForTag("meal_planning_onboarding_skip").performClick()
        composeRule.waitForCondition("跳过后不再展示引导") {
            runBlocking { container.preferencesRepository.observePreferences().first().mealPlanning.onboardingCompleted }
        }
        composeRule.onNodeWithTag("tab_PROFILE").performClick()
        composeRule.waitForTag("profile_meal_planning").performScrollTo().performClick()
        composeRule.waitForTag("meal_home_section_flip_cards").assertIsDisplayed()
        composeRule.onNodeWithText("首页设置").assertIsDisplayed()
        composeRule.onNodeWithText("帮我安排", substring = true).assertDoesNotExist()
        composeRule.onNodeWithTag("usual_meal_slot_lunch").assertDoesNotExist()
    }

    @Test
    fun chooseDeliveryAndMealsOfflineThenReplayWithoutReactivatingStartup() {
        composeRule.setContent { CampusEatsApp(container) }
        fun click(tag: String) = composeRule.waitForTag(tag).performClick()
        click("meal_planning_onboarding_setup")
        // 场景：保留外卖与团餐，取消囤货
        click("scene_option_pantry")
        click("onboarding_next")
        // 默认已勾选早餐/午餐/晚餐；取消早餐，保留午餐、晚餐。
        click("usual_meal_slot_breakfast")
        click("onboarding_next")
        // 跳过喜好、忌口、预算
        click("onboarding_next")
        click("onboarding_next")
        click("onboarding_next")
        // 跳过清单导入
        click("onboarding_next")
        // 通知步骤：未开启自动追团，不出现授权入口
        composeRule.onNodeWithTag("onboarding_notify").assertDoesNotExist()
        click("onboarding_next")
        composeRule.waitForText("准备好啦！").assertIsDisplayed()
        click("onboarding_finish")
        composeRule.waitForTag("startup_dismiss").performClick()
        val prefs = container.preferencesRepository
        val saved = runBlocking { prefs.observePreferences().first().mealPlanning }
        assertThat(saved.enabledScenes).containsExactly(
            com.campuseats.storage.MealPlanningScene.DELIVERY,
            com.campuseats.storage.MealPlanningScene.GROUP_BUYS,
        )
        assertThat(saved.usualMealSlots).containsExactly(
            com.campuseats.storage.MealSlot.LUNCH,
            com.campuseats.storage.MealSlot.DINNER,
        )
        assertThat(saved.onboardingCompleted).isTrue()
        composeRule.waitForTag("tab_PROFILE").performClick()
        composeRule.waitForTag("profile_meal_planning").performScrollTo().performClick()
        composeRule.waitForTag("replay_onboarding").performScrollTo().performClick()
        click("meal_planning_onboarding_setup")
        click("scene_option_campus")
        click("meal_planning_onboarding_skip")
        composeRule.waitForText("首页设置").assertIsDisplayed()
        assertThat(runBlocking { prefs.observePreferences().first().mealPlanning }).isEqualTo(saved)
        assertThat(runBlocking { prefs.observeStartupPending().first() }).isFalse()
    }


    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "w320dp-h720dp-night-xhdpi")
    fun narrowDarkGuide() = verifyGuide("dark-320", 1.5f)

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "w390dp-h844dp-notnight-xhdpi")
    fun lightGuide() = verifyGuide("light-390", 1f)

    private fun verifyGuide(name: String, fontScale: Float) {
        lateinit var view: View
        composeRule.setContent {
            view = LocalView.current
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
                CampusEatsApp(container)
            }
        }
        fun capture(page: String) {
            composeRule.waitForIdle()
            composeRule.runOnIdle {
                val image = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
                view.draw(Canvas(image))
                val directory = File("build/reports/guide").apply { mkdirs() }
                File(directory, "$page-$name.png").outputStream().use {
                    check(image.compress(Bitmap.CompressFormat.PNG, 100, it))
                }
                image.recycle()
            }
        }
        val start = composeRule.waitForTag("meal_planning_onboarding_setup").assertIsDisplayed()
        composeRule.onNodeWithTag("onboarding_restore").assertIsDisplayed()
        capture("welcome")
        start.performClick()
        composeRule.waitForTag("onboarding_next").assertIsDisplayed()
        capture("scenes")
        composeRule.onNodeWithTag("onboarding_next").performClick()
        val next = composeRule.waitForTag("onboarding_next")
        val top = next.fetchSemanticsNode().boundsInRoot.top
        composeRule.waitForTag("usual_meal_slot_late_night").performScrollTo().assertIsDisplayed()
        assertThat(next.assertIsDisplayed().fetchSemanticsNode().boundsInRoot.top).isEqualTo(top)
        capture("meals")
    }

    @Test
    fun backupReturnsToWelcomeAndPantryOnlySkipsShopsAndNotification() {
        composeRule.setContent { CampusEatsApp(container) }
        composeRule.waitForTag("onboarding_restore").performClick()
        composeRule.waitForTag("import_full_restore_button").performScrollTo().assertIsDisplayed()
        composeRule.waitForNode(hasContentDescription("返回"))
        composeRule.onNode(hasContentDescription("返回")).performClick()
        composeRule.waitForTag("meal_planning_onboarding_setup").performClick()
        // 仅保留囤货：取消外卖/挑餐、校园团餐、线上团购（U01 仅选囤货直接完成并进入囤货页）
        listOf("scene_option_pick_meal", "scene_option_campus", "scene_option_online").forEach {
            composeRule.waitForTag(it).performScrollTo().performClick()
        }
        composeRule.waitForTag("onboarding_finish").performClick()
        composeRule.waitForTag("tab_PANTRY").assertIsDisplayed()
        composeRule.onNodeWithTag("tab_GROUP_BUYS").assertDoesNotExist()
        assertThat(runBlocking { container.watchSourceRepository.observeAll().first() }).isEmpty()
        assertThat(runBlocking { container.merchantRepository.observeAllMerchants().first() }).isEmpty()
    }

    @Test
    fun legacyTentativeMealStaysStoredButIsHiddenFromHome() {
        val oldPlan = com.campuseats.storage.TentativeMeal(
            day = 20_500L,
            slot = com.campuseats.storage.MealSlot.LUNCH,
            merchantId = "legacy-merchant",
        )
        runBlocking {
            container.preferencesRepository.completeMealPlanningOnboarding()
            container.preferencesRepository.planMeal(oldPlan)
        }

        composeRule.setContent { CampusEatsApp(container = container) }
        composeRule.waitForTag("home_today_action_list").performScrollToNode(hasTestTag("eat_empty_guide"))
        composeRule.waitForTag("eat_empty_guide").assertIsDisplayed()
        composeRule.onNodeWithText("暂定", substring = true).assertDoesNotExist()
        composeRule.onNodeWithText("过去的安排", substring = true).assertDoesNotExist()
        assertThat(runBlocking { container.preferencesRepository.observeTentativeMeals().first() })
            .containsExactly(oldPlan)
    }

    @Test
    fun upgradeWithMerchantsAndNoPriorSettingsSilentlyCompletesOnboarding() {
        runBlocking {
            container.merchantRepository.createMerchant(
                MerchantDraft(
                    name = "已有商家",
                    aliases = emptyList(),
                    supplyMode = SupplyMode.DELIVERY,
                    stance = MerchantStance.TO_EXPLORE,
                    noteUrl = null,
                    channels = emptyList(),
                ),
            )
        }
        composeRule.setContent { CampusEatsApp(container = container) }
        composeRule.waitForTag("meal_target_selector")
        composeRule.waitForCondition("已有商家时静默完成引导") {
            runBlocking { container.preferencesRepository.observePreferences().first().mealPlanning.onboardingCompleted }
        }
        composeRule.onNodeWithTag("meal_planning_onboarding").assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "w411dp-h900dp")
    fun homeShell_showsFiveTabsAndMealRecordsDualEntry() {
        runBlocking { container.preferencesRepository.completeMealPlanningOnboarding() }
        composeRule.setContent {
            CampusEatsApp(container = container)
        }

        // 五 Tab：今日 / 开团 / 囤货 / 商家 / 我的；用餐记录不再独占底部 Tab。
        composeRule.waitForTag("tab_TODAY").assertIsDisplayed()
        composeRule.onNodeWithTag("tab_GROUP_BUYS").assertIsDisplayed()
        composeRule.onNodeWithTag("tab_PANTRY").assertIsDisplayed()
        composeRule.onNodeWithTag("tab_MERCHANTS").assertIsDisplayed()
        composeRule.onNodeWithTag("tab_PROFILE").assertIsDisplayed()
        composeRule.onNodeWithTag("tab_MEALS").assertDoesNotExist()

        // 全应用不再出现旧术语「用餐账本」「商家库与账本」
        assertThat(composeRule.onAllNodesWithText("用餐账本").fetchSemanticsNodes()).isEmpty()
        assertThat(composeRule.onAllNodesWithText("商家库与账本").fetchSemanticsNodes()).isEmpty()

        // 入口一：今日页顶栏右上角图标 → 完整列表 + 记一餐
        composeRule.onNodeWithTag("topbar_meal_ledger").performClick()
        composeRule.waitForTag("meal_tab_summary").assertIsDisplayed()
        composeRule.onNodeWithTag("meal_tab_add").assertIsDisplayed()
        composeRule.onNodeWithTag("ledger_back").performClick()

        // 商家页保留搜索与新增入口，导入选项在下方独立验证。
        composeRule.onNodeWithTag("tab_MERCHANTS").performClick()
        composeRule.waitForTag("merchant_search_input").assertIsDisplayed()
        composeRule.onNodeWithTag("merchant_add").assertIsDisplayed()
        composeRule.onNodeWithTag("merchant_section_LEDGER").assertDoesNotExist()

        // 我的 Tab：用餐复盘卡片作为第二入口；只保留设置类入口，不再有商家管理
        composeRule.onNodeWithTag("tab_PROFILE").performClick()
        composeRule.onNodeWithTag("profile_merchants").assertDoesNotExist()
        composeRule.waitForTag("profile_meal_ledger").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("profile_backup").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("profile_notify").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("profile_byok").performScrollTo().assertIsDisplayed()

        // 入口二：我的页「用餐复盘」卡片 → 完整列表
        composeRule.onNodeWithTag("profile_meal_ledger").performScrollTo().performClick()
        composeRule.waitForTag("meal_tab_summary").assertIsDisplayed()
        composeRule.onNodeWithTag("meal_tab_add").assertIsDisplayed()
        composeRule.onNodeWithTag("ledger_back").performClick()

        // 开团 Tab：分段与待核实入口可见；空收件箱不再置顶展示。
        composeRule.onNodeWithTag("tab_GROUP_BUYS").performClick()
        composeRule.onNodeWithTag("segment_PENDING_VERIFICATION").performScrollTo().assertIsDisplayed()

        // 回到今日
        composeRule.onNodeWithTag("tab_TODAY").performClick()
        composeRule.waitForTag("topbar_meal_ledger").assertIsDisplayed()
    }

    @Test
    fun merchantTab_showsGroupListImportEntry() {
        runBlocking { container.preferencesRepository.completeMealPlanningOnboarding() }
        composeRule.setContent {
            CampusEatsApp(container = container)
        }

        composeRule.waitForTag("tab_MERCHANTS").performClick()
        composeRule.waitForTag("merchant_add").performClick()
        composeRule.waitForText("新建商家").assertIsDisplayed()
        composeRule.waitForText("导入收藏商家").assertIsDisplayed()
        composeRule.waitForText("导入微信群列表").assertIsDisplayed()
    }

    private fun openFirstMerchantEditor() {
        composeRule.waitForTag("meal_planning_onboarding_skip").performClick()
        composeRule.waitForCondition("引导收起后再点击首位商家入口") {
            composeRule.onAllNodesWithTag("meal_planning_onboarding_skip").fetchSemanticsNodes().isEmpty()
        }
        composeRule.waitForTag("home_today_action_list").performScrollToNode(hasText("添加第一家商家"))
        composeRule.waitForText("添加第一家商家").performScrollTo().performClick()
    }

    @Test
    fun merchantFlow_createFilterAndLaunchPreferredChannelThroughPort() {
        runBlocking {
            container.merchantRepository.createGroup("午饭")
        }

        composeRule.setContent {
            CampusEatsApp(container = container)
        }

        openFirstMerchantEditor()

        // Fill merchant name
        composeRule.waitForTag("merchant_name_input").performTextInput("测试餐馆A")

        // Select stance 收藏
        composeRule.onNodeWithTag("stance_FAVORITE").performScrollTo().performClick()

        // Select custom group 午饭
        composeRule.onNodeWithText("别名与自定义分组").performScrollTo().performClick()
        composeRule.onNodeWithText("午饭").performScrollTo().performClick()

        // Select channel platform 淘宝闪购 and fill share code
        composeRule.onNodeWithText("渠道入口").performScrollTo().performClick()
        composeRule.onNodeWithTag("channel_0_platform_TAOBAO_SHANGOU").performScrollTo().performClick()
        composeRule.onNodeWithTag("channel_0_target_input").performScrollTo().performTextInput("￥DEMO_UI_CODE￥")

        // Save merchant and wait for async Room insert + popBackStack to Home
        composeRule.onNodeWithTag("save_merchant_button").performClick()
        composeRule.waitForTag("tab_PROFILE")
        // 让保存成功的 Snackbar 消失，避免遮住底部导航栏
        composeRule.mainClock.advanceTimeBy(5_000L)
        composeRule.waitForIdle()

        // 「商家」Tab 直达商家库
        composeRule.onNodeWithTag("tab_MERCHANTS").performClick()

        // Wait for Room Flow emission and verify merchant is displayed
        composeRule.waitForText("测试餐馆A").assertIsDisplayed()
        composeRule.onNodeWithTag("launch_preferred_button").performSemanticsAction(SemanticsActions.OnClick)

        // Assert thin ExternalLaunchPort received clipboard copy + Taobao launch
        assertThat(launchPort.clipboardCopies.map { it.text }).contains("￥DEMO_UI_CODE￥")
        assertThat(launchPort.launchedPackages).contains("com.taobao.taobao")
    }

    @Test
    fun merchantEditor_persistsWechatMiniProgramChannelAndLaunchesWithPasteHint() {
        composeRule.setContent {
            CampusEatsApp(container = container)
        }

        openFirstMerchantEditor()
        composeRule.waitForTag("merchant_name_input").performTextInput("小程序面包C")
        composeRule.onNodeWithText("渠道入口").performScrollTo().performClick()
        composeRule.onNodeWithTag("channel_0_platform_MINI_PROGRAM").performScrollTo().performClick()
        composeRule.onNodeWithTag("channel_0_target_input").performScrollTo()
            .performTextInput("#小程序://面包店/demoC")

        composeRule.onNodeWithTag("save_merchant_button").performClick()
        composeRule.waitForTag("tab_PROFILE")
        // 让保存成功的 Snackbar 消失，避免遮住底部导航栏
        composeRule.mainClock.advanceTimeBy(5_000L)
        composeRule.waitForIdle()

        val stored = runBlocking { container.merchantRepository.observeMerchants().first() }
        assertThat(stored.single().channels.single().platform)
            .isEqualTo(ChannelPlatform.MINI_PROGRAM)
        assertThat(stored.single().channels.single().rawTarget)
            .isEqualTo("#小程序://面包店/demoC")

        composeRule.onNodeWithTag("tab_MERCHANTS").performClick()
        composeRule.waitForText("小程序面包C")
        composeRule.onNodeWithTag("launch_preferred_button").performSemanticsAction(SemanticsActions.OnClick)

        assertThat(launchPort.clipboardCopies.map { it.text }).contains("#小程序://面包店/demoC")
        // 引导确认窗：确认后才真正拉起微信
        composeRule.onNodeWithText("前往微信").performClick()
        assertThat(launchPort.launchedPackages).contains("com.tencent.mm")
    }

    @Test
    fun merchantEditor_perservesTaobaoWholeShareSegmentAndCopiesItOnLaunch() {
        val taobaoSample =
            "67💲ulUK6kUQ4Oi£ https://m.tb.cn/h.jtYJsYz  HU591 我分享给你了一个超赞的内容，快来看看吧"

        composeRule.setContent {
            CampusEatsApp(container = container)
        }

        openFirstMerchantEditor()
        composeRule.waitForTag("merchant_name_input").performTextInput("整段分享商家")
        composeRule.onNodeWithText("渠道入口").performScrollTo().performClick()
        composeRule.onNodeWithTag("channel_0_platform_TAOBAO_SHANGOU").performScrollTo().performClick()
        composeRule.onNodeWithTag("channel_0_target_input").performScrollTo()
            .performTextInput(taobaoSample)

        composeRule.onNodeWithTag("save_merchant_button").performClick()
        composeRule.waitForTag("tab_PROFILE")
        composeRule.mainClock.advanceTimeBy(5_000L)
        composeRule.waitForIdle()

        val stored = runBlocking { container.merchantRepository.observeMerchants().first() }
        val storedChannel = stored.single().channels.single()
        assertThat(storedChannel.platform).isEqualTo(ChannelPlatform.TAOBAO_SHANGOU)
        assertThat(storedChannel.rawTarget).isEqualTo(taobaoSample)
        assertThat(storedChannel.rawTarget).contains("💲")
        assertThat(storedChannel.rawTarget).contains("£")
        assertThat(storedChannel.rawTarget).contains("HU591")
        assertThat(storedChannel.rawTarget)
            .contains("我分享给你了一个超赞的内容，快来看看吧")

        composeRule.onNodeWithTag("tab_MERCHANTS").performClick()
        composeRule.waitForText("整段分享商家")
        composeRule.onNodeWithTag("launch_preferred_button").performSemanticsAction(SemanticsActions.OnClick)

        assertThat(launchPort.clipboardCopies.map { it.text }).contains(taobaoSample)
        assertThat(launchPort.launchedPackages).contains(PlatformPackages.TAOBAO)
    }

    @Test
    fun sharedImage_offlineShowsGuidanceWithoutFallingBackToOcr() {
        val imageContainer = buildAiContainer(online = false, script = emptyList())
        var sharedImages by mutableStateOf<List<String>>(emptyList())

        composeRule.setContent {
            CampusEatsApp(container = imageContainer, sharedImageUris = sharedImages)
        }
        composeRule.waitForIdle()

        sharedImages = listOf("content://demo/meal-order.png")

        // 离线不可直传：选用途触发路由后回灌离线引导；不回退本地 OCR，也不自动打开餐记识别。
        composeRule.waitForTag("capture_kind_picker")
        composeRule.onNodeWithTag("capture_kind_meal").performClick()
        composeRule.waitForText("当前网络不可用，联网后重试，或继续手动填写。")
        composeRule.onNodeWithTag("capture_no_orders").assertDoesNotExist()
        assertThat(composeRule.onAllNodesWithText("导入分享的商家").fetchSemanticsNodes()).isEmpty()
    }

    @Test
    fun sharedMultipleImages_routeToFavoritesImportTogether() {
        val favoritesJson = """{"platform":"MEITUAN","merchants":[{"name":"南门糖水铺","confidence":0.9,"evidence":"首页第一行"}]}"""
        val imageContainer = buildAiContainer(online = true, script = listOf(
            Result.success(favoritesJson),
            Result.success(favoritesJson),
        ))
        var sharedImages by mutableStateOf<List<String>>(emptyList())

        composeRule.setContent {
            CampusEatsApp(container = imageContainer, sharedImageUris = sharedImages)
        }
        composeRule.waitForIdle()

        sharedImages = listOf("content://demo/fav-1.png", "content://demo/fav-2.png")

        composeRule.waitForTag("capture_kind_picker")
        composeRule.onNodeWithTag("capture_kind_favorites").performClick()

        // 图片只走视觉模型直传，不回退本地 OCR；两张截图合并为一条候选。
        composeRule.waitForTag("favorites_summary")
        composeRule.onNodeWithText("导入收藏商家").assertIsDisplayed()
        composeRule.onNodeWithText("共 1 家候选，已选 1 家（点击行展开编辑）").assertExists()
        composeRule.onNodeWithTag("favorites_save").assertExists()
    }

    @Test
    fun sharedImageOrderIntentOpensActivityPickerFromKindPicker() {
        val orderJson = """{"items":[{"name":"卤肉饭","quantity":1,"unitPriceCents":1600}],"totalPaidCents":1600,"courier":"顺丰特快","merchantName":"幸福小院"}"""
        val imageContainer = buildAiContainer(online = true, script = listOf(Result.success(orderJson)))
        var sharedImages by mutableStateOf<List<String>>(emptyList())

        composeRule.setContent {
            CampusEatsApp(container = imageContainer, sharedImageUris = sharedImages)
        }
        composeRule.waitForIdle()

        sharedImages = listOf("content://demo/paid-order.png")

        composeRule.waitForTag("capture_kind_picker")
        composeRule.onNodeWithTag("capture_kind_order").performClick()

        // 视觉模型直传识别订单后进入开团活动选择；无进行中活动时给出空态提示，不回退本地 OCR。
        composeRule.waitForText("还没有进行中的开团活动")
    }

    @Test
    fun disabledScenesHideOnlyRelatedQuickAddEntriesAndCanReopen() {
        fun scenes(vararg allowed: com.campuseats.storage.MealPlanningScene) = runBlocking {
            container.preferencesRepository.updateMealPlanningPreferences(
                com.campuseats.storage.MealPlanningPreferences(enabledScenes = allowed.toSet()),
            )
        }
        scenes(com.campuseats.storage.MealPlanningScene.DELIVERY)
        composeRule.setContent { CampusEatsApp(container = container) }
        composeRule.waitForTag("topbar_smart_capture").performClick()
        // 仅开启日常场景：开团 / 记订单 / 囤货相关入口不出现，记一餐保留。
        composeRule.waitForTag("quick_add_record_meal").assertIsDisplayed()
        composeRule.onNodeWithTag("quick_add_record_group").assertDoesNotExist()
        composeRule.onNodeWithTag("quick_add_record_order").assertDoesNotExist()
        composeRule.onNodeWithTag("quick_add_add_pantry").assertDoesNotExist()
        composeRule.onNodeWithTag("quick_add_cancel").performClick()

        scenes(com.campuseats.storage.MealPlanningScene.PANTRY)
        composeRule.waitForTag("tab_PANTRY").performClick()
        composeRule.onNodeWithTag("topbar_smart_capture").performClick()
        composeRule.waitForTag("quick_add_add_pantry").assertIsDisplayed()
        composeRule.onNodeWithTag("quick_add_record_group").assertDoesNotExist()
        composeRule.onNodeWithTag("quick_add_cancel").performClick()

        scenes(com.campuseats.storage.MealPlanningScene.GROUP_BUYS)
        composeRule.waitForTag("tab_GROUP_BUYS")
        composeRule.onNodeWithTag("tab_PANTRY").assertDoesNotExist()
        composeRule.onNodeWithTag("tab_TODAY").assertIsSelected()
        composeRule.onNodeWithTag("topbar_smart_capture").performClick()
        composeRule.waitForTag("quick_add_record_group").assertIsDisplayed()
        composeRule.onNodeWithTag("quick_add_record_order").assertIsDisplayed()
        composeRule.onNodeWithTag("quick_add_add_pantry").assertDoesNotExist()
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "w320dp-h720dp-night-xhdpi")
    fun narrowDarkNavigation() = verifyNavigation("dark-320", 1.5f)

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "w360dp-h800dp-notnight-xhdpi")
    fun lightNavigation() = verifyNavigation("light-360", 1f)

    private fun verifyNavigation(name: String, fontScale: Float) {
        runBlocking {
            container.preferencesRepository.updateMealPlanningPreferences(
                MealPlanningPreferences(onboardingCompleted = true),
            )
        }
        lateinit var view: View
        composeRule.setContent {
            view = LocalView.current
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
                CampusEatsApp(container = container)
            }
        }
        val tabs = listOf("TODAY", "GROUP_BUYS", "PANTRY", "MERCHANTS", "PROFILE")
        val bounds = tabs.map { composeRule.waitForTag("tab_$it").assertIsDisplayed().fetchSemanticsNode().boundsInRoot }
        bounds.zipWithNext { a, b -> assertThat(a.right).isAtMost(b.left) }
        composeRule.waitForTag("topbar_smart_capture").assertIsDisplayed()
        composeRule.runOnIdle {
            val image = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            view.draw(Canvas(image))
            val directory = File("build/reports/navigation").apply { mkdirs() }
            File(directory, "$name.png").outputStream().use {
                check(image.compress(Bitmap.CompressFormat.PNG, 100, it))
            }
            image.recycle()
        }
    }

    @Test
    @Config(qualifiers = "w360dp-h640dp")
    fun profileRemainsScrolledWhenDisabledTabsDisappearAndStateRestores() {
        runBlocking { container.preferencesRepository.completeMealPlanningOnboarding() }
        val restoration = StateRestorationTester(composeRule)
        restoration.setContent { CampusEatsApp(container = container) }
        composeRule.waitForTag("tab_PROFILE").performClick()
        composeRule.waitForTag("profile_copy_guide_switch").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("tab_TODAY").performClick()
        composeRule.onNodeWithTag("tab_PROFILE").performClick()
        composeRule.onNodeWithTag("profile_copy_guide_switch").assertIsDisplayed()
        runBlocking {
            container.preferencesRepository.updateMealPlanningPreferences(
                MealPlanningPreferences(enabledScenes = setOf(com.campuseats.storage.MealPlanningScene.DELIVERY)),
            )
        }
        composeRule.waitForCondition("开团与囤货都隐藏") {
            composeRule.onAllNodesWithTag("tab_PANTRY").fetchSemanticsNodes().isEmpty()
        }
        restoration.emulateSavedInstanceStateRestore()
        composeRule.waitForTag("tab_PROFILE").assertIsSelected()
        composeRule.onNodeWithTag("profile_copy_guide_switch").assertIsDisplayed()
    }

    @Test
    fun todayPendingShortcutOverridesPreviousGroupSelection() {
        runBlocking {
            val merchant = container.merchantRepository.createMerchant(
                MerchantDraft(name = "饭团", supplyMode = SupplyMode.CAMPUS_GROUP_MEAL, channels = emptyList()),
            )
            container.groupBuyRepository.upsert(
                GroupBuyActivityDraft(
                    merchantId = merchant.merchant.id,
                    summary = "时间待核实",
                    autoCaptured = true,
                    pendingVerification = true,
                ),
            )
        }
        composeRule.setContent { CampusEatsApp(container = container) }
        composeRule.waitForTag("tab_GROUP_BUYS").performClick()
        composeRule.waitForTag("segment_JOINED").performScrollTo().performClick()
        composeRule.onNodeWithTag("tab_TODAY").performClick()
        composeRule.waitForTag("home_today_action_list").performScrollToNode(hasText("待核实开团"))
        composeRule.waitForText("待核实开团").performScrollTo().performClick()
        composeRule.waitForTag("pending_back").assertIsDisplayed()
        composeRule.waitForText("待核实消息").assertIsDisplayed()
    }

    @Test
    fun tabSwitchAndRestorationKeepIndependentGroupSegmentAndPantryQuery() {
        runBlocking { container.preferencesRepository.completeMealPlanningOnboarding() }
        val restoration = StateRestorationTester(composeRule)
        restoration.setContent { CampusEatsApp(container = container) }
        composeRule.waitForTag("tab_GROUP_BUYS").performClick()
        composeRule.waitForTag("segment_JOINED").performScrollTo().performClick()
        composeRule.onNodeWithTag("tab_PANTRY").performClick()
        composeRule.waitForNode(hasContentDescription("搜索囤货"))
        composeRule.onNode(hasContentDescription("搜索囤货")).performClick()
        composeRule.waitForTag("pantry_search_input").performScrollTo().performTextInput("吐司")
        composeRule.onNodeWithTag("tab_GROUP_BUYS").performClick()
        composeRule.waitForTag("segment_JOINED").assertIsSelected()
        restoration.emulateSavedInstanceStateRestore()
        composeRule.waitForTag("tab_GROUP_BUYS").assertIsSelected()
        composeRule.waitForTag("segment_JOINED").assertIsSelected()
        composeRule.onNodeWithTag("tab_PANTRY").performClick()
        composeRule.waitForTag("pantry_search_input").assertTextContains("吐司")
    }

    @Test
    fun groupAndPantryQuickAddCancelKeepsContextAndWritesNothing() {
        runBlocking { container.preferencesRepository.completeMealPlanningOnboarding() }
        composeRule.setContent { CampusEatsApp(container = container) }
        for (tab in listOf("GROUP_BUYS", "PANTRY")) {
            composeRule.waitForTag("tab_$tab").performClick()
            composeRule.onNodeWithTag("topbar_smart_capture").performClick()
            composeRule.onNodeWithTag("quick_add_cancel").performClick()
            composeRule.waitForTag("tab_$tab").assertIsSelected()
        }
        assertThat(runBlocking { container.mealRecordRepository.observeAllRecords().first() }).isEmpty()
        assertThat(runBlocking { container.groupBuyRepository.observeActivities().first() }).isEmpty()
        assertThat(runBlocking { container.pantryRepository.stockPantryItems() }).isEmpty()
    }

    @Test
    fun topBarQuickAddEntryOpensActionSheetWithCaptureRows() {
        runBlocking { container.preferencesRepository.completeMealPlanningOnboarding() }
        composeRule.setContent {
            CampusEatsApp(container = container)
        }

        // 顶栏常驻全局「+」：只列业务入口，选图 / 拍照 / 粘贴文本等全局识图行已移除。
        composeRule.onNodeWithTag("topbar_smart_capture").performClick()
        composeRule.waitForTag("quick_add_record_meal").assertIsDisplayed()
        composeRule.onNodeWithTag("quick_add_pick_image").assertDoesNotExist()
        composeRule.onNodeWithTag("quick_add_camera").assertDoesNotExist()
        composeRule.onNodeWithTag("quick_add_paste").assertDoesNotExist()
    }

    @Test
    fun merchantDetail_showsAllChannelsAndSupportsSoftDelete() {
        runBlocking {
            container.preferencesRepository.completeMealPlanningOnboarding()
            container.merchantRepository.createMerchant(
                MerchantDraft(
                    name = "测试面包B",
                    aliases = listOf("面包B别名"),
                    supplyMode = SupplyMode.ONLINE_BAKERY,
                    stance = MerchantStance.TO_EXPLORE,
                    noteUrl = "https://example.com/bakery-b",
                    channels = listOf(
                        ChannelEntryDraft(
                            platform = ChannelPlatform.WEIDIAN,
                            label = "微店主店",
                            rawTarget = "https://weidian.com/?userid=20002",
                            isPreferred = true,
                        ),
                        ChannelEntryDraft(
                            platform = ChannelPlatform.MINI_PROGRAM,
                            label = "快团团备用",
                            rawTarget = "#小程序://快团团/demoB2",
                            isPreferred = false,
                        ),
                    ),
                )
            )
        }

        composeRule.setContent {
            CampusEatsApp(container = container)
        }
        composeRule.waitForTag("tab_TODAY")

        // 「商家」Tab 直达商家库后点击商家详情
        composeRule.onNodeWithTag("tab_MERCHANTS").performClick()
        composeRule.waitForText("测试面包B").performScrollTo().performClick()

        // Wait for detail load, verify both channels are displayed and launch preferred Weidian URL
        composeRule.waitForText("微店 · 微店主店").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("小程序 · 快团团备用").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("detail_launch_channel_0").performScrollTo().performClick()

        assertThat(launchPort.openedUris.map { it.uri })
            .contains("https://weidian.com/?userid=20002")

        // Verify feedback snackbar appears and dismisses after short duration
        composeRule.waitForText("正在打开微店")
        composeRule.mainClock.advanceTimeBy(4_500L)
        composeRule.waitForIdle()

        // Soft delete the merchant（低频管理收进更多菜单）
        composeRule.onNodeWithTag("detail_more_menu_button").performClick()
        composeRule.onNodeWithTag("detail_delete_button").performClick()
        composeRule.waitForText("确认删除")
        composeRule.onNodeWithTag("confirm_delete_button").performClick()

        // Wait for return to list and verify merchant is no longer shown
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodesWithText("测试面包B").fetchSemanticsNodes().isEmpty()
        }
        assertThat(composeRule.onAllNodesWithText("测试面包B").fetchSemanticsNodes()).isEmpty()
    }

    @Test
    fun priceCheckPlan_managedFromProfilePlanList() {
        runBlocking { container.preferencesRepository.completeMealPlanningOnboarding() }
        val saved = runBlocking {
            container.priceCheckPlanRepository.upsert(
                PriceCheckPlanDraft(
                    name = "晚饭前比价",
                    triggerMinuteOfDay = 18 * 60,
                    couponUrl = "https://example.com/coupon",
                ),
            )
        }

        composeRule.setContent {
            CampusEatsApp(container = container)
        }

        // 「我的」进入「定时与提醒」：查价计划列表、新建入口、启停开关都在。
        composeRule.onNodeWithTag("tab_PROFILE").performClick()
        composeRule.onNodeWithTag("profile_schedule_reminder").performScrollTo().performClick()
        composeRule.waitForTag("plan_list_create_button")
        composeRule.onNodeWithText("查价计划").assertIsDisplayed()
        composeRule.onNodeWithTag("plan_row_${saved.id}").assertIsDisplayed()
        composeRule.onNodeWithTag("plan_toggle_${saved.id}").performClick()
    }

}
