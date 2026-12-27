package com.campuseats.ui.groupbuy

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import com.campuseats.storage.BookingState
import com.campuseats.storage.CampusMealSlot
import com.campuseats.storage.GroupBuyActivity
import com.campuseats.storage.GroupBuyActivityMode
import com.campuseats.storage.GroupBuyDisposition
import com.campuseats.storage.Merchant
import com.campuseats.storage.MerchantProfile
import com.campuseats.storage.MerchantStance
import com.campuseats.storage.SupplyMode
import com.campuseats.ui.theme.CampusEatsTheme
import com.google.common.truth.Truth.assertWithMessage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.ZoneId

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w360dp-h748dp-xhdpi")
class GroupBuyHomeDensityUiTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val zone = ZoneId.of("Asia/Shanghai")
    private val now = LocalDate.of(2026, 12, 27).atTime(19, 29).atZone(zone).toInstant().toEpochMilli()
    private val today = LocalDate.of(2026, 12, 27).toEpochDay()

    private fun merchant(id: String, name: String) = MerchantProfile(
        merchant = Merchant(
            id = id,
            name = name,
            aliases = emptyList(),
            supplyMode = SupplyMode.CAMPUS_GROUP_MEAL,
            stance = MerchantStance.TO_EXPLORE,
            noteUrl = null,
            isArchived = false,
            deletedAtEpochMillis = null,
            createdAtEpochMillis = now - 86_400_000L,
            updatedAtEpochMillis = now - 86_400_000L,
        ),
        channels = emptyList(),
        groups = emptyList(),
    )

    private fun activity(id: String, merchantId: String, summary: String, minutesToCutoff: Long) = GroupBuyActivity(
        id = id,
        merchantId = merchantId,
        activityMode = GroupBuyActivityMode.CAMPUS_GROUP_MEAL,
        channelEntryId = null,
        openAtEpochMillis = null,
        cutoffAtEpochMillis = now + minutesToCutoff * 60_000L,
        cutoffIsEstimated = false,
        pickupAtEpochMillis = now + (minutesToCutoff + 30) * 60_000L,
        summary = summary,
        isClosed = false,
        disposition = GroupBuyDisposition.PENDING,
        bookingState = BookingState.ACCEPTING,
        manuallyEdited = false,
        mealDateEpochDay = today,
        mealSlot = CampusMealSlot.DINNER,
        createdAtEpochMillis = now - 3_600_000L,
        updatedAtEpochMillis = now - 3_600_000L,
    )

    @Test
    fun firstScreen360dp_showsThreeFullActivities_withoutAndWithChalkboard() {
        val merchants = listOf(
            merchant("m0", "星屿小厨"),
            merchant("m1", "晴日饭堂"),
            merchant("m2", "云杉食坊"),
            merchant("m3", "南风手作"),
        )
        val nonUrgent = listOf(
            activity("a0", "m0", "香煎豆腐饭 12 元", 120),
            activity("a1", "m1", "黑椒牛柳意面 18 元", 150),
            activity("a2", "m2", "番茄牛腩饭 19 元", 180),
            activity("a3", "m3", "卤肉饭 15 元", 210),
        )
        val withUrgent = listOf(
            activity("a0", "m0", "照烧鸡排饭 16 元", 13),
            activity("a1", "m1", "香煎豆腐饭 12 元", 90),
            activity("a2", "m2", "黑椒牛柳意面 18 元", 120),
            activity("a3", "m3", "番茄牛腩饭 19 元", 150),
        )

        val viewportHeight = 628.dp
        val viewportBottom = viewportHeight

        composeRule.setContent {
            CampusEatsTheme(darkTheme = false) {
                Box(modifier = Modifier.width(360.dp).height(viewportHeight)) {
                    Column {
                        GroupQuickCaptureBar(onCreateActivity = {}, leadCount = 0)
                        GroupBuysAndLeadsSection(
                            activities = nonUrgent,
                            leads = emptyList(),
                            merchants = merchants,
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
        val b2NoBoard = composeRule.onNodeWithTag("activity_card_2").getUnclippedBoundsInRoot()
        assertWithMessage("Without chalkboard, 3rd card bottom (${b2NoBoard.bottom}) should fit inside $viewportBottom")
            .that(b2NoBoard.bottom.value).isAtMost(viewportBottom.value)
    }

    @Test
    fun firstScreen360dp_showsThreeFullActivities_withUrgentChalkboard() {
        val merchants = listOf(
            merchant("m0", "星屿小厨"),
            merchant("m1", "晴日饭堂"),
            merchant("m2", "云杉食坊"),
            merchant("m3", "南风手作"),
        )
        val withUrgent = listOf(
            activity("a0", "m0", "照烧鸡排饭 16 元", 13),
            activity("a1", "m1", "香煎豆腐饭 12 元", 90),
            activity("a2", "m2", "黑椒牛柳意面 18 元", 120),
            activity("a3", "m3", "番茄牛腩饭 19 元", 150),
        )
        val viewportHeight = 628.dp

        composeRule.setContent {
            CampusEatsTheme(darkTheme = false) {
                Box(modifier = Modifier.width(360.dp).height(viewportHeight)) {
                    Column {
                        GroupQuickCaptureBar(onCreateActivity = {}, leadCount = 0)
                        GroupBuysAndLeadsSection(
                            activities = withUrgent,
                            leads = emptyList(),
                            merchants = merchants,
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
        val b2WithBoard = composeRule.onNodeWithTag("activity_card_2").getUnclippedBoundsInRoot()
        assertWithMessage("With chalkboard, 3rd card bottom (${b2WithBoard.bottom}) should fit inside $viewportHeight")
            .that(b2WithBoard.bottom.value).isAtMost(viewportHeight.value)
    }
}
