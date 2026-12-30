package com.campuseats.ui.groupbuy

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import com.campuseats.delivery.DeliveryEvidenceKind
import com.campuseats.delivery.DeliveryStage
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
 B31 详情配送时间线：逐事件证据（本次消息）、历史归纳（通常规律 · 仅供参考）、实选取餐点三层可区分；
 样本不足不出路线 / 间隔，当前消息证据优先于历史规律。直接挂载展示层，断言公开可见节点。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class DeliveryTimelinePatternUiTest {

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
        summary = "今日午餐双拼",
        isClosed = false,
        disposition = GroupBuyDisposition.JOINED,
        manuallyEdited = true,
        bookingState = com.campuseats.storage.BookingState.ACCEPTING,
        mealSlot = com.campuseats.storage.CampusMealSlot.LUNCH,
        mealDateEpochDay = today.toEpochDay(),
        providedPickupPointIds = listOf("pp-1", "pp-2"),
        actualPickupPointId = "pp-1",
        createdAtEpochMillis = now,
        updatedAtEpochMillis = now,
    )

    private fun ev(
        id: String,
        stage: DeliveryStage,
        pointId: String?,
        detail: String,
        epoch: Long,
    ) = com.campuseats.storage.DeliveryEvent(
        id = id,
        activityId = "a-campus",
        stage = stage,
        pointId = pointId,
        matchedAlias = pointId,
        senderName = "阿强",
        evidenceKind = DeliveryEvidenceKind.TEXT,
        detail = detail,
        sourceKey = "src-1",
        recordedAtEpochMillis = epoch,
    )

    private fun mount(events: List<com.campuseats.storage.DeliveryEvent>) {
        composeRule.setThemedContent {
            GroupBuyActivityDetailScreen(
                activity = activity(),
                merchants = listOf(profile()),
                merchantName = "一饭小厨",
                channels = profile().channels,
                orders = emptyList(),
                pickupPoints = listOf(
                    PickupPoint("pp-1", "三饭", emptyList(), 0, now, now),
                    PickupPoint("pp-2", "南门", emptyList(), 0, now, now),
                ),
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
                changes = emptyList(),
                deliveryEvents = events,
            )
        }
    }

    @Test
    fun sufficientSampleSeparatesEvidencePatternAndChosenPoint() {
        mount(
            listOf(
                ev("e-1", DeliveryStage.ARRIVED, "pp-1", "三饭已到", now - 1_200_000L),
                ev("e-2", DeliveryStage.NEAR, "pp-2", "南门快到了", now - 600_000L),
                ev("e-3", DeliveryStage.ARRIVED, "pp-1", "三饭已到", now),
            ),
        )

        composeRule.onNodeWithTag("activity_detail_delivery").performScrollTo().assertIsDisplayed()
        // 第一层：本次消息（逐事件证据）。
        composeRule.onNodeWithTag("activity_detail_delivery_evidence_label").assertIsDisplayed()
        composeRule.onNodeWithTag("activity_detail_delivery_0").assertIsDisplayed()
        composeRule.onNodeWithTag("activity_detail_delivery_1").assertIsDisplayed()
        composeRule.onNodeWithTag("activity_detail_delivery_2").assertIsDisplayed()

        // 第二层：通常规律（仅供参考），与本次消息分层展示。
        composeRule.onNodeWithTag("activity_detail_delivery_pattern").assertIsDisplayed()
        composeRule.onNodeWithText("通常规律 · 仅供参考").assertIsDisplayed()
        composeRule.onNodeWithText("常见路线：三饭 → 南门").assertIsDisplayed()
        composeRule.onNodeWithText("历史间隔约 10 分钟").performScrollTo().assertIsDisplayed()

        // 第三层：实选取餐点（独立于配送时间线）。
        composeRule.onNodeWithTag("activity_detail_actual_point").performScrollTo().assertIsDisplayed()
            .assertTextEquals("三饭")
    }

    @Test
    fun insufficientSampleOmitsFabricatedRouteAndInterval() {
        mount(
            listOf(
                ev("e-1", DeliveryStage.ARRIVED, "pp-1", "三饭已到", now - 600_000L),
                ev("e-2", DeliveryStage.NEAR, "pp-2", "南门快到了", now),
            ),
        )

        composeRule.onNodeWithTag("activity_detail_delivery").performScrollTo().assertIsDisplayed()
        // 样本不足：不出常见路线与历史间隔，也不编造定位 / 倒计时。
        composeRule.onNodeWithTag("activity_detail_delivery_pattern").assertDoesNotExist()
        composeRule.onNodeWithText("常见路线：三饭 → 南门").assertDoesNotExist()
        composeRule.onNodeWithText("历史间隔约 10 分钟").assertDoesNotExist()
        composeRule.onNodeWithTag("activity_detail_delivery_pattern_note").assertIsDisplayed()
    }

    @Test
    fun currentRerouteEvidenceShowsOverHistoricalPattern() {
        mount(
            listOf(
                ev("e-1", DeliveryStage.ARRIVED, "pp-1", "三饭已到", now - 1_200_000L),
                ev("e-2", DeliveryStage.ARRIVED, "pp-1", "三饭已到", now - 600_000L),
                ev("e-3", DeliveryStage.ARRIVED, "pp-2", "改到南门了", now),
            ),
        )

        composeRule.onNodeWithTag("activity_detail_delivery").performScrollTo().assertIsDisplayed()
        // 最新一条是改道 / 改点消息：本次消息证据仍以当前点位为准，不被历史常见点覆盖。
        val latestRow = composeRule.onNodeWithTag("activity_detail_delivery_2")
        latestRow.performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("改到南门了", substring = true)
            .performScrollTo()
            .assertIsDisplayed()
        // 历史规律仅作参考，不显示为本次到餐结论。
        composeRule.onNodeWithTag("activity_detail_delivery_pattern").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("通常规律 · 仅供参考").assertIsDisplayed()
    }
}
