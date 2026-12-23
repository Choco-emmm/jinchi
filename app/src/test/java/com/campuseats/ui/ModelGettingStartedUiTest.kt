package com.campuseats.ui

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import com.campuseats.core.AppContainer
import com.campuseats.core.VisionSupport
import com.campuseats.parser.ParseMode
import com.campuseats.parser.WatchSourceType
import com.campuseats.storage.MerchantDraft
import com.campuseats.storage.SupplyMode
import com.campuseats.storage.UserPreferencesRepository
import com.campuseats.testutil.FakeClock
import com.campuseats.testutil.FakeExternalLaunchPort
import com.campuseats.testutil.FakeL2Transport
import com.campuseats.testutil.FakeSecretStore
import com.campuseats.testutil.TestFixtures
import com.campuseats.testutil.UiResourceLifecycleRule
import com.campuseats.testutil.uiTestRuleChain
import com.campuseats.testutil.waitForCondition
import com.campuseats.testutil.waitForTag
import com.campuseats.testutil.waitForText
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

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ModelGettingStartedUiTest {
    private val ui = createComposeRule()
    private val resources = UiResourceLifecycleRule()
    private val temp = TemporaryFolder()

    @get:Rule
    val rules = uiTestRuleChain(resources, ui, temp)

    private val transport = FakeL2Transport()
    private val secrets = FakeSecretStore()
    private lateinit var app: AppContainer

    @Before
    fun setUp() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val db = TestFixtures.newInMemoryDb(ApplicationProvider.getApplicationContext())
        resources.prefsScope = scope
        resources.database = db
        app = AppContainer(
            clock = FakeClock(1_760_000_000_000L),
            database = db,
            preferencesRepository = UserPreferencesRepository(TestFixtures.newTestDataStore(temp.root, scope)),
            externalLaunchPort = FakeExternalLaunchPort(),
            secretStoreOverride = secrets,
            l2TransportOverride = transport,
        )
    }

    private fun click(tag: String) {
        ui.waitForTag(tag).performScrollTo().assertIsDisplayed().performSemanticsAction(SemanticsActions.OnClick)
    }

    @Test
    fun freshInstallCanReadLocalHelpSkipAndReturnViaProfile() {
        ui.setContent { CampusEatsApp(app) }
        ui.waitForTag("meal_planning_onboarding_setup").performClick()
        repeat(7) { ui.waitForTag("onboarding_next").performClick() }
        click("onboarding_help")
        ui.onNodeWithText("不配 AI 能做什么？").assertExists()
        ui.onNodeWithText("截图没识别出来怎么办？").performScrollTo().assertIsDisplayed()
        ui.onNodeWithText("跳过，先逛逛").performClick()
        ui.waitForCondition("已跳过新手引导") {
            runBlocking { app.preferencesRepository.observePreferences().first().mealPlanning.onboardingCompleted }
        }
        ui.waitForTag("tab_PROFILE").performClick()
        click("profile_help")
        ui.onNodeWithText("在哪里找功能？").assertExists()
        ui.onNodeWithText("配置 AI 模型").performClick()
        ui.waitForTag("model_key").performScrollTo().assertIsDisplayed()
        assertThat(secrets.read()).isNull()
        assertThat(transport.requests).isEmpty()
    }

    @Test
    fun presetGuidesKeyCreationAndSaveLeavesSourceLocal() {
        runBlocking {
            val shop = app.merchantRepository.createMerchant(
                MerchantDraft(name = "面馆", supplyMode = SupplyMode.CAMPUS_GROUP_MEAL, channels = emptyList()),
            )
            app.watchSourceRepository.save(shop.merchant.id, "午餐群", WatchSourceType.GROUP_CHAT)
        }
        ui.setContent { CampusEatsApp(app) }
        ui.waitForTag("tab_PROFILE").performClick()
        click("profile_byok")
        click("model_preset_qwen")
        ui.onNodeWithTag("model_url").assertDoesNotExist()
        ui.onNodeWithTag("model_key_guide").assertTextContains("阿里云百炼", substring = true)
            .assertTextContains("创建 API Key", substring = true)
        ui.onNodeWithText("可能收费", substring = true).assertExists()
        ui.onNodeWithTag("model_key").performScrollTo().performTextInput("test-credential")
        click("model_save")
        ui.waitForText("配置已保存").performScrollTo().assertIsDisplayed()
        assertThat(secrets.read()).isEqualTo("test-credential")
        assertThat(ui.onAllNodes(hasText("test-credential", substring = true)).fetchSemanticsNodes()).isEmpty()
        assertThat(transport.requests).isEmpty()
        runBlocking {
            val prefs = app.preferencesRepository.observePreferences().first()
            assertThat(prefs.l2ModelName).isEqualTo("qwen-plus")
            assertThat(prefs.visionPrivacyAcknowledged).isFalse()
            assertThat(app.watchSourceRepository.observeAll().first().single().parseMode).isEqualTo(ParseMode.LOCAL_ONLY)
        }
    }

    @Test
    fun exploringAPresetCannotReuseTheSavedKeyOrReplaceCustomSettings() {
        val url = "https://own.example/v1"
        secrets.write("private-credential")
        runBlocking {
            app.preferencesRepository.updateL2Config(url, "private-model")
            app.modelSettingsProbeService.setVisionOverride(url, "private-model", secrets.read(), VisionSupport.NOT_SUPPORTED)
        }
        ui.setContent { CampusEatsApp(app) }
        ui.waitForTag("tab_PROFILE").performClick()
        click("profile_byok")
        // 已保存密钥也不能在默认关闭自动推荐时触发启动请求。
        assertThat(transport.requests).isEmpty()
        click("model_preset_openai")
        ui.onNodeWithTag("model_preset_openai").assertIsSelected()
        click("model_test_connection")
        ui.waitForTag("model_error").assertTextContains("API Key", substring = true)
        click("model_save")
        assertThat(transport.requests).isEmpty()
        click("model_preset_custom")
        ui.onNodeWithTag("model_url").assertTextContains(url)
        ui.onNodeWithTag("model_model").assertTextContains("private-model")
        ui.onNodeWithTag("model_vision_override_not_supported").assertIsSelected()
        click("model_save")
        ui.waitForText("配置已保存")
        assertThat(secrets.read()).isEqualTo("private-credential")
        runBlocking {
            val prefs = app.preferencesRepository.observePreferences().first()
            assertThat(prefs.l2BaseUrl).isEqualTo(url)
            assertThat(prefs.l2ModelName).isEqualTo("private-model")
            assertThat(app.modelSettingsProbeService.currentOverride(url, "private-model", secrets.read()))
                .isEqualTo(VisionSupport.NOT_SUPPORTED)
        }
    }
}
