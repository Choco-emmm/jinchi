package com.campuseats.ui.groupbuy

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import com.campuseats.storage.BookingState
import com.campuseats.storage.CampusMealSlot
import com.campuseats.storage.ChannelEntry
import com.campuseats.storage.ChannelPlatform
import com.campuseats.storage.GroupBuyActivity
import com.campuseats.storage.GroupBuyActivityMode
import com.campuseats.storage.GroupBuyDisposition
import com.campuseats.storage.MealSlot
import com.campuseats.storage.Merchant
import com.campuseats.storage.MerchantProfile
import com.campuseats.storage.MerchantStance
import com.campuseats.storage.SupplyMode
import com.campuseats.ui.home.HomeMeal
import com.campuseats.ui.home.MealTargetPickerContent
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
 * A07 开团列表与筛选的 Robolectric 原生绘制证据：浅色 / 深色 / 窄屏大字，以及共享餐次面板。
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h800dp-xhdpi")
class GroupBuyListVisualProofTest {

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

    private fun campusActivity(
        id: String,
        summary: String,
        slot: CampusMealSlot,
        pickupHour: Int,
    ) = GroupBuyActivity(
        id = id,
        merchantId = "m-campus",
        activityMode = GroupBuyActivityMode.CAMPUS_GROUP_MEAL,
        channelEntryId = "c-m-campus",
        openAtEpochMillis = now - 3_600_000L,
        cutoffAtEpochMillis = now + 3_600_000L,
        cutoffIsEstimated = false,
        pickupAtEpochMillis = today.atTime(pickupHour, 0).atZone(zone).toInstant().toEpochMilli(),
        summary = summary,
        isClosed = false,
        disposition = GroupBuyDisposition.PENDING,
        manuallyEdited = true,
        bookingState = BookingState.ACCEPTING,
        mealSlot = slot,
        mealDateEpochDay = today.toEpochDay(),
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
        disposition = GroupBuyDisposition.PENDING,
        manuallyEdited = true,
        bookingState = BookingState.ACCEPTING,
        createdAtEpochMillis = now,
        updatedAtEpochMillis = now,
    )

    private fun mount(dark: Boolean, fontScale: Float = 1f, widthDp: Int = 360) {
        composeRule.setContent {
            view = LocalView.current
            val density = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density.density, fontScale),
            ) {
                CampusEatsTheme(darkTheme = dark) {
                    Column(
                        Modifier
                            .width(widthDp.dp)
                            .background(MaterialTheme.colorScheme.background)
                            .verticalScroll(rememberScrollState()),
                    ) {
                        GroupBuysAndLeadsSection(
                            activities = listOf(
                                campusActivity("a-lunch", "今日午餐双拼 · 加送例汤", CampusMealSlot.LUNCH, 12),
                                campusActivity("a-dinner", "今晚贝果团 · 南门东侧取", CampusMealSlot.DINNER, 18),
                                onlineActivity(),
                            ),
                            leads = emptyList(),
                            merchants = listOf(
                                profile("m-campus", "一饭小厨", SupplyMode.CAMPUS_GROUP_MEAL),
                                profile("m-online", "线上面包房", SupplyMode.ONLINE_BAKERY),
                            ),
                            zoneId = zone,
                            nowEpochMillis = now,
                            onConvertLead = { _, _, _, _, _, _ -> },
                            onDiscardLead = {},
                            onOpenActivity = {},
                            onCreateActivity = {},
                            onSetDisposition = { _, _ -> },
                            onDeleteActivity = {},
                        )
                    }
                }
            }
        }
    }

    private fun capture(name: String) {
        composeRule.waitForIdle()
        composeRule.runOnIdle {
            val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            view.draw(Canvas(bitmap))
            val target = File("build/reports/groupbuy/$name.png")
            target.parentFile?.mkdirs()
            target.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
            bitmap.recycle()
        }
    }

    @Test
    fun lightList_visualProof() {
        mount(dark = false)
        composeRule.onNodeWithText("一饭小厨").assertIsDisplayed()
        capture("light-360")
    }

    @Test
    fun darkList_visualProof() {
        mount(dark = true)
        composeRule.onNodeWithText("一饭小厨").assertIsDisplayed()
        capture("dark-360")
    }

    @Test
    fun narrowLargeList_visualProof() {
        mount(dark = false, fontScale = 1.6f, widthDp = 320)
        composeRule.onNodeWithText("一饭小厨").assertIsDisplayed()
        capture("narrow-large-320")
    }

    @Test
    fun mealPicker_visualProof() {
        val todayEpochDay = LocalDate.of(2026, 12, 22).toEpochDay()
        var dark by mutableStateOf(false)
        composeRule.setContent {
            view = LocalView.current
            CampusEatsTheme(darkTheme = dark) {
                Surface {
                    MealTargetPickerContent(
                        title = "筛选校园团餐",
                        todayEpochDay = todayEpochDay,
                        selected = HomeMeal(todayEpochDay, MealSlot.LUNCH),
                        availableSlots = listOf(MealSlot.BREAKFAST, MealSlot.LUNCH, MealSlot.DINNER),
                        tagPrefix = "group_meal",
                        showAll = true,
                        onSelect = {},
                    )
                }
            }
        }
        capture("picker-light")
        composeRule.runOnIdle { dark = true }
        capture("picker-dark")
    }
}
