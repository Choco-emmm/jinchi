package com.campuseats.ui.home

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.campuseats.storage.ActivityChangeEvent
import com.campuseats.storage.ActivityChangeKind
import com.campuseats.storage.ChangeEvidenceSource
import com.campuseats.testutil.FakeClock
import com.campuseats.testutil.scrollAndClickTag
import com.campuseats.testutil.setScrollableThemedContent
import com.campuseats.testutil.waitForTag
import com.campuseats.ui.theme.CampusEatsTheme
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w320dp-h640dp")
class PickupReceiptUiTest {
    @get:Rule
    val rule = createComposeRule()

    private val clock = FakeClock()
    private val now = clock.nowEpochMillis()
    private val tick = mutableStateOf(now)
    private val meals = mutableStateOf(listOf(receiptMeal(now, now + 31 * 60_000L)))
    private val orders = mutableStateOf(listOf(receiptTakeout(now)))
    private val actions = mutableListOf<String>()

    private fun show(dark: Boolean, evidence: PickupEvidence = PickupEvidence()) {
        rule.setScrollableThemedContent {
            CampusEatsTheme(darkTheme = dark) {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 1.4f)) {
                    Box(Modifier.width(320.dp)) {
                        HomePickupReceiptsSection(
                            entries = meals.value,
                            orders = orders.value,
                            takeoutEnabled = true,
                            todayEpochDay = now / 86_400_000L,
                            zoneId = clock.zoneId(),
                            nowEpochMillis = tick.value,
                            onOpenActivity = { actions.add("open") },
                            onCompleteCampusActivity = { id ->
                                actions.add("meal-$id")
                                meals.value = meals.value.filterNot { it.activity.id == id }
                            },
                            onMarkedPickedUp = { id ->
                                actions.add("takeout-$id")
                                orders.value = orders.value.filterNot { it.id == id }
                            },
                            onConfirmOwnMeal = { actions.add("confirm") },
                            onMarkOtherPerson = { actions.add("other") },
                            onMarkDrink = { actions.add("drink") },
                            pickupPointName = { "南门" },
                            evidence = evidence,
                        )
                    }
                }
            }
        }
    }

    @Test
    fun distantReceiptShowsDestinationAndTimeInASingleRowAndExpandsOnlyOnDemand() {
        orders.value = emptyList()
        show(dark = false)
        val tag = "pickup_toggle_campus-a"
        val time = com.campuseats.storage.GroupBuyTimes.instantText(now + 31 * 60_000L, clock.zoneId()).substringAfter(' ')
        rule.onNodeWithText("食堂a").assertIsDisplayed()
        rule.onNodeWithText("南门").assertIsDisplayed()
        rule.onNodeWithText(time, substring = true).assertIsDisplayed()
        val bounds = rule.onNodeWithTag(tag).getUnclippedBoundsInRoot()
        assertThat((bounds.bottom - bounds.top).value).isAtMost(50f)
        rule.scrollAndClickTag(tag)
        rule.onNodeWithText("取餐点：南门").assertIsDisplayed()
        rule.onNodeWithText("收起凭条", substring = true).assertDoesNotExist()
        rule.onNodeWithTag("home_pending_complete_a").assertIsDisplayed()
        rule.runOnIdle { assertThat(actions).isEmpty() }
    }

    @Test
    fun severalDistantMealsShareOneSummaryButUrgentMealsAlwaysRemainVisible() {
        meals.value = listOf(
            receiptMeal(now, now + 120 * 60_000L, "b"),
            receiptMeal(now, now + 40 * 60_000L, "a"),
            receiptMeal(now, now + 10 * 60_000L, "c"),
        )
        orders.value = emptyList()
        show(dark = true)
        rule.onNodeWithTag("home_pending_complete_c").assertIsDisplayed()
        rule.onNodeWithTag("pickup_toggle_campus-a").assertIsDisplayed()
        rule.onNodeWithTag("pickup_toggle_campus-b").assertDoesNotExist()
        rule.scrollAndClickTag("pickup_more_distant")
        rule.onNodeWithTag("pickup_toggle_campus-b").assertIsDisplayed()
        rule.scrollAndClickTag("pickup_more_distant")
        rule.onNodeWithTag("pickup_toggle_campus-b").assertDoesNotExist()
        rule.runOnIdle { tick.value += 90 * 60_000L }
        rule.onNodeWithTag("home_pending_complete_b").performScrollTo().assertIsDisplayed()
        rule.onNodeWithTag("pickup_more_distant").assertDoesNotExist()
    }

    @Test
    fun manualCollapseGivesWayToThirtyMinuteThreshold() {
        show(dark = false)
        val toggle = "pickup_toggle_campus-a"
        val complete = "home_pending_complete_a"
        rule.onNodeWithTag(complete).assertDoesNotExist()
        rule.scrollAndClickTag(toggle)
        rule.waitForTag(complete)
        rule.scrollAndClickTag(toggle)
        rule.onNodeWithTag(complete).assertDoesNotExist()
        rule.runOnIdle {
            clock.advanceByMillis(60_000)
            tick.value = clock.nowEpochMillis()
        }
        rule.waitForTag(complete)
        rule.onNodeWithTag(toggle).assertDoesNotExist()
        rule.onNodeWithTag(complete).performScrollTo().assertIsDisplayed()
    }

    @Test
    fun darkLargeTextShowsEvidenceAndCompletesOnlyTheChosenTodo() {
        val change = ActivityChangeEvent(
            "new", "a", ActivityChangeKind.PICKUP_POINT_CHANGED, now,
            ChangeEvidenceSource.CAPTURED, "改到南门", "south",
        )
        show(
            dark = true,
            evidence = PickupEvidence(listOf(change), setOf("new"), mapOf("new" to "北门")),
        )
        rule.onNodeWithText("取餐点：南门").assertIsDisplayed()
        rule.onNodeWithText("原取餐点：北门").assertIsDisplayed()
        rule.onNodeWithText("本机证据 · 改到南门").assertIsDisplayed()
        val campus = "home_pending_complete_a"
        val takeout = "home_takeout_picked_up_a"
        for (tag in listOf(campus, takeout)) {
            val bounds = rule.onNodeWithTag(tag).performScrollTo().assertIsDisplayed().getUnclippedBoundsInRoot()
            assertThat(bounds.left.value).isAtLeast(0f)
            assertThat(bounds.right.value).isAtMost(321f)
        }
        rule.scrollAndClickTag(campus)
        rule.onNodeWithTag(campus).assertDoesNotExist()
        rule.onNodeWithTag(takeout).assertExists()
        rule.runOnIdle { assertThat(actions).containsExactly("meal-a") }
        rule.scrollAndClickTag(takeout)
        rule.onNodeWithTag("home_pickup_receipts").assertDoesNotExist()
        rule.runOnIdle { assertThat(actions).containsExactly("meal-a", "takeout-a").inOrder() }
    }

    @Test
    fun cancelledDeliveryCanBeFoldedWithoutCompletingOrder() {
        orders.value = emptyList()
        val event = com.campuseats.storage.DeliveryEvent(
            "cancel", "a", com.campuseats.delivery.DeliveryStage.CANCELLED, null, null, null,
            com.campuseats.delivery.DeliveryEvidenceKind.TEXT, "今日停送，原路退款", null, now,
        )
        show(true, PickupEvidence(deliveries = listOf(PickupDelivery(event, true))))
        rule.onNodeWithTag("home_pending_complete_a").assertDoesNotExist()
        rule.scrollAndClickTag("pickup_cancel_collapse")
        rule.onNodeWithText("取消待核对").assertIsDisplayed()
        rule.scrollAndClickTag("pickup_toggle_campus-a")
        rule.onNodeWithText("今日停送，原路退款").assertIsDisplayed()
        assertThat(actions).isEmpty()
    }
}
