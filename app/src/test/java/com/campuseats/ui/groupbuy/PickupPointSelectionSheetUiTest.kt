package com.campuseats.ui.groupbuy

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import com.campuseats.storage.BookingState
import com.campuseats.storage.CampusMealSlot
import com.campuseats.storage.GroupBuyActivity
import com.campuseats.storage.GroupBuyActivityMode
import com.campuseats.storage.GroupBuyDisposition
import com.campuseats.storage.Merchant
import com.campuseats.storage.MerchantProfile
import com.campuseats.storage.MerchantStance
import com.campuseats.storage.PickupPoint
import com.campuseats.storage.SupplyMode
import com.campuseats.testutil.setScrollableThemedContent
import com.campuseats.testutil.setThemedContent
import com.campuseats.testutil.waitForTag
import com.campuseats.ui.theme.CampusEatsTheme
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Instant
import java.time.ZoneId

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PickupPointSelectionSheetUiTest {

    @get:Rule
    val rule = createComposeRule()

    private val now = 1_760_000_000_000L
    private val zone = ZoneId.of("Asia/Shanghai")
    private val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()

    private val p1 = PickupPoint("pp-1", "三饭南门", emptyList(), 0, now, now)
    private val p2 = PickupPoint("pp-2", "学校北门", emptyList(), 1, now, now)
    private val pOther = PickupPoint("pp-out", "校外驿站", emptyList(), 2, now, now)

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
            createdAtEpochMillis = now,
            updatedAtEpochMillis = now,
        ),
        channels = emptyList(),
        groups = emptyList(),
    )

    private fun activity(
        id: String = "a1",
        merchantId: String = "m1",
        pointIds: List<String> = listOf("pp-1", "pp-2"),
        disposition: GroupBuyDisposition = GroupBuyDisposition.PENDING,
        actualPointId: String? = null,
    ) = GroupBuyActivity(
        id = id,
        merchantId = merchantId,
        activityMode = GroupBuyActivityMode.CAMPUS_GROUP_MEAL,
        channelEntryId = null,
        openAtEpochMillis = now - 3_600_000L,
        cutoffAtEpochMillis = now + 3_600_000L,
        cutoffIsEstimated = false,
        pickupAtEpochMillis = now + 7_200_000L,
        summary = "今日午餐",
        isClosed = false,
        disposition = disposition,
        manuallyEdited = true,
        bookingState = BookingState.ACCEPTING,
        mealSlot = CampusMealSlot.LUNCH,
        mealDateEpochDay = today.toEpochDay(),
        providedPickupPointIds = pointIds,
        actualPickupPointId = actualPointId,
        createdAtEpochMillis = now,
        updatedAtEpochMillis = now,
    )

    @Test
    fun list_multiPoint_opensSharedSheet_filtersUnsupported_preselectsRemembered_andConfirms() {
        var confirmedPoint: String? = "unset"
        rule.setScrollableThemedContent {
            GroupBuysAndLeadsSection(
                activities = listOf(activity(pointIds = listOf("pp-1", "pp-2"))),
                leads = emptyList(),
                merchants = listOf(merchant("m1", "多点商家")),
                zoneId = zone,
                nowEpochMillis = now,
                onConvertLead = { _, _, _, _, _, _ -> },
                onDiscardLead = {},
                onOpenActivity = {},
                onCreateActivity = {},
                onSetDisposition = { _, _ -> },
                onDeleteActivity = {},
                onFollow = { _, _ -> },
                onSetReminder = { _, _, _ -> },
                onLaunchChannel = {},
                pickupPointsForMerchant = { listOf(p1, p2, pOther) },
                rememberedPickupPointIdForActivity = { "pp-2" },
                onJoinCampus = { _, _, pointId, _ -> confirmedPoint = pointId },
            )
        }

        rule.onNodeWithTag("record_order_a1").performScrollTo().performClick()
        rule.waitForTag("campus_join_sheet").assertIsDisplayed()
        rule.onNodeWithTag("campus_join_point_pp-1").assertIsDisplayed()
        rule.onNodeWithTag("campus_join_point_pp-2").assertIsSelected()
        rule.onNodeWithTag("campus_join_point_pp-out").assertDoesNotExist()

        rule.onNodeWithTag("campus_join_save").performClick()
        rule.waitForIdle()
        assertThat(confirmedPoint).isEqualTo("pp-2")
    }

    @Test
    fun detail_multiPoint_reusesSameSheet_andAllowsSwitchingPoint() {
        var confirmedPoint: String? = null
        rule.setThemedContent {
            GroupBuyActivityDetailScreen(
                activity = activity(pointIds = listOf("pp-1", "pp-2")),
                merchants = listOf(merchant("m1", "多点商家")),
                merchantName = "多点商家",
                channels = emptyList(),
                orders = emptyList(),
                pickupPoints = listOf(p1, p2, pOther),
                rememberedPickupPointId = "pp-1",
                importedOrderIds = emptySet(),
                zoneId = zone,
                nowEpochMillis = now,
                todayEpochDay = today.toEpochDay().toInt(),
                onBack = {},
                onEdit = {},
                onJoinCampus = { pointId, _ -> confirmedPoint = pointId },
            )
        }

        rule.onNodeWithTag("activity_detail_campus_join").assertIsDisplayed().performClick()
        rule.waitForTag("campus_join_sheet").assertIsDisplayed()
        rule.onNodeWithTag("campus_join_point_pp-1").assertIsSelected()
        rule.onNodeWithTag("campus_join_point_pp-out").assertDoesNotExist()

        rule.onNodeWithTag("campus_join_point_pp-2").performClick()
        rule.onNodeWithTag("campus_join_save").performClick()
        rule.waitForIdle()
        assertThat(confirmedPoint).isEqualTo("pp-2")
    }

    @Test
    fun sheet_staleRememberedPoint_doesNotPreselect_andShowsHint() {
        rule.setThemedContent {
            CampusJoinPickupSheet(
                activity = activity(pointIds = listOf("pp-1", "pp-2")),
                points = listOf(p1, p2),
                rememberedPointId = "pp-deleted",
                onDismiss = {},
                onConfirm = { _, _ -> },
            )
        }

        rule.waitForTag("campus_join_preselect_hint").assertIsDisplayed()
        rule.onNodeWithTag("campus_join_point_unknown").assertIsSelected()
    }

    @Test
    fun sheet_sameNamePoints_doesNotAutoPreselect_andRequiresManualChoice() {
        val eastNorth = PickupPoint("east-n", "北门", listOf("东校区"), 0, now, now)
        val westNorth = PickupPoint("west-n", "北门", listOf("西校区"), 1, now, now)
        var confirmed: String? = "unset"

        rule.setThemedContent {
            CampusJoinPickupSheet(
                activity = activity(pointIds = listOf("east-n", "west-n")),
                points = listOf(eastNorth, westNorth),
                rememberedPointId = "east-n",
                onDismiss = {},
                onConfirm = { id, _ -> confirmed = id },
            )
        }

        rule.waitForTag("campus_join_preselect_hint").assertIsDisplayed()
        rule.onNodeWithTag("campus_join_point_unknown").assertIsSelected()
        rule.onNodeWithTag("campus_join_point_west-n").performClick()
        rule.onNodeWithTag("campus_join_save").performClick()
        rule.waitForIdle()
        assertThat(confirmed).isEqualTo("west-n")
    }

    @Test
    fun sheet_emptySupportedPoints_showsEmptyHint_andSavesUnknownAsNull() {
        var confirmed: String? = "unset"
        var confirmCount = 0

        rule.setThemedContent {
            CampusJoinPickupSheet(
                activity = activity(pointIds = listOf("removed-id")),
                points = listOf(p1, p2),
                rememberedPointId = "pp-1",
                onDismiss = {},
                onConfirm = { id, _ ->
                    confirmCount++
                    confirmed = id
                },
            )
        }

        rule.waitForTag("campus_join_empty_hint").assertIsDisplayed()
        rule.onNodeWithTag("campus_join_point_unknown").assertIsSelected()
        rule.onNodeWithTag("campus_join_save").performClick()
        rule.waitForIdle()
        assertThat(confirmCount).isEqualTo(1)
        assertThat(confirmed).isNull()
    }

    @Test
    fun sheet_manualUnknown_andCancelWritesNothing() {
        var confirmCount = 0
        var confirmed: String? = "unset"
        var dismissed = false

        rule.setThemedContent {
            CampusJoinPickupSheet(
                activity = activity(pointIds = listOf("pp-1", "pp-2")),
                points = listOf(p1, p2),
                rememberedPointId = "pp-1",
                onDismiss = { dismissed = true },
                onConfirm = { id, _ ->
                    confirmCount++
                    confirmed = id
                },
            )
        }

        rule.waitForTag("campus_join_point_pp-1").assertIsSelected()
        rule.onNodeWithTag("campus_join_cancel").performClick()
        rule.waitForIdle()
        assertThat(dismissed).isTrue()
        assertThat(confirmCount).isEqualTo(0)

        // Switching to unknown saves null explicitly
        rule.onNodeWithTag("campus_join_point_unknown").performClick()
        rule.onNodeWithTag("campus_join_save").performClick()
        rule.waitForIdle()
        assertThat(confirmCount).isEqualTo(1)
        assertThat(confirmed).isNull()
    }

    @Test
    @Config(sdk = [35], qualifiers = "w320dp-h640dp-xhdpi")
    fun sheet_narrow320dp_largeFont140_darkMode_confirmButtonRemainsReachable() {
        val longPoint = PickupPoint(
            "pp-long",
            "东校区第三食堂南门西侧自助取餐柜旁临时摊位（午餐高峰排队处）",
            emptyList(),
            0,
            now,
            now,
        )
        var confirmed: String? = null

        rule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(baseDensity.density, fontScale = 1.4f),
            ) {
                CampusEatsTheme(darkTheme = true) {
                    CampusJoinPickupSheet(
                        activity = activity(pointIds = listOf("pp-long", "pp-2")),
                        points = listOf(longPoint, p2),
                        rememberedPointId = "pp-long",
                        onDismiss = {},
                        onConfirm = { id, _ -> confirmed = id },
                    )
                }
            }
        }

        rule.waitForTag("campus_join_sheet").assertIsDisplayed()
        rule.onNodeWithText("确认已跟团").assertIsDisplayed()
        rule.onNodeWithTag("campus_join_save").performClick()
        rule.waitForIdle()
        assertThat(confirmed).isEqualTo("pp-long")
    }
}
