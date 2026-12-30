package com.campuseats.ui.groupbuy

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Density
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.campuseats.storage.BookingState
import com.campuseats.storage.ChannelEntry
import com.campuseats.storage.ChannelPlatform
import com.campuseats.storage.CourierType
import com.campuseats.storage.GroupBuyActivity
import com.campuseats.storage.GroupBuyActivityMode
import com.campuseats.storage.GroupBuyDisposition
import com.campuseats.storage.GroupBuyOrder
import com.campuseats.storage.GroupBuyOrderItem
import com.campuseats.storage.InflightOrderEntry
import com.campuseats.storage.Merchant
import com.campuseats.storage.MerchantProfile
import com.campuseats.storage.MerchantStance
import com.campuseats.storage.PantrySpaceSnapshot
import com.campuseats.storage.PantrySpaceStatus
import com.campuseats.storage.PantryStorageType
import com.campuseats.storage.PickupPoint
import com.campuseats.storage.SupplyMode
import com.campuseats.storage.ZoneSpaceSummary
import com.campuseats.ui.pantry.SpaceInflightOverviewBar
import com.campuseats.ui.theme.CampusEatsTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * A10 在途与整单入库的 Robolectric 原生绘制证据：浅色 / 深色 / 360 / 320dp，
 * 覆盖订单详情（商家抬头、在途 / 待入库状态、按行数量与动作）与囤货页在途概览分组。
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h800dp-xhdpi")
class A10InflightReceiptVisualProofTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var view: View

    private val zone: ZoneId = ZoneId.of("Asia/Shanghai")
    private val now = 1_760_000_000_000L
    private val today: LocalDate = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()

    private fun profile(id: String, name: String, supplyMode: SupplyMode): MerchantProfile {
        val merchant = Merchant(
            id = id,
            name = name,
            aliases = emptyList(),
            supplyMode = supplyMode,
            stance = MerchantStance.TO_EXPLORE,
            noteUrl = null,
            isArchived = false,
            deletedAtEpochMillis = null,
            createdAtEpochMillis = now,
            updatedAtEpochMillis = now,
        )
        val channel = ChannelEntry(
            id = "c-$id",
            merchantId = id,
            platform = ChannelPlatform.WECHAT_GROUP,
            label = "群接龙",
            rawTarget = "campus-eats://group/$id",
            isPreferred = true,
            createdAtEpochMillis = now,
        )
        return MerchantProfile(merchant = merchant, channels = listOf(channel), groups = emptyList())
    }

    private val campusPoint = PickupPoint("pp-1", "三饭", emptyList(), 0, now, now)

    private fun onlineActivity() = GroupBuyActivity(
        id = "a-online",
        merchantId = "m-online",
        activityMode = GroupBuyActivityMode.ONLINE_GROUP_BUY,
        channelEntryId = "c-m-online",
        openAtEpochMillis = now - 3_600_000L,
        cutoffAtEpochMillis = now + 3_600_000L,
        cutoffIsEstimated = false,
        pickupAtEpochMillis = null,
        summary = "全麦面包团 · 发货时间待定",
        isClosed = false,
        disposition = GroupBuyDisposition.JOINED,
        manuallyEdited = true,
        bookingState = BookingState.ACCEPTING,
        createdAtEpochMillis = now,
        updatedAtEpochMillis = now,
    )

    private fun transitOrder() = GroupBuyOrder(
        id = "o-transit",
        activityId = "a-online",
        items = listOf(GroupBuyOrderItem("全麦贝果", 2, 1200)),
        totalPaidCents = null,
        totalManuallyOverridden = false,
        shipDateEpochDay = today.plusDays(2).toEpochDay(),
        courier = CourierType.SF_EXPRESS_COLD,
        origin = "杭州",
        createdAtEpochMillis = now,
        updatedAtEpochMillis = now,
    )

    private fun receivedOrder() = GroupBuyOrder(
        id = "o-received",
        activityId = "a-online",
        items = listOf(GroupBuyOrderItem("全麦吐司", 1, 900)),
        totalPaidCents = null,
        totalManuallyOverridden = false,
        shipDateEpochDay = today.minusDays(1).toEpochDay(),
        courier = CourierType.SF_EXPRESS_COLD,
        origin = "杭州",
        received = true,
        createdAtEpochMillis = now,
        updatedAtEpochMillis = now,
    )

    private fun mountDetail(merchants: List<MerchantProfile>, merchantName: String, dark: Boolean) {
        composeRule.setContent {
            view = LocalView.current
            val density = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density.density, 1f),
            ) {
                CampusEatsTheme(darkTheme = dark) {
                    GroupBuyActivityDetailScreen(
                        activity = onlineActivity(),
                        merchants = merchants,
                        merchantName = merchantName,
                        channels = merchants.firstOrNull()?.channels.orEmpty(),
                        orders = listOf(transitOrder(), receivedOrder()),
                        pickupPoints = listOf(campusPoint),
                        rememberedPickupPointId = null,
                        importedOrderIds = emptySet(),
                        zoneId = zone,
                        nowEpochMillis = now,
                        todayEpochDay = today.toEpochDay().toInt(),
                        onBack = {},
                        onEdit = {},
                    )
                }
            }
        }
        composeRule.onNodeWithTag("detail_order_card_0").performScrollTo()
    }

    private fun emptyZones() = PantryStorageType.physicalZones.map { storageType ->
        ZoneSpaceSummary(
            storageType = storageType,
            currentItemCount = 0,
            manualStatus = PantrySpaceStatus.UNSET,
            softItemCap = null,
            capacityNote = null,
            effectiveStatus = PantrySpaceStatus.UNSET,
            remainingAgainstCap = null,
        )
    }

    private fun snapshotWithGroups(): PantrySpaceSnapshot = PantrySpaceSnapshot(
        zones = emptyZones(),
        inflightOrders = listOf(
            InflightOrderEntry(
                orderId = "o-in",
                activityId = "a-1",
                merchantId = "m-1",
                merchantName = "在途面包房",
                itemNames = listOf("全麦贝果", "碱水面包"),
                totalItemCount = 2,
                shipLabel = "预计收货 12/15–12/16 · 顺丰特快/冷链",
                awaitingImport = false,
            ),
        ),
        receivedOrders = listOf(
            InflightOrderEntry(
                orderId = "o-received",
                activityId = "a-2",
                merchantId = "m-2",
                merchantName = "待入库吐司社",
                itemNames = listOf("全麦吐司"),
                totalItemCount = 1,
                shipLabel = null,
                awaitingImport = true,
                state = com.campuseats.storage.OrderFulfillmentState.AWAITING_IMPORT,
            ),
        ),
    )

    private fun mountBar(dark: Boolean) {
        composeRule.setContent {
            view = LocalView.current
            CampusEatsTheme(darkTheme = dark) {
                SpaceInflightOverviewBar(
                    snapshot = snapshotWithGroups(),
                    onOpenActivity = {},
                    onSetStatus = { _, _ -> },
                    onSetCap = { _, _ -> },
                    onSetNote = { _, _ -> },
                )
            }
        }
    }

    private fun capture(name: String) {
        composeRule.waitForIdle()
        composeRule.runOnIdle {
            val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            view.draw(Canvas(bitmap))
            val target = File("D:\\coding\\campus-eats-worktrees\\s475-proof\\487", "$name.png")
            target.parentFile?.mkdirs()
            check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, target.outputStream()))
            bitmap.recycle()
        }
    }

    @Test
    fun detailLight360_visualProof() {
        val merchants = listOf(profile("m-online", "线上面包房", SupplyMode.ONLINE_BAKERY))
        mountDetail(merchants, "线上面包房", dark = false)
        composeRule.onNodeWithTag("detail_order_card_0").assertExists()
        // 发货日在两天后，按待发货展示。
        composeRule.onNodeWithText("待发货").assertExists()
        composeRule.onNodeWithText("已收货 · 待入库").assertExists()
        capture("detail-light-360")
    }

    @Test
    fun detailDark360_visualProof() {
        val merchants = listOf(profile("m-online", "线上面包房", SupplyMode.ONLINE_BAKERY))
        mountDetail(merchants, "线上面包房", dark = true)
        composeRule.onNodeWithTag("detail_order_card_0").assertExists()
        capture("detail-dark-360")
    }

    @Test
    @Config(qualifiers = "w320dp-h640dp-xhdpi")
    fun detailNarrow320_visualProof() {
        val merchants = listOf(profile("m-online", "线上面包房", SupplyMode.ONLINE_BAKERY))
        mountDetail(merchants, "线上面包房", dark = false)
        composeRule.onNodeWithTag("detail_order_card_0").assertExists()
        capture("detail-narrow-320")
    }

    @Test
    fun inflightLight360_visualProof() {
        mountBar(dark = false)
        composeRule.onNodeWithTag("space_overview_toggle").performClick()
        composeRule.onNodeWithText("运输中（1）").assertExists()
        composeRule.onNodeWithText("待入库（1）").assertExists()
        capture("inflight-light-360")
    }

    @Test
    fun inflightDark360_visualProof() {
        mountBar(dark = true)
        composeRule.onNodeWithTag("space_overview_toggle").performClick()
        composeRule.onNodeWithText("待入库（1）").assertExists()
        capture("inflight-dark-360")
    }

    @Test
    @Config(qualifiers = "w320dp-h640dp-xhdpi")
    fun inflightNarrow320_visualProof() {
        mountBar(dark = false)
        composeRule.onNodeWithTag("space_overview_toggle").performClick()
        composeRule.onNodeWithText("运输中（1）").assertExists()
        capture("inflight-narrow-320")
    }
}
