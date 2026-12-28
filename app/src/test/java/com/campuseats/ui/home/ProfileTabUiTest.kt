package com.campuseats.ui.home

import android.content.Context
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.ui.unit.dp
import androidx.datastore.core.DataStoreFactory
import androidx.datastore.core.okio.OkioStorage
import androidx.datastore.preferences.core.PreferencesSerializer
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.campuseats.core.AppContainer
import com.campuseats.storage.MealPlanningPreferences
import com.campuseats.storage.MealPlanningScene
import com.campuseats.storage.UserLockedProfile
import com.campuseats.storage.UserPreferencesRepository
import com.campuseats.storage.db.CampusEatsDatabase
import com.campuseats.testutil.FakeClock
import com.campuseats.testutil.FakeExternalLaunchPort
import com.campuseats.testutil.UiResourceLifecycleRule
import com.campuseats.testutil.uiTestRuleChain
import com.campuseats.testutil.setThemedContent
import com.campuseats.testutil.waitForCondition
import com.campuseats.testutil.waitForTag
import com.campuseats.testutil.waitForText
import com.campuseats.ui.CampusEatsApp
import com.google.common.truth.Truth.assertThat
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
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
class ProfileTabUiTest {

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
        val prefsDir = tempFolder.newFolder("profile_prefs")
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
            externalLaunchPort = FakeExternalLaunchPort(),
        )
        resourceRule.database = database
        resourceRule.prefsScope = prefsScope
        runBlocking { container.preferencesRepository.completeMealPlanningOnboarding() }
    }

    private fun mountApp() {
        composeRule.setContent { CampusEatsApp(container) }
        composeRule.waitForTag("tab_PROFILE").performClick()
    }

    private fun setScenes(vararg scenes: MealPlanningScene) = runBlocking {
        container.preferencesRepository.updateMealPlanningPreferences(
            MealPlanningPreferences(enabledScenes = scenes.toSet()),
        )
    }

    @Test
    fun greetingShortcutsAndSectionsWithEmptyHistoryKeepNoSampleStats() {
        mountApp()

        composeRule.waitForTag("profile_greeting").assertIsDisplayed()
        composeRule.onNodeWithText("今天也要好好吃饭呀").assertIsDisplayed()

        // 无真实用餐记录时不填示例统计。
        composeRule.onNodeWithTag("profile_stat_meals").assertDoesNotExist()
        composeRule.onNodeWithTag("profile_stat_spent").assertDoesNotExist()
        composeRule.onNodeWithTag("profile_stat_shops").assertDoesNotExist()

        // 快捷入口：用餐记录 / 偏好（居中）/ 取餐点。
        composeRule.onNodeWithText("用餐记录").assertIsDisplayed()
        val ledger = composeRule.waitForTag("profile_meal_ledger").fetchSemanticsNode().boundsInRoot
        val taste = composeRule.waitForTag("taste_profile_entry").fetchSemanticsNode().boundsInRoot
        val pickup = composeRule.waitForTag("profile_pickup_points").fetchSemanticsNode().boundsInRoot
        assertThat(taste.center.x).isGreaterThan(ledger.center.x)
        assertThat(taste.center.x).isLessThan(pickup.center.x)

        // 空数据时手账卡正常展示空提示，作者账号不直接占主「我的」页。
        composeRule.waitForTag("profile_diet_journal").assertIsDisplayed()
        composeRule.onNodeWithTag("profile_journal_empty", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("author_account").assertDoesNotExist()

        // 分区标题：食单 / 常用工具 / 通知与模型 / 数据与偏好 / 关于。
        composeRule.waitForText("食单").performScrollTo().assertIsDisplayed()
        composeRule.waitForText("我的食单").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("创作中心").assertDoesNotExist()
        composeRule.waitForText("常用工具").performScrollTo().assertIsDisplayed()
        composeRule.waitForText("通知与模型").performScrollTo().assertIsDisplayed()
        composeRule.waitForText("数据与偏好").performScrollTo().assertIsDisplayed()
        composeRule.waitForText("关于").performScrollTo().assertIsDisplayed()

        val entries = listOf(
            "profile_my_lists",
            "profile_creator",
            "profile_meal_review",
            "profile_meal_calendar",
            "profile_contact_extraction",
            "profile_contact_report",
            "profile_notify",
            "profile_byok",
            "profile_schedule_reminder",
            "profile_edit",
            "profile_hide_amounts",
            "profile_pool_rules",
            "profile_meal_planning",
            "profile_province",
            "profile_copy_guide",
            "profile_backup",
            "profile_help",
            "profile_privacy",
        )
        entries.forEach { tag ->
            composeRule.onNodeWithTag(tag).performScrollTo().assertIsDisplayed()
        }

        // 已导入食单与备份入口表述清楚。
        composeRule.onNodeWithText("已导入的食单与关注作者，可回到发现页继续浏览").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("个人备份与恢复").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun foodListsSectionShowsMyListsFirstThenSquareWithoutCreatorCenterLabel() {
        composeRule.setThemedContent {
            ProfileTabBody(
                contentPadding = PaddingValues(0.dp),
                onOpenBackup = {},
                onOpenNotifySettings = {},
                onOpenByokSettings = {},
            )
        }

        val section = composeRule.waitForText("食单").fetchSemanticsNode().boundsInRoot
        val creator = composeRule.waitForTag("profile_creator").fetchSemanticsNode().boundsInRoot
        val square = composeRule.waitForTag("profile_my_lists").fetchSemanticsNode().boundsInRoot

        composeRule.onNodeWithText("我的食单").assertIsDisplayed()
        composeRule.onNodeWithText("食单广场").assertIsDisplayed()
        composeRule.onNodeWithText("创作中心").assertDoesNotExist()

        // 「我的食单」在前，「食单广场」在后，两者都在「食单」分区下。
        assertThat(creator.top).isGreaterThan(section.top)
        assertThat(square.top).isGreaterThan(creator.bottom)
    }

    @Test
    fun onboardingEntryAppearsWhenProvidedAndInvokesCallback() {
        var onboardingClicks = 0
        composeRule.setThemedContent {
            ProfileTabBody(
                contentPadding = PaddingValues(0.dp),
                onOpenBackup = {},
                onOpenNotifySettings = {},
                onOpenByokSettings = {},
                onOpenOnboarding = { onboardingClicks++ },
            )
        }

        val tools = composeRule.waitForText("常用工具").performScrollTo().fetchSemanticsNode().boundsInRoot
        composeRule.waitForTag("profile_onboarding").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("新手引导").assertIsDisplayed()
        val onboarding = composeRule.onNodeWithTag("profile_onboarding").fetchSemanticsNode().boundsInRoot
        assertThat(onboarding.top).isGreaterThan(tools.top)

        composeRule.onNodeWithTag("profile_onboarding").performClick()
        assertThat(onboardingClicks).isEqualTo(1)
    }

    @Test
    fun onboardingEntryHiddenWhenCallbackNotProvided() {
        composeRule.setThemedContent {
            ProfileTabBody(
                contentPadding = PaddingValues(0.dp),
                onOpenBackup = {},
                onOpenNotifySettings = {},
                onOpenByokSettings = {},
            )
        }

        composeRule.waitForTag("profile_greeting").assertIsDisplayed()
        composeRule.onNodeWithTag("profile_onboarding").assertDoesNotExist()
        composeRule.onNodeWithText("新手引导").assertDoesNotExist()
    }

    @Test
    fun contactExtractionAndStopShareRequestsMoveToDataAndAboutSections() {
        var extractionClicks = 0
        var reportClicks = 0
        composeRule.setThemedContent {
            ProfileTabBody(
                contentPadding = PaddingValues(0.dp),
                onOpenBackup = {},
                onOpenNotifySettings = {},
                onOpenByokSettings = {},
                onOpenContactExtraction = { extractionClicks++ },
                onOpenContactReport = { reportClicks++ },
            )
        }

        val tools = composeRule.waitForText("常用工具").fetchSemanticsNode().boundsInRoot
        val dataPrefs = composeRule.waitForText("数据与偏好").fetchSemanticsNode().boundsInRoot
        val about = composeRule.waitForText("关于").fetchSemanticsNode().boundsInRoot
        val extraction = composeRule.waitForTag("profile_contact_extraction").fetchSemanticsNode().boundsInRoot
        val report = composeRule.waitForTag("profile_contact_report").fetchSemanticsNode().boundsInRoot

        // 从图文补充联系人归入「数据与偏好」，不再出现在「常用工具」。
        assertThat(extraction.top).isGreaterThan(tools.top)
        assertThat(extraction.top).isGreaterThan(dataPrefs.top)
        // 商家停止分享请求归入「关于」，位于「数据与偏好」之后。
        assertThat(report.top).isGreaterThan(dataPrefs.bottom)
        assertThat(report.top).isGreaterThan(about.top)
        assertThat(composeRule.onNodeWithTag("profile_privacy").fetchSemanticsNode().boundsInRoot.top)
            .isGreaterThan(about.top)

        composeRule.onNodeWithTag("profile_contact_extraction").performScrollTo().performClick()
        composeRule.onNodeWithTag("profile_contact_report").performScrollTo().performClick()
        assertThat(extractionClicks).isEqualTo(1)
        assertThat(reportClicks).isEqualTo(1)
    }

    @Test
    fun shortcutCardsStayEqualHeightWhenTasteProfileHasContent() {
        runBlocking {
            container.tasteProfileRepository.updateUserLocked(
                UserLockedProfile(
                    hardTaboos = listOf("香菜", "葱"),
                    lockedLikes = listOf("奶茶"),
                ),
            )
        }
        mountApp()

        composeRule.waitForText("忌口 2 项 · 偏好 1 项").assertIsDisplayed()
        val ledger = composeRule.waitForTag("profile_meal_ledger").fetchSemanticsNode().boundsInRoot
        val taste = composeRule.waitForTag("taste_profile_entry").fetchSemanticsNode().boundsInRoot
        val pickup = composeRule.waitForTag("profile_pickup_points").fetchSemanticsNode().boundsInRoot

        // 三张入口卡片同排等高：偏好副标题较长时，不把另外两张留在原高度。
        assertThat(ledger.height).isWithin(1f).of(taste.height)
        assertThat(pickup.height).isWithin(1f).of(taste.height)
        assertThat(ledger.top).isWithin(1f).of(taste.top)
        assertThat(pickup.bottom).isWithin(1f).of(taste.bottom)
    }

    @Test
    fun ledgerAndBackupOpenFromProfileAndReturnBack() {
        mountApp()

        composeRule.waitForTag("profile_meal_ledger").performClick()
        composeRule.waitForTag("meal_tab_summary").assertIsDisplayed()
        composeRule.onNodeWithTag("ledger_back").performClick()
        composeRule.waitForTag("profile_greeting").assertIsDisplayed()

        composeRule.waitForTag("profile_backup").performScrollTo().performClick()
        composeRule.waitForTag("import_full_merge_button").performScrollTo().assertIsDisplayed()
        composeRule.onNode(androidx.compose.ui.test.hasContentDescription("返回")).performClick()
        composeRule.waitForTag("profile_greeting").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun deliveryOnlyHidesGroupAndPantryEntriesButKeepsMealAndPreferenceEntries() {
        setScenes(MealPlanningScene.DELIVERY)
        mountApp()

        composeRule.waitForCondition("团购与囤货相关入口隐藏") {
            composeRule.onAllNodesWithTag("profile_pickup_points").fetchSemanticsNodes().isEmpty() &&
                composeRule.onAllNodesWithTag("profile_province").fetchSemanticsNodes().isEmpty() &&
                composeRule.onAllNodesWithTag("profile_notify").fetchSemanticsNodes().isEmpty() &&
                composeRule.onAllNodesWithTag("profile_schedule_reminder").fetchSemanticsNodes().isEmpty()
        }
        composeRule.onNodeWithTag("profile_meal_ledger").assertIsDisplayed()
        composeRule.onNodeWithTag("taste_profile_entry").assertIsDisplayed()
        composeRule.onNodeWithTag("profile_pool_rules").assertIsDisplayed()
    }

    @Test
    fun pantryOnlyHidesMealAndPreferenceEntriesButKeepsReminderEntry() {
        setScenes(MealPlanningScene.PANTRY)
        mountApp()

        composeRule.waitForCondition("日常选餐相关入口隐藏") {
            composeRule.onAllNodesWithTag("profile_meal_ledger").fetchSemanticsNodes().isEmpty() &&
                composeRule.onAllNodesWithTag("taste_profile_entry").fetchSemanticsNodes().isEmpty() &&
                composeRule.onAllNodesWithTag("profile_pool_rules").fetchSemanticsNodes().isEmpty()
        }
        composeRule.onNodeWithTag("profile_notify").assertDoesNotExist()
        composeRule.onNodeWithTag("profile_pickup_points").assertDoesNotExist()
        composeRule.onNodeWithTag("profile_province").assertDoesNotExist()
        composeRule.onNodeWithTag("profile_schedule_reminder").assertIsDisplayed()
    }

    @Test
    fun guestCanSaveTastePreferenceWithoutAuthorLogin() {
        mountApp()

        composeRule.waitForTag("taste_profile_entry").performClick()
        composeRule.waitForTag("taste_profile_screen").assertIsDisplayed()
        // 未登录不弹作者登录窗，可直接维护长期偏好。
        composeRule.onNodeWithText("食单作者登录").assertDoesNotExist()

        composeRule.onNodeWithTag("taste_tabloo_input").performScrollTo().performTextInput("香菜")
        composeRule.onNodeWithTag("taste_tabloo_add").performScrollTo().performClick()

        composeRule.waitForCondition("忌口已写入本地偏好") {
            runBlocking {
                container.tasteProfileRepository.profile().userLocked.hardTaboos.contains("香菜")
            }
        }
        val profile = runBlocking { container.tasteProfileRepository.profile() }
        assertThat(profile.userLocked.hardTaboos).contains("香菜")
    }
}
