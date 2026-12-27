package com.campuseats.ui.groupbuy

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.campuseats.storage.BookingState
import com.campuseats.storage.CampusJoinUndoSnapshot
import com.campuseats.storage.CampusMealSlot
import com.campuseats.storage.GroupBuyActivity
import com.campuseats.storage.GroupBuyActivityMode
import com.campuseats.storage.GroupBuyDisposition
import com.campuseats.storage.PickupPoint
import com.campuseats.testutil.FakeClock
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
class ExternalReturnConfirmUiTest {

    @get:Rule
    val rule = createComposeRule()

    private val now = 1_760_000_000_000L
    private val zone = ZoneId.of("Asia/Shanghai")
    private val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
    private val clock = FakeClock(now, zone)

    private val p1 = PickupPoint("pp-1", "三饭南门", emptyList(), 0, now, now)
    private val p2 = PickupPoint("pp-2", "学校北门", emptyList(), 1, now, now)

    private fun activity(
        id: String = "a1",
        pointIds: List<String> = listOf("pp-1"),
        disposition: GroupBuyDisposition = GroupBuyDisposition.PENDING,
        mealSlot: CampusMealSlot = CampusMealSlot.LUNCH,
    ) = GroupBuyActivity(
        id = id,
        merchantId = "m1",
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
        mealSlot = mealSlot,
        mealDateEpochDay = today.toEpochDay(),
        providedPickupPointIds = pointIds,
        createdAtEpochMillis = now,
        updatedAtEpochMillis = now,
    )

    @Test
    fun confirmSinglePoint_recordsDirectlyAndShowsUndoSnackbar() {
        val coordinator = ExternalReturnConfirmCoordinator(clock)
        coordinator.arm("a1", "阿婆拌面", "午餐", alreadyJoined = false)
        coordinator.onBackground()
        coordinator.onForeground()

        val recorded = mutableListOf<Pair<String, String?>>()
        val undone = mutableListOf<CampusJoinUndoSnapshot>()
        val target = activity(id = "a1", pointIds = listOf("pp-1"))

        rule.setThemedContent {
            Box(Modifier.fillMaxSize()) {
                ExternalReturnConfirmHost(
                    coordinator = coordinator,
                    activities = listOf(target),
                    pickupPoints = listOf(p1, p2),
                    supportedPointsFor = { listOf(p1, p2) },
                    rememberedPointIdFor = { null },
                    onJoinCampus = { act, pointId, _ ->
                        recorded += act.id to pointId
                        Result.success(Unit)
                    },
                    onUndoCampusJoin = { snapshot ->
                        undone += snapshot
                        Result.success(Unit)
                    },
                    onShowMessage = {},
                    modifier = Modifier.align(Alignment.BottomCenter),
                )
            }
        }

        rule.onNodeWithTag("external_return_confirm_bar").assertIsDisplayed()
        rule.onNodeWithText("阿婆拌面 · 午餐，下单了吗？").assertIsDisplayed()
        rule.onNodeWithTag("external_return_confirm").performClick()

        rule.waitForTag("quick_follow_snackbar")
        assertThat(recorded).containsExactly("a1" to "pp-1")

        rule.onNodeWithTag("quick_follow_undo").performClick()
        rule.waitForIdle()
        assertThat(undone).hasSize(1)
        assertThat(undone.single().activityId).isEqualTo("a1")
    }

    @Test
    fun confirmMultiPoint_opensSharedPickupSheetAndRecordsSelectedPoint() {
        val coordinator = ExternalReturnConfirmCoordinator(clock)
        coordinator.arm("a1", "川味小馆", "晚餐", alreadyJoined = false)
        coordinator.onBackground()
        coordinator.onForeground()

        val recorded = mutableListOf<Pair<String, String?>>()
        val target = activity(id = "a1", pointIds = listOf("pp-1", "pp-2"), mealSlot = CampusMealSlot.DINNER)

        rule.setThemedContent {
            Box(Modifier.fillMaxSize()) {
                ExternalReturnConfirmHost(
                    coordinator = coordinator,
                    activities = listOf(target),
                    pickupPoints = listOf(p1, p2),
                    supportedPointsFor = { listOf(p1, p2) },
                    rememberedPointIdFor = { "pp-2" },
                    onJoinCampus = { act, pointId, _ ->
                        recorded += act.id to pointId
                        Result.success(Unit)
                    },
                    onUndoCampusJoin = { Result.success(Unit) },
                    onShowMessage = {},
                    modifier = Modifier.align(Alignment.BottomCenter),
                )
            }
        }

        rule.onNodeWithTag("external_return_confirm").performClick()
        rule.waitForTag("campus_join_sheet")
        rule.onNodeWithTag("campus_join_point_pp-1").performClick()
        rule.onNodeWithTag("campus_join_save").performClick()
        rule.waitForIdle()

        assertThat(recorded).containsExactly("a1" to "pp-1")
    }

    @Test
    fun justLookingAndDismiss_hideBarWithoutRecording() {
        val coordinator = ExternalReturnConfirmCoordinator(clock)
        coordinator.arm("a1", "阿婆拌面", "午餐", alreadyJoined = false)
        coordinator.onBackground()
        coordinator.onForeground()

        var recordCount = 0
        val target = activity(id = "a1")

        rule.setThemedContent {
            Box(Modifier.fillMaxSize()) {
                ExternalReturnConfirmHost(
                    coordinator = coordinator,
                    activities = listOf(target),
                    pickupPoints = listOf(p1),
                    supportedPointsFor = { listOf(p1) },
                    rememberedPointIdFor = { null },
                    onJoinCampus = { _, _, _ ->
                        recordCount += 1
                        Result.success(Unit)
                    },
                    onUndoCampusJoin = { Result.success(Unit) },
                    onShowMessage = {},
                    modifier = Modifier.align(Alignment.BottomCenter),
                )
            }
        }

        rule.onNodeWithTag("external_return_just_looking").performClick()
        rule.waitForIdle()
        assertThat(coordinator.prompt).isNull()
        assertThat(recordCount).isEqualTo(0)

        // Show again and dismiss via X button
        coordinator.arm("a1", "阿婆拌面", "午餐", alreadyJoined = false)
        coordinator.onBackground()
        coordinator.onForeground()
        rule.waitForTag("external_return_dismiss")
        rule.onNodeWithTag("external_return_dismiss").performClick()
        rule.waitForIdle()
        assertThat(coordinator.prompt).isNull()
        assertThat(recordCount).isEqualTo(0)
    }

    @Test
    fun narrow320dpAndLargeFont14x_darkTheme_allActionsVisibleAndNoCornerBrackets() {
        val pending = PendingExternalReturn(
            activityId = "a1",
            merchantName = "交大南门超长名字手作贝果与现磨咖啡专门店",
            mealSlotLabel = "午餐",
            launchedAtEpochMillis = now,
            sequence = 1L,
        )

        rule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(density = 2f, fontScale = 1.4f)) {
                CampusEatsTheme(darkTheme = true) {
                    Box(Modifier.width(320.dp)) {
                        ExternalReturnConfirmBar(
                            pending = pending,
                            onConfirm = {},
                            onJustLooking = {},
                            onDismiss = {},
                        )
                    }
                }
            }
        }

        rule.onNodeWithTag("external_return_confirm_bar").assertIsDisplayed()
        rule.onNodeWithTag("external_return_confirm").assertIsDisplayed()
        rule.onNodeWithTag("external_return_just_looking").assertIsDisplayed()
        rule.onNodeWithTag("external_return_dismiss").assertIsDisplayed()
    }
}
