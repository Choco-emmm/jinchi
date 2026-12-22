package com.campuseats.ui.groupbuy

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Density
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import com.campuseats.storage.BookingState
import com.campuseats.storage.CampusMealSlot
import com.campuseats.storage.ChannelEntry
import com.campuseats.storage.ChannelPlatform
import com.campuseats.storage.CourierType
import com.campuseats.storage.GroupBuyActivity
import com.campuseats.storage.GroupBuyActivityMode
import com.campuseats.storage.GroupBuyDisposition
import com.campuseats.storage.GroupBuyOrder
import com.campuseats.storage.GroupBuyOrderItem
import com.campuseats.storage.Merchant
import com.campuseats.storage.MerchantProfile
import com.campuseats.storage.MerchantStance
import com.campuseats.storage.PickupPoint
import com.campuseats.storage.SupplyMode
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
 * A08 开团详情与跟团操作的 Robolectric 原生绘制证据：浅色 / 深色 / 窄屏大字，覆盖校园团餐与线上团购。
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h800dp-xhdpi")
class GroupBuyDetailVisualProofTest {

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

    private fun campusActivity() = GroupBuyActivity(
        id = "a-campus",
        merchantId = "m-campus",
        activityMode = GroupBuyActivityMode.CAMPUS_GROUP_MEAL,
        channelEntryId = "c-m-campus",
        openAtEpochMillis = now - 3_600_000L,
        cutoffAtEpochMillis = now + 3_600_000L,
        cutoffIsEstimated = false,
        pickupAtEpochMillis = today.atTime(12, 0).atZone(zone).toInstant().toEpochMilli(),
        summary = "今日午餐双拼 · 加送例汤",
        isClosed = false,
        disposition = GroupBuyDisposition.JOINED,
        manuallyEdited = true,
        bookingState = BookingState.ACCEPTING,
        mealSlot = CampusMealSlot.LUNCH,
        mealDateEpochDay = today.toEpochDay(),
        providedPickupPointIds = listOf(campusPoint.id),
        actualPickupPointId = campusPoint.id,
        pickupNote = "少辣",
        tags = listOf("家常", "午餐"),
        createdAtEpochMillis = now,
        updatedAtEpochMillis = now,
    )

    private fun onlineOrder() = GroupBuyOrder(
        id = "o-1",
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

    private fun mount(
        activity: GroupBuyActivity,
        orders: List<GroupBuyOrder>,
        merchants: List<MerchantProfile>,
        merchantName: String,
        dark: Boolean,
        fontScale: Float = 1f,
    ) {
        composeRule.setContent {
            view = LocalView.current
            val density = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density.density, fontScale),
            ) {
                CampusEatsTheme(darkTheme = dark) {
                    GroupBuyActivityDetailScreen(
                        activity = activity,
                        merchants = merchants,
                        merchantName = merchantName,
                        channels = merchants.firstOrNull()?.channels.orEmpty(),
                        orders = orders,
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
    }

    private fun capture(name: String) {
        composeRule.waitForIdle()
        composeRule.runOnIdle {
            val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            view.draw(Canvas(bitmap))
            val target = File("D:\\coding\\campus-eats-worktrees\\s475-proof\\485", "$name.png")
            target.parentFile?.mkdirs()
            check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, target.outputStream()))
            bitmap.recycle()
        }
    }

    @Test
    fun lightCampusDetail_visualProof() {
        mount(
            activity = campusActivity(),
            orders = emptyList(),
            merchants = listOf(profile("m-campus", "一饭小厨", SupplyMode.CAMPUS_GROUP_MEAL)),
            merchantName = "一饭小厨",
            dark = false,
        )
        composeRule.onNodeWithText("一饭小厨").assertIsDisplayed()
        capture("detail-light-360")
    }

    @Test
    fun darkCampusDetail_visualProof() {
        mount(
            activity = campusActivity(),
            orders = emptyList(),
            merchants = listOf(profile("m-campus", "一饭小厨", SupplyMode.CAMPUS_GROUP_MEAL)),
            merchantName = "一饭小厨",
            dark = true,
        )
        composeRule.onNodeWithText("一饭小厨").assertIsDisplayed()
        capture("detail-dark-360")
    }

    @Test
    @Config(qualifiers = "w320dp-h640dp-xhdpi", fontScale = 1.6f)
    fun narrowLargeCampusDetail_visualProof() {
        mount(
            activity = campusActivity(),
            orders = emptyList(),
            merchants = listOf(profile("m-campus", "一饭小厨", SupplyMode.CAMPUS_GROUP_MEAL)),
            merchantName = "一饭小厨",
            dark = false,
            fontScale = 1.6f,
        )
        composeRule.onNodeWithText("一饭小厨").assertIsDisplayed()
        capture("detail-narrow-large-320")
    }

    @Test
    fun onlineDetail_visualProof() {
        mount(
            activity = onlineActivity(),
            orders = listOf(onlineOrder()),
            merchants = listOf(profile("m-online", "线上面包房", SupplyMode.ONLINE_BAKERY)),
            merchantName = "线上面包房",
            dark = false,
        )
        composeRule.onNode(
            hasText("线上面包房") and hasAnyAncestor(hasTestTag("activity_detail_header")),
        ).assertIsDisplayed()
        capture("detail-online-light-360")
    }
}
