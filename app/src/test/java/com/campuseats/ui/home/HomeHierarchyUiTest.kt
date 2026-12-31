package com.campuseats.ui.home

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.DpRect
import com.campuseats.recommend.Recommendation
import com.campuseats.recommend.RecommendationFilters
import com.campuseats.recommend.RecommendationReason
import com.campuseats.delivery.DeliveryStage
import com.campuseats.delivery.DeliveryEvidenceKind
import com.campuseats.storage.DeliveryEvent
import com.campuseats.storage.BookingState
import com.campuseats.storage.CampusMealSlot
import com.campuseats.storage.ChannelEntry
import com.campuseats.storage.ChannelPlatform
import com.campuseats.storage.GroupBuyActivity
import com.campuseats.storage.GroupBuyActivityMode
import com.campuseats.storage.GroupBuyDisposition
import com.campuseats.storage.GroupBuyOrder
import com.campuseats.storage.GroupBuyOrderItem
import com.campuseats.storage.MealPlanningPreferences
import com.campuseats.storage.MealPlanningScene
import com.campuseats.storage.Merchant
import com.campuseats.storage.MerchantProfile
import com.campuseats.storage.PantryItem
import com.campuseats.storage.PantryStorageType
import com.campuseats.storage.PendingPickupEntry
import com.campuseats.storage.SupplyMode
import com.campuseats.ui.eat.EatDecisionSection
import com.campuseats.ui.groupbuy.UrgentGroupMealBanner
import com.campuseats.ui.theme.CampusEatsTheme
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import java.io.File
import java.time.ZoneId
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h1900dp")
class HomeHierarchyUiTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val zone = ZoneId.of("Asia/Shanghai")
    private val now = 1_760_000_000_000L

    private fun profile(id: String, name: String): MerchantProfile = MerchantProfile(
        merchant = Merchant(
            id = id,
            name = name,
            aliases = emptyList(),
            supplyMode = SupplyMode.DELIVERY,
            stance = com.campuseats.storage.MerchantStance.TO_EXPLORE,
            noteUrl = null,
            isArchived = false,
            deletedAtEpochMillis = null,
            createdAtEpochMillis = now,
            updatedAtEpochMillis = now,
        ),
        channels = emptyList(),
        groups = emptyList(),
    )

    private fun profileWithChannel(id: String, name: String): MerchantProfile = MerchantProfile(
        merchant = Merchant(
            id = id,
            name = name,
            aliases = emptyList(),
            supplyMode = SupplyMode.DELIVERY,
            stance = com.campuseats.storage.MerchantStance.TO_EXPLORE,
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
                platform = ChannelPlatform.MINI_PROGRAM,
                label = "小程序",
                rawTarget = "#小程序://$id/demo",
                isPreferred = true,
                createdAtEpochMillis = now,
            ),
        ),
        groups = emptyList(),
    )

    private fun recommendation(profile: MerchantProfile): Recommendation = Recommendation(
        profile = profile,
        score = 1.0,
        reasons = listOf(RecommendationReason.NeverEaten),
        lastEatenAtEpochMillis = null,
        referencePriceCents = null,
        recentGoodCount = 0,
        urgentCutoffAtEpochMillis = null,
    )

    private fun bookableActivity(id: String, merchantId: String): GroupBuyActivity = GroupBuyActivity(
        id = id,
        merchantId = merchantId,
        channelEntryId = null,
        openAtEpochMillis = now - 3_600_000L,
        cutoffAtEpochMillis = now + 20 * 60_000L,
        cutoffIsEstimated = false,
        pickupAtEpochMillis = null,
        summary = "今晚截单",
        isClosed = false,
        disposition = GroupBuyDisposition.PENDING,
        manuallyEdited = false,
        createdAtEpochMillis = now,
        updatedAtEpochMillis = now,
        activityMode = GroupBuyActivityMode.CAMPUS_GROUP_MEAL,
        mealDateEpochDay = now / 86_400_000L,
        mealSlot = CampusMealSlot.DINNER,
        bookingState = BookingState.ACCEPTING,
    )

    private fun pendingEntry(merchantId: String, merchantName: String): PendingPickupEntry {
        val activity = bookableActivity("pending-$merchantId", merchantId).copy(
            bookingState = BookingState.CLOSED,
            isClosed = true,
            disposition = GroupBuyDisposition.JOINED,
            cutoffAtEpochMillis = now - 3_600_000L,
        )
        val order = GroupBuyOrder(
            id = "order-$merchantId",
            activityId = activity.id,
            items = listOf(GroupBuyOrderItem("双拼饭", 1, 1380)),
            totalPaidCents = null,
            totalManuallyOverridden = false,
            shipDateEpochDay = null,
            courier = null,
            origin = null,
            createdAtEpochMillis = now,
            updatedAtEpochMillis = now,
        )
        return PendingPickupEntry.LegacyOrderEntry(order, activity, merchantName)
    }

    private fun mountHome(
        merchants: List<MerchantProfile>,
        bookable: List<GroupBuyActivity> = emptyList(),
        pending: List<PendingPickupEntry> = emptyList(),
        pendingVerification: List<GroupBuyActivity> = emptyList(),
        evidence: PickupEvidence = PickupEvidence(),
        withUrgentCutoff: Boolean = false,
        clockMillis: Long = 0L,
        onboarding: Boolean = false,
        stock: List<PantryItem> = emptyList(),
        fontScale: Float = 1f,
        action: (String) -> Unit = {},
        mealPlanningPreferences: MealPlanningPreferences = MealPlanningPreferences(),
        quickAdd: QuickAddActions = QuickAddActions(),
        mealTargetSlot: com.campuseats.storage.MealSlot = com.campuseats.storage.MealSlot.DINNER,
        decisionContent: (@Composable (List<MerchantProfile>, Long, com.campuseats.storage.MealSlot) -> Unit)? = { pool, _, _ ->
            EatDecisionSection(
                recommendations = pool.map(::recommendation),
                groups = emptyList(),
                filters = RecommendationFilters(),
                merchants = pool,
                onFiltersChange = {},
                onLaunch = {},
                onOpenMerchant = {},
                onAddMerchant = {},
                onOpenMerchantList = {},
            )
        },
    ) {
        composeRule.setContent {
            view = LocalView.current
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
                CampusEatsTheme {
                    HomeScreen(
                        merchants = merchants,
                        todayEpochDay = (now / 86_400_000L).toInt(),
                        mealTargetEpochDay = now / 86_400_000L,
                        pickupPointName = { id -> if (id == "south") "广工南门" else null },
                        mealTargetSlot = mealTargetSlot,
                        mealPlanningPreferences = mealPlanningPreferences,
                        slots = HomeScreenSlots(
                            pickupEvidence = evidence,
                            urgentBanner = if (withUrgentCutoff) {
                                {
                                    UrgentGroupMealBanner(
                                        activities = listOf(bookableActivity("urgent-1", "m-a")),
                                        merchantNames = mapOf("m-a" to "一号食堂"),
                                        zoneId = zone,
                                        nowEpochMillis = now,
                                        onClick = {},
                                    )
                                }
                            } else {
                                null
                            },
                            eatDecisionContent = decisionContent,
                            onConsumeStock = { action("consume") },
                            onEditStock = { action("edit") },
                            quickAdd = quickAdd,
                        ),
                        onOpenMerchants = {},
                        onCreateMerchant = {},
                        onOpenMerchantDetail = {},
                        onLaunchPreferred = {},
                        onEditMerchant = {},
                        mealPlanningOnboardingPending = onboarding,
                        onSkipMealPlanningOnboarding = { action("manual") },
                        onOpenBackup = { action("restore") },
                        onOpenByokSettings = {},
                        onOpenNotifySettings = { action("notify") },
                        nowEpochMillis = clockMillis,
                        bookableActivities = bookable,
                        pendingVerificationActivities = pendingVerification,
                        zoneId = zone,
                        pantryStock = stock,
                        pantryMerchantNames = mapOf("m-b" to "二号面包房"),
                        pendingPickupEntries = pending,
                        homeMerchantNames = mapOf("m-a" to "一号食堂", "m-b" to "二号面包房"),
                    )
                }
            }
        }
    }

    private fun bounds(tag: String): DpRect = composeRule.onNodeWithTag(tag).getUnclippedBoundsInRoot()

    private fun assertRenderedAbove(upperTag: String, lowerTag: String) {
        val upper = bounds(upperTag)
        val lower = bounds(lowerTag)
        assertWithMessage("「$upperTag」应渲染在「$lowerTag」之上").that(upper.bottom).isLessThan(lower.top)
    }

    @Test
    fun startChoicesKeepRestoreIndependentOfNotificationAccess() {
        val calls = mutableListOf<String>()
        mountHome(emptyList(), onboarding = true, action = { calls.add(it) })
        composeRule.onNodeWithTag("onboarding_restore").performClick()
        assertThat(calls).containsExactly("restore")
        composeRule.onNodeWithTag("meal_planning_onboarding_skip").performClick()
        assertThat(calls).containsExactly("restore", "manual").inOrder()
        composeRule.onNodeWithTag("meal_planning_onboarding_setup").performClick()
        repeat(6) { composeRule.onNodeWithTag("onboarding_next").performClick() }
        composeRule.onNodeWithTag("onboarding_auto_follow").performClick()
        composeRule.onNodeWithTag("onboarding_notify").performScrollTo().performClick()
        assertThat(calls).containsExactly("restore", "manual", "notify").inOrder()
    }

    @Test
    fun groupOnlyKeepsOnlineMerchantsEvenWhenHomeSectionsAreHidden() {
        val online = profile("shop", "线上面包店")
        mountHome(
            merchants = listOf(online.copy(merchant = online.merchant.copy(supplyMode = SupplyMode.ONLINE_BAKERY))),
            mealPlanningPreferences = MealPlanningPreferences(
                enabledScenes = setOf(MealPlanningScene.GROUP_BUYS),
                homeSections = emptySet(),
            ),
        )
        composeRule.onNodeWithTag("meal_target_selector").assertDoesNotExist()
        composeRule.onNodeWithText("开团").performClick()
        composeRule.onNodeWithTag("tab_PANTRY").assertDoesNotExist()
        composeRule.onNodeWithText("线上面包店").assertIsDisplayed()
    }

    @Test
    fun disablingAllScenesKeepsPickupAndHomeSettingsButRemovesFeatureEntrances() {
        mountHome(
            merchants = emptyList(),
            pending = listOf(pendingEntry("m-a", "一号食堂")),
            mealPlanningPreferences = MealPlanningPreferences(enabledScenes = emptySet()),
        )
        composeRule.onNodeWithTag("home_today_todos").assertIsDisplayed()
        composeRule.onNodeWithTag("tab_GROUP_BUYS").assertDoesNotExist()
        composeRule.onNodeWithTag("tab_PANTRY").assertDoesNotExist()
        composeRule.onNodeWithTag("topbar_meal_ledger").assertDoesNotExist()
        composeRule.onNodeWithTag("tab_PROFILE").performClick()
        composeRule.onNodeWithTag("profile_meal_planning").assertIsDisplayed()
        composeRule.onNodeWithTag("profile_notify").assertDoesNotExist()
        composeRule.onNodeWithTag("profile_meal_ledger").assertDoesNotExist()
    }

    @Test
    fun actionHome_placesTodosBeforeDecisionThenOverview() {
        mountHome(
            merchants = listOf(profile("m-a", "一号食堂"), profile("m-b", "二号面包房")),
            bookable = listOf(bookableActivity("act-1", "m-a")),
            pending = listOf(pendingEntry("m-a", "一号食堂")),
        )

        composeRule.onNodeWithTag("home_bookable_meals").assertIsDisplayed()
        composeRule.onNodeWithTag("home_today_todos").assertIsDisplayed()
        composeRule.onNodeWithTag("eat_recommendation_card").assertIsDisplayed()
        assertRenderedAbove("eat_recommendation_card", "home_bookable_meals")
        assertRenderedAbove("home_today_todos", "eat_recommendation_card")
    }

    @Test
    fun homeDisplayPreferencesHideSelectedSectionsAndKeepOperationalTodos() {
        mountHome(
            merchants = listOf(profile("m-a", "一号食堂")),
            bookable = listOf(bookableActivity("act-1", "m-a")),
            pending = listOf(pendingEntry("m-a", "一号食堂")),
            mealPlanningPreferences = MealPlanningPreferences(homeSections = emptySet()),
        )

        composeRule.onNodeWithTag("home_bookable_meals").assertDoesNotExist()
        composeRule.onNodeWithTag("eat_recommendation_card").assertDoesNotExist()
        composeRule.onNodeWithTag("home_today_todos").assertIsDisplayed()
    }

    @Test
    fun pendingTodosRemainVisibleForBreakfastTarget() {
        mountHome(
            merchants = listOf(profile("m-a", "一号食堂")),
            pending = listOf(pendingEntry("m-a", "一号食堂")),
            mealTargetSlot = com.campuseats.storage.MealSlot.BREAKFAST,
        )
        composeRule.onNodeWithTag("home_today_todos").assertIsDisplayed()
    }

    @Test
    fun pendingTodosRemainVisibleForDinnerTarget() {
        mountHome(
            merchants = listOf(profile("m-a", "一号食堂")),
            pending = listOf(pendingEntry("m-a", "一号食堂")),
            mealTargetSlot = com.campuseats.storage.MealSlot.DINNER,
        )
        composeRule.onNodeWithTag("home_today_todos").assertIsDisplayed()
    }

    @Test
    fun actionHome_hidesTodoZoneWhenNoPendingAndNoPantry() {
        mountHome(
            merchants = listOf(profile("m-a", "一号食堂")),
            bookable = listOf(bookableActivity("act-1", "m-a")),
            pending = emptyList(),
        )

        composeRule.onNodeWithTag("home_today_todos").assertDoesNotExist()
    }

    @Test
    fun actionHome_hidesEmptyOverview() {
        mountHome(
            merchants = listOf(profile("m-a", "一号食堂")),
            bookable = emptyList(),
            pending = emptyList(),
        )

        composeRule.onNodeWithTag("home_bookable_meals_empty").assertDoesNotExist()
        composeRule.onNodeWithTag("home_bookable_meals").assertDoesNotExist()
    }

    @Test
    fun whatToEat_keepsUrgentCutoffBannerAboveFlipCardOnlyWhenItExists() {
        mountHome(merchants = listOf(profile("m-a", "一号食堂")), withUrgentCutoff = true)

        composeRule.onNodeWithTag("urgent_banner").assertExists()
        assertRenderedAbove("urgent_banner", "eat_recommendation_card")
    }

    @Test
    fun whatToEat_emptyMerchantPoolShowsGuide() {
        mountHome(merchants = emptyList(), withUrgentCutoff = false)

        composeRule.onNodeWithTag("eat_recommendation_card").assertDoesNotExist()
        composeRule.onNodeWithTag("eat_empty_guide").assertIsDisplayed()
    }

    @Test
    fun homeCard_zeroChannelShowsSupplementButton_channelShowsDirectLaunch() {
        mountHome(
            merchants = listOf(profile("m-zero", "无入口店"), profileWithChannel("m-ch", "有入口店")),
            decisionContent = null,
        )

        composeRule.onNodeWithTag("add_channel_button").assertExists()
        composeRule.onNodeWithTag("launch_preferred_button").assertExists()
    }

    @Test
    fun homeTopBar_showsTitleWithoutPersistentSubtitle() {
        mountHome(merchants = listOf(profile("m-a", "一号食堂")), withUrgentCutoff = false)

        composeRule.onNodeWithTag("home_top_bar_title").assertIsDisplayed()
        composeRule.onNodeWithTag("home_top_bar_subtitle").assertDoesNotExist()
    }

    @Test
    fun quickAddGroupTabPrioritizesRecordGroupAndKeepsFortyEightDpTargets() {
        val actions = QuickAddActions(
            onAddMerchant = {},
            onRecordMeal = {},
            onRecordGroup = {},
            onRecordOrder = {},
            onAddPantry = {},
        )
        mountHome(
            merchants = emptyList(),
            mealPlanningPreferences = MealPlanningPreferences(enabledScenes = MealPlanningScene.entries.toSet()),
            quickAdd = actions,
        )
        composeRule.onNodeWithText("开团").performClick()
        composeRule.onNodeWithTag("topbar_smart_capture").performClick()
        composeRule.onNodeWithTag("quick_add_record_group").assertIsDisplayed()
        val target = bounds("quick_add_record_group")
        assertThat((target.bottom - target.top).value).isAtLeast(48f)
    }

    @Test
    fun pantryOnlyShowsStockBetweenTodayAndMerchants() {
        mountHome(
            merchants = emptyList(),
            mealPlanningPreferences = MealPlanningPreferences(enabledScenes = setOf(MealPlanningScene.PANTRY)),
        )
        composeRule.onNodeWithTag("tab_GROUP_BUYS").assertDoesNotExist()
        val tabs = listOf("tab_TODAY", "tab_PANTRY", "tab_MERCHANTS", "tab_PROFILE")
        tabs.zipWithNext { a, b -> assertThat(bounds(a).right).isAtMost(bounds(b).left) }
        composeRule.onNodeWithTag("tab_PANTRY").performClick()
        composeRule.onNodeWithTag("home_top_bar_title").assertTextEquals("囤货")
    }

    @Test
    fun pendingVerificationFirst_keepsCompactTopSpacing() {
        val pending = bookableActivity("pending-only", "m-a").copy(
            summary = "AI 推测·待核实：贝果",
            openAtEpochMillis = null,
            cutoffAtEpochMillis = null,
            pickupAtEpochMillis = null,
            bookingState = BookingState.UNKNOWN,
        )
        mountHome(
            merchants = emptyList(),
            pendingVerification = listOf(pending),
            mealPlanningPreferences = MealPlanningPreferences(
                enabledScenes = setOf(MealPlanningScene.GROUP_BUYS),
            ),
        )

        composeRule.onNodeWithTag("home_pending_verification").assertIsDisplayed()
        val listTop = bounds("home_today_action_list").top
        val pendingTop = bounds("home_pending_verification").top
        // 没有更新横幅、囤货浮条等前置内容时，提醒应直接位于列表 6dp 顶部内边距内。
        assertThat((pendingTop - listTop).value).isWithin(1f).of(6f)
    }

    private lateinit var view: View

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "w320dp-h720dp-night-xhdpi")
    fun narrowToday() = verifyToday("dark-320", 1.5f)

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "w360dp-h800dp-notnight-xhdpi")
    fun lightToday() = verifyToday("light-360", 1f)

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "w360dp-h800dp-notnight-xhdpi")
    fun morningWithDistantPickupKeepsPosterActionsAboveFold() {
        val day = now / 86_400_000L
        fun at(hour: Int, minute: Int) = java.time.LocalDate.ofEpochDay(day)
            .atTime(hour, minute).atZone(zone).toInstant().toEpochMilli()
        val morning = at(8, 8)
        val lunch = receiptMeal(morning, at(11, 30))
        val receipt = lunch.copy(merchantName = "校园小厨", activity = lunch.activity.copy(pickupPointRaw = "广工南门"))
        val shop = profile("m-a", "鸡腿饭")
        val store = com.campuseats.ui.eat.FlipSessionStore()
        mountHome(
            merchants = listOf(shop), clockMillis = morning,
            pending = listOf(receipt),
            bookable = (1..8).map {
                bookableActivity("offer-$it", if (it % 2 == 1) "m-a" else "m-b").copy(
                    summary = if (it % 2 == 1) "打抛饭" else "可颂",
                    openAtEpochMillis = at(7, 0), cutoffAtEpochMillis = at(16, it), pickupPointRaw = "南门",
                )
            },
            decisionContent = { _, date, slot ->
                val label = HomeMeal(date, slot).label(day)
                com.campuseats.ui.eat.WhatToEatSection(
                    recommendations = listOf(recommendation(shop).copy(referencePriceCents = 1500)),
                    merchants = listOf(shop), groups = emptyList(), filters = RecommendationFilters(),
                    onFiltersChange = {}, onLaunch = {}, onOpenMerchant = {}, onAddMerchant = {},
                    onOpenMerchantList = {}, dailySection = {}, targetMealLabel = label,
                    targetSelector = { MealTargetButton(label, {}) }, targetEpochDay = date,
                    mealSlot = slot, nowEpochMillis = morning, zone = zone, sessionStore = store,
                )
            },
        )
        capture("morning-light-360")
        composeRule.onNodeWithText("广工南门").assertIsDisplayed()
        composeRule.onNodeWithTag("pickup_toggle_campus-a").assertIsDisplayed()
        composeRule.onNodeWithTag("home_offline_overview").assertDoesNotExist()
        composeRule.onNodeWithTag("eat_choose_button").assertIsDisplayed()
        composeRule.onNodeWithTag("eat_ask_ai_button").assertIsDisplayed()
        composeRule.onNodeWithTag("eat_next_button").assertIsDisplayed()
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "w360dp-h800dp-notnight-xhdpi")
    fun deliveryOnTheWay() = deliveryPreview(false)

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "w360dp-h800dp-notnight-xhdpi")
    fun deliveryAtMyPoint() = deliveryPreview(true)

    private fun deliveryPreview(arrived: Boolean) {
        val day = now / 86_400_000L
        fun at(minute: Int) = java.time.LocalDate.ofEpochDay(day)
            .atTime(11, minute).atZone(zone).toInstant().toEpochMilli()
        val time = at(if (arrived) 43 else 28)
        fun event(minute: Int, point: String?, alias: String?, message: String?) = PickupDelivery(
            DeliveryEvent("msg-$minute", "a", if (point == null) DeliveryStage.EN_ROUTE else DeliveryStage.ARRIVED,
                point, alias, null, DeliveryEvidenceKind.TEXT, message, null, at(minute)), true,
        )
        val events = buildList {
            add(event(15, null, null, null))
            add(event(28, "north", "华工二饭", null))
            if (arrived) add(event(43, "south", "广工南门", "南门到了，放在门口桌子上"))
        }
        val shop = profile("m-b", "泰式打抛饭")
        val store = com.campuseats.ui.eat.FlipSessionStore()
        mountHome(
            merchants = listOf(shop), clockMillis = time,
            pending = listOf(receiptMeal(time, at(45)).let {
                it.copy(merchantName = "潮汕姐弟", activity = it.activity.copy(summary = "照烧鸡腿饭"))
            }),
            evidence = PickupEvidence(deliveries = events),
            bookable = listOf(bookableActivity("dumplings", "m-a").copy(summary = "水饺", pickupPointRaw = "北门",
                openAtEpochMillis = at(0), cutoffAtEpochMillis = at(30) + 5 * 3_600_000L)),
            decisionContent = { _, date, slot ->
                val label = HomeMeal(date, slot).label(day)
                com.campuseats.ui.eat.WhatToEatSection(
                    recommendations = listOf(recommendation(shop).copy(referencePriceCents = 1200)),
                    merchants = listOf(shop), groups = emptyList(), filters = RecommendationFilters(),
                    onFiltersChange = {}, onLaunch = {}, onOpenMerchant = {}, onAddMerchant = {},
                    onOpenMerchantList = {}, dailySection = {}, targetMealLabel = label,
                    targetSelector = { MealTargetButton(label, {}) }, targetEpochDay = date,
                    mealSlot = slot, nowEpochMillis = time, zone = zone, sessionStore = store,
                )
            },
        )
        capture(if (arrived) "delivery-arrived" else "delivery-route")
        composeRule.onNodeWithText("已送达华工二饭").assertIsDisplayed()
        composeRule.onNodeWithText("商家已出发").assertIsDisplayed()
        val own = composeRule.onNodeWithText("已送达广工南门")
        if (arrived) own.assertIsDisplayed() else own.assertDoesNotExist()
        composeRule.onNodeWithTag("compact_meal_poster").assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("eat_recommendation_card").assertExists()
    }

    private fun verifyToday(name: String, scale: Float) {
        val bread = PantryItem(
            id = "bread", merchantId = "m-b", itemName = "黑芝麻贝果", quantity = 3, unit = "个",
            storageType = PantryStorageType.FREEZER, producedOnEpochDay = null,
            expiresOnEpochDay = (now / 86_400_000L).toInt() + 10, referencePriceCents = null,
            sourceOrderId = null, note = null, depletedAtEpochMillis = null,
            createdAtEpochMillis = now, updatedAtEpochMillis = now,
        )
        val meal = bookableActivity("one", "m-a").copy(summary = "鸡腿饭，今天加送例汤", pickupPointRaw = "三饭东门")
        mountHome(
            merchants = listOf(profile("m-a", "一号食堂")),
            bookable = listOf(meal, meal.copy(id = "two", merchantId = "m-b", summary = "")),
            pending = listOf(PendingPickupEntry.CampusActivityEntry(
                meal.copy(id = "pickup", disposition = GroupBuyDisposition.JOINED, pickupAtEpochMillis = now),
                "校园小厨",
            )),
            stock = listOf(bread, bread.copy(id = "later", itemName = "另一批")),
            fontScale = scale,
        )
        composeRule.onNodeWithTag("home_pending_complete_pickup").assertIsDisplayed()
        capture("$name-start")
        composeRule.onNodeWithTag("home_today_action_list").performScrollToNode(hasTestTag("home_pantry_card"))
        composeRule.onNodeWithTag("home_pantry_card").performScrollTo()
        composeRule.onNodeWithText("黑芝麻贝果").assertIsDisplayed()
        composeRule.onNodeWithText("另一批").assertDoesNotExist()
        capture("$name-stock")
    }

    private fun capture(name: String) {
        composeRule.runOnIdle {
            val image = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            view.draw(Canvas(image))
            val directory = File("build/reports/today").apply { mkdirs() }
            File(directory, "$name.png").outputStream().use {
                check(image.compress(Bitmap.CompressFormat.PNG, 100, it))
            }
            image.recycle()
        }
    }
}
