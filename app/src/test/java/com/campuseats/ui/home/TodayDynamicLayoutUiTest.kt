package com.campuseats.ui.home

import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.Density
import com.campuseats.storage.GroupBuyDisposition
import com.campuseats.storage.MealPlanningPreferences
import com.campuseats.storage.MealSlot
import com.campuseats.storage.TentativeMeal
import com.campuseats.testutil.FakeClock
import com.campuseats.ui.theme.CampusEatsTheme
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w320dp-h640dp")
class TodayDynamicLayoutUiTest {
    @get:Rule val rule = createComposeRule()
    private val clock = FakeClock()
    private val day = clock.today().toEpochDay()
    private val now = clock.today().atTime(12, 0).atZone(clock.zoneId()).toInstant().toEpochMilli()
    private val tick = mutableStateOf(now)
    private val pickup = receiptMeal(now, now + 31 * 60_000L)
    private val entries = mutableStateOf(listOf(pickup))
    private val completed = mutableStateOf(false)
    private val interacting = mutableStateOf(false)
    private var opened = false
    private var logged = false

    private fun show(
        dark: Boolean,
        tentative: Boolean = false,
        disabled: Boolean = false,
        campusOnly: Boolean = false,
    ) {
        val activity = pickup.activity.copy(
            disposition = GroupBuyDisposition.PENDING,
            cutoffAtEpochMillis = now + 15 * 60_000L,
            openAtEpochMillis = now - 60_000,
        )
        rule.setContent {
            CampusEatsTheme(darkTheme = dark) {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 1.4f)) {
                    HomeScreen(
                        merchants = emptyList(),
                        slots = HomeScreenSlots(
                            eatDecisionContent = { _, date, slot -> Text(HomeMeal(date, slot).label(day)) },
                            quickAdd = QuickAddActions(onRecordMeal = { logged = true }),
                            interacting = { _, _ -> interacting.value },
                            keepAliveHint = { Text("保活设置") },
                            completedMeals = if (completed.value) listOf(pickup.activity.copy(isClosed = true)) else emptyList(),
                            tentativeChoice = if (tentative) TentativeMeal(day, MealSlot.LUNCH, "m-a", "a") else null,
                        ),
                        mealPlanningPreferences = when {
                            disabled -> MealPlanningPreferences(enabledScenes = emptySet())
                            campusOnly -> MealPlanningPreferences(enabledScenes = setOf(
                                com.campuseats.storage.MealPlanningScene.GROUP_BUYS,
                            ))
                            else -> MealPlanningPreferences()
                        },
                        onOpenMerchants = {}, onCreateMerchant = {}, onOpenMerchantDetail = {},
                        onLaunchPreferred = {}, onEditMerchant = {}, onOpenBackup = {},
                        onOpenByokSettings = {}, onOpenNotifySettings = {},
                        todayEpochDay = day.toInt(), nowEpochMillis = tick.value, zoneId = clock.zoneId(),
                        pendingPickupEntries = entries.value,
                        bookableActivities = if (tentative || campusOnly) listOf(activity) else emptyList(),
                        onOpenGroupActivity = { opened = true },
                        onCompleteCampusActivity = { completed.value = true; entries.value = emptyList() },
                    )
                }
            }
        }
    }

    @Test
    fun lightCompactReceiptKeepsNextMealVisibleThenExpandsAndCompletes() {
        show(dark = false)
        val toggle = rule.onNodeWithTag("pickup_toggle_campus-a")
        toggle.assertIsDisplayed()
        val dinner = rule.onNodeWithText(HomeMeal(day, MealSlot.DINNER).label(day))
        dinner.assertIsDisplayed()
        assertThat(toggle.getUnclippedBoundsInRoot().bottom).isAtMost(dinner.getUnclippedBoundsInRoot().top)
        rule.runOnIdle { tick.value += 60_000 }
        rule.onNodeWithTag("home_today_action_list").performScrollToNode(hasTestTag("home_pending_complete_a"))
        rule.onNodeWithTag("home_pending_complete_a").performClick()
        rule.onNodeWithTag("home_log_pickup").performClick()
        rule.runOnIdle { assertThat(logged).isTrue() }
        dinner.assertIsDisplayed()
    }

    @Test
    fun darkTentativeOpensExactActivityWithoutSkippingAndExpiresInPlace() {
        entries.value = emptyList()
        show(dark = true, tentative = true)
        rule.onNodeWithTag("home_order_choice").assertIsDisplayed().performClick()
        rule.runOnIdle { assertThat(opened).isTrue() }
        val lunch = rule.onNodeWithText(HomeMeal(day, MealSlot.LUNCH).label(day))
        lunch.assertIsDisplayed()
        rule.runOnIdle { tick.value += 16 * 60_000 }
        rule.onNodeWithTag("home_order_choice").assertDoesNotExist()
        rule.onNodeWithTag("home_offline_overview").assertDoesNotExist()
        lunch.assertIsDisplayed()
    }

    @Test
    fun campusOnlyCanChooseFromAnOpenLunchWithoutEnablingDelivery() {
        entries.value = emptyList()
        show(dark = false, campusOnly = true)
        rule.onNodeWithText(HomeMeal(day, MealSlot.LUNCH).label(day)).assertIsDisplayed()
        rule.runOnIdle { tick.value += 16 * 60_000 }
        rule.onNodeWithText(HomeMeal(day, MealSlot.LUNCH).label(day)).assertDoesNotExist()
    }

    @Test
    fun idleHomeAdvancesAtMealBoundaries() {
        entries.value = emptyList()
        tick.value = now - 2 * 3_600_000L - 1
        show(dark = false)
        rule.onNodeWithText(HomeMeal(day, MealSlot.BREAKFAST).label(day)).assertIsDisplayed()
        for ((hour, meal) in listOf(
            10 to HomeMeal(day, MealSlot.LUNCH),
            14 to HomeMeal(day, MealSlot.DINNER),
            21 to HomeMeal(day + 1, MealSlot.BREAKFAST),
        )) {
            rule.runOnIdle { tick.value = now + (hour - 12) * 3_600_000L }
            rule.onNodeWithText(meal.label(day)).assertIsDisplayed()
        }
    }

    @Test
    fun timeRefreshDoesNotMoveAnOpenDeck() {
        entries.value = emptyList()
        show(dark = false)
        val lunch = rule.onNodeWithText(HomeMeal(day, MealSlot.LUNCH).label(day))
        lunch.assertIsDisplayed()
        rule.runOnIdle {
            interacting.value = true
            tick.value += 3 * 3_600_000L
        }
        lunch.assertIsDisplayed()
        rule.runOnIdle { interacting.value = false }
        rule.onNodeWithText(HomeMeal(day, MealSlot.DINNER).label(day)).assertIsDisplayed()
    }

    @Test
    fun disabledModulesDoNotLeakActionsOrCounts() {
        show(dark = true, tentative = true, disabled = true)
        rule.onNodeWithTag("home_today_action_list").assertIsDisplayed()
        rule.onNodeWithTag("home_pickup_receipts").assertDoesNotExist()
        rule.onNodeWithTag("home_order_choice").assertDoesNotExist()
        rule.onNodeWithTag("home_offline_overview").assertDoesNotExist()
        rule.onNodeWithText("保活设置").assertDoesNotExist()
    }
}
