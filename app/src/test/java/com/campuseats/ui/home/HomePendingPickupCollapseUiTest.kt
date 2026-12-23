package com.campuseats.ui.home

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.campuseats.storage.BookingState
import com.campuseats.storage.CampusMealSlot
import com.campuseats.storage.GroupBuyActivity
import com.campuseats.storage.GroupBuyActivityMode
import com.campuseats.storage.GroupBuyDisposition
import com.campuseats.storage.PendingPickupEntry
import com.campuseats.testutil.setScrollableThemedContent
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.ZoneId

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class HomePendingPickupCollapseUiTest {

    @get:Rule
    val rule = createComposeRule()

    private val now = 1_760_000_000_000L
    private val todayEpochDay = now / 86_400_000L
    private val zone = ZoneId.of("Asia/Shanghai")

    private fun activity(id: String, merchantName: String, pickupAt: Long?) = GroupBuyActivity(
        id = id,
        merchantId = "m-$id",
        activityMode = GroupBuyActivityMode.CAMPUS_GROUP_MEAL,
        channelEntryId = null,
        openAtEpochMillis = null,
        cutoffAtEpochMillis = now + 3_600_000L,
        cutoffIsEstimated = false,
        pickupAtEpochMillis = pickupAt,
        summary = "",
        isClosed = false,
        disposition = GroupBuyDisposition.JOINED,
        manuallyEdited = false,
        mealDateEpochDay = todayEpochDay,
        mealSlot = CampusMealSlot.LUNCH,
        bookingState = BookingState.ACCEPTING,
        createdAtEpochMillis = now,
        updatedAtEpochMillis = now,
    )

    private fun entry(id: String, merchantName: String, pickupAt: Long?) =
        PendingPickupEntry.CampusActivityEntry(
            activity = activity(id, merchantName, pickupAt),
            merchantName = merchantName,
        )

    @Test
    fun multipleEntries_collapseToUrgentOneWithCount_tapExpandsAndCollapsesRemaining() {
        // 紧急度排序由仓储层保证；区块直接按传入顺序折叠最前一条。
        val entries = listOf(
            entry("a-early", "一号食堂", now - 60_000L),
            entry("a-late", "二号食堂", now + 3_600_000L),
        )

        rule.setScrollableThemedContent {
            HomePendingPickupSection(
                entries = entries,
                todayEpochDay = todayEpochDay,
                zoneId = zone,
                pickupPointName = { null },
                onOpenActivity = {},
                onCompleteCampusActivity = {},
            )
        }

        // 折叠态：最急一条可见，其余隐藏，展开计数提示在场。
        rule.onNodeWithTag("home_pending_pickup_a-early").assertIsDisplayed()
        rule.onNodeWithTag("home_pending_pickup_a-late").assertDoesNotExist()
        rule.onNodeWithText("还有 1 项待取餐 · 展开").assertIsDisplayed()

        rule.onNodeWithTag("home_pending_pickup_expand").performClick()
        rule.onNodeWithTag("home_pending_pickup_a-early").assertIsDisplayed()
        rule.onNodeWithTag("home_pending_pickup_a-late").assertIsDisplayed()
        rule.onNodeWithText("收起").assertIsDisplayed()

        rule.onNodeWithTag("home_pending_pickup_expand").performClick()
        rule.onNodeWithTag("home_pending_pickup_a-late").assertDoesNotExist()
    }

    @Test
    fun singleEntry_showsRowWithoutExpandToggle() {
        rule.setScrollableThemedContent {
            HomePendingPickupSection(
                entries = listOf(entry("a-only", "一号食堂", now)),
                todayEpochDay = todayEpochDay,
                zoneId = zone,
                pickupPointName = { null },
                onOpenActivity = {},
                onCompleteCampusActivity = {},
            )
        }

        rule.onNodeWithTag("home_pending_pickup_a-only").assertIsDisplayed()
        rule.onNodeWithTag("home_pending_pickup_expand").assertDoesNotExist()
    }

    @Test
    fun emptyList_hidesEntireSection() {
        rule.setScrollableThemedContent {
            HomePendingPickupSection(
                entries = emptyList(),
                todayEpochDay = todayEpochDay,
                zoneId = zone,
                pickupPointName = { null },
                onOpenActivity = {},
                onCompleteCampusActivity = {},
            )
        }

        rule.onNodeWithTag("home_pending_pickup").assertDoesNotExist()
    }
}
