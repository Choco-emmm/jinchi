package com.campuseats.ui.pantry

import com.campuseats.ui.components.FoodArtTags
import android.app.Activity
import android.content.Context
import android.net.Uri
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasText
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.performScrollToNode
import com.campuseats.testutil.waitForNode
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.core.app.ActivityOptionsCompat
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.campuseats.core.AppContainer
import com.campuseats.core.NetworkAvailabilityPort
import com.campuseats.core.VisionEnvironment
import com.campuseats.core.VisionSupport
import com.campuseats.capture.MealPhotoPort
import com.campuseats.order.OrderPrefill
import com.campuseats.order.OrderPrefillItem
import com.campuseats.order.OrderRecognitionService
import com.campuseats.storage.MerchantDraft
import com.campuseats.storage.PantryItemDraft
import com.campuseats.storage.PantryStorageType
import com.campuseats.storage.SupplyMode
import com.campuseats.storage.UserPreferencesRepository
import com.campuseats.storage.db.CampusEatsDatabase
import com.campuseats.testutil.FakeClock
import com.campuseats.testutil.FakeExternalLaunchPort
import com.campuseats.testutil.FakeL2ParserClient
import com.campuseats.testutil.FakeSecretStore
import com.campuseats.testutil.TestFixtures
import com.campuseats.testutil.UiResourceLifecycleRule
import com.campuseats.testutil.setThemedContent
import com.campuseats.testutil.uiTestRuleChain
import com.campuseats.testutil.waitForCondition
import com.campuseats.testutil.waitForTag
import com.campuseats.testutil.waitForText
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

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PantryScreenshotImportUiTest {

    private val composeRule = createComposeRule()
    private val resourceRule = UiResourceLifecycleRule()
    private val tempFolder = TemporaryFolder()

    @get:Rule
    val ruleChain = uiTestRuleChain(resourceRule, composeRule, tempFolder)

    private lateinit var database: CampusEatsDatabase
    private lateinit var container: AppContainer
    private lateinit var l2: FakeL2ParserClient
    private var merchantId: String = ""
    private val picker = ImagePicker()

    private companion object {
        const val TODAY = 20_000
    }

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        database = Room.inMemoryDatabaseBuilder(context, CampusEatsDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val prefsScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val dataStore = TestFixtures.newTestDataStore(tempFolder.newFolder("import_pantry_prefs"), prefsScope)
        l2 = FakeL2ParserClient(Result.success(""))
        container = AppContainer(
            clock = FakeClock(1_760_000_000_000L),
            database = database,
            preferencesRepository = UserPreferencesRepository(dataStore),
            externalLaunchPort = FakeExternalLaunchPort(),
            l2ClientOverride = l2,
            // 图片和模型均为内存替身，避免真实 IO 线程与 Robolectric 虚拟时钟竞争。
            orderImageDispatcher = Dispatchers.Unconfined,
            secretStoreOverride = FakeSecretStore("test-key"),
            imageDataUrlProvider = { "data:image/jpeg;base64,TEST" },
            networkAvailabilityPort = object : NetworkAvailabilityPort {
                override fun isOnline(): Boolean = true
            },
            mealPhotoPort = object : MealPhotoPort {
                override suspend fun importCompressed(imageUri: String) =
                    tempFolder.newFile().apply { writeText(imageUri) }.absolutePath
            },
        )
        resourceRule.database = database
        resourceRule.prefsScope = prefsScope

        runBlocking {
            container.preferencesRepository.completeMealPlanningOnboarding()
            merchantId = container.merchantRepository.createMerchant(
                MerchantDraft(
                    name = "面包房",
                    supplyMode = SupplyMode.ONLINE_BAKERY,
                    channels = emptyList(),
                ),
            ).merchant.id
        }
    }

    private fun allItems() = runBlocking { database.pantryItemDao().getAll() }

    private fun configureVision() = runBlocking {
        // 先登记人工能力标记，再写偏好，避免 produceState 在标记落地前缓存 UNKNOWN。
        container.modelSettingsProbeService.setVisionOverride(
            baseUrl = "https://example.test",
            modelName = "demo-vision",
            apiKey = "test-key",
            support = VisionSupport.SUPPORTED,
        )
        with(container.preferencesRepository) {
            updateL2Config("https://example.test", "demo-vision")
            markVisionPrivacyAcknowledged()
            setAiVisionEnabled(true)
        }
    }

    private class ImagePicker : ActivityResultRegistry(), ActivityResultRegistryOwner {
        override val activityResultRegistry get() = this
        var pending: Int? = null

        override fun <I, O> onLaunch(
            requestCode: Int, contract: ActivityResultContract<I, O>, input: I, options: ActivityOptionsCompat?,
        ) {
            assertThat(input).isEqualTo("image/*")
            check(pending == null)
            pending = requestCode
        }

        fun finish(image: String?) {
            val request = checkNotNull(pending)
            pending = null
            val delivered = if (image == null) dispatchResult(request, Activity.RESULT_CANCELED, null)
            else dispatchResult(request, Uri.parse(image))
            check(delivered) { "选图请求已失效" }
        }
    }

    private fun checkImportedStock(summary: String) {
        // 两次导入都有吐司。先等食品柜刷新，再滚到懒加载网格末尾核对汇总。
        val shelf = SemanticsMatcher.keyIsDefined(SemanticsActions.ScrollToIndex)
        composeRule.waitForNode(shelf and hasAnyDescendant(hasTestTag("pantry_add_button")) and hasAnyDescendant(hasText("吐司")))
        composeRule.onNode(shelf).performScrollToNode(hasText(summary))
        composeRule.onNodeWithText(summary).assertIsDisplayed()
        composeRule.onNode(shelf).performScrollToNode(hasTestTag("pantry_add_button"))
    }

    private fun startScreenshotImport() {
        composeRule.onNodeWithContentDescription("更多").performScrollTo().assertIsDisplayed().performClick()
        composeRule.waitForTag("pantry_import_button").performScrollTo()
            .assertTextContains("截图识别").assertIsDisplayed().assertIsEnabled().performClick()
    }

    private fun openPantry() {
        composeRule.setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides picker) {
                CampusEatsApp(container = container)
            }
        }
        composeRule.waitForTag("tab_PANTRY").performClick()
        composeRule.waitForTag("pantry_add_button").assertTextContains("添加").assertIsDisplayed()
    }

    @Test
    fun cancelScreenshotPickerStaysOnHistoryWithoutOpeningChecklist() {
        configureVision()
        openPantry()
        composeRule.onNodeWithTag("pantry_partition_history").performClick()
        startScreenshotImport()
        composeRule.onNodeWithTag("pantry_import_cancel").assertDoesNotExist()
        composeRule.runOnIdle { picker.finish(null) }
        composeRule.onNodeWithTag("pantry_partition_history").assertIsSelected()
        composeRule.onNodeWithTag("pantry_import_cancel").assertDoesNotExist()
        assertThat(allItems()).isEmpty()
    }

    @Test
    fun unavailableAiOnlyShowsSettingsAndKeepsManualEntryAvailable() {
        runBlocking {
            container.preferencesRepository.setAiVisionEnabled(true)
            container.preferencesRepository.markVisionPrivacyAcknowledged()
        }
        openPantry()
        // EntryDisabled 时识图入口收在「更多」面板内，保持可点击并弹出引导；手动入库入口不受影响。
        startScreenshotImport()
        composeRule.waitForTag("vision_guide_open_settings").assertIsDisplayed()
        composeRule.onNodeWithTag("vision_guide_later").performClick()
        composeRule.onNodeWithTag("pantry_add_button").performClick()
        composeRule.waitForTag("pantry_name_input").assertExists()
        assertThat(picker.pending).isNull()
    }

    @Test
    fun manualEntryKeepsPrivateSourceWhenAppendingAMatchedScreenshot() {
        configureVision()
        openPantry()
        composeRule.onNodeWithTag("pantry_add_button").performClick()
        composeRule.waitForTag("pantry_name_input").performTextInput("核桃")
        assertThat(picker.pending).isNull()
        composeRule.onNodeWithTag("pantry_source_label_input").performScrollTo()
            .assertTextContains("老家寄的", substring = true)
            .performTextInput("老妈寄的")

        l2.response = Result.success(
            """{"merchantName":"面包房","items":[{"name":"吐司","quantity":1,"unitPriceCents":800}]}""",
        )
        click("pantry_import_scan")
        composeRule.runOnIdle { picker.finish("content://demo/extra") }
        composeRule.waitForTag("pantry_import_name_1").assertTextContains("吐司")
        composeRule.onNodeWithTag("pantry_source_label_input").assertTextContains("老妈寄的")
        click("pantry_save_button")
        checkImportedStock("2 件 · 2 批")
        val items = allItems()
        assertThat(items.map { it.itemName }).containsExactly("核桃", "吐司")
        items.forEach {
            assertThat(it.merchantId).isNull()
            assertThat(it.sourceLabel).isEqualTo("老妈寄的")
        }
        assertThat(runBlocking { container.merchantRepository.observeMerchants().first() }).hasSize(1)
    }

    @Test
    fun pickedScreenshotPrefillsOnceAndRetryKeepsEditsWithoutDuplicateBatches() {
        configureVision()
        openPantry()
        l2.response = Result.success(
            """{"items":[{"name":"贝果","quantity":2,"unitPriceCents":1200}]}""",
        )
        pickAndCheckFirstRow("content://demo/first", "贝果")
        composeRule.onNodeWithTag("pantry_import_name_0").performTextReplacement("红豆贝果")

        l2.response = Result.failure(IllegalStateException("识别异常"))
        click("pantry_import_scan")
        composeRule.runOnIdle { picker.finish("content://demo/second") }
        composeRule.waitForText("识别异常；可重试或继续手动填写。")
        assertThat(allItems()).isEmpty()
        l2.response = Result.success(
            """{"items":[{"name":"吐司","quantity":1,"unitPriceCents":800}]}""",
        )
        click("pantry_import_scan")
        composeRule.runOnIdle { picker.finish("content://demo/second") }
        composeRule.waitForTag("pantry_import_name_1").assertTextContains("吐司")
        composeRule.onNodeWithText("识别异常；可重试或继续手动填写。").assertDoesNotExist()
        composeRule.onNodeWithTag("pantry_import_name_0").assertTextContains("红豆贝果")
        click("pantry_import_confirm")
        checkImportedStock("3 件 · 2 批")

        click("tab_GROUP_BUYS")
        click("tab_PANTRY")
        checkImportedStock("3 件 · 2 批")
        pickAndCheckFirstRow("content://demo/second", "吐司")
        click("pantry_import_confirm")
        composeRule.waitForText("这张截图里的商品还有在库记录，没有重复添加；可编辑现有条目，或在现货列表把这张截图对应的全部批次删除后再重新识别")
        composeRule.onNodeWithTag("pantry_import_cancel").performClick()
        assertThat(allItems().map { it.itemName }).containsExactly("红豆贝果", "吐司")
    }

    private fun pickAndCheckFirstRow(uri: String, expectedName: String) {
        startScreenshotImport()
        composeRule.runOnIdle { picker.finish(uri) }
        composeRule.waitForTag("pantry_import_confirm")
        waitForRecognition("pantry_import_name_0")
        composeRule.onNodeWithTag("pantry_import_name_0").performScrollTo().assertIsDisplayed()
            .assertTextContains(expectedName)
        composeRule.onNodeWithTag("pantry_import_confirm").assertIsEnabled()
    }

    // IO completion is posted to Compose's frame clock; advance frames even when the dialog is otherwise idle.
    private fun waitForRecognition(tag: String) {
        composeRule.waitForCondition("AI 识图结果: $tag", timeoutMillis = 30_000L) {
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            composeRule.mainClock.advanceTimeByFrame()
            composeRule.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun click(tag: String) {
        val node = composeRule.onNodeWithTag(tag)
        if (tag.startsWith("pantry_import_") && tag != "pantry_import_confirm" && !tag.contains("merchant_new") && !tag.contains("quick_create")) node.performScrollTo()
        node.performClick()
    }

    private fun typeField(tag: String, value: String) {
        composeRule.onNodeWithTag(tag).performTextClearance()
        composeRule.onNodeWithTag(tag).performTextInput(value)
    }

    private fun mount(
        prefill: OrderPrefill,
        onQuickCreate: (suspend (String, SupplyMode) -> String?)? = null,
        onConfirm: suspend (List<PantryItemDraft>) -> Unit,
    ) {
        val merchants = runBlocking { container.merchantRepository.observeMerchants().first() }
        composeRule.setThemedContent {
            PantryScreenshotImportDialog(
                merchants = merchants,
                todayEpochDay = TODAY,
                recognition = null,
                photoPort = null,
                visionDecision = null,
                onOpenAiSettings = {},
                onDismiss = {},
                onConfirm = onConfirm,
                onQuickCreateMerchant = onQuickCreate,
                initialPrefill = prefill,
            )
        }
    }

    private fun prefill(vararg items: OrderPrefillItem) = OrderPrefill(items = items.toList())

    @Test
    fun screenshotSpecGuidesPreviewWithoutChangingPurchaseOrSendingExtraContext() {
        val image = "data:image/jpeg;base64,YWJj"
        val client = FakeL2ParserClient(Result.success(
            """{"merchantName":"面包房","items":[{"name":"111","quantity":2,"unitPriceCents":1200,
                "foodType":"米堡","flavor":"青苹果","specText":"青苹果米堡"}]}""",
        ))
        val recognition = OrderRecognitionService(
            l2Client = client,
            clock = FakeClock(1_760_000_000_000L),
            resolveVision = {
                VisionEnvironment(
                    visionEnabled = true,
                    configured = true,
                    support = VisionSupport.SUPPORTED,
                    isOnline = true,
                    visionPrivacyAcknowledged = true,
                )
            },
            imageDataUrlProvider = { image },
        )
        val result = runBlocking { recognition.recognize("private.jpg").getOrThrow() }
        var imported = emptyList<com.campuseats.storage.PantryItem>()
        mount(requireNotNull(result.aiPrefill)) { imported = container.pantryRepository.importPantryItems(it) }
        composeRule.onNodeWithTag(FoodArtTags.image("food_b02_apple")).performScrollTo().assertIsDisplayed()
        click("pantry_import_confirm")
        composeRule.waitForIdle()

        composeRule.waitForCondition("截图商品入库") { imported.isNotEmpty() }
        val saved = imported.single()
        assertThat(saved.merchantId).isEqualTo(merchantId)
        assertThat(saved.itemName).isEqualTo("111")
        assertThat(saved.quantity).isEqualTo(2)
        assertThat(saved.referencePriceCents).isEqualTo(1200)
        assertThat(client.calls).containsExactly(
            com.campuseats.parser.ParseInput(
                text = OrderRecognitionService.VISION_PROMPT,
                imageUri = image,
                systemPrompt = OrderRecognitionService.ORDER_SYSTEM_PROMPT,
                module = com.campuseats.parser.AiModule.VISION,
            ),
        )
    }

    @Test
    fun editingAnAbbreviatedNameDiscardsTheOriginalSpec() {
        mount(prefill(OrderPrefillItem("111", 1, 1200, recognizedSpec = "青苹果米堡"))) {}
        composeRule.onNodeWithTag(FoodArtTags.image("food_b02_apple")).assertExists()
        typeField("pantry_import_name_0", "222")
        composeRule.onNodeWithTag(FoodArtTags.image("food_g01_plate")).assertExists()
        typeField("pantry_import_name_0", "全麦吐司")
        composeRule.onNodeWithTag(FoodArtTags.image("food_b06_whole")).assertExists()
    }

    @Test
    fun prefillRenders_editAndConfirm_persistsEditedItemUnderMerchant() {
        var saved: List<PantryItemDraft>? = null
        mount(
            prefill(OrderPrefillItem("贝果", quantity = 2, unitPriceCents = 1200)),
        ) { drafts ->
            saved = drafts
            runBlocking { container.pantryRepository.importPantryItems(drafts) }
        }

        composeRule.onNodeWithTag("pantry_import_name_0").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("pantry_import_qty_0").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("pantry_import_price_0").performScrollTo().assertIsDisplayed()

        typeField("pantry_import_name_0", "原味贝果")
        click("pantry_import_merchant_chip_$merchantId")
        click("pantry_import_confirm")
        composeRule.waitForIdle()

        assertThat(saved).hasSize(1)
        assertThat(saved!!.single().itemName).isEqualTo("原味贝果")
        assertThat(saved!!.single().quantity).isEqualTo(2)
        assertThat(saved!!.single().referencePriceCents).isEqualTo(1200)

        val persisted = allItems()
        assertThat(persisted).hasSize(1)
        assertThat(persisted.single().merchantId).isEqualTo(merchantId)
        assertThat(persisted.single().itemName).isEqualTo("原味贝果")
    }

    @Test
    fun importRowsKeepCoreFieldsVisibleAndCollapseOptionalDetails() {
        mount(prefill(OrderPrefillItem("贝果", quantity = 2, unitPriceCents = 1200))) { }

        composeRule.onNodeWithTag("pantry_import_row_0").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("pantry_import_name_0").assertIsDisplayed()
        composeRule.onNodeWithTag("pantry_import_qty_0").assertIsDisplayed()
        composeRule.onNodeWithTag("pantry_import_price_0").assertIsDisplayed()
        composeRule.onNodeWithTag("pantry_import_storage_0_FRIDGE").assertDoesNotExist()

        click("pantry_import_details_0")
        composeRule.onNodeWithTag("pantry_import_storage_0_FRIDGE").assertExists()
        composeRule.onNodeWithTag("pantry_import_life_0").assertExists()
    }

    @Test
    fun totalPriceModeQuantityIncreaseSyncsPurchasedAndImportsWithoutStaleQuantityError() {
        var saved: List<PantryItemDraft>? = null
        mount(prefill(OrderPrefillItem("芝麻庞多米", quantity = 1, unitPriceCents = 2500))) { drafts -> saved = drafts }

        // 先按 1 份切到商品总价填写（原始购入数量被记为 1），再用「＋ 增加」加到 4 份。
        composeRule.onNodeWithText("按商品总价填写").performScrollTo().performClick()
        repeat(3) { click("pantry_import_plus_0") }
        // 购买总份数直接可见，不必展开存放设置就能核对；说明它和入库数量的区别。
        composeRule.onNodeWithTag("pantry_import_purchased_0").assertIsDisplayed().assertTextContains("4")
        composeRule.onNodeWithText("整单买了多少份；全入库时与入库数量相同，只入库一部分时按整单份数算单价")
            .performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("按单价填写").performScrollTo().assertIsDisplayed()
        click("pantry_import_confirm")
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("pantry_import_error").assertDoesNotExist()
        assertThat(saved).hasSize(1)
        val draft = saved!!.single()
        assertThat(draft.quantity).isEqualTo(4)
        assertThat(draft.purchasedQuantity).isEqualTo(4)
        assertThat(draft.allocatedPaidCents).isEqualTo(2500L)
        assertThat(draft.referencePriceCents).isEqualTo(625L)
    }

    @Test
    fun recognizedMerchantMatchesExistingMerchantAutomatically() {
        mount(
            OrderPrefill(
                items = listOf(OrderPrefillItem("贝果", quantity = 1, unitPriceCents = 1000)),
                merchantName = "面包房",
            ),
        ) { }

        composeRule.onNodeWithTag("pantry_import_merchant_selected")
            .assertTextContains("面包房")
        composeRule.onNodeWithTag("pantry_import_match_or_create_merchant").assertDoesNotExist()
    }

    @Test
    fun unmatchedRecognizedMerchantCanSeedExistingOrNewMerchantPicker() {
        mount(
            OrderPrefill(
                items = listOf(OrderPrefillItem("贝果", quantity = 1, unitPriceCents = 1000)),
                merchantName = "新面包屋",
            ),
            onQuickCreate = { _, _ -> null },
        ) { }

        composeRule.onNodeWithTag("pantry_import_match_or_create_merchant")
            .assertIsDisplayed()
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("pantry_import_merchant_search")
            .assertTextContains("新面包屋")
        composeRule.onNodeWithTag("pantry_import_merchant_quick_create").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("pantry_import_merchant_new_name")
            .assertTextContains("新面包屋")
        composeRule.onNodeWithTag("pantry_import_merchant_new_mode_${SupplyMode.RETAIL_BRAND.code}")
            .assertIsSelected()
    }

    @Test
    fun quickCreateMerchantKeepsItemDraft() {
        var saved: List<PantryItemDraft>? = null
        var createdMerchantId = ""
        mount(
            prefill(OrderPrefillItem("贝果", quantity = 1, unitPriceCents = 1000)),
            onQuickCreate = { name, mode ->
                runBlocking {
                    container.merchantRepository.createMerchant(
                        MerchantDraft(name = name, supplyMode = mode, channels = emptyList()),
                    ).merchant.id.also { createdMerchantId = it }
                }
            },
        ) { drafts ->
            saved = drafts
            runBlocking { container.pantryRepository.importPantryItems(drafts) }
        }

        typeField("pantry_import_name_0", "囤货贝果")
        click("pantry_import_merchant_open")
        composeRule.waitForIdle()
        click("pantry_import_merchant_quick_create")
        composeRule.waitForIdle()
        typeField("pantry_import_merchant_new_name", "快建品牌")
        click("pantry_import_merchant_new_confirm")
        composeRule.waitForIdle()

        click("pantry_import_confirm")
        composeRule.waitForIdle()

        assertThat(saved).hasSize(1)
        assertThat(saved!!.single().itemName).isEqualTo("囤货贝果")
        assertThat(saved!!.single().merchantId).isEqualTo(createdMerchantId)
    }

    @Test
    @Config(qualifiers = "w320dp-h640dp")
    fun failedSubmissionKeepsEditedRowsAndAllowsRetry() {
        var attempts = 0
        mount(prefill(OrderPrefillItem("贝果", 1, 1200), OrderPrefillItem("吐司", 1, 800))) { drafts ->
            attempts++
            if (attempts == 1) error("模拟写入失败")
            runBlocking { container.pantryRepository.importPantryItems(drafts) }
        }

        typeField("pantry_import_name_0", "原味贝果")
        click("pantry_import_check_1")
        click("pantry_import_confirm")
        composeRule.waitForText("入库失败，未保存任何商品，请重试")
        assertThat(allItems()).isEmpty()

        click("pantry_import_confirm")
        composeRule.waitForCondition("one checked row saved") { allItems().size == 1 }
        assertThat(allItems().single().itemName).isEqualTo("原味贝果")
    }

    @Test
    fun batchStorageAppliesToCheckedRows_perRowOverrideKept() {
        var saved: List<PantryItemDraft>? = null
        mount(
            prefill(
                OrderPrefillItem("贝果", quantity = 1, unitPriceCents = 1000),
                OrderPrefillItem("吐司", quantity = 1, unitPriceCents = 800),
            ),
        ) { drafts ->
            saved = drafts
            runBlocking { container.pantryRepository.importPantryItems(drafts) }
        }

        click("pantry_import_merchant_chip_$merchantId")
        click("pantry_import_batch_storage_FRIDGE")
        // 逐件把第一行改成冷冻，第二行沿用批量冷藏。
        click("pantry_import_details_0")
        click("pantry_import_storage_0_FREEZER")

        click("pantry_import_confirm")
        composeRule.waitForIdle()

        assertThat(saved!![0].storageType).isEqualTo(PantryStorageType.FREEZER)
        assertThat(saved!![1].storageType).isEqualTo(PantryStorageType.FRIDGE)
    }

    @Test
    fun cancelWritesNothing() {
        var saved: List<PantryItemDraft>? = null
        mount(prefill(OrderPrefillItem("贝果", quantity = 1, unitPriceCents = 1000))) { drafts ->
            saved = drafts
        }

        click("pantry_import_merchant_chip_$merchantId")
        // 取消不触发 onConfirm，也不写入任何囤货条目。
        composeRule.onNodeWithTag("pantry_import_cancel")
            .assertIsDisplayed()
            .performClick()
        composeRule.waitForIdle()

        assertThat(saved).isNull()
        assertThat(allItems()).isEmpty()
    }

    @Test
    fun unknownPriceStaysBlankAndPersistsNullReferencePrice() {
        var saved: List<PantryItemDraft>? = null
        mount(prefill(OrderPrefillItem("面包", quantity = 1, unitPriceCents = 0))) { drafts ->
            saved = drafts
            runBlocking { container.pantryRepository.importPantryItems(drafts) }
        }

        composeRule.onNodeWithTag("pantry_import_price_0").performScrollTo().assertIsDisplayed()
        click("pantry_import_merchant_chip_$merchantId")
        click("pantry_import_confirm")
        composeRule.waitForIdle()

        assertThat(saved!!.single().referencePriceCents).isNull()
        assertThat(allItems().single().referencePriceCents).isNull()
    }

    private class RecordingPhotoPort : MealPhotoPort {
        val requestedUris = mutableListOf<String>()
        override suspend fun importCompressed(imageUri: String): String {
            requestedUris += imageUri
            return "/private/${imageUri.hashCode()}.jpg"
        }
    }

    private class SameContentPhotoPort(private val file: java.io.File) : MealPhotoPort {
        val requestedUris = mutableListOf<String>()
        override suspend fun importCompressed(imageUri: String): String {
            requestedUris += imageUri
            file.writeBytes(byteArrayOf(1, 2, 3, 4, 5))
            return file.absolutePath
        }
    }

    private fun aiRecognition(client: FakeL2ParserClient): OrderRecognitionService = OrderRecognitionService(
        l2Client = client,
        clock = FakeClock(1_760_000_000_000L),
        resolveVision = {
            VisionEnvironment(
                visionEnabled = true,
                configured = true,
                support = VisionSupport.SUPPORTED,
                isOnline = true,
                visionPrivacyAcknowledged = true,
            )
        },
        imageDataUrlProvider = { "data:image/jpeg;base64,TEST" },
        imageDispatcher = Dispatchers.Unconfined,
    )

    @Test
    fun sharedImageRecognitionPrefillsMultiItemOrder_andConfirmPersistsUnderMerchant() {
        val client = FakeL2ParserClient(Result.success(
            """{"items":[{"name":"贝果","quantity":2,"unitPriceCents":1200},{"name":"吐司","quantity":1,"unitPriceCents":800}]}""",
        ))
        val photoPort = RecordingPhotoPort()
        var saved: List<PantryItemDraft>? = null
        val merchants = runBlocking { container.merchantRepository.observeMerchants().first() }
        composeRule.setThemedContent {
            PantryScreenshotImportDialog(
                merchants = merchants,
                todayEpochDay = TODAY,
                recognition = aiRecognition(client),
                photoPort = photoPort,
                visionDecision = null,
                onOpenAiSettings = {},
                onDismiss = {},
                onConfirm = { drafts ->
                    saved = drafts
                    runBlocking { container.pantryRepository.importPantryItems(drafts) }
                },
                initialImageUri = "content://demo/order-screenshot.png",
            )
        }

        // 分享带入的图片进入表单后直接识别，不要求再次选图。
        // 满负载下离线识别协程可能晚于 5s 才回填，等两条候选同时就位这一真实终态。
        composeRule.waitForCondition("both recognized pantry rows", timeoutMillis = 30_000L) {
            composeRule.onAllNodes(hasTestTag("pantry_import_row_0")).fetchSemanticsNodes().isNotEmpty() &&
                composeRule.onAllNodes(hasTestTag("pantry_import_row_1")).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("pantry_import_name_0").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("pantry_import_qty_0").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("pantry_import_row_1").assertExists()
        assertThat(photoPort.requestedUris).containsExactly("content://demo/order-screenshot.png")

        click("pantry_import_merchant_chip_$merchantId")
        // 批量温区与批量生产日期，与从囤货页发起走同一表单、同一写入链路。
        click("pantry_import_batch_storage_FRIDGE")
        composeRule.onNodeWithTag("pantry_import_batch_produced").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("pantry_import_date_confirm").performClick()
        click("pantry_import_confirm")
        composeRule.waitForIdle()

        assertThat(saved).hasSize(2)
        assertThat(saved!![0].itemName).isEqualTo("贝果")
        assertThat(saved!![0].quantity).isEqualTo(2)
        assertThat(saved!![0].storageType).isEqualTo(PantryStorageType.FRIDGE)
        assertThat(saved!![1].itemName).isEqualTo("吐司")
        assertThat(saved!![1].quantity).isEqualTo(1)
        assertThat(saved!![1].storageType).isEqualTo(PantryStorageType.FRIDGE)

        val persisted = allItems()
        assertThat(persisted).hasSize(2)
        persisted.forEach { assertThat(it.merchantId).isEqualTo(merchantId) }
        persisted.forEach { assertThat(it.producedOnEpochDay).isNotNull() }
    }

    @Test
    fun recognitionFailureKeepsFormAndWritesNothing() {
        val client = FakeL2ParserClient(Result.failure(IllegalStateException("识别异常")))
        val photoPort = RecordingPhotoPort()
        var saved: List<PantryItemDraft>? = null
        val merchants = runBlocking { container.merchantRepository.observeMerchants().first() }
        composeRule.setThemedContent {
            PantryScreenshotImportDialog(
                merchants = merchants,
                todayEpochDay = TODAY,
                recognition = aiRecognition(client),
                photoPort = photoPort,
                visionDecision = null,
                onOpenAiSettings = {},
                onDismiss = {},
                onConfirm = { saved = it },
                initialImageUri = "content://demo/order-failed.png",
            )
        }

        composeRule.waitForText("识别异常；可重试或继续手动填写。", timeoutMillis = 30_000L)
        assertThat(photoPort.requestedUris).containsExactly("content://demo/order-failed.png")

        // 取消不触发确认，也不写入任何囤货条目。
        composeRule.onNodeWithTag("pantry_import_cancel").performClick()
        composeRule.waitForIdle()
        assertThat(saved).isNull()
        assertThat(allItems()).isEmpty()
    }
    @Test
    fun privateSelectionAfterAppendAndMiddleDeletionOnlySubmitsOnce() {
        val batches = mutableListOf<List<PantryItemDraft>>()
        mount(prefill(OrderPrefillItem("奶", 1, 100), OrderPrefillItem("茶", 1, 200))) { batches.add(it) }
        composeRule.onNodeWithTag("pantry_import_add_row").performScrollTo().performClick()
        typeField("pantry_import_name_2", "水果")
        click("pantry_import_remove_1")
        click("pantry_import_plus_1")
        click("pantry_import_select_all")
        click("pantry_import_confirm")
        assertThat(batches).isEmpty()
        click("pantry_import_check_1")
        click("pantry_import_batch_storage_FREEZER")
        click("pantry_import_details_1")
        typeField("pantry_source_label_input", "朋友送的")
        typeField("pantry_import_note_1", "先吃")
        repeat(2) { click("pantry_import_confirm") }
        composeRule.waitForIdle()
        val saved = batches.single().single()
        assertThat(saved.itemName).isEqualTo("水果")
        assertThat(saved.quantity).isEqualTo(2)
        assertThat(saved.storageType).isEqualTo(PantryStorageType.FREEZER)
        assertThat(saved.note).isEqualTo("先吃")
        assertThat(saved.sourceLabel).isEqualTo("朋友送的")
    }
    @Test
    fun sameFileAtDifferentUrisDoesNotAppendAnotherCopy() {
        val uri = androidx.compose.runtime.mutableStateOf("content://demo/1")
        val client = FakeL2ParserClient(Result.success(
            """{"items":[{"name":"贝果","quantity":2,"unitPriceCents":1200}]}""",
        ))
        val photos = SameContentPhotoPort(tempFolder.newFile("same-screenshot.jpg"))
        composeRule.setThemedContent {
            PantryScreenshotImportDialog(
                merchants = emptyList(),
                todayEpochDay = TODAY,
                recognition = aiRecognition(client),
                photoPort = photos,
                visionDecision = null,
                onOpenAiSettings = {},
                onDismiss = {},
                onConfirm = {},
                initialImageUri = uri.value,
            )
        }
        waitForRecognition("pantry_import_name_0")
        typeField("pantry_import_name_0", "已校对")
        composeRule.runOnIdle { uri.value = "content://demo/copy" }
        composeRule.waitForText("这张截图已经识别过，下方清单就是上次识别结果，没有重复添加商品")
        composeRule.waitForTag("pantry_import_notice").assertExists()
        composeRule.onNodeWithTag("pantry_import_row_1").assertDoesNotExist()
        assertThat(photos.requestedUris).containsExactly("content://demo/1", "content://demo/copy").inOrder()
    }

    @Test
    fun secondScreenshotKeepsEditedFirstRow() {
        val uri = androidx.compose.runtime.mutableStateOf("content://demo/1")
        var saved = emptyList<PantryItemDraft>()
        val recognition = aiRecognition(
            FakeL2ParserClient(Result.success(
                """{"items":[{"name":"贝果","quantity":2,"unitPriceCents":1200}]}""",
            )),
        )
        val photos = RecordingPhotoPort()
        composeRule.setThemedContent {
            PantryScreenshotImportDialog(
                merchants = emptyList(),
                todayEpochDay = TODAY,
                recognition = recognition,
                photoPort = photos,
                visionDecision = null,
                onOpenAiSettings = {},
                onDismiss = {},
                onConfirm = { saved = it },
                initialImageUri = uri.value,
            )
        }
        waitForRecognition("pantry_import_name_0")
        typeField("pantry_import_name_0", "手改")
        composeRule.runOnIdle { uri.value = "content://demo/2" }
        waitForRecognition("pantry_import_name_1")
        click("pantry_import_confirm")
        composeRule.waitForIdle()
        assertThat(saved.map { it.itemName }).containsExactly("手改", "贝果").inOrder()
    }
}
