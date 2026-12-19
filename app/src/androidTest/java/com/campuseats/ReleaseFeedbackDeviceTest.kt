package com.campuseats

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.core.app.ActivityOptionsCompat
import com.campuseats.capture.MealPhotoPort
import com.campuseats.capture.MlKitChineseOcrEngine
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.campuseats.capture.SourceSmartConfigResult
import com.campuseats.core.AppContainer
import com.campuseats.core.Clock
import com.campuseats.core.ExternalLaunchPort
import com.campuseats.parser.*
import com.campuseats.recommend.Recommendation
import com.campuseats.recommend.RecommendationFilters
import com.campuseats.storage.*
import com.campuseats.storage.db.CampusEatsDatabase
import com.campuseats.ui.CampusEatsApp
import com.campuseats.ui.eat.EatDecisionSection
import com.campuseats.ui.eat.MealDeck
import com.campuseats.ui.taste.TasteProfileScreen
import com.campuseats.ui.theme.CampusEatsTheme
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import java.io.File
import java.time.ZoneId
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Run via am instrument against an already installed debug candidate. No production container,
 * external apps, notification delivery, API key, or network requests. All stores are test-owned.
 */
class ReleaseFeedbackDeviceTest {
    private val ui = createComposeRule()
    private val context get() = ApplicationProvider.getApplicationContext<Context>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    // Optionally run the promotion case twice with the same fresh UUID in two
    // instrumentation processes. Only this test's synthetic database survives the first run.
    private val roundTrip = androidx.test.platform.app.InstrumentationRegistry.getArguments()
        .getString("tasteRoundTrip")?.let(UUID::fromString)
    private val dbName = "feedback-" + (roundTrip ?: UUID.randomUUID()) + ".db"
    private var keepForRestart = false
    private val receipt by lazy { File(context.cacheDir, "$dbName.png") }
    private val prefsFile by lazy { File(context.cacheDir, "$dbName.preferences_pb") }
    private lateinit var db: CampusEatsDatabase
    private lateinit var app: AppContainer
    private var now = 1_760_000_000_000L
    private val clock = object : Clock {
        override fun nowEpochMillis() = now
        override fun zoneId() = ZoneId.of("Asia/Shanghai")
    }
    private val requests = CopyOnWriteArrayList<AiModule>()
    private var model: suspend (String) -> String = { error("Unexpected model request") }

    private val stores = object : ExternalResource() {
        override fun before() {
            db = Room.databaseBuilder(context, CampusEatsDatabase::class.java, dbName).build()
            val prefs = PreferenceDataStoreFactory.create(scope = scope) { prefsFile }
            app = AppContainer(
                clock, db, UserPreferencesRepository(prefs, clock),
                ocrEngine = MlKitChineseOcrEngine(context),
                mealPhotoPort = object : MealPhotoPort {
                    override suspend fun importCompressed(imageUri: String) =
                        receipt.absolutePath.takeIf { Uri.fromFile(receipt).toString() == imageUri }
                },
                externalLaunchPort = object : ExternalLaunchPort {
                    override fun openUri(uri: String, targetPackage: String?) = error("Unexpected URI")
                    override fun launchApp(packageName: String) = error("Unexpected launch")
                    override fun copyToClipboard(label: String, text: String) = error("Unexpected copy")
                    override fun isAppInstalled(packageName: String) = false
                },
                l2ClientOverride = object : L2ParserClient {
                    override suspend fun parse(input: ParseInput): Result<String> {
                        requests += input.module
                        return Result.success(model(input.text))
                    }
                },
                l2TransportOverride = object : L2Transport {
                    override suspend fun postChatCompletion(request: L2ChatRequest): Result<String> {
                        requests += request.module
                        val content = JsonPrimitive(model(request.userText))
                        return Result.success("""{"choices":[{"message":{"content":$content}}]}""")
                    }
                },
            )
        }

        override fun after() {
            runBlocking { scope.coroutineContext.job.cancelAndJoin() }
            db.close()
            if (!keepForRestart) context.deleteDatabase(dbName)
            prefsFile.delete()
            receipt.delete()
        }
    }

    @get:Rule val rules: RuleChain = RuleChain.outerRule(stores).around(ui)

    private suspend fun configured() {
        app.preferencesRepository.updateL2Config("https://example.invalid", "synthetic")
        app.l2SecretStore.write("test-only")
    }

    private suspend fun merchant(name: String, mode: SupplyMode = SupplyMode.CAMPUS_GROUP_MEAL) =
        app.merchantRepository.createMerchant(MerchantDraft(
            name = name, supplyMode = mode, notes = "私人偏好不外发",
            channels = listOf(ChannelEntryDraft(platform = ChannelPlatform.WECHAT_GROUP,
                label = "群接龙", rawTarget = "campus-eats://group/$name", isPreferred = true)),
        )).merchant.id

    private suspend fun send(group: String, body: String, key: String = body) =
        app.groupBuyCaptureService.ingestNotification(groupKey = group, messageId = key, text = body, epochMillis = now)

    private fun tag(name: String): SemanticsNodeInteraction {
        ui.waitUntil(10_000) { ui.onAllNodesWithTag(name).fetchSemanticsNodes().isNotEmpty() }
        return ui.onNodeWithTag(name)
    }

    @Test fun expiredAndSkippedDecisionsDisappearLocally() = runBlocking<Unit> {
        configured()
        val shop = merchant("限时团", SupplyMode.ONLINE_BAKERY)
        val repo = app.groupBuyRepository
        suspend fun activity(hours: Long) = repo.upsert(GroupBuyActivityDraft(
            merchantId = shop, activityMode = GroupBuyActivityMode.ONLINE_GROUP_BUY,
            openAtEpochMillis = now - hours * 3_600_000, bookingState = BookingState.ACCEPTING,
        ))
        val expired = activity(72)
        val current = activity(71)
        val other = activity(12)
        model = { body ->
            assertFalse(body.contains(expired.id))
            assertTrue(body.contains(current.id) && body.contains(other.id))
            val decisions = listOf(current, other).joinToString(",") {
                """{"activityId":"${it.id}","verdict":"WATCH","reason":"合成建议","suggestedItems":[]}"""
            }
            """{"summary":"可以参与","groupBuyDecisions":[$decisions],"purchaseSuggestions":[],"openInspirations":[]}"""
        }
        val service = app.purchaseAdviceService
        assertEquals(2, service.advise(null).decisions.size)
        repo.setDisposition(other.id, GroupBuyDisposition.SKIPPED)
        assertEquals(current.id, service.peek(null)!!.decisions.single().activityId)
        now += 3_600_000
        assertTrue(service.peek(null)!!.decisions.isEmpty())
        assertNull(service.peek(null)!!.summary)
        assertNull(repo.getActivity(current.id)!!.cutoffAtEpochMillis)
        assertEquals(1, requests.size)
    }

    @Test fun duplicateDeliveryAndSeparateRelays() = runBlocking<Unit> {
        val shop = merchant("合成点心")
        val group = "配送群"
        app.watchSourceRepository.save(shop, group, WatchSourceType.GROUP_CHAT, triggerMode = TriggerMode.ANY_NOTIFICATION)
        repeat(2) { send(group, "周六配送｜上限30份\n开始接龙，16:00自提\n1.4 组合甲\n1.2 组合乙", "msg$it") }
        val first = app.groupBuyRepository.getAllActivities().single()
        assertEquals(clock.today().plusDays(2).toEpochDay(), first.mealDateEpochDay)
        val online = merchant("线上店", SupplyMode.ONLINE_BAKERY)
        app.watchSourceRepository.save(online, "周末群", WatchSourceType.GROUP_CHAT, triggerMode = TriggerMode.ANY_NOTIFICATION)
        listOf("星期天接龙自提", "星期六接龙", "星期天接龙自提").forEachIndexed { index, text ->
            send("周末群", text, "relay$index")
        }
        val sessions = app.groupBuyRepository.getAllActivities().filter { it.merchantId == online }
        assertEquals(2, sessions.size)
        assertEquals(2, sessions.mapNotNull { it.bookingKey }.distinct().size)
    }

    @Test fun conflictingConfigurationCannotEraseExceptionsOrBlockStatus() = runBlocking<Unit> {
        configured()
        val id = merchant("规律测试")
        app.merchantRepository.updateRuleNote(id, "下午偶尔有盲盒")
        val source = app.watchSourceRepository.save(id, "午餐群", WatchSourceType.GROUP_CHAT, parseMode = ParseMode.AI_ENHANCED)
        app.durableInboxRepository.enqueue(InboxEnqueueRequest("午餐群", "one", "今天午餐开始接龙", now))
        model = { body ->
            assertTrue(body.contains("下午偶尔有盲盒"))
            assertFalse(body.contains("私人偏好不外发"))
            """{"sourceSuggestion":{"triggerMode":"CONDITIONAL","triggerAtAll":false,"parseMode":"LOCAL_ONLY"},
               "addBlockKeywords":["停止接龙","取消","盲盒"],"ruleNote":"仅午餐开团"}"""
        }
        val result = app.sourceSmartConfigService.analyze(id, source.id) as SourceSmartConfigResult.Success
        assertTrue(result.plan.items.isEmpty())
        assertEquals(1, requests.size)
    }

    @Test fun previewOnlyShowsChangedCutoff() = runBlocking<Unit> {
        configured()
        val id = merchant("窗口测试")
        app.merchantRepository.updateBookingWindowRules(id, listOf(
            BookingWindowRule("old", CampusMealSlot.LUNCH, openMinuteOfDay = 480, cutoffMinuteOfDay = 600)
        ))
        val source = app.watchSourceRepository.save(id, "窗口群", WatchSourceType.GROUP_CHAT)
        app.durableInboxRepository.enqueue(InboxEnqueueRequest("窗口群", "one", "合成午餐", now))
        var cutoff = 600
        model = { """{"bookingWindows":[{"slot":"LUNCH","openMinuteOfDay":480,"cutoffMinuteOfDay":$cutoff}]}""" }
        suspend fun items() = (app.sourceSmartConfigService.analyze(id, source.id) as SourceSmartConfigResult.Success).plan.items
        assertTrue(items().isEmpty())
        cutoff = 630
        assertEquals("午餐截单 10:00 → 10:30", items().single().suggestion)
    }

    @Test fun cancellationsAreScopedAndContinuationDoesNotCreateAnotherSession() = runBlocking<Unit> {
        val id = merchant("合成饭堂")
        val group = "饭堂群"
        app.watchSourceRepository.save(id, group, WatchSourceType.GROUP_CHAT, triggerMode = TriggerMode.ANY_NOTIFICATION)
        val repo = app.groupBuyRepository
        suspend fun seed(slot: CampusMealSlot) = repo.upsertAutoCaptured(GroupBuyActivityDraft(
            merchantId = id, mealDateEpochDay = clock.today().toEpochDay(), mealSlot = slot,
            openAtEpochMillis = now - 60_000, cutoffAtEpochMillis = now + 60_000, summary = slot.displayName,
        ))!!
        val lunch = seed(CampusMealSlot.LUNCH)
        val dinner = seed(CampusMealSlot.DINNER)
        send(group, "取消订单请私聊")
        send(group, "有人取消了一份，可以继续接龙")
        assertEquals(2, repo.getAllActivities().count { !it.isClosed })
        send(group, "今天午餐已经停止接龙")
        assertTrue(repo.getActivity(lunch.id)!!.isClosed)
        assertFalse(repo.getActivity(dinner.id)!!.isClosed)
        send(group, "今天晚餐团取消")
        now += 1000
        send(group, "今天晚餐团重新开放")
        assertFalse(repo.getActivity(dinner.id)!!.isClosed)
        assertTrue(repo.getActivity(lunch.id)!!.isClosed)
        assertEquals(2, repo.getAllActivities().size)
    }

    @Test fun promotionUndoEditRefreshAndDatabaseReopen() = runBlocking<Unit> {
        val repo = app.tasteProfileRepository
        if (roundTrip != null && androidx.test.platform.app.InstrumentationRegistry.getArguments()
                .getString("verifyRestart") == "true") {
            assertEquals(listOf("莓果风味"), repo.profile().userLocked.lockedLikes)
            ui.setContent { CampusEatsTheme { TasteProfileScreen(repo, app.tasteProfileService, onBack = {}) } }
            tag("taste_ai_refresh")
            ui.onNodeWithContentDescription("编辑 莓果风味").performScrollTo().assertIsDisplayed()
            return@runBlocking
        }
        configured()
        val shop = app.merchantRepository.createQuickMerchant("画像样本", SupplyMode.DELIVERY)
        repeat(10) {
            app.mealRecordRepository.upsert(MealRecordDraft(
                merchantId = shop.merchant.id, mealSlot = MealSlot.LUNCH, itemNames = listOf("米饭"),
                paidPriceCents = 1500L, sentiment = MealSentiment.GOOD, eatenAtEpochMillis = now - it * 60_000L,
            ))
        }
        repo.replaceAiInferred(AiInferredProfile(inferredLikes = listOf(AiInferredTag("莓果", 3, now))))
        val response = CompletableDeferred<String>()
        model = { response.await() }
        ui.setContent { CampusEatsTheme { TasteProfileScreen(repo, app.tasteProfileService, onBack = {}) } }
        fun promote() = ui.onNodeWithContentDescription("加入固定偏好 莓果").performScrollTo().performClick()
        tag("taste_ai_refresh")
        promote()
        tag("taste_clear_undo").performScrollTo().performClick()
        ui.waitUntil(5000) { runBlocking { repo.profile().userLocked.lockedLikes.isEmpty() } }
        ui.waitUntil(5000) { ui.onAllNodesWithContentDescription("加入固定偏好 莓果").fetchSemanticsNodes().isNotEmpty() }
        promote()
        tag("taste_clear_undo")
        ui.onNodeWithContentDescription("编辑 莓果").performScrollTo().performClick()
        tag("taste_like_edit_input").performTextReplacement("莓果风味")
        tag("taste_like_edit_confirm").performClick()
        ui.waitUntil(5000) { runBlocking { "莓果风味" in repo.profile().userLocked.lockedLikes } }
        tag("taste_ai_refresh").performScrollTo().performClick()
        tag("taste_ai_refresh").assertIsNotEnabled()
        tag("taste_action_feedback").assertTextContains("正在分析", substring = true)
        response.complete("""{"inferredLikes":[{"tag":"清淡","evidenceCount":2}],"summary":"偏好清淡"}""")
        ui.waitUntil(5000) { runBlocking { repo.profile().aiInferred.summary == "偏好清淡" } }
        assertEquals(1, requests.size)
        val reopened = Room.databaseBuilder(context, CampusEatsDatabase::class.java, dbName).build()
        try {
            assertEquals(listOf("莓果风味"), TasteProfileRepository(reopened, clock).profile().userLocked.lockedLikes)
        } finally { reopened.close() }
        keepForRestart = roundTrip != null
    }

    @Test fun narrowLargeTextDeckRetainsAlternativesAndClearsRankingOnFilterChange() = runBlocking<Unit> {
        val shops = (1..6).map { app.merchantRepository.createQuickMerchant("样本店$it", SupplyMode.DELIVERY) }
        val cards = shops.map { Recommendation(profile = it, score = 1.0, reasons = emptyList(),
            lastEatenAtEpochMillis = null, referencePriceCents = null, recentGoodCount = 0, urgentCutoffAtEpochMillis = null) }
        val deck = MealDeck()
        val dark = androidx.compose.runtime.mutableStateOf(false)
        ui.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 1.4f)) {
                CampusEatsTheme(darkTheme = dark.value) {
                    androidx.compose.material3.Surface {
                        Column(Modifier.verticalScroll(rememberScrollState())) {
                            EatDecisionSection(cards, emptyList(), RecommendationFilters(), shops, {}, {}, {}, {}, {}, state = deck)
                        }
                    }
                }
            }
        }
        tag("eat_reveal_action").performScrollTo().performClick()
        tag("eat_deck_progress").assertTextContains("1 / 5")
        val target = ui.runOnIdle { shops.first { it.merchant.id != deck.history.first().profile.merchant.id } }
        val key = target.merchant.id to null
        ui.runOnIdle { deck.applyAiOrder(listOf(key), mapOf(key to "合成推荐理由".repeat(12))) }
        ui.onNodeWithText("留备选").performScrollTo().performClick()
        tag("meal_ai_reason").assertTextContains("合成推荐理由", substring = true)
        tag("eat_recommendation_name").assertTextContains(target.merchant.name)
        assertTrue(tag("eat_previous_button_top").getUnclippedBoundsInRoot().top <
            tag("meal_ai_reason").getUnclippedBoundsInRoot().top)
        for (night in listOf(false, true)) {
            ui.runOnIdle { dark.value = night }
            tag("eat_previous_button_top").performScrollTo().assertIsDisplayed()
            tag("meal_ai_reason").assertIsDisplayed()
            if (androidx.test.platform.app.InstrumentationRegistry.getArguments().getString("captureDeck") == "true") {
                val bitmap = ui.onRoot().captureToImage().asAndroidBitmap()
                File(checkNotNull(context.externalCacheDir), "feedback-deck-$night.png").outputStream().use {
                    check(bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it))
                }
            }
        }
        tag("eat_previous_button_top").performClick()
        ui.onNodeWithTag("meal_conditions_panel").assertDoesNotExist()
        ui.onNodeWithText("调整本餐条件").performScrollTo().performClick()
        tag("meal_conditions_panel").performScrollTo()
        ui.onNodeWithText("只影响这一餐", substring = true).assertExists()
        ui.onNodeWithText("只调整翻牌顺序", substring = true).assertExists()
        tag("meal_conditions_ai_scope").assertExists()
        ui.runOnIdle { assertEquals(2, deck.history.size) }
        tag("meal_preference_尝新").performScrollTo().performClick()
        ui.onNodeWithTag("meal_conditions_panel").assertDoesNotExist()
        tag("meal_effective_filters").assertTextContains("尝新", substring = true)
        ui.runOnIdle {
            assertEquals(1, deck.kept.size)
            assertEquals(1, deck.history.size)
            assertTrue(deck.aiOrder.isEmpty())
        }
        assertTrue(requests.toString(), requests.isEmpty())
    }

    @Test fun libraryThresholdAndReturnKeepFilterAndQueryWithoutModelCalls() = runBlocking<Unit> {
        configured()
        val id = merchant("样本小店")
        listOf("早群", "晚群").forEach { app.watchSourceRepository.save(id, it, WatchSourceType.GROUP_CHAT) }
        repeat(4) { app.durableInboxRepository.enqueue(InboxEnqueueRequest("早群", "$it", "合成早饭$it", now)) }
        ui.setContent { CampusEatsApp(app) }
        tag("tab_MERCHANTS").performClick()
        tag("merchant_search_input").performTextReplacement("样本")
        tag("merchant_filter_include_archived").performScrollTo().performClick()
        tag("merchant_card_$id")
        ui.onNodeWithTag("smart_library_count").assertDoesNotExist()
        app.durableInboxRepository.enqueue(InboxEnqueueRequest("晚群", "last", "合成晚饭", now))
        tag("smart_library_count").assertTextContains("1 家商家可智能配置")
        tag("smart_shop_$id").performScrollTo().performClick()
        tag("smart_guide_analyze")
        ui.waitUntil(5000) { ui.onNodeWithTag("smart_guide_analyze").isDisplayed() }
        tag("merchant_detail_back").performClick()
        tag("merchant_search_input").assertTextContains("样本")
        tag("merchant_filter_include_archived").assertIsSelected()
        tag("smart_ignore_$id").performScrollTo().performClick()
        ui.waitUntil(5000) { ui.onAllNodesWithTag("smart_library_count").fetchSemanticsNodes().isEmpty() }
        assertTrue(requests.toString(), requests.isEmpty())
    }

    @Test fun spaceEditsSurviveImmediateExitAndInvalidCap() = runBlocking<Unit> {
        ui.setContent { CampusEatsApp(app) }
        fun open() {
            tag("tab_GROUP_BUYS").performClick()
            tag("group_subtab_PANTRY").performClick()
            tag("space_overview_toggle").performScrollTo().performClick()
            tag("space_editor_toggle_ROOM_TEMP").performScrollTo().performClick()
        }
        fun saved() = runBlocking {
            app.preferencesRepository.observePreferences().first().pantrySpace[PantryStorageType.ROOM_TEMP]
        }
        open()
        val cap = "space_cap_input_ROOM_TEMP"
        tag(cap).performScrollTo().performTextReplacement("27")
        tag("tab_MERCHANTS").performClick()
        ui.waitUntil(5000) { saved()?.softItemCap == 27 }
        open()
        tag(cap).assertTextContains("27").performTextReplacement("27x")
        tag("space_note_input_ROOM_TEMP").performScrollTo().performTextReplacement("样本备注")
        tag("tab_MERCHANTS").performClick()
        ui.waitUntil(5000) { saved()?.capacityNote == "样本备注" }
        assertEquals(27, saved()?.softItemCap)
    }

    @Test fun searchAndEditOnlyTheSelectedBatch() = runBlocking<Unit> {
        val id = merchant("样本店", SupplyMode.ONLINE_BAKERY)
        val repo = app.pantryRepository
        val draft = PantryItemDraft(id = "shop", merchantId = id, itemName = "合成面包",
            quantity = 10, unit = "个", storageType = PantryStorageType.FREEZER)
        repo.importOrderItems("order", listOf(draft))
        repeat(3) { repo.consumeOne("shop") }
        repo.upsert(draft.copy(id = "home", merchantId = null, sourceLabel = "家里寄的"))
        repo.upsert(draft.copy(id = "history", quantity = 1))
        repo.consumeOne("history")
        ui.setContent { CampusEatsApp(app) }
        tag("tab_GROUP_BUYS").performClick()
        tag("group_subtab_PANTRY").performClick()
        fun search(text: String) = tag("pantry_search_input").performScrollTo().performTextReplacement(text)
        search("家里")
        tag("pantry_card_home").performScrollTo()
        ui.onNodeWithTag("pantry_card_shop").assertDoesNotExist()
        search("无匹配")
        tag("pantry_search_clear_empty").performScrollTo().performClick()
        search("样本店")
        tag("pantry_toggle_depleted").performScrollTo().performClick()
        tag("pantry_search_input").assertTextContains("样本店")
        tag("pantry_card_history").performScrollTo()
        tag("pantry_toggle_stock").performScrollTo().performClick()
        tag("pantry_card_shop").performScrollTo().performClick()
        tag("pantry_quantity_input").performScrollTo().assertTextContains("7").performTextReplacement("8")
        tag("pantry_save_button").performClick()
        ui.waitUntil(5000) { runBlocking { db.pantryItemDao().getById("shop")?.quantity == 8 } }
        tag("pantry_card_shop").performScrollTo().performClick()
        tag("pantry_quantity_input").assertTextContains("8")
        ui.onNodeWithText("原入库 10 · 已消耗 3").assertExists()
        assertEquals(10, db.pantryItemDao().getById("home")!!.quantity)
        assertEquals(0, db.pantryItemDao().getById("history")!!.quantity)
    }

    @Test fun leadDuplicateSlotsMergeThenRebindAndConvertStaysBookable() = runBlocking<Unit> {
        val shopA = merchant("线索样本A")
        val shopB = merchant("线索样本B")
        val tomorrow = clock.today().plusDays(1).toEpochDay()
        val lead = app.captureLeadRepository.createLead(
            source = CaptureLeadSource.NOTIFICATION,
            rawText = "12/20 午餐\n12/20 午餐 取餐 11:50",
            merchantId = shopA,
            slots = listOf(
                LeadSlot(dateEpochDay = tomorrow, mealSlot = CampusMealSlot.LUNCH, rawText = "12/20 午餐"),
                LeadSlot(
                    dateEpochDay = tomorrow,
                    mealSlot = CampusMealSlot.LUNCH,
                    pickupMinuteOfDay = 11 * 60 + 50,
                    rawText = "12/20 午餐 取餐 11:50",
                ),
            ),
        )
        assertEquals(1, app.captureLeadRepository.getLead(lead.id)!!.slots.size)
        ui.setContent { CampusEatsApp(app) }
        tag("tab_GROUP_BUYS").performClick()
        tag("lead_card_0").performScrollTo()
        ui.onNodeWithText("2 个候选场次").assertDoesNotExist()
        ui.onNodeWithText("已识别 1 个场次").assertExists()

        tag("lead_convert_0").performScrollTo().performClick()
        tag("lead_convert_recognized_slots").assert(hasText("取餐 11:50", substring = true))
        tag("lead_slot_pickup_0").assert(hasText("11:50"))
        ui.onNodeWithText("取消").performClick()

        tag("lead_rebind_0").performScrollTo().performClick()
        tag("lead_merchant_picker_row_$shopB").performScrollTo().performClick()
        ui.waitUntil(5000) { runBlocking { app.captureLeadRepository.getLead(lead.id)?.merchantId == shopB } }
        val rebound = app.captureLeadRepository.getLead(lead.id)!!
        assertEquals(CaptureLeadStatus.PENDING, rebound.status)
        assertEquals(11 * 60 + 50, rebound.slots.single().pickupMinuteOfDay ?: -1)
        assertTrue(app.groupBuyRepository.getAllActivities().isEmpty())

        tag("lead_convert_0").performScrollTo().performClick()
        tag("lead_convert_recognized_slots").assert(hasText("取餐 11:50", substring = true))
        tag("lead_batch_confirm").performClick()
        ui.waitUntil(5000) { runBlocking { app.groupBuyRepository.getAllActivities().isNotEmpty() } }
        val created = app.groupBuyRepository.getAllActivities().single()
        assertEquals(shopB, created.merchantId)
        assertEquals(ActivityStageRules.derive(created, now, clock.zoneId()), ActivityStage.BOOKABLE)
        assertEquals(CaptureLeadStatus.CONVERTED, app.captureLeadRepository.getLead(lead.id)?.status)
    }

    private class ImagePicker : ActivityResultRegistry(), ActivityResultRegistryOwner {
        override val activityResultRegistry get() = this
        var pending: Int? = null

        override fun <I, O> onLaunch(
            requestCode: Int, contract: ActivityResultContract<I, O>, input: I, options: ActivityOptionsCompat?,
        ) {
            assertEquals("image/*", input)
            check(pending == null)
            pending = requestCode
        }

        fun finish(image: String?) {
            val request = checkNotNull(pending)
            pending = null
            if (image == null) dispatchResult(request, Activity.RESULT_CANCELED, null)
            else dispatchResult(request, Activity.RESULT_OK, Intent().setData(Uri.parse(image)))
        }
    }

    @Test fun offlineReceiptPickerAndDuplicateProtection() = runBlocking<Unit> {
        val bitmap = Bitmap.createBitmap(980, 420, Bitmap.Config.ARGB_8888)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 58f; color = Color.BLACK }
        Canvas(bitmap).apply {
            drawColor(Color.WHITE)
            drawText("贝果 x2 ¥12.00", 68f, 160f, paint)
        }
        receipt.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        val uri = Uri.fromFile(receipt).toString()
        val picker = ImagePicker()
        ui.setContent { CompositionLocalProvider(LocalActivityResultRegistryOwner provides picker) { CampusEatsApp(app) } }
        tag("tab_GROUP_BUYS").performClick()
        tag("group_subtab_PANTRY").performClick()
        fun pick(image: String?, button: String = "pantry_import_button") {
            tag(button).performScrollTo().performClick()
            ui.runOnIdle { picker.finish(image) }
        }
        pick(null)
        ui.onNodeWithTag("pantry_import_cancel").assertDoesNotExist()
        pick(uri)
        val name = "pantry_import_name_0"
        tag(name).performScrollTo().assertTextContains("贝果", substring = true).performTextReplacement("红豆贝果")
        pick("content://demo/unreadable", "pantry_import_scan")
        ui.onNodeWithText("这张截图读取失败，换一张试试").assertExists()
        tag(name).assertTextContains("红豆贝果")
        pick(uri, "pantry_import_scan")
        ui.waitUntil(5000) {
            ui.onAllNodesWithText("这张截图已经识别过，下方清单就是上次识别结果，没有重复添加商品")
                .fetchSemanticsNodes().isNotEmpty()
        }
        tag("pantry_import_confirm").performClick()
        ui.waitUntil(5000) { runBlocking { db.pantryItemDao().getAll().size == 1 } }
        assertEquals("红豆贝果", db.pantryItemDao().getAll().single().itemName)
        pick(uri)
        tag(name).assertTextContains("贝果", substring = true)
        tag("pantry_import_confirm").performClick()
        tag("pantry_import_error").assertTextContains("没有重复添加", substring = true)
        assertEquals(1, db.pantryItemDao().getAll().size)
        assertTrue(requests.toString(), requests.isEmpty())
    }

    @Test fun pantryStockEntersFlipDeckAndCanBeEatenAfterConfirmation() = runBlocking<Unit> {
        val today = clock.today().toEpochDay().toInt()
        app.preferencesRepository.updatePoolPolicy(
            RecommendationPoolPolicy.DEFAULT.copy(includePantryStock = true),
        )
        app.pantryRepository.upsert(
            PantryItemDraft(
                id = "flip-pantry",
                merchantId = null,
                itemName = "红烧泡面",
                quantity = 2,
                unit = "桶",
                storageType = PantryStorageType.ROOM_TEMP,
                expiresOnEpochDay = today + 1,
                referencePriceCents = 550,
                sourceLabel = "宿舍抽屉",
            ),
        )
        val cards = app.recommendationService.observeRecommendations(
            targetEpochDay = today.toLong(),
            targetSlot = MealSlot.LUNCH,
        ).first()
        assertEquals(listOf("红烧泡面"), cards.map { it.merchantName })
        ui.setContent {
            CampusEatsTheme {
                androidx.compose.material3.Surface {
                    Column(Modifier.verticalScroll(rememberScrollState())) {
                        EatDecisionSection(
                            recommendations = cards,
                            groups = emptyList(),
                            filters = RecommendationFilters(),
                            merchants = emptyList(),
                            onFiltersChange = {},
                            onLaunch = {},
                            onOpenMerchant = {},
                            onAddMerchant = {},
                            onOpenMerchantList = {},
                            onEatPantry = { item ->
                                scope.launch { app.pantryRepository.consumeOne(item.id) }
                            },
                            nowEpochMillis = now,
                            zone = clock.zoneId(),
                        )
                    }
                }
            }
        }
        tag("eat_reveal_action").performScrollTo().performClick()
        tag("eat_pantry_card").assertIsDisplayed()
        ui.onNodeWithText("红烧泡面").assertIsDisplayed()
        val bitmap = ui.onRoot().captureToImage().asAndroidBitmap()
        File(checkNotNull(context.externalCacheDir), "feedback-pantry-flip.png").outputStream().use {
            check(bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it))
        }
        ui.onNodeWithText("就吃它").performScrollTo().performClick()
        tag("pantry_eat_dialog").assertIsDisplayed()
        tag("pantry_eat_confirm").performClick()
        ui.waitUntil(5000) { runBlocking { db.pantryItemDao().getById("flip-pantry")?.quantity == 1 } }
        assertNull(db.pantryItemDao().getById("flip-pantry")!!.depletedAtEpochMillis)
        assertTrue(requests.toString(), requests.isEmpty())
    }

    @Test fun immediatePantryUndoRestoresSyntheticStock() = runBlocking<Unit> {
        val id = merchant("样本糕点", SupplyMode.ONLINE_BAKERY)
        app.pantryRepository.upsert(PantryItemDraft(id = "test", merchantId = id, itemName = "合成库存",
            quantity = 1, unit = "袋", storageType = PantryStorageType.FREEZER))
        ui.setContent { CampusEatsApp(app) }
        tag("tab_GROUP_BUYS").performClick()
        tag("group_subtab_PANTRY").performClick()
        tag("pantry_search_input").performTextReplacement("合成库存")
        tag("pantry_consume_test").performScrollTo().performClick()
        tag("pantry_notice_undo").assertIsDisplayed()
        assertEquals(0, db.pantryItemDao().getById("test")!!.quantity)
        tag("pantry_notice_undo").performClick()
        ui.waitUntil(5000) { runBlocking { db.pantryItemDao().getById("test")?.quantity == 1 } }
        assertNull(db.pantryItemDao().getById("test")!!.depletedAtEpochMillis)
    }
}
