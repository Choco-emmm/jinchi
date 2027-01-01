package com.campuseats.ui.home

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.onNodeWithTag
import com.campuseats.takeout.TakeoutOrderRole
import com.campuseats.storage.MealSlot
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import com.campuseats.delivery.DeliveryEvidenceKind
import com.campuseats.delivery.DeliveryStage
import com.campuseats.storage.DeliveryEvent
import com.campuseats.ui.theme.CampusEatsTheme
import java.io.File
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h800dp-notnight-xhdpi")
class PickupReceiptVisualProofTest {
    @get:Rule val rule = createComposeRule()

    @Test
    fun lunchAndDrinkArriveTogetherAndCanBePickedUpSeparately() {
        val zone = ZoneId.of("Asia/Shanghai")
        val day = LocalDate.of(2026, 10, 1)
        val now = day.atTime(11, 42).atZone(zone).toInstant().toEpochMilli()
        val lunch = receiptTakeout(now).copy(id = "lunch", merchantName = "校园小厨", pickupPointRaw = "南门",
            role = TakeoutOrderRole.OWN_MEAL, mealConfirmed = true, mealSlot = MealSlot.LUNCH,
            mealDateEpochDay = day.toEpochDay(), droppedAtEpochMillis = now)
        val drink = receiptTakeout(now).copy(id = "drink", merchantName = "茶铺", role = TakeoutOrderRole.DRINK,
            pickupPointRaw = "一号外卖柜", droppedAtEpochMillis = now)
        val active = androidx.compose.runtime.mutableStateListOf(lunch, drink)
        val picked = mutableListOf<String>()
        lateinit var view: View
        rule.setContent {
            view = LocalView.current
            CampusEatsTheme(darkTheme = false) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    androidx.compose.foundation.layout.Box(Modifier.padding(16.dp)) {
                        HomePickupReceiptsSection(
                            entries = emptyList(), orders = active.toList(), takeoutEnabled = true,
                            todayEpochDay = day.toEpochDay(), zoneId = zone, nowEpochMillis = now,
                            onOpenActivity = {}, onCompleteCampusActivity = { error("unexpected campus pickup") },
                            onMarkedPickedUp = { key -> picked += key; active.removeAll { it.id == key } },
                            onConfirmOwnMeal = {}, onMarkOtherPerson = {}, onMarkDrink = {},
                        )
                    }
                }
            }
        }
        rule.onNodeWithTag("home_takeout_picked_up_lunch").assertIsDisplayed()
        rule.onNodeWithTag("home_takeout_picked_up_drink").assertIsDisplayed()
        rule.onNodeWithText("饮料", substring = true).assertIsDisplayed()
        rule.runOnIdle {
            check(!drink.advancesToNextMeal && lunch.advancesToNextMeal)
            val image = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            view.draw(Canvas(image))
            val dir = File("build/reports/pickup-receipts").apply { mkdirs() }
            File(dir, "lunch-drink.png").outputStream().use { check(image.compress(Bitmap.CompressFormat.PNG, 100, it)) }
            image.recycle()
        }
        rule.onNodeWithTag("home_takeout_picked_up_drink").performClick()
        rule.onNodeWithTag("ticket_takeout-drink").assertDoesNotExist()
        rule.onNodeWithTag("home_takeout_picked_up_lunch").assertIsDisplayed().performClick()
        rule.runOnIdle { check(picked == listOf("drink", "lunch")) }
    }

    @Test
    fun ticketsIncludeDeliveredTakeoutWithoutEtaAndDistantMeal() {
        val zone = ZoneId.of("Asia/Shanghai")
        val day = LocalDate.of(2026, 10, 1)
        val now = day.atTime(11, 42).atZone(zone).toInstant().toEpochMilli()
        val lunch = receiptMeal(now, now + 18 * 60_000L).copy(merchantName = "校园小厨")
        val later = receiptMeal(now, now + 90 * 60_000L, "b").copy(merchantName = "烘焙坊")
        val order = receiptTakeout(now).copy(pickupPointRaw = "一号外卖柜", droppedAtEpochMillis = now)
        val route = DeliveryEvent("route", "a", DeliveryStage.EN_ROUTE, null, null, null,
            DeliveryEvidenceKind.TEXT, "商家已出发", null, now - 9 * 60_000L)
        lateinit var view: View
        rule.setContent {
            view = LocalView.current
            CampusEatsTheme(darkTheme = false) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    androidx.compose.foundation.layout.Box(Modifier.padding(16.dp)) {
                        HomePickupReceiptsSection(
                            entries = listOf(lunch, later), orders = listOf(order), takeoutEnabled = true,
                            todayEpochDay = day.toEpochDay(), zoneId = zone, nowEpochMillis = now,
                            onOpenActivity = {}, onCompleteCampusActivity = {}, onMarkedPickedUp = {},
                            onConfirmOwnMeal = {}, onMarkOtherPerson = {}, onMarkDrink = {},
                            pickupPointName = { "南门" },
                            evidence = PickupEvidence(deliveries = listOf(PickupDelivery(route, true))),
                        )
                    }
                }
            }
        }
        rule.onNodeWithTag("ticket_campus-a").assertIsDisplayed()
        rule.onNodeWithTag("pickup_timeline_campus-a").assertIsDisplayed()
        rule.onNodeWithTag("ticket_takeout-a").assertIsDisplayed()
        rule.onNodeWithTag("home_takeout_picked_up_a").assertIsDisplayed()
        rule.onNodeWithText("取餐点：一号外卖柜").assertIsDisplayed()
        rule.onNodeWithTag("pickup_toggle_campus-b").assertIsDisplayed()
        rule.runOnIdle {
            val image = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            view.draw(Canvas(image))
            val dir = File("build/reports/pickup-receipts").apply { mkdirs() }
            File(dir, "light-360.png").outputStream().use {
                check(image.compress(Bitmap.CompressFormat.PNG, 100, it))
            }
            image.recycle()
        }
    }
}
