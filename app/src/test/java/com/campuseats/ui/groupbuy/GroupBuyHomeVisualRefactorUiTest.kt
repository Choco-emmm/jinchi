package com.campuseats.ui.groupbuy

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.campuseats.storage.BookingState
import com.campuseats.storage.CampusMealSlot
import com.campuseats.storage.ChannelEntry
import com.campuseats.storage.ChannelPlatform
import com.campuseats.storage.GroupBuyActivity
import com.campuseats.storage.GroupBuyActivityMode
import com.campuseats.storage.GroupBuyDisposition
import com.campuseats.storage.Merchant
import com.campuseats.storage.MerchantProfile
import com.campuseats.storage.MerchantStance
import com.campuseats.storage.PickupPoint
import com.campuseats.storage.SupplyMode
import com.campuseats.ui.theme.CampusEatsTheme
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * 开团首页暖纸布局：
 * - 临近截单时间直接显示在活动卡片内；
 * - 正常字号、活动充足时首屏至少可见三场完整活动；
 * - 筛选按需展开，日历与列表独立；
 * - 数量与所见筛选一致，校园餐次筛选不混入线上团购，切换日历不修改今日选餐。
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h800dp-xhdpi")
class GroupBuyHomeVisualRefactorUiTest {

    @get:Rule
    val rule = createComposeRule()

    private lateinit var rootView: View

    private val zone: ZoneId = ZoneId.of("Asia/Shanghai")
    private val now = LocalDate.of(2026, 12, 27)
        .atTime(11, 15)
        .atZone(zone)
        .toInstant()
        .toEpochMilli()
    private val today: LocalDate = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()

    private val pickupPoints = listOf(
        PickupPoint("p1", "三饭南门", emptyList(), 0, now, now),
        PickupPoint("p2", "学校南门", emptyList(), 1, now, now),
    )

    private fun profile(id: String, name: String, supplyMode: SupplyMode): MerchantProfile =
        MerchantProfile(
            merchant = Merchant(
                id = id,
                name = name,
                aliases = emptyList(),
                supplyMode = supplyMode,
                stance = MerchantStance.TO_EXPLORE,
                noteUrl = null,
                isArchived = false,
                deletedAtEpochMillis = null,
                createdAtEpochMillis = now,
                updatedAtEpochMillis = now,
            ),
            channels = listOf(
                ChannelEntry(
                    id = "ch-$id",
                    merchantId = id,
                    platform = ChannelPlatform.WECHAT_GROUP,
                    label = "微信群",
                    rawTarget = "campus-eats://group/$id",
                    isPreferred = true,
                    createdAtEpochMillis = now,
                ),
            ),
            groups = emptyList(),
        )

    private fun campusActivity(
        id: String,
        merchantId: String,
        summary: String,
        slot: CampusMealSlot,
        cutoffMinutesFromNow: Long,
        pickupHour: Int,
        pickupMinute: Int = 10,
        pointIds: List<String> = listOf("p1"),
    ) = GroupBuyActivity(
        id = id,
        merchantId = merchantId,
        activityMode = GroupBuyActivityMode.CAMPUS_GROUP_MEAL,
        channelEntryId = "ch-$merchantId",
        openAtEpochMillis = now - 3_600_000L,
        cutoffAtEpochMillis = now + cutoffMinutesFromNow * 60_000L,
        cutoffIsEstimated = false,
        pickupAtEpochMillis = today.atTime(pickupHour, pickupMinute).atZone(zone).toInstant().toEpochMilli(),
        summary = summary,
        isClosed = false,
        disposition = GroupBuyDisposition.PENDING,
        manuallyEdited = true,
        bookingState = BookingState.ACCEPTING,
        mealSlot = slot,
        mealDateEpochDay = today.toEpochDay(),
        providedPickupPointIds = pointIds,
        createdAtEpochMillis = now,
        updatedAtEpochMillis = now,
    )

    private fun onlineActivity(
        id: String,
        merchantId: String,
        summary: String,
        cutoffMinutesFromNow: Long = 180L,
    ) = GroupBuyActivity(
        id = id,
        merchantId = merchantId,
        activityMode = GroupBuyActivityMode.ONLINE_GROUP_BUY,
        channelEntryId = "ch-$merchantId",
        openAtEpochMillis = now - 3_600_000L,
        cutoffAtEpochMillis = now + cutoffMinutesFromNow * 60_000L,
        cutoffIsEstimated = false,
        pickupAtEpochMillis = null,
        summary = summary,
        isClosed = false,
        disposition = GroupBuyDisposition.PENDING,
        manuallyEdited = true,
        bookingState = BookingState.ACCEPTING,
        createdAtEpochMillis = now,
        updatedAtEpochMillis = now,
    )

    private fun mount(
        activities: List<GroupBuyActivity>,
        merchants: List<MerchantProfile>,
        dark: Boolean = false,
        fontScale: Float = 1f,
        widthDp: Int = 360,
        viewportHeightDp: Int = 712,
        dismissed: Set<String> = emptySet(),
        onOpenActivity: (GroupBuyActivity) -> Unit = {},
    ) {
        rule.setContent {
            rootView = LocalView.current
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
                CampusEatsTheme(darkTheme = dark) {
                    Box(
                        Modifier
                            .width(widthDp.dp)
                            .height(viewportHeightDp.dp)
                            .background(MaterialTheme.colorScheme.background),
                    ) {
                        Column(
                            Modifier
                                .fillMaxSize()
                                .verticalScroll(rememberScrollState())
                                .padding(horizontal = 16.dp, vertical = 10.dp),
                        ) {
                            GroupBuysAndLeadsSection(
                                activities = activities,
                                leads = emptyList(),
                                merchants = merchants,
                                zoneId = zone,
                                nowEpochMillis = now,
                                leadConfig = GroupBuyLeadSectionConfig(
                                    onConvertLead = { _, _, _, _, _, _ -> },
                                    onDiscardLead = {},
                                ),
                                activityActions = GroupBuyActivityActions(
                                    onOpenActivity = onOpenActivity,
                                    onCreateActivity = {},
                                    onSetDisposition = { _, _ -> },
                                    onDeleteActivity = {},
                                ),
                                orderConfig = GroupBuyOrderAndPickupConfig(
                                    todayEpochDay = today.toEpochDay().toInt(),
                                    pickupPointName = { id -> pickupPoints.firstOrNull { it.id == id }?.name },
                                ),
                                mealCandidateConfig = GroupBuyMealCandidateConfig(dismissedActivityIds = dismissed),
                                emptyStateConfig = GroupBuyEmptyStateConfig(),
                                onPickScreenshot = {},
                                onCreateActivity = {},
                            )
                        }
                    }
                }
            }
        }
    }

    private fun capture(name: String) {
        rule.waitForIdle()
        rule.runOnIdle {
            val bitmap = Bitmap.createBitmap(rootView.width, rootView.height, Bitmap.Config.ARGB_8888)
            rootView.draw(Canvas(bitmap))
            val target = File("build/reports/groupbuy-u08/$name.png")
            target.parentFile?.mkdirs()
            target.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
            bitmap.recycle()
        }
    }

    @Test
    fun nearCutoffTimeAppearsOnClickableActivityCard() {
        val merchants = listOf(
            profile("m1", "老王黄焖鸡", SupplyMode.CAMPUS_GROUP_MEAL),
            profile("m2", "一饭小厨", SupplyMode.CAMPUS_GROUP_MEAL),
        )
        val opened = mutableListOf<String>()

        mount(
            activities = listOf(
                campusActivity("a-urgent", "m1", "黄焖鸡 15 元 · 加饭免费", CampusMealSlot.LUNCH, 15, 12, 10, listOf("p1", "p2")),
                campusActivity("a-later", "m2", "双拼套餐送例汤", CampusMealSlot.DINNER, 180, 18, 0),
            ),
            merchants = merchants,
            onOpenActivity = { opened += it.id },
        )

        rule.onNodeWithTag("group_chalkboard").assertDoesNotExist()
        rule.onNodeWithText("11:30", useUnmergedTree = true).assertIsDisplayed()
        val card = rule.onNodeWithTag("activity_card_0").assertIsDisplayed()
        assertThat(card.getBoundsInRoot().top.value)
            .isAtLeast(rule.onNodeWithTag("group_filter_toggle").getBoundsInRoot().bottom.value)
        card.performClick()
        assertThat(opened).containsExactly("a-urgent")
    }

    @Test
    fun dismissedMealsStayOutOfActiveList() {
        mount(visualUrgentActivities(), visualMerchants(), dismissed = setOf("a1"))
        rule.onNodeWithTag("meal_dismissed_section").assertIsDisplayed()
        rule.onNodeWithTag("record_order_a1").assertDoesNotExist()
        rule.onNodeWithText("一饭小厨").assertIsDisplayed()
    }

    @Test
    fun actionAndFilterControlsEachFitOneRow() {
        val merchants = listOf(profile("m2", "一饭小厨", SupplyMode.CAMPUS_GROUP_MEAL))
        mount(
            activities = listOf(
                campusActivity("a-later", "m2", "双拼套餐送例汤", CampusMealSlot.DINNER, 180, 18, 0),
            ),
            merchants = merchants,
        )
        fun assertSingleRow(vararg tags: String) {
            val bounds = tags.map { rule.onNodeWithTag(it).assertIsDisplayed().getBoundsInRoot() }
            assertThat(bounds.maxOf { it.top.value }).isLessThan(bounds.minOf { it.bottom.value })
        }
        assertSingleRow("group_capture_pick", "create_group_activity_button", "quick_record_order", "group_more_menu")
        assertSingleRow("group_filter_toggle", "group_date", "group_calendar_open")
    }

    @Test
    fun firstScreen_showsAtLeastThreeCompleteActivities_atNormalFont() {
        val merchants = listOf(
            profile("m1", "老王黄焖鸡", SupplyMode.CAMPUS_GROUP_MEAL),
            profile("m2", "一饭小厨", SupplyMode.CAMPUS_GROUP_MEAL),
            profile("m3", "南门手作贝果", SupplyMode.CAMPUS_GROUP_MEAL),
            profile("m4", "线上面包房", SupplyMode.ONLINE_BAKERY),
        )
        val activities = listOf(
            campusActivity("a1", "m1", "黄焖鸡 15 元 · 加饭免费", CampusMealSlot.LUNCH, 90, 12, 10),
            campusActivity("a2", "m2", "双拼套餐送例汤", CampusMealSlot.LUNCH, 120, 12, 20),
            campusActivity("a3", "m3", "海盐碱水贝果 9.9 元", CampusMealSlot.DINNER, 180, 18, 0),
            onlineActivity("a4", "m4", "全麦吐司顺丰包邮", 240),
        )

        mount(
            activities = activities,
            merchants = merchants,
            viewportHeightDp = 712,
        )

        val card0 = rule.onNodeWithTag("activity_card_0").assertIsDisplayed().getBoundsInRoot()
        val card1 = rule.onNodeWithTag("activity_card_1").assertIsDisplayed().getBoundsInRoot()
        val card2 = rule.onNodeWithTag("activity_card_2").assertIsDisplayed().getBoundsInRoot()

        assertThat(card0.bottom.value).isAtMost(712f)
        assertThat(card1.bottom.value).isAtMost(712f)
        assertThat(card2.bottom.value).isAtMost(712f)
        // 右侧直接记录入口同时可见
        rule.onNodeWithTag("record_order_a1").assertIsDisplayed()
        rule.onNodeWithTag("record_order_a2").assertIsDisplayed()
        rule.onNodeWithTag("record_order_a3").assertIsDisplayed()
    }

    @Test
    fun twoDigitPendingCountKeepsFourEqualTabsAtNormalFont() {
        mount(
            activities = List(10) { index ->
                onlineActivity("pending-$index", "m1", "待核实活动 $index")
                    .copy(bookingState = BookingState.UNCERTAIN_INTENT)
            },
            merchants = listOf(profile("m1", "线上面包房", SupplyMode.ONLINE_BAKERY)),
        )

        rule.onNodeWithText("10", useUnmergedTree = true).assertIsDisplayed()
        val widths = listOf("BOOKABLE", "JOINED", "PENDING_VERIFICATION", "HISTORY").map {
            val bounds = rule.onNodeWithTag("segment_$it").assertIsDisplayed().getBoundsInRoot()
            bounds.right.value - bounds.left.value
        }
        assertThat(widths.max() - widths.min()).isAtMost(1f)
    }

    @Test
    fun filtersCollapseWithSummaryAndCalendarKeepsListState() {
        val merchants = listOf(
            profile("m1", "老王黄焖鸡", SupplyMode.CAMPUS_GROUP_MEAL),
            profile("m2", "线上面包房", SupplyMode.ONLINE_BAKERY),
        )
        mount(
            activities = listOf(
                campusActivity("a1", "m1", "黄焖鸡 15 元", CampusMealSlot.LUNCH, 90, 12, 10),
                onlineActivity("a2", "m2", "全麦吐司", 240),
            ),
            merchants = merchants,
        )

        fun tap(tag: String) = rule.onNodeWithTag(tag).performScrollTo().performClick()
        listOf("BOOKABLE", "JOINED", "PENDING_VERIFICATION", "HISTORY").forEach {
            rule.onNodeWithTag("segment_$it").assertIsDisplayed()
        }
        rule.onNodeWithTag("segment_ALL").assertDoesNotExist()
        rule.onNodeWithTag("activity_search").assertDoesNotExist()
        rule.onNodeWithTag("group_filter_row").assertDoesNotExist()
        tap("group_filter_toggle")
        tap("filter_mode_CAMPUS_GROUP_MEAL")
        tap("group_filter_toggle")
        rule.onNodeWithTag("group_filter_row").assertDoesNotExist()
        rule.onNodeWithTag("group_filter_summary").assertIsDisplayed()
        rule.onNodeWithText("全麦吐司").assertDoesNotExist()
        tap("group_calendar_open")
        rule.onNodeWithTag("segment_BOOKABLE").assertDoesNotExist()
        rule.onNodeWithTag("group_filter_summary").assertDoesNotExist()
        tap("group_view_list")
        rule.onNodeWithTag("group_filter_summary").assertIsDisplayed()
        tap("group_clear_filters")
        rule.onNodeWithTag("group_filter_summary").assertDoesNotExist()
        rule.onNodeWithText("全麦吐司").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun mealFilterExcludesOnlineAndSurvivesCalendarRoundTrip() {
        val merchants = listOf(
            profile("m1", "老王黄焖鸡", SupplyMode.CAMPUS_GROUP_MEAL),
            profile("m2", "一饭小厨", SupplyMode.CAMPUS_GROUP_MEAL),
            profile("m3", "线上面包房", SupplyMode.ONLINE_BAKERY),
        )
        mount(
            activities = listOf(
                campusActivity("a1", "m1", "午餐黄焖鸡", CampusMealSlot.LUNCH, 90, 12, 10),
                campusActivity("a2", "m2", "晚餐双拼", CampusMealSlot.DINNER, 180, 18, 0),
                onlineActivity("a3", "m3", "全麦吐司", 240),
            ),
            merchants = merchants,
        )

        rule.onNodeWithTag("activity_card_2").assertIsDisplayed()
        rule.onNodeWithTag("group_date").performScrollTo().performClick()
        rule.onNodeWithTag("group_meal_slot_lunch").performClick()

        rule.onNodeWithText("午餐黄焖鸡").assertIsDisplayed()
        rule.onNodeWithText("晚餐双拼").assertDoesNotExist()
        rule.onNodeWithText("全麦吐司").assertDoesNotExist()
        rule.onNodeWithTag("activity_card_1").assertDoesNotExist()

        // 切换列表 / 日历只是浏览，两个视图都能正常往返。
        rule.onNodeWithTag("group_calendar_open").performScrollTo().performClick()
        rule.onNodeWithTag("group_view_calendar").performScrollTo().performClick()
        rule.onNodeWithTag("group_view_list").performScrollTo().performClick()
        rule.onNodeWithText("午餐黄焖鸡").assertIsDisplayed()
    }

    private fun visualMerchants() = listOf(
        profile("m1", "老王黄焖鸡（三饭直达）", SupplyMode.CAMPUS_GROUP_MEAL),
        profile("m2", "一饭小厨", SupplyMode.CAMPUS_GROUP_MEAL),
        profile("m3", "南门手作贝果", SupplyMode.CAMPUS_GROUP_MEAL),
        profile("m4", "线上面包房", SupplyMode.ONLINE_BAKERY),
    )

    private fun visualUrgentActivities() = listOf(
        campusActivity("a1", "m1", "黄焖鸡 15 元 · 加饭免费，写清取餐点", CampusMealSlot.LUNCH, 15, 12, 10, listOf("p1", "p2")),
        campusActivity("a2", "m2", "双拼套餐送例汤，限量 30 份", CampusMealSlot.LUNCH, 80, 12, 20),
        campusActivity("a3", "m3", "海盐碱水贝果 9.9 元", CampusMealSlot.DINNER, 180, 18, 0),
        onlineActivity("a4", "m4", "全麦吐司顺丰包邮", 240),
    )

    @Test
    fun visualProof_lightNearCutoff() {
        mount(visualUrgentActivities(), visualMerchants(), dark = false)
        capture("light-360-near-cutoff")
    }

    @Test
    fun visualProof_darkNearCutoff() {
        mount(visualUrgentActivities(), visualMerchants(), dark = true)
        capture("dark-360-near-cutoff")
    }

    @Test
    fun visualProof_lightCompactList() {
        mount(
            visualUrgentActivities().map { it.copy(cutoffAtEpochMillis = now + 120 * 60_000L) },
            visualMerchants(),
            dark = false,
        )
        capture("light-360-list")
    }

    @Test
    fun visualProof_narrowLarge320() {
        mount(
            visualUrgentActivities(),
            visualMerchants(),
            dark = false,
            fontScale = 1.4f,
            widthDp = 320,
        )
        capture("narrow-large-320-14x")
    }
}
