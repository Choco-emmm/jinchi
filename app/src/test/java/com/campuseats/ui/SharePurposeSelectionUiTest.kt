package com.campuseats.ui

import android.content.Context
import android.net.Uri
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.core.app.ActivityOptionsCompat
import androidx.test.core.app.ApplicationProvider
import com.campuseats.capture.MealPhotoPort
import com.campuseats.core.AppContainer
import com.campuseats.core.NetworkAvailabilityPort
import com.campuseats.core.VisionMode
import com.campuseats.core.VisionSupport
import com.campuseats.storage.MealPlanningPreferences
import com.campuseats.storage.MealPlanningScene
import com.campuseats.storage.UserPreferencesRepository
import com.campuseats.testutil.FakeClock
import com.campuseats.testutil.FakeExternalLaunchPort
import com.campuseats.testutil.FakeL2ParserClient
import com.campuseats.testutil.FakeOcrEngine
import com.campuseats.testutil.FakeSecretStore
import com.campuseats.testutil.TestFixtures
import com.campuseats.testutil.UiResourceLifecycleRule
import com.campuseats.testutil.uiTestRuleChain
import com.campuseats.testutil.waitForNode
import com.campuseats.testutil.waitForTag
import com.campuseats.testutil.waitForText
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h900dp")
class SharePurposeSelectionUiTest {

    private val compose = createComposeRule()
    private val resources = UiResourceLifecycleRule()
    private val temp = TemporaryFolder()
    @get:Rule val rules = uiTestRuleChain(resources, compose, temp)

    private val context get() = ApplicationProvider.getApplicationContext<Context>()

    private fun buildContainer(
        ocr: FakeOcrEngine = FakeOcrEngine(text = ""),
        l2Client: FakeL2ParserClient? = null,
        online: Boolean = l2Client != null,
        photoPort: MealPhotoPort? = null,
    ): AppContainer {
        val db = TestFixtures.newInMemoryDb(context)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        resources.database = db
        resources.prefsScope = scope
        val prefs = UserPreferencesRepository(TestFixtures.newTestDataStore(temp.newFolder(), scope))
        if (l2Client != null) {
            runBlocking {
                prefs.updateL2Config("https://example.test", "demo-vision")
                prefs.markVisionPrivacyAcknowledged()
                prefs.setVisionMode(VisionMode.AUTO)
            }
        }
        val container = AppContainer(
            clock = FakeClock(1_760_000_000_000L),
            database = db,
            preferencesRepository = prefs,
            externalLaunchPort = FakeExternalLaunchPort(),
            ocrEngine = ocr,
            l2ClientOverride = l2Client,
            secretStoreOverride = if (l2Client != null) FakeSecretStore("test-key") else FakeSecretStore(null),
            imageDataUrlProvider = { "data:image/jpeg;base64,TEST" },
            networkAvailabilityPort = object : NetworkAvailabilityPort {
                override fun isOnline(): Boolean = online
            },
            mealPhotoPort = photoPort,
        )
        if (l2Client != null) {
            runBlocking {
                container.modelSettingsProbeService.setVisionOverride(
                    baseUrl = "https://example.test",
                    modelName = "demo-vision",
                    apiKey = "test-key",
                    support = VisionSupport.SUPPORTED,
                )
            }
        }
        return container
    }

    private fun passthroughPhotoPort() = object : MealPhotoPort {
        override suspend fun importCompressed(imageUri: String): String = imageUri
    }

    @Test
    fun sharedImageShowsPreviewBeforeAnyModelCallAndFiltersByScene() {
        val model = FakeL2ParserClient(Result.success("""{"intent":"ORDER","confidence":0.99}"""))
        val ocr = FakeOcrEngine(text = "")
        val container = buildContainer(ocr = ocr, l2Client = model, online = true)
        var sharedImages by mutableStateOf<List<String>>(emptyList())

        compose.setContent {
            CampusEatsApp(
                container = container,
                sharedImageUris = sharedImages,
                onSharedImagesConsumed = { sharedImages = emptyList() },
            )
        }
        compose.waitForIdle()

        sharedImages = listOf("content://demo/wechat-shot.png")
        compose.waitForTag("capture_kind_picker")
        compose.onNodeWithTag("capture_preview_image").assertIsDisplayed()
        compose.onNodeWithText("已收到 1 张图片").assertIsDisplayed()
        for (tag in listOf(
            "capture_kind_favorites",
            "capture_kind_group_list",
            "capture_kind_group_buy",
            "capture_kind_order",
            "capture_kind_pantry",
            "capture_kind_meal",
            "capture_kind_auto",
        )) {
            compose.onNodeWithTag(tag).assertExists()
        }
        assertThat(model.calls).isEmpty()
        assertThat(ocr.requestedUris).isEmpty()

        compose.onNodeWithTag("capture_kind_cancel").performScrollTo().performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("capture_kind_picker").assertDoesNotExist()

        runBlocking {
            container.preferencesRepository.updateMealPlanningPreferences(
                MealPlanningPreferences(enabledScenes = setOf(MealPlanningScene.GROUP_BUYS)),
            )
        }
        compose.waitForIdle()

        sharedImages = listOf("content://demo/wechat-shot.png")
        compose.waitForTag("capture_kind_picker")
        compose.onNodeWithTag("capture_kind_favorites").assertExists()
        compose.onNodeWithTag("capture_kind_group_list").assertExists()
        compose.onNodeWithTag("capture_kind_group_buy").assertExists()
        compose.onNodeWithTag("capture_kind_order").assertExists()
        compose.onNodeWithTag("capture_kind_auto").assertExists()
        compose.onNodeWithTag("capture_kind_pantry").assertDoesNotExist()
        compose.onNodeWithTag("capture_kind_meal").assertDoesNotExist()
        assertThat(model.calls).isEmpty()
    }

    @Test
    @Config(sdk = [35], qualifiers = "w320dp-h470dp")
    fun sameScreenshotEntersDifferentPrefillFlowsWithoutClassifierOverrideAndNoWritesOnSwitchOrCancel() {
        val screenshot = "content://demo/same-group-shot.png"
        val model = FakeL2ParserClient().apply {
            script = listOf(
                Result.success("""{"merchantName":"老张轻食","summary":"今日午餐轻食开团","cutoff":"11:30"}"""),
                Result.success("老张轻食东区群"),
                Result.success("商家：老张轻食\n品名：鸡胸肉沙拉\n实付：22.5"),
            )
        }
        val container = buildContainer(
            l2Client = model,
            online = true,
            photoPort = passthroughPhotoPort(),
        )
        var sharedImages by mutableStateOf<List<String>>(emptyList())

        compose.setContent {
            CampusEatsApp(
                container = container,
                sharedImageUris = sharedImages,
                onSharedImagesConsumed = { sharedImages = emptyList() },
            )
        }
        compose.waitForIdle()

        // 1. 同一张图先选「识别开团活动」：直达开团活动预填，不做自动意图分类。
        sharedImages = listOf(screenshot)
        compose.waitForTag("capture_kind_picker")
        compose.onNodeWithTag("capture_kind_group_buy").performClick()
        compose.waitForNode(hasText("老张轻食", substring = true))
        assertThat(model.calls).hasSize(1)

        // 2. 改选为「绑定发团来源」：沿用同一张图进入群列表绑定预览，取消不写入。
        compose.waitForTag("capture_change_purpose").performClick()
        compose.waitForTag("capture_kind_picker")
        compose.onNodeWithTag("capture_kind_group_list").performClick()
        compose.waitForText("从微信群列表截图导入")
        compose.waitForTag("group_list_name_0")
        compose.onNodeWithTag("group_list_cancel").performClick()
        compose.waitForIdle()

        // 3. 同一张图再选「记一餐」：直达记一餐预填，返回不写入。
        sharedImages = listOf(screenshot)
        compose.waitForTag("capture_kind_picker")
        compose.onNodeWithTag("capture_kind_meal").performClick()
        compose.waitForTag("capture_order_0")
        compose.onNodeWithTag("capture_back").performClick()
        compose.waitForIdle()

        assertThat(runBlocking { container.groupBuyRepository.observeActivities().first() }).isEmpty()
        assertThat(runBlocking { container.watchSourceRepository.observeAll().first() }).isEmpty()
        assertThat(runBlocking { container.mealRecordRepository.observeAllRecords().first() }).isEmpty()
        assertThat(runBlocking { container.merchantRepository.observeMerchants().first() }).isEmpty()
    }

    @Test
    fun offlineSharedTextShowsPreviewHandlesSmartAutoFallbackAndAllowsExplicitSwitchWithoutWriting() {
        val container = buildContainer(online = false)
        var sharedText by mutableStateOf<String?>(null)

        compose.setContent {
            CampusEatsApp(
                container = container,
                sharedText = sharedText,
                onSharedTextConsumed = { sharedText = null },
            )
        }
        compose.waitForIdle()

        val rawText = "美团收藏\n半糖烘焙\n订单已完成\n商品费用\n半糖烘焙 >\n共1件\n吐司\n合计 ¥15\n实付 ¥12"
        sharedText = rawText
        compose.waitForTag("capture_kind_picker")
        compose.onNodeWithTag("capture_preview_text").assertIsDisplayed()
        compose.onNodeWithTag("capture_kind_group_list").assertDoesNotExist()
        compose.onNodeWithTag("capture_kind_pantry").assertDoesNotExist()

        // 离线主动点「智能判断」：留在用途面板提示本地识别，不误写。
        compose.onNodeWithTag("capture_kind_auto").performClick()
        compose.waitForNode(hasText("当前使用本地识别，请先选择用途。") and hasAnyAncestor(hasTestTag("capture_kind_picker")))

        // 指定「添加或更新商家」进入收藏商家预览，再改选为「记一餐」，返回不写入。
        compose.onNodeWithTag("capture_kind_favorites").performClick()
        compose.waitForTag("favorites_summary")
        compose.waitForTag("capture_change_purpose").performClick()
        compose.waitForTag("capture_kind_meal").performClick()
        compose.waitForTag("capture_order_0")
        compose.onNodeWithTag("capture_back").performClick()
        compose.waitForIdle()

        assertThat(runBlocking { container.merchantRepository.observeMerchants().first() }).isEmpty()
        assertThat(runBlocking { container.mealRecordRepository.observeAllRecords().first() }).isEmpty()
    }

    @Test
    fun recognitionFailureShowsRechooseWithoutWritingAndReopensOriginalPreview() {
        val model = FakeL2ParserClient(Result.failure(IllegalStateException("服务暂时不可用")))
        val container = buildContainer(l2Client = model, online = true)
        runBlocking {
            container.preferencesRepository.setVisionMode(VisionMode.AI_ONLY)
        }
        var sharedImages by mutableStateOf<List<String>>(emptyList())

        compose.setContent {
            CampusEatsApp(
                container = container,
                sharedImageUris = sharedImages,
                onSharedImagesConsumed = { sharedImages = emptyList() },
            )
        }
        compose.waitForIdle()

        sharedImages = listOf("content://demo/fail.png")
        compose.waitForTag("capture_kind_picker")
        compose.onNodeWithTag("capture_kind_group_buy").performClick()
        compose.waitForText("识别失败，可重试或改选用途")
        compose.onNodeWithTag("capture_task_change_purpose").performClick()
        compose.waitForTag("capture_kind_picker")
        compose.onNodeWithText("已收到 1 张图片").assertIsDisplayed()
        compose.onNodeWithTag("capture_kind_cancel").performScrollTo().performClick()
        compose.waitForIdle()

        assertThat(runBlocking { container.groupBuyRepository.observeActivities().first() }).isEmpty()
    }

    @Test
    @Config(sdk = [35], qualifiers = "w320dp-h470dp")
    fun inAppPlusFallbackSupportsPastingTextAndPickingImageWhenWechatHasNoDirectEntry() {
        val ocr = FakeOcrEngine(text = "东区老张轻食群")
        val container = buildContainer(ocr = ocr, online = false, photoPort = passthroughPhotoPort())
        runBlocking { container.preferencesRepository.completeMealPlanningOnboarding() }
        val pickedUri = Uri.parse("content://demo/picked-group-list.png")
        val owner = object : ActivityResultRegistryOwner {
            override val activityResultRegistry = object : ActivityResultRegistry() {
                override fun <I, O> onLaunch(
                    requestCode: Int,
                    contract: ActivityResultContract<I, O>,
                    input: I,
                    options: ActivityOptionsCompat?,
                ) {
                    @Suppress("UNCHECKED_CAST")
                    dispatchResult(requestCode, pickedUri as O)
                }
            }
        }

        compose.setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides owner) {
                CampusEatsApp(container = container)
            }
        }
        compose.waitForIdle()

        // 路径 1：顶栏「+」先选「记一餐」再粘贴文本。
        compose.waitForTag("topbar_smart_capture").performClick()
        compose.waitForTag("purpose_meal").performClick()
        compose.onNodeWithTag("smart_capture_paste").performClick()
        compose.waitForTag("quick_import_input")
            .performTextInput("订单已完成\n商品费用\n幸福小院 >\n共1件\n卤肉饭\n合计 ¥16\n实付 ¥13.5")
        compose.onNodeWithTag("quick_import_parse").performClick()
        compose.waitForNode(hasTestTag("capture_order_0") and hasText("幸福小院"))
        compose.onNodeWithTag("capture_back").performClick()
        compose.waitForIdle()

        // 路径 2：顶栏「+」先选「绑定发团来源」再从相册选图。
        compose.waitForTag("topbar_smart_capture").performClick()
        compose.waitForTag("purpose_group_list").performClick()
        compose.onNodeWithTag("smart_capture_paste").assertDoesNotExist()
        compose.onNodeWithTag("smart_capture_pick").performClick()
        compose.waitForText("从微信群列表截图导入")
        compose.waitForTag("group_list_name_0")
        compose.onNodeWithTag("group_list_cancel").performClick()
        compose.waitForIdle()

        assertThat(runBlocking { container.mealRecordRepository.observeAllRecords().first() }).isEmpty()
        assertThat(runBlocking { container.watchSourceRepository.observeAll().first() }).isEmpty()
    }

    @Test
    fun sharedPersonalBackupJsonIsBlockedFromSmartCapture() {
        val model = FakeL2ParserClient(Result.success("""{"intent":"FAVORITES","confidence":0.99}"""))
        val container = buildContainer(l2Client = model, online = true)
        val personalBackupJson = runBlocking {
            container.backupService.encode(container.backupService.exportFull())
        }
        var sharedText by mutableStateOf<String?>(null)

        compose.setContent {
            CampusEatsApp(
                container = container,
                sharedText = sharedText,
                onSharedTextConsumed = { sharedText = null },
            )
        }
        compose.waitForIdle()

        sharedText = personalBackupJson
        compose.waitForText("这是个人备份，请从导入全量备份打开")
        compose.onNodeWithTag("capture_kind_picker").assertDoesNotExist()
        assertThat(model.calls).isEmpty()
        assertThat(runBlocking { container.merchantRepository.observeMerchants().first() }).isEmpty()
    }

    @Test
    @Config(sdk = [35], qualifiers = "w320dp-h470dp")
    fun pastedPersonalBackupJsonIsBlockedFromSmartCapture() {
        val model = FakeL2ParserClient(Result.success("""{"intent":"FAVORITES","confidence":0.99}"""))
        val container = buildContainer(l2Client = model, online = true)
        runBlocking { container.preferencesRepository.completeMealPlanningOnboarding() }
        // 粘贴入口只校验备份 JSON 的识别标记，避免把整份备份逐字灌进输入框拖慢 Compose 文本测量。
        val personalBackupJson = """{"schemaVersion":1,"exportedAtEpochMillis":1,"mode":"FULL"}"""

        compose.setContent {
            CampusEatsApp(container = container)
        }
        compose.waitForIdle()

        compose.waitForTag("topbar_smart_capture").performClick()
        compose.waitForTag("smart_capture_paste").performClick()
        compose.waitForTag("quick_import_input").performTextInput(personalBackupJson)
        compose.onNodeWithTag("quick_import_parse").performClick()
        compose.waitForText("这是个人备份，请从导入全量备份打开")
        compose.onNodeWithTag("capture_kind_picker").assertDoesNotExist()
        assertThat(model.calls).isEmpty()
        assertThat(runBlocking { container.merchantRepository.observeMerchants().first() }).isEmpty()
    }

    @Test
    fun userCanProactivelyChooseSmartAutoClassificationAfterPreview() {
        val model = FakeL2ParserClient().apply {
            script = listOf(
                Result.success("""{"intent":"MEAL","confidence":0.95}"""),
                Result.success("商家：半糖烘焙\n品名：核桃吐司\n实付：18.5"),
            )
        }
        val container = buildContainer(l2Client = model, online = true)
        var sharedImages by mutableStateOf<List<String>>(emptyList())

        compose.setContent {
            CampusEatsApp(
                container = container,
                sharedImageUris = sharedImages,
                onSharedImagesConsumed = { sharedImages = emptyList() },
            )
        }
        compose.waitForIdle()

        sharedImages = listOf("content://demo/auto-meal.png")
        compose.waitForTag("capture_kind_picker")
        assertThat(model.calls).isEmpty()

        compose.onNodeWithTag("capture_kind_auto").performClick()
        compose.waitForTag("capture_order_0")
        assertThat(model.calls).hasSize(2)
        compose.onNodeWithTag("capture_back").performClick()
        compose.waitForIdle()
        assertThat(runBlocking { container.mealRecordRepository.observeAllRecords().first() }).isEmpty()
    }
}
