package com.campuseats.ui.home

import android.content.Context
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import com.campuseats.core.AppContainer
import com.campuseats.storage.ChannelPlatform
import com.campuseats.storage.MealSlot
import com.campuseats.storage.StoredMealTarget
import com.campuseats.storage.UserPreferencesRepository
import com.campuseats.takeout.TakeoutOrder
import com.campuseats.takeout.TakeoutOrderItem
import com.campuseats.takeout.TakeoutOrderStatus
import com.campuseats.testutil.FakeClock
import com.campuseats.testutil.FakeExternalLaunchPort
import com.campuseats.testutil.TestFixtures
import com.campuseats.testutil.setScrollableThemedContent
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w360dp-h800dp")
class TakeoutMealPickerUiTest {

    @get:Rule
    val rule = createComposeRule()

    @get:Rule
    val temp = TemporaryFolder()

    private val zone: ZoneId = ZoneId.of("Asia/Shanghai")
    private val day: Long = LocalDate.of(2026, 12, 28).toEpochDay()

    private fun millisAt(hour: Int, minute: Int = 0): Long =
        LocalDateTime.of(2026, 12, 28, hour, minute).atZone(zone).toInstant().toEpochMilli()

    private fun unclassifiedOrder(id: String = "t-1") = TakeoutOrder(
        id = id,
        platform = ChannelPlatform.MEITUAN,
        platformOrderId = id,
        merchantName = "南门小馆",
        items = listOf(TakeoutOrderItem("牛肉饭", 1)),
        status = TakeoutOrderStatus.AWAITING_PICKUP,
        createdAtEpochMillis = millisAt(8),
        updatedAtEpochMillis = millisAt(8),
    )

    @Test
    fun tappingOwnMeal_opensPickerWithTimeBasedDefaultSelection() {
        val now = mutableStateOf(millisAt(9))
        rule.setScrollableThemedContent {
            HomeTakeoutSection(
                orders = listOf(unclassifiedOrder()),
                onMarkedPickedUp = {},
                nowEpochMillis = now.value,
                zoneId = zone,
            )
        }

        fun openPicker() {
            rule.onNodeWithTag("home_takeout_own_meal_t-1").performScrollTo().performClick()
            rule.waitForIdle()
            rule.onNodeWithTag("takeout_meal_picker_dialog").assertExists()
        }

        // 09:00 → 默认早餐
        openPicker()
        rule.onNodeWithTag("takeout_meal_option_BREAKFAST").assertIsSelected()
        rule.onNodeWithTag("takeout_meal_option_LUNCH").assertIsNotSelected()
        rule.onNodeWithTag("takeout_meal_option_DINNER").assertIsNotSelected()
        rule.onNodeWithText("今天早餐").assertExists()
        rule.onNodeWithTag("takeout_meal_picker_cancel").performClick()

        // 12:00 → 默认午餐
        rule.runOnIdle { now.value = millisAt(12) }
        openPicker()
        rule.onNodeWithTag("takeout_meal_option_LUNCH").assertIsSelected()
        rule.onNodeWithTag("takeout_meal_option_BREAKFAST").assertIsNotSelected()
        rule.onNodeWithTag("takeout_meal_picker_cancel").performClick()

        // 16:00 → 默认晚餐
        rule.runOnIdle { now.value = millisAt(16) }
        openPicker()
        rule.onNodeWithTag("takeout_meal_option_DINNER").assertIsSelected()
        rule.onNodeWithTag("takeout_meal_option_LUNCH").assertIsNotSelected()
        rule.onNodeWithTag("takeout_meal_picker_cancel").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("takeout_meal_picker_dialog").assertDoesNotExist()
    }

    @Test
    fun choosingDifferentSlot_confirmsWithTodayEpochDayAndSelectedSlot() {
        val calls = mutableListOf<Triple<TakeoutOrder, Long, MealSlot>>()
        var legacyCalls = 0
        rule.setScrollableThemedContent {
            HomeTakeoutSection(
                orders = listOf(unclassifiedOrder()),
                onMarkedPickedUp = {},
                onConfirmOwnMeal = { legacyCalls++ },
                onConfirmOwnMealSlot = { order, epochDay, slot -> calls += Triple(order, epochDay, slot) },
                nowEpochMillis = millisAt(9),
                zoneId = zone,
            )
        }

        rule.onNodeWithTag("home_takeout_own_meal_t-1").performScrollTo().performClick()
        rule.onNodeWithTag("takeout_meal_option_LUNCH").performClick()
        rule.onNodeWithTag("takeout_meal_option_LUNCH").assertIsSelected()
        rule.onNodeWithTag("takeout_meal_option_BREAKFAST").assertIsNotSelected()
        rule.onNodeWithTag("takeout_meal_picker_confirm").performClick()
        rule.waitForIdle()

        rule.runOnIdle {
            assertThat(calls).hasSize(1)
            assertThat(calls.single().first.id).isEqualTo("t-1")
            assertThat(calls.single().second).isEqualTo(day)
            assertThat(calls.single().third).isEqualTo(MealSlot.LUNCH)
            assertThat(legacyCalls).isEqualTo(0)
        }
        rule.onNodeWithTag("takeout_meal_picker_dialog").assertDoesNotExist()
    }

    @Test
    fun confirmingWithoutSlotCallback_fallsBackToLegacyOnConfirmOwnMeal() {
        val legacy = mutableListOf<String>()
        rule.setScrollableThemedContent {
            HomeTakeoutSection(
                orders = listOf(unclassifiedOrder()),
                onMarkedPickedUp = {},
                onConfirmOwnMeal = { legacy += it },
                nowEpochMillis = millisAt(12),
                zoneId = zone,
            )
        }

        rule.onNodeWithTag("home_takeout_own_meal_t-1").performScrollTo().performClick()
        rule.onNodeWithTag("takeout_meal_option_DINNER").performClick()
        rule.onNodeWithTag("takeout_meal_picker_confirm").performClick()
        rule.waitForIdle()

        rule.runOnIdle { assertThat(legacy).containsExactly("t-1") }
        rule.onNodeWithTag("takeout_meal_picker_dialog").assertDoesNotExist()
    }

    @Test
    fun recommendedSlot_usesLocalTimeBoundaries() {
        assertThat(recommendedTakeoutMealSlot(millisAt(10, 29), zone)).isEqualTo(MealSlot.BREAKFAST)
        assertThat(recommendedTakeoutMealSlot(millisAt(10, 30), zone)).isEqualTo(MealSlot.LUNCH)
        assertThat(recommendedTakeoutMealSlot(millisAt(15, 29), zone)).isEqualTo(MealSlot.LUNCH)
        assertThat(recommendedTakeoutMealSlot(millisAt(15, 30), zone)).isEqualTo(MealSlot.DINNER)
    }

    @Test
    fun confirmTakeoutMealForSlot_doesNotAdvanceCurrentWhenSlotDiffers() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = TestFixtures.newInMemoryDb(context)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val nowMillis = millisAt(12)
            val container = AppContainer(
                clock = FakeClock(nowMillis, zone),
                database = db,
                preferencesRepository = UserPreferencesRepository(TestFixtures.newTestDataStore(temp.root, scope)),
                externalLaunchPort = FakeExternalLaunchPort(),
            )
            val order = container.takeoutOrderRepository.createManual(
                ChannelPlatform.MEITUAN, "pick-1", "南门小馆",
                listOf(TakeoutOrderItem("牛肉饭", 1)), null, null,
            )
            // 翻牌卡当前停在明天早餐，用户把外卖记到今天午餐。
            val current = StoredMealTarget(day + 1, MealSlot.BREAKFAST)
            val result = confirmTakeoutMealForSlot(
                container = container,
                orderId = order.id,
                current = current,
                slots = setOf(MealSlot.BREAKFAST, MealSlot.LUNCH, MealSlot.DINNER),
                today = day,
                epochDay = day,
                slot = MealSlot.LUNCH,
            )

            assertThat(result).isNull()
            assertThat(container.preferencesRepository.readMealTarget()).isNull()
            val saved = container.takeoutOrderRepository.getById(order.id)
            assertThat(saved?.mealDateEpochDay).isEqualTo(day)
            assertThat(saved?.mealSlot).isEqualTo(MealSlot.LUNCH)
            assertThat(saved?.advancesToNextMeal).isTrue()
        } finally {
            db.close()
            scope.cancel()
        }
    }

    @Test
    fun confirmTakeoutMealForSlot_advancesWhenSlotMatchesCurrent() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = TestFixtures.newInMemoryDb(context)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val nowMillis = millisAt(12)
            val container = AppContainer(
                clock = FakeClock(nowMillis, zone),
                database = db,
                preferencesRepository = UserPreferencesRepository(TestFixtures.newTestDataStore(temp.root, scope)),
                externalLaunchPort = FakeExternalLaunchPort(),
            )
            val order = container.takeoutOrderRepository.createManual(
                ChannelPlatform.MEITUAN, "pick-2", "南门小馆",
                listOf(TakeoutOrderItem("牛肉饭", 1)), null, null,
            )
            val current = StoredMealTarget(day, MealSlot.LUNCH)
            val result = confirmTakeoutMealForSlot(
                container = container,
                orderId = order.id,
                current = current,
                slots = setOf(MealSlot.BREAKFAST, MealSlot.LUNCH, MealSlot.DINNER),
                today = day,
                epochDay = day,
                slot = MealSlot.LUNCH,
            )

            assertThat(result?.epochDay).isEqualTo(day)
            assertThat(result?.slot).isEqualTo(MealSlot.DINNER)
            val stored = container.preferencesRepository.readMealTarget()
            assertThat(stored?.epochDay).isEqualTo(day)
            assertThat(stored?.slot).isEqualTo(MealSlot.DINNER)
        } finally {
            db.close()
            scope.cancel()
        }
    }

    @Test
    fun derivedEpochDay_matchesZoneLocalDate() {
        val nowMillis = millisAt(9)
        val derived = Instant.ofEpochMilli(nowMillis).atZone(zone).toLocalDate().toEpochDay()
        assertThat(derived).isEqualTo(day)
    }
}