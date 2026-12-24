package com.campuseats.ui.groupbuy

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import com.campuseats.storage.ActivityChangeEvent
import com.campuseats.storage.ActivityChangeKind
import com.campuseats.storage.BookingState
import com.campuseats.storage.ChangeEvidenceSource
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
import com.campuseats.testutil.setThemedContent
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * B29 详情页「本场变动」区块：有变动记录时展示时间线、类型、点位与最近更新时间；
 * 无记录时不渲染空区块。直接挂载展示层，验证公开可见节点。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class GroupBuyActivityChangeTimelineUiTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val zone: ZoneId = ZoneId.of("Asia/Shanghai")
    private val now = 1_760_000_000_000L
    private val today: LocalDate = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()

    private fun profile(): MerchantProfile {
        val merchant = Merchant(
            id = "m1",
            name = "一饭小厨",
            aliases = emptyList(),
            supplyMode = SupplyMode.CAMPUS_GROUP_MEAL,
            stance = MerchantStance.TO_EXPLORE,
            noteUrl = null,
            isArchived = false,
            deletedAtEpochMillis = null,
            createdAtEpochMillis = now,
            updatedAtEpochMillis = now,
        )
        val channel = ChannelEntry(
            id = "c-m1",
            merchantId = "m1",
            platform = ChannelPlatform.WECHAT_GROUP,
            label = "群接龙",
            rawTarget = "campus-eats://group/m1",
            isPreferred = true,
            createdAtEpochMillis = now,
        )
        return MerchantProfile(merchant = merchant, channels = listOf(channel), groups = emptyList())
    }

    private fun activity() = GroupBuyActivity(
        id = "a-campus",
        merchantId = "m1",
        activityMode = GroupBuyActivityMode.CAMPUS_GROUP_MEAL,
        channelEntryId = "c-m1",
        openAtEpochMillis = now - 3_600_000L,
        cutoffAtEpochMillis = now + 3_600_000L,
        cutoffIsEstimated = false,
        pickupAtEpochMillis = null,
        summary = "今日午餐双拼 · 加送例汤",
        isClosed = false,
        disposition = GroupBuyDisposition.JOINED,
        manuallyEdited = true,
        bookingState = BookingState.ACCEPTING,
        mealSlot = com.campuseats.storage.CampusMealSlot.LUNCH,
        mealDateEpochDay = today.toEpochDay(),
        providedPickupPointIds = listOf("pp-1"),
        actualPickupPointId = "pp-1",
        createdAtEpochMillis = now,
        updatedAtEpochMillis = now,
    )

    private fun mount(changes: List<ActivityChangeEvent>) {
        composeRule.setThemedContent {
            GroupBuyActivityDetailScreen(
                activity = activity(),
                merchants = listOf(profile()),
                merchantName = "一饭小厨",
                channels = profile().channels,
                orders = emptyList(),
                pickupPoints = listOf(PickupPoint("pp-1", "三饭", emptyList(), 0, now, now)),
                rememberedPickupPointId = null,
                importedOrderIds = emptySet(),
                zoneId = zone,
                nowEpochMillis = now,
                todayEpochDay = today.toEpochDay().toInt(),
                onBack = {},
                onEdit = {},
                onJoinCampus = { _, _ -> },
                onCompleteCampus = {},
                onSaveOrder = {},
                onDeleteOrder = {},
                changes = changes,
            )
        }
    }

    @Test
    fun rendersTimelineWithChangeKindAndLastUpdated() {
        mount(
            listOf(
                ActivityChangeEvent(
                    id = "e-1",
                    activityId = "a-campus",
                    kind = ActivityChangeKind.JOINED,
                    recordedAtEpochMillis = now - 60_000L,
                    evidenceSource = ChangeEvidenceSource.MANUAL,
                ),
                ActivityChangeEvent(
                    id = "e-2",
                    activityId = "a-campus",
                    kind = ActivityChangeKind.PICKUP_POINT_CHANGED,
                    recordedAtEpochMillis = now,
                    evidenceSource = ChangeEvidenceSource.MANUAL,
                    pointId = "pp-1",
                ),
            ),
        )

        composeRule.onNodeWithTag("activity_detail_changes").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("本场变动").assertIsDisplayed()
        composeRule.onNodeWithTag("activity_detail_last_updated").assertIsDisplayed()
        composeRule.onNodeWithTag("activity_detail_change_0").assertIsDisplayed()
        composeRule.onNodeWithTag("activity_detail_change_1").assertIsDisplayed()
    }

    @Test
    fun omitsEmptyTimelineSectionWhenNoChanges() {
        mount(emptyList())
        composeRule.onNodeWithTag("activity_detail_changes").assertDoesNotExist()
    }
}
