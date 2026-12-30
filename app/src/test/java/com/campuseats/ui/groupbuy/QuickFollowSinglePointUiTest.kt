package com.campuseats.ui.groupbuy

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.campuseats.storage.BookingState
import com.campuseats.storage.CampusJoinUndoSnapshot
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
class QuickFollowSinglePointUiTest {

    @get:Rule
    val rule = createComposeRule()

    private val now = 1_760_000_000_000L
    private val zone = ZoneId.of("Asia/Shanghai")
    private val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()

    private val p1 = PickupPoint("pp-1", "三饭南门", emptyList(), 0, now, now)
    private val p2 = PickupPoint("pp-2", "学校北门", emptyList(), 1, now, now)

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

    private fun campusActivity(
        id: String,
        merchantId: String,
        pointIds: List<String>,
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
    fun list_singlePoint_oneTapConsecutiveFollow_undoOnlyRevertsLatest_andPreventsDuplicate() {
        var activities by mutableStateOf(
            listOf(
                campusActivity("a1", "m1", listOf("pp-1")),
                campusActivity("a2", "m2", listOf("pp-1")),
            ),
        )
        val joinedCalls = mutableListOf<Pair<String, String?>>()
        val undoneIds = mutableListOf<String>()

        rule.setScrollableThemedContent {
            GroupBuysAndLeadsSection(
                activities = activities,
                leads = emptyList(),
                merchants = listOf(merchant("m1", "老王黄焖鸡"), merchant("m2", "柠檬茶铺")),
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
                pickupPointsForMerchant = { listOf(p1, p2) },
                onJoinCampus = { act, _, pointId, _ ->
                    if (act != null) {
                        joinedCalls.add(act.id to pointId)
                        activities = activities.map {
                            if (it.id == act.id) {
                                it.copy(disposition = GroupBuyDisposition.JOINED, actualPickupPointId = pointId)
                            } else {
                                it
                            }
                        }
                    }
                },
                onUndoCampusJoin = { snap ->
                    undoneIds.add(snap.activityId)
                    activities = activities.map {
                        if (it.id == snap.activityId) {
                            it.copy(
                                disposition = snap.previousDisposition,
                                isClosed = snap.previousIsClosed,
                                actualPickupPointId = snap.previousActualPickupPointId,
                                pickupNote = snap.previousPickupNote,
                            )
                        } else {
                            it
                        }
                    }
                },
                pickupPointName = { id -> listOf(p1, p2).firstOrNull { it.id == id }?.name },
            )
        }

        // First merchant: tap once -> immediate follow, no dialog, bottom feedback shown
        rule.onNodeWithTag("record_order_a1").performScrollTo().performClick()
        rule.waitForTag("quick_follow_snackbar")
        rule.onNodeWithTag("quick_follow_snackbar").performScrollTo().assertIsDisplayed()
        rule.onNodeWithTag("campus_join_save").assertDoesNotExist()
        assertThat(joinedCalls).containsExactly("a1" to "pp-1")

        // Second merchant on same page: tap once -> immediate follow, no dialog, feedback switches to a2
        rule.onNodeWithTag("record_order_a2").performScrollTo().performClick()
        rule.waitForIdle()
        assertThat(joinedCalls).containsExactly("a1" to "pp-1", "a2" to "pp-1")
        rule.onNodeWithTag("campus_join_save").assertDoesNotExist()
        rule.onNodeWithTag("quick_follow_edit").performScrollTo().assertIsDisplayed()
        rule.onNodeWithTag("quick_follow_undo").performScrollTo().assertIsDisplayed()

        // Undo only reverts a2, leaving a1 joined
        rule.onNodeWithTag("quick_follow_undo").performScrollTo().performClick()
        rule.waitForIdle()
        assertThat(undoneIds).containsExactly("a2")
        assertThat(activities.first { it.id == "a1" }.disposition).isEqualTo(GroupBuyDisposition.JOINED)
        assertThat(activities.first { it.id == "a2" }.disposition).isEqualTo(GroupBuyDisposition.PENDING)
    }

    @Test
    fun list_singlePoint_editActionOpensJoinDialog() {
        var activities by mutableStateOf(listOf(campusActivity("a1", "m1", listOf("pp-1"))))

        rule.setScrollableThemedContent {
            GroupBuysAndLeadsSection(
                activities = activities,
                leads = emptyList(),
                merchants = listOf(merchant("m1", "老王黄焖鸡")),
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
                pickupPointsForMerchant = { listOf(p1, p2) },
                onJoinCampus = { act, _, pointId, _ ->
                    if (act != null) {
                        activities = activities.map {
                            if (it.id == act.id) {
                                it.copy(disposition = GroupBuyDisposition.JOINED, actualPickupPointId = pointId)
                            } else {
                                it
                            }
                        }
                    }
                },
            )
        }

        rule.onNodeWithTag("record_order_a1").performScrollTo().performClick()
        rule.waitForTag("quick_follow_edit")
        rule.onNodeWithTag("quick_follow_edit").performScrollTo().performClick()
        rule.waitForTag("campus_join_save").assertIsDisplayed()
    }

    @Test
    fun list_multiplePoints_stillOpensJoinDialog() {
        var joinedCount = 0
        rule.setScrollableThemedContent {
            GroupBuysAndLeadsSection(
                activities = listOf(campusActivity("a-multi", "m1", listOf("pp-1", "pp-2"))),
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
                pickupPointsForMerchant = { listOf(p1, p2) },
                onJoinCampus = { _, _, _, _ -> joinedCount++ },
            )
        }

        rule.onNodeWithTag("record_order_a-multi").performScrollTo().performClick()
        rule.waitForTag("campus_join_save").assertIsDisplayed()
        assertThat(joinedCount).isEqualTo(0)
    }

    @Test
    fun detail_singlePoint_oneTapRecordsImmediately_andSupportsUndoAndEdit() {
        var current by mutableStateOf(campusActivity("a1", "m1", listOf("pp-1")))
        var joinCalls = 0
        var lastUndo: CampusJoinUndoSnapshot? = null

        rule.setThemedContent {
            GroupBuyActivityDetailScreen(
                activity = current,
                merchants = listOf(merchant("m1", "老王黄焖鸡")),
                merchantName = "老王黄焖鸡",
                channels = emptyList(),
                orders = emptyList(),
                pickupPoints = listOf(p1, p2),
                rememberedPickupPointId = null,
                importedOrderIds = emptySet(),
                zoneId = zone,
                nowEpochMillis = now,
                todayEpochDay = today.toEpochDay().toInt(),
                onBack = {},
                onEdit = {},
                onJoinCampus = { pointId, _ ->
                    joinCalls++
                    current = current.copy(disposition = GroupBuyDisposition.JOINED, actualPickupPointId = pointId)
                },
                onUndoCampusJoin = { snap ->
                    lastUndo = snap
                    current = current.copy(
                        disposition = snap.previousDisposition,
                        isClosed = snap.previousIsClosed,
                        actualPickupPointId = snap.previousActualPickupPointId,
                        pickupNote = snap.previousPickupNote,
                    )
                },
            )
        }

        rule.onNodeWithTag("activity_detail_campus_join").assertIsDisplayed().performClick()
        rule.waitForTag("quick_follow_snackbar").assertIsDisplayed()
        rule.onNodeWithTag("campus_join_save").assertDoesNotExist()
        assertThat(joinCalls).isEqualTo(1)
        assertThat(current.disposition).isEqualTo(GroupBuyDisposition.JOINED)
        assertThat(current.actualPickupPointId).isEqualTo("pp-1")

        // Undo reverts back to pending
        rule.onNodeWithTag("quick_follow_undo").performClick()
        rule.waitForIdle()
        assertThat(lastUndo?.activityId).isEqualTo("a1")
        assertThat(current.disposition).isEqualTo(GroupBuyDisposition.PENDING)

        // Tap again -> immediate follow -> Edit opens dialog
        rule.onNodeWithTag("activity_detail_campus_join").assertIsDisplayed().performClick()
        rule.waitForTag("quick_follow_edit").performClick()
        rule.waitForTag("campus_join_save").assertIsDisplayed()
    }
}
