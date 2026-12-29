package com.campuseats.ui.home

import androidx.compose.material3.Text
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.campuseats.recommend.jubaoProactiveAdvice
import com.campuseats.storage.GroupBuyActivity
import com.campuseats.storage.GroupBuyDisposition
import com.campuseats.storage.PantryItem
import com.campuseats.storage.PantryStorageType
import com.campuseats.storage.UserPreferencesRepository
import com.campuseats.ui.theme.CampusEatsTheme
import com.google.common.truth.Truth.assertThat
import java.io.File
import java.time.ZoneOffset
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w360dp-h900dp")
class JubaoProactiveAdviceTest {
    @get:Rule val rule = createComposeRule()
    @get:Rule val temp = TemporaryFolder()
    private val day = 20_000
    private val now = day * 86_400_000L + 12 * 3_600_000L
    private val pickup = receiptMeal(now, now + 60_000)
    private val offer = pickup.activity.copy(
        id = "b", merchantId = "shop", actualPickupPointId = null,
        disposition = GroupBuyDisposition.PENDING, providedPickupPointIds = listOf("south"),
        openAtEpochMillis = now - 1000, cutoffAtEpochMillis = now + 30_000,
    )
    private val milk = PantryItem(
        id = "milk", merchantId = null, itemName = "牛奶", quantity = 1, unit = "瓶",
        storageType = PantryStorageType.FRIDGE, producedOnEpochDay = null, expiresOnEpochDay = day,
        referencePriceCents = null, sourceOrderId = null, note = null, depletedAtEpochMillis = null,
        createdAtEpochMillis = now, updatedAtEpochMillis = now,
    )

    private fun choose(
        stock: List<PantryItem> = emptyList(),
        groups: List<GroupBuyActivity> = emptyList(),
        joined: GroupBuyActivity = pickup.activity,
        dismissed: Set<String> = emptySet(),
        point: String? = "南门",
    ) = jubaoProactiveAdvice(
        stock, groups, setOf("favorite"), mapOf("shop" to "小店", "favorite" to "面馆"),
        listOf(joined), { point }, now, ZoneOffset.UTC, day.toLong(), dismissed,
    )

    @Test fun stockThenFavoriteThenSamePoint() {
        val groups = listOf(offer, offer.copy(id = "c", merchantId = "favorite", providedPickupPointIds = emptyList()))
        assertThat(choose(listOf(milk), groups)?.id).isEqualTo("stock:milk")
        assertThat(choose(groups = groups)?.id).isEqualTo("group:c")
        assertThat(choose(groups = listOf(offer))?.message).contains("南门")
    }

    @Test fun emptyExpiredDepletedAndUnbookableAreSilent() {
        assertThat(choose()).isNull()
        assertThat(choose(
            listOf(milk.copy(expiresOnEpochDay = day - 1), milk.copy(quantity = 0),
                milk.copy(expiresOnEpochDay = null), milk.copy(expiresOnEpochDay = day + 30)),
            listOf(offer.copy(cutoffAtEpochMillis = now), offer.copy(isClosed = true),
                offer.copy(openAtEpochMillis = now + 1), offer.copy(disposition = GroupBuyDisposition.JOINED)),
        )).isNull()
    }

    @Test fun noGuessFromRawTextUnselectedDeletedOrDifferentPoints() {
        val groups = listOf(offer)
        assertThat(choose(groups = groups, joined = pickup.activity.copy(
            actualPickupPointId = null, pickupPointId = "south", pickupPointRaw = "南门",
        ))).isNull()
        assertThat(choose(groups = groups, point = null)).isNull()
        assertThat(choose(groups = groups, joined = pickup.activity.copy(actualPickupPointId = "north"))).isNull()
        assertThat(choose(groups = listOf(offer.copy(mealSlot = null)))).isNull()
        assertThat(choose(groups = listOf(offer.copy(pickupAtEpochMillis = now + 86_400_000)))).isNull()
    }

    @Test fun dismissalSurvivesReopeningDataStoreByStableId() = runBlocking {
        val file = File(temp.root, "advice.preferences_pb")
        suspend fun withStore(action: suspend (UserPreferencesRepository) -> Unit) {
            val job = SupervisorJob()
            try {
                val store = PreferenceDataStoreFactory.create(scope = CoroutineScope(job + Dispatchers.IO)) { file }
                action(UserPreferencesRepository(store))
            } finally {
                job.cancelAndJoin()
            }
        }
        withStore {
            it.dismissAdvice("stock:milk")
            it.dismissAdvice("group:b")
        }
        withStore {
            val closed = it.observeDismissedAdvice().first()
            assertThat(choose(listOf(milk.copy(itemName = "鲜奶")), listOf(offer), dismissed = closed)).isNull()
            assertThat(choose(listOf(milk.copy(id = "new")), dismissed = closed)?.id).isEqualTo("stock:new")
        }
    }

    private val dismissed = mutableStateOf(emptySet<String>())
    private fun show() {
        rule.setContent {
            CampusEatsTheme(darkTheme = false) {
                HomeScreen(
                    merchants = emptyList(),
                    slots = HomeScreenSlots(
                        dismissedAdvice = dismissed.value,
                        onDismissAdvice = { dismissed.value = dismissed.value + it },
                        urgentBanner = { Text("紧急取餐") },
                    ),
                    onOpenMerchants = {}, onCreateMerchant = {}, onOpenMerchantDetail = {},
                    onLaunchPreferred = {}, onEditMerchant = {}, onOpenBackup = {},
                    onOpenByokSettings = {}, onOpenNotifySettings = {},
                    todayEpochDay = day, nowEpochMillis = now, zoneId = ZoneOffset.UTC,
                    pendingPickupEntries = listOf(pickup),
                    pantryStock = listOf(milk, milk.copy(id = "next")),
                )
            }
        }
    }

    @Test fun repeatedVisitsDontStackOrRotateAfterClosing() {
        show()
        repeat(2) {
            rule.onNode(hasText("商家") and hasClickAction()).performClick()
            rule.onNode(hasText("今日") and hasClickAction()).performClick()
            rule.onAllNodesWithTag("jubao_advice").assertCountEquals(1)
        }
        rule.onNodeWithTag("jubao_dismiss").performClick()
        rule.runOnIdle { assertThat(dismissed.value).containsExactly("stock:milk") }
        rule.onNodeWithTag("jubao_advice").assertDoesNotExist()
    }

    @Test fun adviceIsBelowPickupAndUrgentBanner() {
        show()
        val top = rule.onNodeWithTag("jubao_advice").assertIsDisplayed().getUnclippedBoundsInRoot().top
        val receipt = rule.onNodeWithTag("home_pending_pickup").assertIsDisplayed()
        val banner = rule.onNodeWithText("紧急取餐").assertIsDisplayed()
        assertThat(receipt.getUnclippedBoundsInRoot().bottom.value).isAtMost(top.value)
        assertThat(banner.getUnclippedBoundsInRoot().bottom.value).isAtMost(top.value)
    }
}
