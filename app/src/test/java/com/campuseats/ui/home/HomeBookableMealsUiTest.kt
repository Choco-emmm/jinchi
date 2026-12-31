package com.campuseats.ui.home

import com.campuseats.ui.components.FoodArtTags
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Density
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performClick
import com.campuseats.storage.BookingState
import com.campuseats.storage.CampusMealSlot
import com.campuseats.storage.GroupBuyActivity
import com.campuseats.storage.GroupBuyActivityMode
import com.campuseats.storage.GroupBuyDisposition
import com.campuseats.storage.GroupBuyOrder
import com.campuseats.storage.GroupBuyOrderItem
import com.campuseats.storage.HomeGroupSummary
import com.campuseats.storage.MealSlot
import com.campuseats.storage.PendingPickupEntry
import com.campuseats.storage.PickupPoint
import com.campuseats.testutil.FakeClock
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.ZoneId

/**
 * 首页「现在可订」区块与「待取餐」独立提示的 Compose 接缝（ticket 171）：
 * - 多场可订按用餐日 + 午 / 晚餐分别成卡，不合并；
 * - 日期 / 餐段 / 截单文案取自活动最终持久化字段；
 * - 待取餐提示与可订状态正交，活动停接 / 截单后仍可达；
 * - 时间断言走可控 [FakeClock] 与固定时区 Asia/Shanghai。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h1900dp")
class HomeBookableMealsUiTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val clock = FakeClock(1_760_000_000_000L) // 2025-10-09 14:13 CST
    private val zone: ZoneId = clock.zoneId()
    private val now: Long = clock.nowEpochMillis()
    private val today: LocalDate = clock.today()
    private val todayEpochDay: Long = today.toEpochDay()

    private fun millis(date: LocalDate, hour: Int, minute: Int): Long =
        date.atTime(hour, minute).atZone(zone).toInstant().toEpochMilli()

    private fun activity(
        id: String,
        merchantId: String,
        mealDate: LocalDate?,
        mealSlot: CampusMealSlot?,
        bookingState: BookingState = BookingState.ACCEPTING,
        mode: GroupBuyActivityMode = GroupBuyActivityMode.CAMPUS_GROUP_MEAL,
        isClosed: Boolean = false,
        openAt: Long? = null,
        cutoffAt: Long? = null,
        pickupAt: Long? = null,
        disposition: GroupBuyDisposition = GroupBuyDisposition.PENDING,
        summary: String = "",
    ) = GroupBuyActivity(
        id = id,
        merchantId = merchantId,
        activityMode = mode,
        channelEntryId = null,
        openAtEpochMillis = openAt,
        cutoffAtEpochMillis = cutoffAt,
        cutoffIsEstimated = false,
        pickupAtEpochMillis = pickupAt,
        summary = summary,
        isClosed = isClosed,
        disposition = disposition,
        manuallyEdited = true,
        mealDateEpochDay = mealDate?.toEpochDay(),
        mealSlot = mealSlot,
        bookingState = bookingState,
        createdAtEpochMillis = now,
        updatedAtEpochMillis = now,
    )

    private fun order(id: String, activityId: String) = GroupBuyOrder(
        id = id,
        activityId = activityId,
        items = listOf(GroupBuyOrderItem("双拼饭", 1, 1380)),
        totalPaidCents = null,
        totalManuallyOverridden = false,
        shipDateEpochDay = null,
        courier = null,
        origin = null,
        createdAtEpochMillis = now,
        updatedAtEpochMillis = now,
    )

    private fun mountBookable(
        activities: List<GroupBuyActivity>,
        names: Map<String, String>,
        pickupPointName: (String?) -> String? = { null },
    ) {
        composeRule.setContent {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                HomeBookableMealsSection(
                    activities = activities,
                    merchantNames = names,
                    todayEpochDay = todayEpochDay,
                    zoneId = zone,
                    onOpenActivity = {},
                    onOpenAll = {},
                    pickupPointName = pickupPointName,
                )
            }
        }
    }

    private fun mountHome(
        bookable: List<GroupBuyActivity>,
        pending: List<PendingPickupEntry>,
        names: Map<String, String>,
        onOpenActivity: (GroupBuyActivity) -> Unit = {},
        onCompleteCampusActivity: (String) -> Unit = {},
        slots: HomeScreenSlots = HomeScreenSlots(),
        targetDate: LocalDate = today,
        targetSlot: MealSlot = MealSlot.DINNER,
        fontScale: Float = 1f,
    ) {
        composeRule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
                var day by remember { mutableStateOf(targetDate.toEpochDay()) }
                var meal by remember { mutableStateOf(targetSlot) }
                HomeScreen(
                    merchants = emptyList(),
                    slots = slots,
                    todayEpochDay = todayEpochDay.toInt(),
                    mealTargetEpochDay = day,
                    mealTargetSlot = meal,
                    onMealTargetDateChange = { day = it },
                    onMealTargetSlotChange = { meal = it },
                    zoneId = zone,
                    bookableActivities = bookable,
                    pendingPickupEntries = pending,
                    homeMerchantNames = names,
                    onOpenGroupActivity = onOpenActivity,
                    onCompleteCampusActivity = onCompleteCampusActivity,
                    onOpenMerchants = {},
                    onCreateMerchant = {},
                    onOpenMerchantDetail = {},
                    onLaunchPreferred = {},
                    onEditMerchant = {},
                    onOpenBackup = {},
                    onOpenByokSettings = {},
                    onOpenNotifySettings = {},
                )
            }
        }
    }

    // ---- AC1：多场可订按用餐日 + 午 / 晚餐分别成卡，不合并 ----

    @Test
    fun bookable_artTracksSessionAndMenuEvenWhenMerchantHasASignatureDish() {
        val lunch = activity("lunch", "m", today, CampusMealSlot.LUNCH, summary = "牛肉面")
        val dinner = activity("dinner", "m", today, CampusMealSlot.DINNER, summary = "玄米青苹果米堡")
        val selected = mutableStateOf(lunch)
        composeRule.setContent {
            HomeBookableMealsSection(
                activities = listOf(selected.value),
                merchantNames = mapOf("m" to "招牌吐司"),
                todayEpochDay = todayEpochDay,
                zoneId = zone,
                onOpenActivity = {},
                onOpenAll = {},
            )
        }
        fun checkArt(key: String) = composeRule.onNodeWithTag(FoodArtTags.image(key), useUnmergedTree = true)
            .assertIsDisplayed()
        checkArt("food_beef_noodle_soup")
        composeRule.runOnIdle { selected.value = dinner }
        checkArt("food_b02_apple")
        composeRule.runOnIdle { selected.value = dinner.copy(summary = "斑斓素米") }
        checkArt("food_b01_rice_bread_pandan")
        composeRule.runOnIdle { selected.value = dinner.copy(summary = "") }
        composeRule.onNodeWithTag(FoodArtTags.image("food_g01_plate"), useUnmergedTree = true).assertDoesNotExist()
        composeRule.onNodeWithText("招", useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    fun bookable_twoSessionsTodayDinnerAndTomorrowLunchBothRender() {
        val dinner = activity(
            "dinner", "m-a", today, CampusMealSlot.DINNER,
            cutoffAt = millis(today, 19, 0),
        )
        val tomorrowLunch = activity(
            "lunch", "m-b", today.plusDays(1), CampusMealSlot.LUNCH,
            cutoffAt = millis(today.plusDays(1), 11, 30),
        )

        mountBookable(listOf(dinner, tomorrowLunch), mapOf("m-a" to "一号食堂", "m-b" to "二楼小馆"))

        composeRule.onNodeWithTag("home_bookable_meal_dinner").assertIsDisplayed()
        composeRule.onNodeWithText("今天").assertIsDisplayed()
        composeRule.onNodeWithText("晚餐").assertIsDisplayed()
        composeRule.onNodeWithText("一号食堂").assertIsDisplayed()
        composeRule.onNodeWithTag("home_bookable_meal_lunch").assertIsDisplayed()
        composeRule.onNodeWithText("明天").assertIsDisplayed()
        composeRule.onNodeWithText("午餐").assertIsDisplayed()
        composeRule.onNodeWithText("二楼小馆").assertIsDisplayed()
    }

    // ---- AC2：日期 / 餐段标签取自活动最终持久化字段，不回解析摘要文本 ----

    @Test
    fun bookable_labelsFollowPersistedFieldsNotSummaryText() {
        // 摘要文本写的是「明天午餐」，但持久化最终字段是今天晚餐；卡片标签必须取自字段。
        val mismatch = activity(
            "mismatch", "m-a", today, CampusMealSlot.DINNER,
            cutoffAt = millis(today, 19, 0),
            summary = "明天午餐特价团",
        )

        mountBookable(listOf(mismatch), mapOf("m-a" to "一号食堂"))

        composeRule.onNodeWithTag("home_bookable_meal_mismatch").assertIsDisplayed()
        composeRule.onNodeWithText("今天").assertIsDisplayed()
        composeRule.onNodeWithText("晚餐").assertIsDisplayed()
        composeRule.onNodeWithText("明天").assertIsNotDisplayed()
        composeRule.onNodeWithText("午餐").assertIsNotDisplayed()
    }

    @Test
    fun homeBookable_defaultsToAllRegardlessOfDeckMeal() {
        val dinner = activity(
            "dinner", "m-a", today, CampusMealSlot.DINNER,
            cutoffAt = millis(today, 19, 0),
            summary = "今日晚餐团",
        )
        val tomorrowLunch = activity(
            "lunch", "m-b", today.plusDays(1), CampusMealSlot.LUNCH,
            cutoffAt = millis(today.plusDays(1), 11, 30),
            summary = "明日午餐团",
        )

        mountHome(
            bookable = listOf(dinner, tomorrowLunch),
            pending = emptyList(),
            names = mapOf("m-a" to "一号食堂", "m-b" to "二楼小馆"),
        )

        composeRule.onNodeWithTag("home_bookable_meals").assertIsDisplayed()
        composeRule.onNodeWithText("开团速览").assertIsDisplayed()
        composeRule.onNodeWithTag("bookable_selector").assertDoesNotExist()
        composeRule.onNodeWithText("2 场").assertIsDisplayed()
        // 两场各自成卡：行节点分别可定位，没有合并成一条摘要。
        composeRule.onNodeWithTag("home_bookable_meal_dinner").assertIsDisplayed()
        composeRule.onNodeWithTag("home_bookable_meal_lunch").assertIsDisplayed()
        composeRule.onNodeWithText("一号食堂").assertIsDisplayed()
        composeRule.onNodeWithText("二楼小馆").assertIsDisplayed()
        composeRule.onNodeWithTag("home_pending_pickup").assertIsNotDisplayed()
    }

    @Test
    fun homeBookable_allSessionsShowSoonestCutoffFirstEvenForTomorrowAtSameMerchant() {
        val targetDinner = activity(
            "dinner", "m-a", today, CampusMealSlot.DINNER,
            cutoffAt = millis(today, 19, 0),
        )
        val otherLunch = activity(
            "lunch", "m-a", today.plusDays(1), CampusMealSlot.LUNCH,
            cutoffAt = millis(today, 17, 0),
        )

        mountHome(
            bookable = listOf(targetDinner, otherLunch),
            pending = emptyList(),
            names = mapOf("m-a" to "同一家商家"),
            targetDate = today,
            targetSlot = MealSlot.DINNER,
        )

        composeRule.onNodeWithTag("home_bookable_meal_dinner").assertIsDisplayed()
        composeRule.onNodeWithTag("home_bookable_meal_lunch").assertIsDisplayed()
        composeRule.onAllNodesWithText("同一家商家").assertCountEquals(2)
        val lunch = composeRule.onNodeWithTag("home_bookable_meal_lunch").fetchSemanticsNode().boundsInRoot
        val dinner = composeRule.onNodeWithTag("home_bookable_meal_dinner").fetchSemanticsNode().boundsInRoot
        assertThat(lunch.bottom).isAtMost(dinner.top)
    }

    @Test
    fun homeBookable_stackedRowsKeepFullWidthAndDisambiguateEarlyCutoff() {
        val short = activity(
            "short", "m-a", today, CampusMealSlot.LUNCH,
            cutoffAt = millis(today, 18, 0),
        )
        val tall = activity(
            "tall", "m-b", today.plusDays(1), CampusMealSlot.DINNER,
            cutoffAt = millis(today, 19, 0),
            pickupAt = millis(today.plusDays(1), 12, 0),
            summary = "今晚十二点截单",
        ).copy(pickupPointRaw = "广工三饭")

        mountBookable(
            activities = listOf(short, tall),
            names = mapOf("m-a" to "觅轻食", "m-b" to "米神恰巴塔"),
        )

        val shortBounds = composeRule.onNodeWithTag("home_bookable_meal_short").fetchSemanticsNode().boundsInRoot
        val tallBounds = composeRule.onNodeWithTag("home_bookable_meal_tall").fetchSemanticsNode().boundsInRoot
        assertThat(shortBounds.bottom).isAtMost(tallBounds.top)
        assertThat(shortBounds.left).isEqualTo(tallBounds.left)
        assertThat(shortBounds.right).isEqualTo(tallBounds.right)
        composeRule.onNodeWithText("截单 18:00").assertIsDisplayed()
        composeRule.onNodeWithText("今天截单 19:00").assertIsDisplayed()
        composeRule.onNodeWithText("取餐 12:00").assertIsDisplayed()
        composeRule.onNodeWithText("今晚十二点截单").assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "w320dp-h760dp")
    fun bookable_previewKeepsNextTwoFullRowsAndLetsMeOpenLaterOnesAtLargeScale() {
        val noise = "coco回小味：12月31日周[表情]"
        val meals = (1..4).map {
            activity("a$it", "m$it", today, CampusMealSlot.LUNCH, cutoffAt = millis(today, 10, it), summary = noise)
                .copy(cutoffIsEstimated = it == 1, pickupPointRaw = "大学城南门一号摊位")
        }
        var opened = ""
        composeRule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 1.4f)) {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    HomeBookableMealsSection(
                        meals.reversed(), meals.associate { it.merchantId to "回味团餐大学城店" },
                        todayEpochDay, zone, { opened = it.id }, {},
                    )
                }
            }
        }
        composeRule.onNodeWithText("预计截单 10:01").assertIsDisplayed()
        composeRule.onNodeWithText("截单 10:02").assertIsDisplayed()
        composeRule.onNodeWithText(noise).assertDoesNotExist()
        composeRule.onNodeWithTag("home_bookable_meal_a3").assertDoesNotExist()
        composeRule.onNodeWithTag("home_bookable_expand").performScrollTo().performClick()
        composeRule.onNodeWithTag("home_bookable_meal_a4").performScrollTo().performClick()
        assertThat(opened).isEqualTo("a4")
        composeRule.onNodeWithTag("home_bookable_expand").performScrollTo().performClick()
        composeRule.onNodeWithTag("home_bookable_meal_a4").assertDoesNotExist()
    }

    @Test
    fun onlineGroupBuysHaveIndependentHorizontalCardsWithoutMealLabels() {
        val online = activity(
            "online", "m-online", today, CampusMealSlot.LUNCH,
            mode = GroupBuyActivityMode.ONLINE_GROUP_BUY,
            cutoffAt = millis(today, 18, 0),
            summary = "冷冻贝果组合",
        )
        var opened: String? = null
        composeRule.setContent {
            HomeOnlineGroupBuysSection(
                activities = listOf(online),
                merchantNames = mapOf("m-online" to "线上好物店"),
                zoneId = zone,
                onOpenActivity = { opened = it.id },
            )
        }

        composeRule.onNodeWithText("线上团购").assertIsDisplayed()
        composeRule.onNodeWithText("1 场").assertIsDisplayed()
        composeRule.onNodeWithTag("home_online_group_buy_online").assertIsDisplayed()
        composeRule.onNodeWithTag(FoodArtTags.image("food_g01_plate"), useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithText("冷冻贝果组合").assertIsDisplayed()
        composeRule.onNodeWithText("截单 10/9 18:00").assertIsDisplayed()
        composeRule.onNodeWithText("午餐").assertDoesNotExist()
        composeRule.onNodeWithTag("home_online_group_buy_online").performClick()
        assertThat(opened).isEqualTo("online")
    }

    @Test
    fun emptyOverviewNamesTheSelectedMealTarget() {
        mountHome(
            bookable = listOf(activity("other", "other", today, CampusMealSlot.DINNER)),
            pending = emptyList(),
            names = emptyMap(),
            targetDate = today.plusDays(1),
            targetSlot = MealSlot.LUNCH,
        )

        composeRule.onNodeWithTag("home_group_filter").performClick()
        composeRule.onNodeWithTag("bookable_date_1").performClick()
        composeRule.onNodeWithTag("bookable_slot_lunch").performClick()
        composeRule.onNodeWithText("明天午餐暂无可订团餐")
            .assertIsDisplayed()
    }

    @Test
    fun emptyOverviewSupportingCopyDoesNotOverlapSelectedMealAtLargeTextScale() {
        mountHome(
            bookable = listOf(activity("other", "other", today, CampusMealSlot.DINNER)),
            pending = emptyList(),
            names = emptyMap(),
            targetDate = today.plusDays(1),
            targetSlot = MealSlot.LUNCH,
            fontScale = 1.3f,
        )

        composeRule.onNodeWithTag("home_group_filter").performClick()
        composeRule.onNodeWithTag("bookable_date_1").performClick()
        composeRule.onNodeWithTag("bookable_slot_lunch").performClick()
        val title = composeRule.onNodeWithText("明天午餐暂无可订团餐")
            .performScrollTo().fetchSemanticsNode().boundsInRoot
        val support = composeRule.onNodeWithText("对应日期和餐段的活动会显示在这里")
            .performScrollTo().fetchSemanticsNode().boundsInRoot
        assertThat(title.bottom).isAtMost(support.top)
    }

    @Test
    fun selectingCampusMealChangesDeckButDeckAndAllHaveIndependentScopes() {
        val tomorrow = today.plusDays(1)
        val lunch = activity("lunch", "shop", tomorrow, CampusMealSlot.LUNCH, cutoffAt = now + 3_600_000L)
        val dinner = lunch.copy(id = "dinner", mealSlot = CampusMealSlot.DINNER)
        val unknown = lunch.copy(id = "unknown", mealSlot = null)
        val todayLunch = lunch.copy(id = "today", mealDateEpochDay = todayEpochDay)
        val joined = activity("joined", "other", today, CampusMealSlot.DINNER, disposition = GroupBuyDisposition.JOINED)
        var targetDay by mutableStateOf(todayEpochDay)
        var targetMeal by mutableStateOf(MealSlot.DINNER)
        composeRule.setContent {
            val slots = HomeScreenSlots(
                urgentBanner = { Text("今晚即将截单") },
                eatDecisionContent = { _, epochDay, slot ->
                    var showPicker by remember { mutableStateOf(false) }
                    Column {
                        Box(Modifier.testTag("meal_target_selector")) {
                            MealTargetButton(
                                label = HomeMeal(epochDay, slot).label(todayEpochDay),
                                onClick = { showPicker = true },
                            )
                            if (showPicker) {
                                MealTargetPickerSheet(
                                    title = "想选哪一餐？",
                                    todayEpochDay = todayEpochDay,
                                    selected = HomeMeal(epochDay, slot),
                                    availableSlots = listOf(
                                        MealSlot.BREAKFAST,
                                        MealSlot.LUNCH,
                                        MealSlot.DINNER,
                                        MealSlot.LATE_NIGHT,
                                    ),
                                    tagPrefix = "meal_target",
                                    onSelect = { picked ->
                                        targetDay = picked.day
                                        targetMeal = picked.slot
                                        showPicker = false
                                    },
                                    onDismiss = { showPicker = false },
                                )
                            }
                        }
                        Text("翻牌目标 $epochDay ${slot.name}", Modifier.testTag("flip_target"))
                    }
                },
            )
            HomeScreen(
                merchants = emptyList(),
                slots = slots,
                todayEpochDay = todayEpochDay.toInt(),
                mealTargetEpochDay = targetDay,
                mealTargetSlot = targetMeal,
                onMealTargetDateChange = { targetDay = it },
                onMealTargetSlotChange = { targetMeal = it },
                zoneId = zone,
                bookableActivities = listOf(lunch, dinner, todayLunch, unknown),
                pendingPickupEntries = listOf(PendingPickupEntry.CampusActivityEntry(joined, "另一家")),
                homeMerchantNames = mapOf("shop" to "小馆"),
                onOpenGroupActivity = {},
                onCompleteCampusActivity = {},
                onOpenMerchants = {},
                onCreateMerchant = {},
                onOpenMerchantDetail = {},
                onLaunchPreferred = {},
                onEditMerchant = {},
                onOpenBackup = {},
                onOpenByokSettings = {},
                onOpenNotifySettings = {},
            )
        }

        composeRule.onNodeWithTag("home_group_filter").performClick()
        composeRule.onNodeWithTag("bookable_date_1").performClick()
        composeRule.onNodeWithTag("bookable_slot_lunch").performClick()
        composeRule.onNodeWithText("翻牌目标 ${tomorrow.toEpochDay()} LUNCH").assertIsDisplayed()
        composeRule.onAllNodesWithText("明天午餐").assertCountEquals(2)
        composeRule.onNodeWithText("1 场").assertIsDisplayed()
        composeRule.onNodeWithText("其他餐次可订 3 场").assertIsDisplayed()
        composeRule.onNodeWithTag("home_bookable_meal_lunch").assertIsDisplayed()
        composeRule.onNodeWithTag("home_bookable_meal_dinner").assertDoesNotExist()
        composeRule.onNodeWithTag("home_bookable_meal_today").assertDoesNotExist()
        composeRule.onNodeWithTag("home_bookable_meal_unknown").assertDoesNotExist()

        composeRule.onNodeWithTag("home_group_filter").performClick()
        composeRule.onNodeWithTag("bookable_slot_breakfast").performClick()
        composeRule.onNodeWithText("明天早餐暂无可订团餐").assertIsDisplayed()
        composeRule.onNodeWithText("其他餐次可订 4 场").assertIsDisplayed()
        composeRule.onNodeWithText("今晚即将截单").assertIsDisplayed()
        composeRule.onNodeWithTag("home_pending_pickup_joined").assertIsDisplayed()
        composeRule.onNodeWithText("翻牌目标 ${tomorrow.toEpochDay()} BREAKFAST").assertIsDisplayed()

        composeRule.onNodeWithTag("meal_target_selector").performScrollTo().performClick()
        composeRule.onNodeWithTag("meal_target_slot_dinner").performClick()
        composeRule.onNodeWithText("明天早餐暂无可订团餐").assertIsDisplayed()
        composeRule.onNodeWithText("翻牌目标 ${tomorrow.toEpochDay()} DINNER").assertIsDisplayed()
        composeRule.onNodeWithTag("home_group_filter").performClick()
        composeRule.onNodeWithTag("bookable_all").performClick()
        composeRule.onNodeWithTag("home_bookable_meal_dinner").assertIsDisplayed()
        composeRule.onNodeWithText("翻牌目标 ${tomorrow.toEpochDay()} DINNER").assertIsDisplayed()
    }

    @Test
    fun switchingBackToAllBookableKeepsTomorrowFlipTarget() {
        val tomorrow = today.plusDays(1)
        val lunch = activity("lunch", "shop", tomorrow, CampusMealSlot.LUNCH, cutoffAt = now + 3_600_000L)
        val dinner = lunch.copy(id = "dinner", mealSlot = CampusMealSlot.DINNER)
        var targetDay by mutableStateOf(todayEpochDay)
        var targetMeal by mutableStateOf(MealSlot.DINNER)
        composeRule.setContent {
            val slots = HomeScreenSlots(
                eatDecisionContent = { _, epochDay, slot ->
                    var showPicker by remember { mutableStateOf(false) }
                    Column {
                        Box(Modifier.testTag("meal_target_selector")) {
                            MealTargetButton(
                                label = HomeMeal(epochDay, slot).label(todayEpochDay),
                                onClick = { showPicker = true },
                            )
                            if (showPicker) {
                                MealTargetPickerSheet(
                                    title = "想选哪一餐？",
                                    todayEpochDay = todayEpochDay,
                                    selected = HomeMeal(epochDay, slot),
                                    availableSlots = listOf(
                                        MealSlot.BREAKFAST, MealSlot.LUNCH, MealSlot.DINNER,
                                    ),
                                    tagPrefix = "meal_target",
                                    onSelect = { picked ->
                                        targetDay = picked.day
                                        targetMeal = picked.slot
                                        showPicker = false
                                    },
                                    onDismiss = { showPicker = false },
                                )
                            }
                        }
                        Text("翻牌目标 $epochDay ${slot.name}", Modifier.testTag("flip_target"))
                    }
                },
            )
            HomeScreen(
                merchants = emptyList(),
                slots = slots,
                todayEpochDay = todayEpochDay.toInt(),
                mealTargetEpochDay = targetDay,
                mealTargetSlot = targetMeal,
                onMealTargetDateChange = { targetDay = it },
                onMealTargetSlotChange = { targetMeal = it },
                zoneId = zone,
                bookableActivities = listOf(lunch, dinner),
                homeMerchantNames = mapOf("shop" to "小馆"),
                onOpenGroupActivity = {},
                onCompleteCampusActivity = {},
                onOpenMerchants = {},
                onCreateMerchant = {},
                onOpenMerchantDetail = {},
                onLaunchPreferred = {},
                onEditMerchant = {},
                onOpenBackup = {},
                onOpenByokSettings = {},
                onOpenNotifySettings = {},
            )
        }

        // 从团餐选明晚：翻牌目标同步到明晚晚餐。
        composeRule.onNodeWithTag("home_group_filter").performClick()
        composeRule.onNodeWithTag("bookable_date_1").performClick()
        composeRule.onNodeWithTag("bookable_slot_dinner").performClick()
        composeRule.onNodeWithText("翻牌目标 ${tomorrow.toEpochDay()} DINNER").assertIsDisplayed()
        composeRule.onNodeWithTag("home_bookable_meal_dinner").assertIsDisplayed()
        composeRule.onNodeWithTag("home_bookable_meal_lunch").assertDoesNotExist()

        // 切回「全部可订」只恢复团餐列表，翻牌目标仍保留明晚晚餐。
        composeRule.onNodeWithTag("home_group_filter").performClick()
        composeRule.onNodeWithTag("bookable_all").performClick()
        composeRule.onNodeWithTag("home_bookable_meal_lunch").assertIsDisplayed()
        composeRule.onNodeWithTag("home_bookable_meal_dinner").assertIsDisplayed()
        composeRule.onNodeWithText("翻牌目标 ${tomorrow.toEpochDay()} DINNER").assertIsDisplayed()
    }

    @Test
    fun changingFlipTargetLeavesCampusFilterUntouched() {
        val tomorrow = today.plusDays(1)
        val lunch = activity("lunch", "shop", tomorrow, CampusMealSlot.LUNCH, cutoffAt = now + 3_600_000L)
        val dinner = lunch.copy(id = "dinner", mealSlot = CampusMealSlot.DINNER)
        var targetDay by mutableStateOf(todayEpochDay)
        var targetMeal by mutableStateOf(MealSlot.BREAKFAST)
        composeRule.setContent {
            val slots = HomeScreenSlots(
                eatDecisionContent = { _, epochDay, slot ->
                    var showPicker by remember { mutableStateOf(false) }
                    Column {
                        Box(Modifier.testTag("meal_target_selector")) {
                            MealTargetButton(
                                label = HomeMeal(epochDay, slot).label(todayEpochDay),
                                onClick = { showPicker = true },
                            )
                            if (showPicker) {
                                MealTargetPickerSheet(
                                    title = "想选哪一餐？",
                                    todayEpochDay = todayEpochDay,
                                    selected = HomeMeal(epochDay, slot),
                                    availableSlots = listOf(
                                        MealSlot.BREAKFAST, MealSlot.LUNCH, MealSlot.DINNER,
                                    ),
                                    tagPrefix = "meal_target",
                                    onSelect = { picked ->
                                        targetDay = picked.day
                                        targetMeal = picked.slot
                                        showPicker = false
                                    },
                                    onDismiss = { showPicker = false },
                                )
                            }
                        }
                        Text("翻牌目标 $epochDay ${slot.name}", Modifier.testTag("flip_target"))
                    }
                },
            )
            HomeScreen(
                merchants = emptyList(),
                slots = slots,
                todayEpochDay = todayEpochDay.toInt(),
                mealTargetEpochDay = targetDay,
                mealTargetSlot = targetMeal,
                onMealTargetDateChange = { targetDay = it },
                onMealTargetSlotChange = { targetMeal = it },
                zoneId = zone,
                bookableActivities = listOf(lunch, dinner),
                homeMerchantNames = mapOf("shop" to "小馆"),
                onOpenGroupActivity = {},
                onCompleteCampusActivity = {},
                onOpenMerchants = {},
                onCreateMerchant = {},
                onOpenMerchantDetail = {},
                onLaunchPreferred = {},
                onEditMerchant = {},
                onOpenBackup = {},
                onOpenByokSettings = {},
                onOpenNotifySettings = {},
            )
        }

        // 团餐筛选到明天早餐。
        composeRule.onNodeWithTag("home_group_filter").performClick()
        composeRule.onNodeWithTag("bookable_date_1").performClick()
        composeRule.onNodeWithTag("bookable_slot_breakfast").performClick()
        composeRule.onNodeWithText("明天早餐暂无可订团餐").assertIsDisplayed()

        // 只在翻牌区改成晚餐：团餐筛选仍是早餐，不被翻牌目标带偏。
        composeRule.onNodeWithTag("meal_target_selector").performScrollTo().performClick()
        composeRule.onNodeWithTag("meal_target_slot_dinner").performClick()
        composeRule.onNodeWithText("明天早餐暂无可订团餐").assertIsDisplayed()
        composeRule.onNodeWithText("翻牌目标 ${tomorrow.toEpochDay()} DINNER").assertIsDisplayed()
        composeRule.onNodeWithTag("home_bookable_meal_dinner").assertDoesNotExist()
        composeRule.onNodeWithTag("home_bookable_meal_lunch").assertDoesNotExist()
    }

    @Test
    fun bookable_unknownBookingStateShowsPendingCutoffCopy() {
        val unknown = activity(
            "unknown", "m-a", today, CampusMealSlot.DINNER,
            bookingState = BookingState.UNKNOWN,
            cutoffAt = null,
            pickupAt = now + 3_600_000L,
        )

        mountBookable(listOf(unknown), mapOf("m-a" to "一号食堂"))

        composeRule.onNodeWithText("待补截单").assertIsDisplayed()
    }

    @Test
    fun viewAllMealsOpensBookableCampusFilter() {
        val activities = (1..4).map {
            activity("a-$it", "m-$it", today, CampusMealSlot.LUNCH, cutoffAt = now + 3_600_000L)
        }
        mountHome(
            bookable = activities,
            pending = emptyList(),
            names = emptyMap(),
            targetSlot = MealSlot.LUNCH,
            slots = HomeScreenSlots(groupActivityContent = { _, segment, mode ->
                androidx.compose.material3.Text("${segment.name} / ${mode?.name}")
            }),
        )
        composeRule.onNodeWithTag("home_bookable_view_all").performScrollTo().performClick()
        composeRule.onNodeWithText("BOOKABLE / CAMPUS_GROUP_MEAL").assertExists()
    }

    @Test
    fun bookable_viewAllOpensManagementDirectly() {
        val activities = (0..3).map { index ->
            activity(
                "act-$index",
                "m-$index",
                today.plusDays(index.toLong()),
                CampusMealSlot.LUNCH,
                cutoffAt = now + 3_600_000L,
            )
        }
        var openedAll = false

        composeRule.setContent {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                HomeBookableMealsSection(
                    activities = activities,
                    merchantNames = emptyMap(),
                    todayEpochDay = todayEpochDay,
                    zoneId = zone,
                    onOpenActivity = {},
                    onOpenAll = { openedAll = true },
                )
            }
        }

        composeRule.onNodeWithTag("home_bookable_view_all").assertIsDisplayed()
        composeRule.onNodeWithTag("home_bookable_view_all").performClick()
        assertThat(openedAll).isTrue()
    }

    @Test
    fun bookable_excludedActivitiesDoNotRenderInHomeScreen() {
        val bookable = activity(
            "kept", "m-a", today, CampusMealSlot.DINNER,
            cutoffAt = now + 3_600_000L,
        )
        val closed = activity(
            "closed", "m-b", today, CampusMealSlot.LUNCH,
            bookingState = BookingState.CLOSED,
        )
        val online = activity(
            "online", "m-c", today, CampusMealSlot.LUNCH,
            mode = GroupBuyActivityMode.ONLINE_GROUP_BUY,
        )
        val future = activity(
            "future", "m-d", today.plusDays(2), CampusMealSlot.LUNCH,
            openAt = now + 3_600_000L,
        )

        val visible = listOf(bookable, closed, online, future).filter {
            HomeGroupSummary.isHomeBookable(it, now, zone)
        }

        mountHome(
            bookable = visible,
            pending = emptyList(),
            names = mapOf("m-a" to "一号食堂"),
        )

        composeRule.onNodeWithTag("home_bookable_meal_kept").assertIsDisplayed()
        composeRule.onNodeWithTag("home_bookable_meal_closed").assertIsNotDisplayed()
        composeRule.onNodeWithTag("home_bookable_meal_online").assertIsNotDisplayed()
        composeRule.onNodeWithTag("home_bookable_meal_future").assertIsNotDisplayed()
    }

    @Test
    fun watchedSessionEntersUrgentWindowAndLeavesOnReturnFromBackground() {
        val cutoff = millis(today, 10, 30)
        clock.setMillis(millis(today, 9, 59))
        val activities = listOf(activity("watched", "shop", today, CampusMealSlot.LUNCH,
            cutoffAt = cutoff, disposition = GroupBuyDisposition.WATCHING))
        val owner = object : androidx.lifecycle.LifecycleOwner {
            override val lifecycle = androidx.lifecycle.LifecycleRegistry(this)
        }
        composeRule.runOnIdle { owner.lifecycle.currentState = androidx.lifecycle.Lifecycle.State.RESUMED }
        composeRule.setContent {
            androidx.compose.runtime.CompositionLocalProvider(androidx.lifecycle.compose.LocalLifecycleOwner provides owner) {
                val time = rememberActivityStageTime(activities, clock)
                Text(when {
                    time >= cutoff -> "历史"
                    time >= cutoff - 30 * 60_000L -> "紧急"
                    else -> "可订"
                })
            }
        }
        composeRule.onNodeWithText("可订").assertExists()
        clock.advanceByMillis(60_000)
        composeRule.mainClock.advanceTimeBy(60_100)
        composeRule.onNodeWithText("紧急").assertExists()
        composeRule.runOnIdle { owner.lifecycle.currentState = androidx.lifecycle.Lifecycle.State.CREATED }
        clock.setMillis(millis(today, 11, 6))
        composeRule.runOnIdle { owner.lifecycle.currentState = androidx.lifecycle.Lifecycle.State.RESUMED }
        composeRule.onNodeWithText("历史").assertExists()
    }

    @Test
    fun bookable_rowKeepsCutoffAndPickupLocationReadableTogether() {
        val meal = activity(
            id = "pickup-readable",
            merchantId = "shop",
            mealDate = today,
            mealSlot = CampusMealSlot.LUNCH,
            cutoffAt = now + 3_600_000L,
            summary = "鸡腿饭",
        ).copy(pickupPointId = "point-east", pickupPointRaw = "原始未匹配地点")

        mountBookable(
            listOf(meal),
            mapOf("shop" to "校园食堂"),
            pickupPointName = { id -> if (id == "point-east") "东门一食堂窗口" else null },
        )

        composeRule.onNodeWithTag("home_bookable_cutoff_pickup-readable", useUnmergedTree = true)
            .assertIsDisplayed()
            .assert(hasText("截单", substring = true))
        composeRule.onNodeWithTag("home_bookable_pickup_pickup-readable", useUnmergedTree = true)
            .assertIsDisplayed()
            .assert(hasText("取餐 东门一食堂窗口"))
    }

    @Test
    fun bookable_rowExitsAtCutoffWithoutDatabaseChange() {
        val activities = listOf(activity("live", "shop", today, CampusMealSlot.DINNER, cutoffAt = now + 1000))
        composeRule.setContent {
            val stageTime = rememberActivityStageTime(activities, clock)
            HomeBookableMealsSection(
                activities.filter { HomeGroupSummary.isHomeBookable(it, stageTime, zone) },
                mapOf("shop" to "小店"), todayEpochDay, zone, {}, {},
            )
        }
        composeRule.onNodeWithTag("home_bookable_meal_live").assertExists()
        clock.advanceByMillis(1000)
        composeRule.mainClock.advanceTimeBy(1100)
        composeRule.onNodeWithTag("home_bookable_meal_live").assertDoesNotExist()
    }

    @Test
    fun bookable_crossMidnightDisplaysCutoffDateAsTodayLunch() {
        val yesterday = today.minusDays(1)
        val crossMidnight = activity(
            id = "cross",
            merchantId = "m-a",
            mealDate = yesterday,
            mealSlot = CampusMealSlot.LUNCH,
            openAt = millis(yesterday, 19, 0),
            cutoffAt = millis(today, 8, 0),
        )
        val checkAt = millis(today, 3, 8)
        assertThat(HomeGroupSummary.isHomeBookable(crossMidnight, checkAt, zone)).isTrue()

        mountBookable(listOf(crossMidnight), mapOf("m-a" to "一号食堂"))

        composeRule.onNodeWithTag("home_bookable_meal_cross").assertIsDisplayed()
        composeRule.onNodeWithText("今天").assertIsDisplayed()
        composeRule.onNodeWithText("午餐").assertIsDisplayed()
    }

    // ---- AC3：待取餐独立于可订摘要，截单 / 停接后仍可见 ----

    @Test
    fun pendingPickup_rendersJoinedOrderAndOpensActivityAfterClose() {
        val joined = activity(
            "closed-joined", "m-a", today, CampusMealSlot.DINNER,
            bookingState = BookingState.CLOSED,
            isClosed = true,
            disposition = GroupBuyDisposition.JOINED,
            cutoffAt = now - 3_600_000L,
        )
        val pick = order("o-1", joined.id).copy(items = listOf(GroupBuyOrderItem("斑斓素米", 2, 1380)))
        var openedActivityId: String? = null

        composeRule.setContent {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                HomePendingPickupSection(
                    entries = listOf(
                        PendingPickupEntry.LegacyOrderEntry(pick, joined.copy(summary = "牛肉面"), "一号食堂"),
                    ),
                    todayEpochDay = todayEpochDay,
                    zoneId = zone,
                    onOpenActivity = { openedActivityId = it.id },
                )
            }
        }

        composeRule.onNodeWithTag("home_pending_pickup").assertIsDisplayed()
        composeRule.onNodeWithTag("home_pending_pickup_o-1").assertIsDisplayed()
        composeRule.onNodeWithTag(FoodArtTags.image("food_b01_rice_bread_pandan"), useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithText("一号食堂").assertIsDisplayed()
        composeRule.onNodeWithTag("home_pending_pickup_o-1").performClick()
        assertThat(openedActivityId).isEqualTo("closed-joined")
    }

    @Test
    fun homePendingPickup_keepsJoinedOrderVisibleAfterCutoffAndClose() {
        val joined = activity(
            "joined-closed", "m-a", today, CampusMealSlot.DINNER,
            bookingState = BookingState.CLOSED,
            isClosed = true,
            disposition = GroupBuyDisposition.JOINED,
            cutoffAt = now - 3_600_000L,
        )
        val pick = order("o-1", joined.id)
        var openedActivityId: String? = null

        mountHome(
            bookable = emptyList(),
            pending = listOf(PendingPickupEntry.LegacyOrderEntry(pick, joined, "一号食堂")),
            names = mapOf("m-a" to "一号食堂"),
            onOpenActivity = { openedActivityId = it.id },
        )

        // 待取餐区块独立存在：截单 / 停接后仍可见，且不混进「现在可订」摘要。
        composeRule.onNodeWithTag("home_pending_pickup").assertIsDisplayed()
        composeRule.onNodeWithTag("home_pending_pickup_o-1").assertIsDisplayed()
        composeRule.onNodeWithText("一号食堂").assertIsDisplayed()
        composeRule.onNodeWithText("双拼饭×1", substring = true).assertIsDisplayed()
        composeRule.onNodeWithText("¥13.80", substring = true).assertIsDisplayed()
        composeRule.onNodeWithTag("home_bookable_meals").assertIsNotDisplayed()
        composeRule.onNodeWithTag("home_pending_pickup_o-1").performClick()
        assertThat(openedActivityId).isEqualTo("joined-closed")
    }

    @Test
    fun pendingPickup_emptySectionDoesNotRender() {
        composeRule.setContent {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                HomePendingPickupSection(
                    entries = emptyList(),
                    todayEpochDay = todayEpochDay,
                    zoneId = zone,
                    onOpenActivity = {},
                )
            }
        }

        composeRule.onNodeWithTag("home_pending_pickup").assertIsNotDisplayed()
    }

    @Test
    fun pendingPickup_campusEntryRendersWithoutOrderAndCompletesOnButtonClick() {
        val joinedCampus = activity(
            "campus-joined", "m-a", today, CampusMealSlot.DINNER,
            bookingState = BookingState.ACCEPTING,
            isClosed = false,
            disposition = GroupBuyDisposition.JOINED,
            pickupAt = millis(today, 18, 0),
        ).copy(actualPickupPointId = "pp-1", pickupNote = "少葱加香菜")
        val point = PickupPoint("pp-1", "三饭", emptyList(), 0, now, now)
        val completedIds = mutableListOf<String>()

        mountHome(
            bookable = emptyList(),
            pending = listOf(
                PendingPickupEntry.CampusActivityEntry(
                    activity = joinedCampus,
                    merchantName = "一号食堂",
                    actualPickupPoint = point,
                ),
            ),
            names = mapOf("m-a" to "一号食堂"),
            onCompleteCampusActivity = { completedIds += it },
        )

        composeRule.onNodeWithTag("home_pending_pickup").assertIsDisplayed()
        composeRule.onNodeWithTag("home_pending_pickup_campus-joined").assertIsDisplayed()
        // 取餐凭条把商家与餐段合成一行（如「一号食堂 · 晚餐」），速记只显示内容不再带旧前缀。
        composeRule.onNodeWithText("一号食堂", substring = true).assertIsDisplayed()
        composeRule.onNodeWithText("取餐点：三饭").assertIsDisplayed()
        composeRule.onNodeWithText("少葱加香菜").assertIsDisplayed()
        composeRule.onAllNodesWithText("发货", substring = true).assertCountEquals(0)
        composeRule.onAllNodesWithText("快递", substring = true).assertCountEquals(0)

        composeRule.onNodeWithTag("home_pending_complete_campus-joined").performClick()
        assertThat(completedIds).containsExactly("campus-joined")
    }
}
