package com.campuseats.ui.home

import android.content.Context
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.datastore.core.DataStoreFactory
import androidx.datastore.core.okio.OkioStorage
import androidx.datastore.preferences.core.PreferencesSerializer
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.campuseats.core.AppContainer
import com.campuseats.core.NetworkAvailabilityPort
import com.campuseats.storage.GroupBuyActivityDraft
import com.campuseats.storage.GroupBuyActivityMode
import com.campuseats.storage.MealPlanningPreferences
import com.campuseats.storage.MerchantDraft
import com.campuseats.storage.SupplyMode
import com.campuseats.storage.UserPreferencesRepository
import com.campuseats.storage.db.CampusEatsDatabase
import com.campuseats.testutil.FakeClock
import com.campuseats.testutil.FakeExternalLaunchPort
import com.campuseats.testutil.FakeL2ParserClient
import com.campuseats.testutil.FakeSecretStore
import com.campuseats.testutil.UiResourceLifecycleRule
import com.campuseats.testutil.uiTestRuleChain
import com.campuseats.testutil.waitForCondition
import com.campuseats.testutil.waitForTag
import com.campuseats.ui.CampusEatsApp
import com.campuseats.ui.theme.CampusEatsTheme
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
class FirstCaptureFeedbackUiTest {

    private val composeRule = createComposeRule()
    private val resourceRule = UiResourceLifecycleRule()
    private val tempFolder = TemporaryFolder()

    @get:Rule
    val ruleChain = uiTestRuleChain(resourceRule, composeRule, tempFolder)

    private lateinit var database: CampusEatsDatabase
    private lateinit var clock: FakeClock
    private lateinit var container: AppContainer

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        clock = FakeClock(1_766_000_000_000L)
        database = Room.inMemoryDatabaseBuilder(context, CampusEatsDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val prefsScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val dataStore = DataStoreFactory.create(
            storage = OkioStorage(
                fileSystem = FileSystem.SYSTEM,
                serializer = PreferencesSerializer,
                producePath = { File(tempFolder.newFolder("prefs"), "u06.preferences_pb").toOkioPath() },
            ),
            scope = prefsScope,
        )
        val preferences = UserPreferencesRepository(dataStore, clock)
        container = AppContainer(
            clock = clock,
            database = database,
            preferencesRepository = preferences,
            externalLaunchPort = FakeExternalLaunchPort(),
            secretStoreOverride = FakeSecretStore(),
            l2ClientOverride = FakeL2ParserClient(),
            networkAvailabilityPort = object : NetworkAvailabilityPort {
                override fun isOnline(): Boolean = false
            },
        )
        resourceRule.database = database
        resourceRule.prefsScope = prefsScope
        runBlocking {
            preferences.updateMealPlanningPreferences(
                MealPlanningPreferences(onboardingCompleted = true),
            )
            preferences.finishStartup()
        }
    }

    private suspend fun seedMerchantAndActivity(
        merchantName: String = "老王黄焖鸡",
        activityTitle: String = "今日午餐拼团",
    ): String {
        val merchant = container.merchantRepository.createMerchant(
            MerchantDraft(
                name = merchantName,
                supplyMode = SupplyMode.CAMPUS_GROUP_MEAL,
                channels = emptyList(),
            ),
        )
        val activity = container.groupBuyRepository.upsert(
            GroupBuyActivityDraft(
                merchantId = merchant.merchant.id,
                activityMode = GroupBuyActivityMode.CAMPUS_GROUP_MEAL,
                summary = "$merchantName $activityTitle 11:30 截单",
            ),
        )
        return activity.id
    }

    @Test
    fun firstCaptureShowsOnceNavigatesToActivityAndDoesNotRepeatOnRestart() {
        val activityId = runBlocking {
            val id = seedMerchantAndActivity()
            container.preferencesRepository.recordFirstCapturedGroupBuyActivity(id)
            id
        }

        var generation by mutableIntStateOf(0)
        composeRule.setContent {
            key(generation) {
                CampusEatsApp(container = container)
            }
        }

        composeRule.waitForTag("first_capture_feedback_banner")
        composeRule.onNodeWithText("帮接到第一场开团啦").assertIsDisplayed()
        composeRule.onNodeWithText("已收到 老王黄焖鸡，以后新开团也会自动帮你整理到这里。").assertIsDisplayed()

        // 展示即持久化，避免强制退出重启后重复打扰
        composeRule.waitForCondition("feedbackShown persisted") {
            runBlocking { container.preferencesRepository.observeFirstCapturedGroupBuy().first().feedbackShown }
        }

        // 点击「查看开团」直达对应活动详情
        composeRule.onNodeWithTag("first_capture_feedback_view").performClick()
        composeRule.waitForTag("activity_detail_title")
        assertThat(
            runBlocking { container.groupBuyRepository.getActivity(activityId) },
        ).isNotNull()

        // 模拟应用重启重新挂载：不再重复展示
        composeRule.runOnIdle { generation += 1 }
        composeRule.waitForTag("home_today_action_list")
        assertThat(
            composeRule.onAllNodesWithTag("first_capture_feedback_banner").fetchSemanticsNodes(),
        ).isEmpty()
    }

    @Test
    fun deletedActivitySuppressesBannerWithoutDeadJump() {
        runBlocking {
            container.preferencesRepository.recordFirstCapturedGroupBuyActivity("missing-activity-id")
        }

        composeRule.setContent {
            CampusEatsApp(container = container)
        }

        composeRule.waitForTag("home_today_action_list")
        composeRule.waitForCondition("missing activity marked shown") {
            runBlocking { container.preferencesRepository.observeFirstCapturedGroupBuy().first().feedbackShown }
        }
        assertThat(
            composeRule.onAllNodesWithTag("first_capture_feedback_banner").fetchSemanticsNodes(),
        ).isEmpty()
    }

    @Test
    fun dismissClosesBannerAndPersistsShownState() {
        runBlocking {
            val id = seedMerchantAndActivity()
            container.preferencesRepository.recordFirstCapturedGroupBuyActivity(id)
        }

        composeRule.setContent {
            CampusEatsApp(container = container)
        }

        composeRule.waitForTag("first_capture_feedback_banner")
        composeRule.onNodeWithTag("first_capture_feedback_dismiss").performClick()
        composeRule.waitForIdle()

        assertThat(
            composeRule.onAllNodesWithTag("first_capture_feedback_banner").fetchSemanticsNodes(),
        ).isEmpty()
        assertThat(
            runBlocking { container.preferencesRepository.observeFirstCapturedGroupBuy().first().feedbackShown },
        ).isTrue()
    }

    @Test
    fun noRealCaptureDoesNotShowBanner() {
        runBlocking {
            seedMerchantAndActivity()
        }

        composeRule.setContent {
            CampusEatsApp(container = container)
        }

        composeRule.waitForTag("home_today_action_list")
        assertThat(
            composeRule.onAllNodesWithTag("first_capture_feedback_banner").fetchSemanticsNodes(),
        ).isEmpty()
    }

    @Test
    @Config(sdk = [35], qualifiers = "w320dp-h740dp")
    fun bannerStaysReachableOnNarrowScreenLargeFontAndDarkTheme() {
        var viewed = 0
        var dismissed = 0
        composeRule.setContent {
            val base = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(base.density, fontScale = 1.4f),
            ) {
                CampusEatsTheme(darkTheme = true) {
                    FirstCaptureFeedbackBanner(
                        activityTitle = "超长商家名测试大学城三饭堂手工现做黄焖鸡米饭拼团",
                        onViewActivity = { viewed += 1 },
                        onDismiss = { dismissed += 1 },
                    )
                }
            }
        }

        composeRule.onNodeWithTag("first_capture_feedback_banner").assertIsDisplayed()
        composeRule.onNodeWithTag("first_capture_feedback_view").assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("first_capture_feedback_dismiss").assertIsDisplayed().performClick()

        assertThat(viewed).isEqualTo(1)
        assertThat(dismissed).isEqualTo(1)
    }
}
