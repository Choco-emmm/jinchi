package com.campuseats.ui.home

import com.campuseats.delivery.DeliveryEvidenceKind
import com.campuseats.delivery.DeliveryStage
import com.campuseats.storage.ActivityChangeEvent
import com.campuseats.storage.ActivityChangeKind
import com.campuseats.storage.DeliveryEvent
import com.campuseats.storage.GroupBuyDisposition
import com.campuseats.storage.MealHomeSection
import com.campuseats.storage.MealPlanningPreferences
import com.campuseats.storage.MealPlanningScene
import com.campuseats.storage.MealSlot
import com.campuseats.takeout.TakeoutOrderRole
import com.campuseats.takeout.TakeoutOrderStatus
import com.campuseats.testutil.FakeClock
import com.google.common.truth.Truth.assertThat
import org.junit.Test

class TodayDynamicLayoutPolicyTest {
    private val clock = FakeClock()
    private val zone = clock.zoneId()
    private val date = clock.today()
    private val day = date.toEpochDay()
    private val lunch = HomeMeal(day, MealSlot.LUNCH)
    private val dinner = HomeMeal(day, MealSlot.DINNER)
    private val policy = TodayDynamicLayoutPolicy
    private val prefs = MealPlanningPreferences()

    private fun at(hour: Int): Long = date.atTime(hour, 0).atZone(zone).toInstant().toEpochMilli()
        .also { clock.setMillis(it) }

    private fun target(
        arranged: Set<HomeMeal> = emptySet(),
        preferences: MealPlanningPreferences = prefs,
        manual: Boolean = false,
        current: HomeMeal = lunch,
    ) = policy.target(current, clock.today().toEpochDay(), preferences, arranged, manual, clock.nowEpochMillis(), zone)

    @Test
    fun onlyConfirmedOwnOrderForExactSlotAdvancesAndCancellationRollsBack() {
        val now = at(12)
        val order = receiptTakeout(now).copy(
            mealDateEpochDay = day, mealSlot = MealSlot.LUNCH, role = TakeoutOrderRole.OWN_MEAL, mealConfirmed = true,
        )
        fun focus(item: com.campuseats.takeout.TakeoutOrder) =
            target(policy.arranged(emptyList(), listOf(item), zone))
        assertThat(target()).isEqualTo(lunch)
        for (role in listOf(TakeoutOrderRole.DRINK, TakeoutOrderRole.OTHER_PERSON, TakeoutOrderRole.UNCONFIRMED)) {
            assertThat(focus(order.copy(role = role))).isEqualTo(lunch)
        }
        assertThat(focus(order.copy(mealConfirmed = false))).isEqualTo(lunch)
        assertThat(focus(order.copy(mealSlot = MealSlot.DINNER))).isEqualTo(lunch)
        assertThat(focus(order.copy(mealDateEpochDay = day + 1))).isEqualTo(lunch)
        assertThat(focus(order)).isEqualTo(dinner)
        assertThat(focus(order.copy(status = TakeoutOrderStatus.PICKED_UP))).isEqualTo(dinner)
        assertThat(focus(order.copy(status = TakeoutOrderStatus.CANCELLED))).isEqualTo(lunch)
        assertThat(target(setOf(lunch), manual = true)).isEqualTo(lunch)
    }

    @Test
    fun followedIsNotJoinedAndMultipleArrangementsSkipOnlyTheirOwnSlots() {
        val now = at(12)
        val activity = receiptMeal(now, now + 60_000).activity
        val tentative = activity.copy(disposition = GroupBuyDisposition.PENDING, followed = true)
        assertThat(target(policy.arranged(listOf(tentative), emptyList(), zone))).isEqualTo(lunch)
        assertThat(target(policy.arranged(listOf(activity, activity), emptyList(), zone))).isEqualTo(dinner)
        assertThat(target(setOf(lunch, dinner))).isEqualTo(HomeMeal(day + 1, MealSlot.BREAKFAST))
        val soon = tentative.copy(cutoffAtEpochMillis = now + 60_000)
        assertThat(policy.overview(listOf(soon), now)).isEqualTo("1 场即将截单")
        assertThat(policy.overview(List(8) { soon.copy(followed = false, cutoffAtEpochMillis = now + 3_600_000) }, now)).isEmpty()
        assertThat(policy.overview(listOf(soon), now, urgentBannerVisible = true)).isEmpty()
    }

    @Test
    fun eveningAndMidnightRespectPersonalScheduleAndLateNightMealDate() {
        at(23)
        val custom = prefs.copy(usualMealSlots = setOf(MealSlot.LUNCH, MealSlot.LATE_NIGHT))
        val late = HomeMeal(day, MealSlot.LATE_NIGHT)
        assertThat(target()).isEqualTo(HomeMeal(day + 1, MealSlot.BREAKFAST))
        assertThat(target(preferences = custom)).isEqualTo(late)
        clock.advanceByMillis(2 * 3_600_000L)
        assertThat(target(preferences = custom)).isEqualTo(late)
        assertThat(target(setOf(late), custom)).isEqualTo(HomeMeal(day + 1, MealSlot.LUNCH))
        assertThat(target(setOf(late), custom, true, late)).isEqualTo(late)
    }

    @Test
    fun customDecisionTimeAndManualAppendUseTheSelectedSlot() {
        at(12)
        val earlyDinner = prefs.copy(decisionTimes = mapOf(MealSlot.DINNER to "11:45"))
        assertThat(target(preferences = earlyDinner)).isEqualTo(dinner)
        val breakfast = HomeMeal(day, MealSlot.BREAKFAST)
        val arranged = setOf(breakfast)
        assertThat(target(arranged, manual = true, current = breakfast)).isEqualTo(breakfast)
        assertThat(
            policy.target(breakfast, day, prefs, arranged, false, clock.nowEpochMillis(), zone, startAtCurrent = true),
        ).isEqualTo(lunch)
    }

    @Test
    fun distantReceiptExpandsOnBoundaryUnreadChangeOrVerifiedArrival() {
        val now = at(12)
        val meal = receiptMeal(now, now + 31 * 60_000L)
        fun compact(evidence: PickupEvidence = PickupEvidence()) =
            pickupReceipts(listOf(meal), emptyList(), false, clock.nowEpochMillis(), evidence).single().compact
        assertThat(compact()).isTrue()
        val change = ActivityChangeEvent("c", "a", ActivityChangeKind.DELIVERY_DELAYED, now)
        assertThat(compact(PickupEvidence(listOf(change), setOf("c")))).isFalse()
        val arrived = DeliveryEvent(
            "d", "a", DeliveryStage.ARRIVED, "south", null, null, DeliveryEvidenceKind.TEXT, null, null, now,
        )
        assertThat(compact(PickupEvidence(deliveries = listOf(PickupDelivery(arrived, true))))).isFalse()
        clock.advanceByMillis(60_000)
        assertThat(compact()).isFalse()
    }

    @Test
    fun smartFocusHonorsDisabledModulesAndFixedOrder() {
        val usage = mapOf(MealHomeSection.ONLINE_GROUP_BUYS to 99)
        assertThat(policy.sections(prefs, usage).first()).isEqualTo(MealHomeSection.FLIP_CARDS)
        assertThat(policy.sections(prefs.copy(enabledScenes = setOf(MealPlanningScene.PANTRY)), usage)).isEmpty()
        val groups = prefs.copy(enabledScenes = setOf(MealPlanningScene.GROUP_BUYS))
        assertThat(policy.sections(groups, usage)).doesNotContain(MealHomeSection.FLIP_CARDS)
        assertThat(policy.sections(groups, usage, campusAvailable = true).first()).isEqualTo(MealHomeSection.FLIP_CARDS)
        assertThat(policy.sections(groups.copy(homeSections = setOf(MealHomeSection.GROUP_OVERVIEW)),
            usage, campusAvailable = true)).containsExactly(MealHomeSection.GROUP_OVERVIEW)
        assertThat(policy.sections(prefs.copy(homeSections = emptySet()), usage)).isEmpty()
        val fixed = prefs.copy(smartHomeOrder = false, homeSectionOrder = MealHomeSection.entries.reversed())
        assertThat(policy.sections(fixed, usage)).isEqualTo(fixed.homeSectionOrder)
    }
}
