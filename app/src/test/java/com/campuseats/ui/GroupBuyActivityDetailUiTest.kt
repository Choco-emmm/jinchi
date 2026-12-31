package com.campuseats.ui

import com.campuseats.ui.components.FoodArtTags
import android.content.Context
import android.graphics.Bitmap
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.datastore.core.DataStoreFactory
import androidx.datastore.core.okio.OkioStorage
import androidx.datastore.preferences.core.PreferencesSerializer
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.campuseats.core.AppContainer
import com.campuseats.core.PlatformPackages
import com.campuseats.parser.ParseMode
import com.campuseats.parser.TriggerMode
import com.campuseats.parser.WatchSourceType
import com.campuseats.storage.ActivityListAssembler
import com.campuseats.storage.ActivityCustomEntry
import com.campuseats.storage.ActivityStage
import com.campuseats.storage.ActivityStageRules
import com.campuseats.storage.BookingState
import com.campuseats.storage.CampusMealSlot
import com.campuseats.storage.ChannelEntryDraft
import com.campuseats.storage.ChannelPlatform
import com.campuseats.storage.CourierType
import com.campuseats.storage.GroupBuyActivity
import com.campuseats.storage.GroupBuyActivityDraft
import com.campuseats.storage.GroupBuyActivityMode
import com.campuseats.storage.GroupBuyDisposition
import com.campuseats.storage.GroupBuyOrder
import com.campuseats.storage.HostedRerunMarker
import com.campuseats.storage.GroupBuyOrderDraft
import com.campuseats.storage.GroupBuyOrderItem
import com.campuseats.storage.HomeGroupSummary
import com.campuseats.storage.MealSlot
import com.campuseats.storage.Merchant
import com.campuseats.storage.MerchantDraft
import com.campuseats.storage.MerchantProfile
import com.campuseats.storage.MerchantStance
import com.campuseats.storage.PickupPoint
import com.campuseats.storage.PickupPointDraft
import com.campuseats.storage.SupplyMode
import com.campuseats.storage.UserPreferencesRepository
import com.campuseats.storage.db.CampusEatsDatabase
import com.campuseats.testutil.FakeClock
import com.campuseats.testutil.FakeExternalLaunchPort
import com.campuseats.testutil.FakeL2ParserClient
import com.campuseats.testutil.UiResourceLifecycleRule
import com.campuseats.testutil.uiTestRuleChain
import com.campuseats.testutil.waitForCondition
import com.campuseats.testutil.waitForTag
import com.campuseats.testutil.waitForText
import com.campuseats.ui.groupbuy.GroupBuysAndLeadsSection
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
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
import java.io.FileOutputStream
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class GroupBuyActivityDetailUiTest {

    private val composeRule = createComposeRule()
    private val resourceRule = UiResourceLifecycleRule()
    private val tempFolder = TemporaryFolder()

    @get:Rule
    val ruleChain = uiTestRuleChain(resourceRule, composeRule, tempFolder)

    private lateinit var database: CampusEatsDatabase
    private lateinit var clock: FakeClock
    private lateinit var prefsScope: CoroutineScope
    private lateinit var container: AppContainer
    private val launchPort = FakeExternalLaunchPort()
    private val zone: ZoneId = ZoneId.of("Asia/Shanghai")
    private val now = 1_760_000_000_000L

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        database = Room.inMemoryDatabaseBuilder(context, CampusEatsDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        clock = FakeClock(now, zone)
        prefsScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val prefsDir = tempFolder.newFolder("detail_prefs")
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
            preferencesRepository = UserPreferencesRepository(dataStore, clock),
            externalLaunchPort = launchPort,
        )
        resourceRule.database = database
        resourceRule.prefsScope = prefsScope
        runBlocking { container.preferencesRepository.completeMealPlanningOnboarding() }
    }

    private fun createCampusMerchant(name: String = "三饭打抛饭"): String = runBlocking {
        container.merchantRepository.createMerchant(
            MerchantDraft(
                name = name,
                supplyMode = SupplyMode.CAMPUS_GROUP_MEAL,
                channels = emptyList(),
            ),
        ).merchant.id
    }

    private fun createOnlineMerchant(name: String = "线上贝果店"): String = runBlocking {
        container.merchantRepository.createMerchant(
            MerchantDraft(
                name = name,
                supplyMode = SupplyMode.ONLINE_BAKERY,
                channels = emptyList(),
            ),
        ).merchant.id
    }

    private fun twoGroupMerchant(): MerchantProfile = runBlocking {
        container.preferencesRepository.setCopyGuideDirectJump(true)
        val profile = container.merchantRepository.createMerchant(
            MerchantDraft(
                name = "三饭打抛饭",
                supplyMode = SupplyMode.CAMPUS_GROUP_MEAL,
                channels = listOf(
                    ChannelEntryDraft(platform = ChannelPlatform.WECHAT_GROUP, rawTarget = "东区群", isPreferred = true),
                ),
            ),
        )
        for (name in listOf("东区群", "西区群")) {
            container.watchSourceRepository.save(profile.merchant.id, name, WatchSourceType.GROUP_CHAT)
        }
        profile
    }

    @Test
    fun sameMerchantSessions_searchTheirOwnGroupOnClick_evenAfterReopening() {
        val profile = twoGroupMerchant()
        fun saveSession(slot: CampusMealSlot, group: String) = runBlocking {
            val activity = container.groupBuyRepository.upsert(
                GroupBuyActivityDraft(
                    merchantId = profile.merchant.id,
                    channelEntryId = profile.channels.single().id,
                    summary = "${slot.displayName}打抛饭",
                    autoCaptured = true,
                    openAtEpochMillis = now - 60_000L,
                    cutoffAtEpochMillis = now + 3_600_000L,
                    mealDateEpochDay = clock.today().toEpochDay(),
                    mealSlot = slot,
                    bookingState = BookingState.ACCEPTING,
                ),
            )
            container.captureAuditLogRepository.record(
                null, null, group, "接龙", "AutoPromoted", false, activityId = activity.id,
            )
        }
        saveSession(CampusMealSlot.LUNCH, "东区群")
        saveSession(CampusMealSlot.DINNER, "西区群")
        composeRule.setContent { CampusEatsApp(container = container) }
        composeRule.waitForTag("tab_TODAY")
        composeRule.waitForTag("tab_GROUP_BUYS").performClick()

        fun search(summary: String, group: String) {
            composeRule.waitForText(summary)
            composeRule.onNodeWithText(summary).performScrollTo().assertIsDisplayed().performClick()
            composeRule.waitForTag("activity_detail_group_launch")
            val action = composeRule.onNodeWithText("复制群名并打开微信").assertIsDisplayed()
            assertThat(launchPort.clipboardCopies).isEmpty()
            action.performClick()
            composeRule.waitForIdle()
            assertThat(launchPort.clipboardCopies.single().text).isEqualTo(group)
            assertThat(launchPort.launchedPackages.single()).isEqualTo(PlatformPackages.WECHAT)
            launchPort.clipboardCopies.clear()
            launchPort.launchedPackages.clear()
            composeRule.waitForTag("activity_detail_campus_join").assertTextEquals("我已下单")
            composeRule.onNodeWithTag("activity_detail_back").performSemanticsAction(SemanticsActions.OnClick)
        }
        search("晚餐打抛饭", "西区群")
        search("午餐打抛饭", "东区群")
        search("晚餐打抛饭", "西区群")
    }

    @Test
    fun ambiguousGroups_requireChoice_andDoNotPersistItWhenWechatIsUnavailable() {
        val profile = twoGroupMerchant()
        val activity = runBlocking {
            container.watchSourceRepository.save(profile.merchant.id, "客服", WatchSourceType.MERCHANT_DM)
            container.groupBuyRepository.upsert(
                GroupBuyActivityDraft(
                    merchantId = profile.merchant.id,
                    channelEntryId = profile.channels.single().id,
                    autoCaptured = true,
                    summary = "今日午餐接龙",
                    openAtEpochMillis = now - 60_000L,
                    cutoffAtEpochMillis = now + 60_000L,
                ),
            )
        }
        launchPort.installedPackages.remove(PlatformPackages.WECHAT)
        composeRule.setContent { CampusEatsApp(container = container, openGroupActivityId = activity.id) }
        composeRule.waitForText("请选择要搜索的群")
        composeRule.onNodeWithText("东区群").assertExists()
        composeRule.onNodeWithText("客服").assertDoesNotExist()
        composeRule.onNodeWithText("复制群名并打开微信").assertDoesNotExist()
        composeRule.onNodeWithText("西区群").performClick()
        assertThat(launchPort.clipboardCopies).isEmpty()
        composeRule.waitForText("复制群名并打开微信").performClick()
        composeRule.waitForText("已复制微信群名，未检测到微信")
        assertThat(launchPort.clipboardCopies.single().text).isEqualTo("西区群")
        composeRule.onNodeWithText("今日午餐接龙").assertExists()
        composeRule.waitForTag("activity_detail_more").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForTag("activity_detail_more_merchant").performClick()
        composeRule.waitForTag("detail_edit_button")
        composeRule.onNodeWithTag("merchant_detail_back").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForTag("activity_detail_campus_join").assertTextEquals("我已下单")
        composeRule.onNodeWithTag("activity_detail_back").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForTag("tab_GROUP_BUYS").performClick()
        composeRule.waitForTag("activity_card_0").performScrollTo().performClick()
        composeRule.waitForText("请选择要搜索的群")
        composeRule.onNodeWithText("复制群名并打开微信").assertDoesNotExist()
    }

    @Test
    fun miniProgramTitleAlone_keepsSessionAndMerchantAvailableWithoutInventingALink() {
        val merchantId = createCampusMerchant()
        val activity = runBlocking {
            container.groupBuyRepository.upsert(
                GroupBuyActivityDraft(
                    merchantId = merchantId,
                    summary = "南门取餐",
                    customEntry = ActivityCustomEntry(ChannelPlatform.MINI_PROGRAM, "群接龙", "周末午餐"),
                    openAtEpochMillis = now - 60_000L,
                    cutoffAtEpochMillis = now + 60_000L,
                ),
            )
        }
        composeRule.setContent { CampusEatsApp(container = container, openGroupActivityId = activity.id) }
        composeRule.waitForText("小程序名称：周末午餐")
        composeRule.onNodeWithText("南门取餐").assertExists()
        composeRule.onNodeWithTag("activity_detail_channel").assertDoesNotExist()
        composeRule.onNodeWithText("复制群名并打开微信").assertDoesNotExist()
        assertThat(launchPort.openedUris).isEmpty()
        assertThat(launchPort.clipboardCopies).isEmpty()
        composeRule.waitForTag("activity_detail_more").performClick()
        composeRule.onNodeWithTag("activity_detail_more_copy_merchant").performClick()
        composeRule.waitForIdle()
        assertThat(launchPort.clipboardCopies.single().text).isEqualTo("三饭打抛饭")
        composeRule.waitForTag("activity_detail_more").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForTag("activity_detail_more_merchant").performClick()
        composeRule.waitForTag("detail_edit_button")
    }

    @Test
    // 首页翻牌卡把可订卡片顶到首屏之下；用高屏让卡片完整可见，点击才落得到卡片中心。
    @Config(qualifiers = "w411dp-h1900dp")
    fun allNavigationEntriesOpenDetailScreen_andDetailEditNavigatesToEditor() {
        val merchantId = createCampusMerchant()
        val activity = runBlocking {
            container.groupBuyRepository.upsert(
                GroupBuyActivityDraft(
                    merchantId = merchantId,
                    activityMode = GroupBuyActivityMode.CAMPUS_GROUP_MEAL,
                    summary = "今日晚餐打抛饭",
                    openAtEpochMillis = now - 3_600_000L,
                    cutoffAtEpochMillis = now + 3_600_000L,
                    pickupAtEpochMillis = now + 7_200_000L,
                    mealDateEpochDay = clock.today().toEpochDay(),
                    mealSlot = CampusMealSlot.DINNER,
                    bookingState = BookingState.ACCEPTING,
                ),
            )
        }

        composeRule.setContent { CampusEatsApp(container = container) }
        composeRule.waitForTag("tab_TODAY")

        // 首页的可订餐卡片直接打开详情；餐段独立规划入口已按首发规格移除。
        composeRule.onNodeWithTag("tab_MEALS").assertDoesNotExist()
        composeRule.onNodeWithTag("home_today_action_list").performScrollToNode(hasTestTag("home_bookable_meal_${activity.id}"))
        composeRule.onNodeWithTag("home_bookable_meal_${activity.id}").performClick()
        composeRule.waitForText("开团活动详情").assertIsDisplayed()
        composeRule.onNodeWithText("编辑开团活动").assertDoesNotExist()
        composeRule.waitForTag("activity_detail_more").performClick()
        composeRule.onNodeWithTag("activity_detail_more_edit").performClick()
        composeRule.waitForText("编辑开团活动").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("返回").performClick()
        composeRule.onNodeWithTag("activity_detail_back").performSemanticsAction(SemanticsActions.OnClick)

        // 2. 商家详情「正在开的团」点击进入详情页
        composeRule.onNodeWithTag("tab_MERCHANTS").performClick()
        composeRule.waitForIdle()
        composeRule.waitForTag("merchant_card_$merchantId").performScrollTo().performClick()
        composeRule.onNodeWithTag("merchant_active_activity_0").performScrollTo().performClick()
        composeRule.waitForText("开团活动详情").assertIsDisplayed()
        composeRule.onNodeWithTag("activity_detail_back").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.onNodeWithContentDescription("返回").performClick()

        // 3. 开团列表卡片点击进入详情页
        composeRule.onNodeWithTag("tab_GROUP_BUYS").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("activity_card_0").performScrollTo().performClick()
        composeRule.waitForText("开团活动详情").assertIsDisplayed()
        composeRule.onNodeWithTag("activity_detail_back").performSemanticsAction(SemanticsActions.OnClick)
    }

    @Test
    fun homeReceiptOnlyCompletesOneOfTwoOrders() {
        val merchant = createOnlineMerchant()
        val (first, second) = runBlocking {
            val activity = container.groupBuyRepository.upsert(GroupBuyActivityDraft(
                merchantId = merchant, disposition = GroupBuyDisposition.JOINED, isClosed = true,
            ))
            val draft = GroupBuyOrderDraft(
                activityId = activity.id,
                items = listOf(GroupBuyOrderItem("贝果", 1, 1200)),
                shipDateEpochDay = 20_000L,
                notes = "放自提柜",
            )
            container.groupBuyOrderRepository.upsert(draft) to container.groupBuyOrderRepository.upsert(draft)
        }
        composeRule.setContent { CampusEatsApp(container = container) }
        composeRule.waitForTag("tab_TODAY")
        composeRule.waitForTag("home_today_action_list").performScrollToNode(hasTestTag("receive_${first.id}"))
        composeRule.onNodeWithTag("receive_${first.id}").performClick()
        composeRule.waitForText("运输中 · 1 单")
        composeRule.onNodeWithTag("receive_${first.id}").assertDoesNotExist()
        composeRule.onNodeWithTag("receive_${second.id}").assertExists()
        assertThat(runBlocking { container.groupBuyOrderRepository.getOrder(first.id)!!.received }).isTrue()
    }

    @Test
    fun homeReceiptsSplit_pendingReceiptsAndAwaitingImportEntries() {
        val merchant = createOnlineMerchant()
        val (transit, received) = runBlocking {
            val activity = container.groupBuyRepository.upsert(GroupBuyActivityDraft(
                merchantId = merchant, disposition = GroupBuyDisposition.JOINED, isClosed = true,
            ))
            val t = container.groupBuyOrderRepository.upsert(
                GroupBuyOrderDraft(
                    activityId = activity.id,
                    items = listOf(GroupBuyOrderItem("贝果", 1, 1200)),
                    shipDateEpochDay = 20_000L,
                    notes = "冷链到货",
                ),
            )
            val r = container.groupBuyOrderRepository.upsert(
                GroupBuyOrderDraft(activityId = activity.id, items = listOf(GroupBuyOrderItem("吐司", 1, 800))),
            )
            container.groupBuyOrderRepository.setReceived(r.id, true)
            t to r
        }
        composeRule.setContent { CampusEatsApp(container = container) }
        composeRule.waitForTag("tab_TODAY")

        composeRule.waitForTag("home_today_action_list").performScrollToNode(hasTestTag("receive_${transit.id}"))
        composeRule.onNodeWithTag("receive_${transit.id}").assertExists()
        composeRule.onNodeWithText("运输中 · 1 单").assertIsDisplayed()
        composeRule.onNodeWithText("下一步：等待收货").assertIsDisplayed()
        composeRule.onNodeWithText("备注：冷链到货", substring = true).assertIsDisplayed()
        composeRule.onNodeWithTag("pending_receipts_import").performScrollTo()
        composeRule.onNodeWithTag("import_${received.id}").assertExists()
        composeRule.onNodeWithText("待入库 · 1 单").assertIsDisplayed()
    }

    @Test
    fun campusArtFollowsTheJoinedSessionFromListToDetailAndPickupCompletes() {
        val merchantId = createCampusMerchant("招牌吐司")
        val point = runBlocking { container.pickupPointRepository.upsert(PickupPointDraft(name = "三饭")).id }
        val activity = runBlocking {
            container.groupBuyRepository.upsert(
                GroupBuyActivityDraft(
                    merchantId = merchantId,
                    activityMode = GroupBuyActivityMode.CAMPUS_GROUP_MEAL,
                    summary = "玄米青苹果米堡",
                    openAtEpochMillis = now - 3_600_000L,
                    cutoffAtEpochMillis = now + 3_600_000L,
                    pickupAtEpochMillis = now + 7_200_000L,
                    mealDateEpochDay = clock.today().toEpochDay(),
                    mealSlot = CampusMealSlot.DINNER,
                    pickupPointId = point,
                    providedPickupPointIds = listOf(point),
                    bookingState = BookingState.ACCEPTING,
                ),
            )
        }
        composeRule.setContent { CampusEatsApp(container = container) }
        composeRule.waitForTag("tab_TODAY")
        fun checkArt(parent: String) = composeRule.onNode(
            hasTestTag(FoodArtTags.image("food_b02_apple")) and hasAnyAncestor(hasTestTag(parent)),
            useUnmergedTree = true,
        ).performScrollTo().assertIsDisplayed()

        composeRule.waitForTag("tab_GROUP_BUYS").performClick()
        composeRule.waitForTag("activity_card_0").performScrollTo()
        checkArt("activity_card_0")
        composeRule.onNodeWithTag("activity_card_0").performClick()
        composeRule.waitForTag("activity_detail_header")
        checkArt("activity_detail_header")
        composeRule.onNodeWithText("用餐场次：10月9日 晚餐 · ", substring = true).assertExists()
        composeRule.onNodeWithTag("activity_detail_cutoff").performScrollTo().assertTextEquals("17:53")
        composeRule.onNodeWithTag("activity_detail_join_hint").assertDoesNotExist()
        composeRule.waitForTag("activity_detail_campus_join").assertTextEquals("我已下单").performClick()
        // 单取餐点沿用 U10 一步直记并展示撤销条，不弹出多点选择面板。
        composeRule.waitForTag("quick_follow_snackbar")
        composeRule.waitForTag("activity_detail_complete").assertTextEquals("确认取餐")
        composeRule.onNodeWithText("我的取餐点").assertExists()
        composeRule.onNodeWithTag("activity_detail_actual_point").assertTextEquals("三饭")
        composeRule.onNodeWithTag("activity_detail_back").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForTag("tab_TODAY").performClick()
        val pickup = "home_pending_pickup_${activity.id}"
        val toggle = "pickup_toggle_campus-${activity.id}"
        composeRule.waitForTag("home_today_action_list").performScrollToNode(hasTestTag(toggle))
        composeRule.onNodeWithTag(toggle).performClick()
        composeRule.waitForTag("home_today_action_list").performScrollToNode(hasTestTag(pickup))
        val ticket = hasAnyAncestor(hasTestTag("ticket_campus-${activity.id}"))
        for (label in listOf("晚餐 · 已跟团", "预计取餐", "18:53")) {
            composeRule.onNode(ticket and androidx.compose.ui.test.hasText(label), useUnmergedTree = true).assertIsDisplayed()
        }
        composeRule.onNodeWithText("取餐点：三饭", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("home_pending_complete_${activity.id}").performScrollTo().performClick()
        composeRule.waitForCondition("已取餐场次退出待取餐") {
            composeRule.onAllNodesWithTag(pickup).fetchSemanticsNodes().isEmpty()
        }
    }

    @Test
    fun homePendingPickupAndLaunchArgOpenDetailScreen() {
        val merchantId = createCampusMerchant()
        val joined = runBlocking {
            val act = container.groupBuyRepository.upsert(
                GroupBuyActivityDraft(
                    merchantId = merchantId,
                    activityMode = GroupBuyActivityMode.CAMPUS_GROUP_MEAL,
                    summary = "已跟团待取餐",
                    autoCaptured = true,
                    openAtEpochMillis = now - 3_600_000L,
                    cutoffAtEpochMillis = now + 3_600_000L,
                    pickupAtEpochMillis = now + 7_200_000L,
                    mealDateEpochDay = clock.today().toEpochDay(),
                    mealSlot = CampusMealSlot.DINNER,
                    bookingState = BookingState.ACCEPTING,
                ),
            )
            container.captureAuditLogRepository.record(
                null, null, "午餐群", "下单", "AutoPromoted", false, activityId = act.id, hitKeyword = "下单",
            )
            container.captureAuditLogRepository.record(
                null, null, "午餐群", "更新截单", "CutoffUpdated", false, activityId = act.id,
            )
            container.groupBuyRepository.joinCampusActivity(act.id, null, "窗口取餐")
        }

        composeRule.setContent {
            CampusEatsApp(container = container, openGroupActivityId = joined.id)
        }

        // 启动直达开团活动 ID 进入详情页而非编辑页；来源信息收进右上角更多菜单。
        composeRule.waitForText("开团活动详情").assertIsDisplayed()
        composeRule.onNodeWithTag("activity_detail_more_source_info").assertDoesNotExist()
        composeRule.onNodeWithTag("activity_detail_more").performClick()
        composeRule.onNodeWithText("撤销本地跟团记录").assertExists()
        composeRule.onNodeWithTag("activity_detail_more_source_info").assertTextEquals("来源与开团规律").performClick()
        composeRule.waitForText("午餐群").assertIsDisplayed()
        composeRule.onNodeWithText("查看商家").performClick()
        composeRule.waitForTag("merchant_detail_back").performClick()
        composeRule.waitForTag("activity_detail_back").performSemanticsAction(SemanticsActions.OnClick)

        // 首页「待取餐」点击进入详情页（超过 30 分钟的取餐凭条默认折叠，先展开）
        composeRule.waitForTag("home_today_action_list").performScrollToNode(hasTestTag("pickup_toggle_campus-${joined.id}"))
        composeRule.onNodeWithTag("pickup_toggle_campus-${joined.id}").performClick()
        composeRule.waitForTag("home_today_action_list").performScrollToNode(hasTestTag("home_pending_pickup_${joined.id}"))
        composeRule.onNodeWithTag("home_pending_pickup_${joined.id}").performClick()
        composeRule.waitForText("开团活动详情").assertIsDisplayed()
    }

    @Test
    fun deletingFromEditorShowsMissingFallbackInDetailAndRecoversOnBack() {
        val merchantId = createCampusMerchant()
        val activity = runBlocking {
            container.groupBuyRepository.upsert(
                GroupBuyActivityDraft(
                    merchantId = merchantId,
                    summary = "将被删除的活动",
                    openAtEpochMillis = now - 3_600_000L,
                    cutoffAtEpochMillis = now + 3_600_000L,
                    bookingState = BookingState.ACCEPTING,
                ),
            )
        }

        composeRule.setContent {
            CampusEatsApp(container = container, openGroupActivityId = activity.id)
        }

        composeRule.onNodeWithText("开团活动详情").assertIsDisplayed()
        composeRule.waitForTag("activity_detail_more").performClick()
        composeRule.onNodeWithTag("activity_detail_more_edit").performClick()
        composeRule.onNodeWithTag("delete_group_activity_button").performClick()
        composeRule.onNodeWithTag("delete_activity_confirm").performClick()
        composeRule.waitForTag("activity_detail_missing")

        composeRule.onNodeWithTag("activity_detail_missing").assertIsDisplayed()
        composeRule.onNodeWithText("该开团活动已删除或不存在").assertIsDisplayed()
        composeRule.onNodeWithTag("activity_detail_missing_back").performClick()
        composeRule.waitForIdle()
        composeRule.waitForTag("tab_TODAY").assertIsDisplayed()
    }

    @Test
    fun pendingVerificationQuickConfirm_exitsPendingWithoutLearning() {
        val merchantId = createCampusMerchant()
        val pending = runBlocking {
            container.groupBuyRepository.upsert(
                GroupBuyActivityDraft(
                    merchantId = merchantId,
                    summary = "AI 自动落库待核实",
                    autoCaptured = true,
                    pendingVerification = true,
                ),
            )
        }

        composeRule.setContent {
            CampusEatsApp(container = container, openGroupActivityId = pending.id)
        }

        composeRule.waitForTag("activity_detail_pending_bar")
        composeRule.onNodeWithTag("activity_detail_confirm_ok").performScrollTo().assertIsDisplayed().performClick()
        composeRule.waitForText("已确认无误")

        composeRule.onNodeWithTag("activity_detail_pending_bar").assertDoesNotExist()
        composeRule.onNodeWithText("已确认无误").assertIsDisplayed()

        val updated = runBlocking { container.groupBuyRepository.getActivity(pending.id)!! }
        assertThat(updated.bookingState).isEqualTo(BookingState.ACCEPTING)
        assertThat(updated.manuallyEdited).isTrue()
        assertThat(updated.openAtEpochMillis).isNotNull()
        assertThat(ActivityStageRules.derive(updated, now, zone)).isNotEqualTo(ActivityStage.PENDING_VERIFICATION)

        val samples = runBlocking { container.merchantLearningSampleRepository.listUnconsumed(merchantId) }
        assertThat(samples).isEmpty()
    }

    @Test
    fun campusMealDetail_logMealPrefillsSlotAndClearsOnBack() {
        val merchantId = createCampusMerchant("广工打抛饭")
        val openAct = runBlocking {
            container.groupBuyRepository.upsert(
                GroupBuyActivityDraft(
                    merchantId = merchantId,
                    activityMode = GroupBuyActivityMode.CAMPUS_GROUP_MEAL,
                    summary = "周五泰式打抛饭加煎蛋",
                    openAtEpochMillis = now - 3_600_000L,
                    cutoffAtEpochMillis = now + 3_600_000L,
                    pickupAtEpochMillis = now + 7_200_000L,
                    mealDateEpochDay = clock.today().toEpochDay(),
                    mealSlot = CampusMealSlot.DINNER,
                    bookingState = BookingState.ACCEPTING,
                ),
            )
        }

        composeRule.setContent {
            CampusEatsApp(container = container, openGroupActivityId = openAct.id)
        }

        composeRule.waitForText("周五泰式打抛饭加煎蛋")
        // 校园团餐详情禁止物流/发货文案
        composeRule.onAllNodesWithText("发货", substring = true).assertCountEquals(0)
        composeRule.onAllNodesWithText("快递", substring = true).assertCountEquals(0)

        composeRule.onNodeWithTag("activity_detail_more").performClick()
        composeRule.onNodeWithText("记一餐").performClick()
        composeRule.waitForTag("meal_time_pick").performScrollTo()
        composeRule.onNodeWithText("晚餐", substring = true).assertIsDisplayed()
        composeRule.onNodeWithContentDescription("返回").performClick()
        composeRule.waitForText("开团活动详情")

        // 返回首页再进同一商家手动新记一餐，确认不携带过期 mealPrefill
        composeRule.onNodeWithTag("activity_detail_back").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForTag("tab_MERCHANTS").performClick()
        composeRule.waitForTag("merchant_card_$merchantId").performScrollTo().performClick()
        composeRule.waitForTag("merchant_detail_log_meal").performClick()
        composeRule.waitForTag("meal_time_pick").performScrollTo()
        composeRule.onNodeWithText(MealSlot.SNACK.displayName, substring = true).assertIsDisplayed()
    }

    @Test
    fun campusMealDetail_addPantrySavesItemForMerchant() {
        val merchantId = createCampusMerchant("广工打抛饭")
        val openAct = runBlocking {
            container.groupBuyRepository.upsert(
                GroupBuyActivityDraft(
                    merchantId = merchantId,
                    activityMode = GroupBuyActivityMode.CAMPUS_GROUP_MEAL,
                    summary = "打抛饭",
                    openAtEpochMillis = now - 3_600_000L,
                    cutoffAtEpochMillis = now + 3_600_000L,
                    bookingState = BookingState.ACCEPTING,
                ),
            )
        }

        composeRule.setContent {
            CampusEatsApp(container = container, openGroupActivityId = openAct.id)
        }

        composeRule.waitForText("打抛饭")
        composeRule.onNodeWithTag("activity_detail_more").performClick()
        composeRule.onNodeWithText("记入囤货").performClick()
        composeRule.waitForTag("pantry_name_input").performTextInput("冷冻打抛酱")
        composeRule.onNodeWithTag("pantry_save_button").performClick()
        composeRule.waitForText("已入库“冷冻打抛酱”")
        val pantryItems = runBlocking { database.pantryItemDao().getAll() }
        assertThat(pantryItems.map { it.itemName }).contains("冷冻打抛酱")
        assertThat(pantryItems.single { it.itemName == "冷冻打抛酱" }.merchantId).isEqualTo(merchantId)
    }

    @Test
    fun campusMealDetail_closedActivityJoinEditPreservesClosedState() {
        val merchantId = createCampusMerchant("广工打抛饭")
        val p1 = runBlocking {
            container.pickupPointRepository.upsert(PickupPointDraft(name = "三饭")).id
        }
        val p2 = runBlocking {
            container.pickupPointRepository.upsert(PickupPointDraft(name = "四饭")).id
        }
        val openAct = runBlocking {
            container.groupBuyRepository.upsert(
                GroupBuyActivityDraft(
                    merchantId = merchantId,
                    activityMode = GroupBuyActivityMode.CAMPUS_GROUP_MEAL,
                    summary = "周五泰式打抛饭",
                    openAtEpochMillis = now - 3_600_000L,
                    cutoffAtEpochMillis = now + 3_600_000L,
                    pickupAtEpochMillis = now + 7_200_000L,
                    mealDateEpochDay = clock.today().toEpochDay(),
                    mealSlot = CampusMealSlot.DINNER,
                    pickupPointId = p1,
                    providedPickupPointIds = listOf(p1, p2),
                    bookingState = BookingState.ACCEPTING,
                ),
            )
        }

        composeRule.setContent {
            CampusEatsApp(container = container, openGroupActivityId = openAct.id)
        }

        composeRule.waitForText("三饭、四饭").performScrollTo().assertIsDisplayed()
        composeRule.waitForTag("activity_detail_campus_join").assertTextEquals("我已下单").performClick()
        composeRule.onNodeWithTag("campus_join_point_$p1").performClick()
        composeRule.onNodeWithTag("campus_join_note").performTextInput("不要辣")
        composeRule.onNodeWithTag("campus_join_save").performClick()
        composeRule.waitForText("三饭")
        composeRule.onNodeWithTag("activity_detail_actual_point").assertTextEquals("三饭")
        composeRule.onNodeWithTag("activity_detail_pickup_note").performScrollTo().assertTextEquals("不要辣")
        composeRule.mainClock.advanceTimeBy(5_000L)
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("activity_detail_complete").assertTextEquals("确认取餐").performClick()
        composeRule.waitForTag("activity_detail_log_meal").assertTextEquals("记一餐")
        composeRule.onNodeWithText(" · 已取餐", substring = true).assertExists()
        composeRule.onNodeWithTag("activity_detail_complete").assertDoesNotExist()
        val closedBeforeEdit = runBlocking { container.groupBuyRepository.getActivity(openAct.id)!! }
        assertThat(closedBeforeEdit.isClosed).isTrue()

        // 修改已结束活动的取餐点与速记，不应复活进首页待取餐
        composeRule.mainClock.advanceTimeBy(5_000L)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("activity_detail_campus_join").performScrollTo().performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForTag("campus_join_point_$p2").performClick()
        composeRule.onNodeWithTag("campus_join_note").performTextClearance()
        composeRule.onNodeWithTag("campus_join_note").performTextInput("加葱花")
        composeRule.onNodeWithTag("campus_join_save").performClick()
        composeRule.waitForText("四饭")
        composeRule.onNodeWithTag("activity_detail_actual_point").assertTextEquals("四饭")

        val closedAfterEdit = runBlocking { container.groupBuyRepository.getActivity(openAct.id)!! }
        assertThat(closedAfterEdit.isClosed).isTrue()
        assertThat(closedAfterEdit.actualPickupPointId).isEqualTo(p2)
        assertThat(closedAfterEdit.pickupNote).isEqualTo("加葱花")
        assertThat(HomeGroupSummary.isPendingCampusPickup(closedAfterEdit)).isFalse()

        composeRule.onNodeWithTag("activity_detail_back").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForTag("tab_TODAY")
        composeRule.onNodeWithTag("home_pending_pickup").assertDoesNotExist()
    }

    @Test
    fun onlineGroupBuyDetail_displaysOrdersAndOpensFullscreenPhotoPreview() {
        val merchantId = createOnlineMerchant("线上吐司社")
        val photoFile = tempFolder.newFile("order_screenshot.png")
        val bmp = Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888)
        FileOutputStream(photoFile).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }

        val shipDay = LocalDate.of(2025, 10, 12).toEpochDay()
        val activity = runBlocking {
            container.groupBuyRepository.upsert(
                GroupBuyActivityDraft(
                    merchantId = merchantId,
                    activityMode = GroupBuyActivityMode.ONLINE_GROUP_BUY,
                    summary = "十月贝果开团",
                    openAtEpochMillis = now - 7_200_000L,
                    cutoffAtEpochMillis = now - 3_600_000L,
                    bookingState = BookingState.CLOSED,
                    disposition = GroupBuyDisposition.JOINED,
                ),
            )
        }
        runBlocking {
            container.groupBuyOrderRepository.upsert(
                GroupBuyOrderDraft(
                    activityId = activity.id,
                    items = listOf(GroupBuyOrderItem("全麦贝果", 2, 1200)),
                    shipDateEpochDay = shipDay,
                    courier = CourierType.SF_EXPRESS_COLD,
                    origin = "杭州",
                    orderImagePaths = listOf(photoFile.absolutePath),
                ),
            )
        }

        composeRule.setContent {
            CampusEatsApp(container = container, openGroupActivityId = activity.id)
        }

        composeRule.onNodeWithText("开团活动详情").assertIsDisplayed()
        composeRule.onNodeWithTag("detail_confirm_receipt").assertDoesNotExist()
        composeRule.waitForTag("detail_order_receipt_0").performScrollTo().performClick()
        composeRule.waitForTag("receipt_confirm").performClick()
        composeRule.waitForText("全麦贝果 ×2 · 已收 2").performScrollTo().assertIsDisplayed()
        composeRule.waitForText("已收货 · 撤销").performScrollTo().performClick()
        // 撤销异步写入后，订单行才会移除实收数量。
        composeRule.onNodeWithTag("detail_order_card_0").performScrollTo().assertIsDisplayed()
        composeRule.waitForText("全麦贝果 ×2").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("实付 ¥24.00").performScrollTo().assertIsDisplayed()

        // 点击订单截图缩略图打开全屏预览，关闭后不删图
        composeRule.onNodeWithTag("detail_order_0_photo_0").performScrollTo().performClick()
        composeRule.waitForTag("photo_preview_dialog").assertIsDisplayed()
        composeRule.onNodeWithText("第 1 / 1 张").assertIsDisplayed()
        composeRule.onNodeWithTag("photo_preview_close").assertIsDisplayed()
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForCondition("photo preview dialog dismissal") {
            composeRule.onAllNodesWithTag("photo_preview_dialog").fetchSemanticsNodes().isEmpty()
        }
    }

    @Test
    fun compactCards_campusHasNoShippingCopy_andAssemblerUsesZone() {
        val nyZone = ZoneId.of("America/New_York")
        // 2025-10-09 22:00 Asia/Shanghai == 2025-10-09 10:00 America/New_York
        val checkTime = Instant.parse("2025-10-09T14:00:00Z").toEpochMilli()
        val nyToday = Instant.ofEpochMilli(checkTime).atZone(nyZone).toLocalDate()
        val shYesterdayEndCheck = GroupBuyActivity(
            id = "a-tz",
            merchantId = "m-1",
            activityMode = GroupBuyActivityMode.CAMPUS_GROUP_MEAL,
            channelEntryId = null,
            openAtEpochMillis = checkTime - 3_600_000L,
            cutoffAtEpochMillis = null,
            cutoffIsEstimated = false,
            pickupAtEpochMillis = null,
            summary = "跨时区午餐",
            isClosed = false,
            disposition = GroupBuyDisposition.PENDING,
            manuallyEdited = true,
            mealDateEpochDay = nyToday.minusDays(1).toEpochDay(),
            bookingState = BookingState.ACCEPTING,
            createdAtEpochMillis = checkTime - 7_200_000L,
            updatedAtEpochMillis = checkTime - 3_600_000L,
        )
        // 在 NY 时区已是次日，应被归入历史而非可订中
        val nyBucket = ActivityListAssembler.partition(
            activities = listOf(shYesterdayEndCheck),
            ordersByActivity = emptyMap(),
            importedOrderIds = emptySet(),
            nowMillis = checkTime,
            zone = nyZone,
        )
        assertThat(nyBucket.bookable).isEmpty()
        assertThat(nyBucket.history.map { it.id }).containsExactly("a-tz")
    }

    @Test
    fun compactCards_campusShowsJoinedSummaryWithoutShipping_onlineShowsTotalAndDate() {
        val campusMerchant = MerchantProfile(
            merchant = Merchant(
                id = "m-c", name = "三饭小馆", aliases = emptyList(),
                supplyMode = SupplyMode.CAMPUS_GROUP_MEAL, stance = MerchantStance.TO_EXPLORE,
                noteUrl = null, isArchived = false, deletedAtEpochMillis = null,
                createdAtEpochMillis = now, updatedAtEpochMillis = now,
            ),
            channels = emptyList(),
            groups = emptyList(),
        )
        val onlineMerchant = MerchantProfile(
            merchant = Merchant(
                id = "m-o", name = "线上吐司", aliases = emptyList(),
                supplyMode = SupplyMode.ONLINE_BAKERY, stance = MerchantStance.TO_EXPLORE,
                noteUrl = null, isArchived = false, deletedAtEpochMillis = null,
                createdAtEpochMillis = now, updatedAtEpochMillis = now,
            ),
            channels = emptyList(),
            groups = emptyList(),
        )
        val campusJoined = GroupBuyActivity(
            id = "a-campus",
            merchantId = "m-c",
            activityMode = GroupBuyActivityMode.CAMPUS_GROUP_MEAL,
            channelEntryId = null,
            openAtEpochMillis = now - 3_600_000L,
            cutoffAtEpochMillis = now + 3_600_000L,
            cutoffIsEstimated = false,
            pickupAtEpochMillis = now + 7_200_000L,
            summary = "打抛饭",
            isClosed = false,
            disposition = GroupBuyDisposition.JOINED,
            manuallyEdited = true,
            actualPickupPointId = "pp-1",
            pickupNote = "少辣",
            bookingState = BookingState.ACCEPTING,
            createdAtEpochMillis = now,
            updatedAtEpochMillis = now,
        )
        val onlineJoined = GroupBuyActivity(
            id = "a-online",
            merchantId = "m-o",
            activityMode = GroupBuyActivityMode.ONLINE_GROUP_BUY,
            channelEntryId = null,
            openAtEpochMillis = now - 3_600_000L,
            cutoffAtEpochMillis = now + 3_600_000L,
            cutoffIsEstimated = false,
            pickupAtEpochMillis = null,
            summary = "冷冻贝果",
            isClosed = false,
            disposition = GroupBuyDisposition.JOINED,
            manuallyEdited = true,
            bookingState = BookingState.ACCEPTING,
            createdAtEpochMillis = now,
            updatedAtEpochMillis = now,
        )
        val shipDay = LocalDate.of(2025, 10, 12).toEpochDay()
        val order = GroupBuyOrder(
            id = "o-1",
            activityId = onlineJoined.id,
            items = listOf(GroupBuyOrderItem("全麦贝果", 2, 1200)),
            totalPaidCents = null,
            totalManuallyOverridden = false,
            shipDateEpochDay = shipDay,
            courier = CourierType.SF_EXPRESS_COLD,
            origin = "杭州",
            notes = "放自提柜",
            createdAtEpochMillis = now,
            updatedAtEpochMillis = now,
        )
        val point = PickupPoint("pp-1", "三饭", emptyList(), 0, now, now)

        composeRule.setContent {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                GroupBuysAndLeadsSection(
                    activities = listOf(campusJoined, onlineJoined),
                    todayEpochDay = Instant.ofEpochMilli(now).atZone(zone).toLocalDate().toEpochDay().toInt(),
                    leads = emptyList(),
                    merchants = listOf(campusMerchant, onlineMerchant),
                    zoneId = zone,
                    nowEpochMillis = now,
                    onConvertLead = { _, _, _, _, _, _ -> },
                    onDiscardLead = {},
                    onOpenActivity = {},
                    onCreateActivity = {},
                    onSetDisposition = { _, _ -> },
                    onDeleteActivity = {},
                    ordersByActivity = mapOf(onlineJoined.id to listOf(order)),
                    pickupPointName = { id -> if (id == point.id) point.name else null },
                )
            }
        }

        composeRule.onNodeWithTag("segment_JOINED").performClick()
        composeRule.onNodeWithText("已跟团 · 三饭 · 少辣", useUnmergedTree = true)
            .performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText(
            "已跟团 · 1 笔 2 件 ¥24.00 · 待发货 · 10/12 发货 · 备注：放自提柜",
            useUnmergedTree = true,
        ).performScrollTo().assertIsDisplayed()

        composeRule.onAllNodesWithText("未填发货日期", substring = true).assertCountEquals(0)
        composeRule.onAllNodesWithText("跟团订单（", substring = true).assertCountEquals(0)
    }

    @Test
    fun missingActivityId_showsFallbackWithoutEditAction() {
        composeRule.setContent {
            CampusEatsApp(container = container, openGroupActivityId = "non-existent-id")
        }
        composeRule.waitForTag("activity_detail_missing")
        composeRule.onNodeWithText("该开团活动已删除或不存在").assertIsDisplayed()
        composeRule.onNodeWithTag("activity_detail_more").assertDoesNotExist()
        composeRule.onNodeWithTag("activity_detail_missing_back").performClick()
        composeRule.waitForTag("tab_TODAY")
    }

    @Test
    fun pendingVerificationEditComplete_navigatesToEditorAndPreservesDraft() {
        val merchantId = createCampusMerchant("待核实编辑商家")
        val pending = runBlocking {
            container.groupBuyRepository.upsert(
                GroupBuyActivityDraft(
                    merchantId = merchantId,
                    summary = "待编辑补全的活动",
                    autoCaptured = true,
                    pendingVerification = true,
                ),
            )
        }

        composeRule.setContent {
            CampusEatsApp(container = container, openGroupActivityId = pending.id)
        }
        composeRule.waitForTag("activity_detail_pending_bar")
        composeRule.onNodeWithTag("activity_detail_edit_complete").performClick()
        composeRule.waitForText("编辑开团活动").assertIsDisplayed()
        composeRule.onNodeWithTag("activity_summary").performScrollTo()
        composeRule.onNodeWithText("待编辑补全的活动").assertIsDisplayed()
    }

    @Test
    fun hostedRerunBanner_showsOnMarkedActivityAndClearsOnRetrySuccess() {
        val merchantId = createOnlineMerchant("线上吐司社")
        runBlocking {
            container.watchSourceRepository.save(
                merchantId = merchantId,
                sourceName = "吐司社群",
                sourceType = WatchSourceType.GROUP_CHAT,
                triggerMode = TriggerMode.ANY_NOTIFICATION,
                parseMode = ParseMode.AI_HOSTED,
            )
        }
        val activity = runBlocking {
            container.groupBuyRepository.upsert(
                GroupBuyActivityDraft(
                    merchantId = merchantId,
                    activityMode = GroupBuyActivityMode.ONLINE_GROUP_BUY,
                    summary = "本地暂存团",
                    openAtEpochMillis = now - 3_600_000L,
                    cutoffAtEpochMillis = now + 3_600_000L,
                    bookingState = BookingState.ACCEPTING,
                ),
            )
        }
        val hostedJson = """
            {"actions":[{"action":"CREATE","supplyMode":"DELIVERY",
              "cutoffAt":"2025-10-10 12:00","summary":"AI 重跑新团","confidence":"HIGH"}]}
        """.trimIndent()
        val l2 = FakeL2ParserClient(Result.success(hostedJson))
        val testContainer = AppContainer(
            clock = clock,
            database = database,
            preferencesRepository = container.preferencesRepository,
            externalLaunchPort = FakeExternalLaunchPort(),
            l2ClientOverride = l2,
        )
        runBlocking {
            testContainer.preferencesRepository.saveHostedRerun(
                HostedRerunMarker(
                    activityId = activity.id,
                    sourceKey = "吐司社群",
                    sourceName = "吐司社群",
                    rawBatchText = "明天 12:00 截单",
                    capturedAtEpochMillis = now,
                ),
            )
        }

        composeRule.setContent {
            CampusEatsApp(container = testContainer, openGroupActivityId = activity.id)
        }

        composeRule.waitForTag("activity_detail_hosted_rerun_bar")
        composeRule.onNodeWithText("AI 未完成识别，已使用本地规则").assertIsDisplayed()
        composeRule.onNodeWithTag("activity_detail_retry_hosted").assertIsDisplayed()

        composeRule.onNodeWithTag("activity_detail_retry_hosted").performClick()
        composeRule.waitUntil(5_000) {
            runBlocking { testContainer.preferencesRepository.getHostedRerun(activity.id) == null }
        }

        composeRule.onNodeWithTag("activity_detail_hosted_rerun_bar").assertDoesNotExist()
        val cleared = runBlocking { testContainer.preferencesRepository.getHostedRerun(activity.id) }
        assertThat(cleared).isNull()
    }
}
