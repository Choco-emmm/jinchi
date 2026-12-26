package com.campuseats.ui.pantry

import com.campuseats.ui.components.FoodArtTags
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import com.campuseats.storage.InflightOrderEntry
import com.campuseats.storage.OrderFulfillmentState
import com.campuseats.storage.PantrySpaceSnapshot
import com.campuseats.storage.PantrySpaceStatus
import com.campuseats.storage.PantryStorageType
import com.campuseats.storage.ZoneSpaceSummary
import com.campuseats.testutil.setScrollableThemedContent
import com.campuseats.testutil.waitForTag
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h1900dp")
class SpaceInflightOverviewBarUiTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val statusCalls = mutableListOf<Pair<PantryStorageType, PantrySpaceStatus>>()
    private val capCalls = mutableListOf<Pair<PantryStorageType, Int?>>()
    private val noteCalls = mutableListOf<Pair<PantryStorageType, String?>>()

    private fun defaultSnapshot(
        inflight: List<InflightOrderEntry> = emptyList(),
        received: List<InflightOrderEntry> = emptyList(),
        pendingShipment: List<InflightOrderEntry> = emptyList(),
    ): PantrySpaceSnapshot = PantrySpaceSnapshot(
        zones = PantryStorageType.physicalZones.map { zone ->
            ZoneSpaceSummary(
                storageType = zone,
                currentItemCount = 0,
                manualStatus = PantrySpaceStatus.UNSET,
                softItemCap = null,
                capacityNote = null,
                effectiveStatus = PantrySpaceStatus.UNSET,
                remainingAgainstCap = null,
            )
        },
        inflightOrders = inflight,
        receivedOrders = received,
        pendingShipmentOrders = pendingShipment,
    )

    private var opened: String? = null

    private fun mount(snapshot: PantrySpaceSnapshot) {
        composeRule.setScrollableThemedContent {
            SpaceInflightOverviewBar(
                snapshot = snapshot,
                onOpenActivity = { opened = it },
                onSetStatus = { type, status -> statusCalls += type to status },
                onSetCap = { type, cap -> capCalls += type to cap },
                onSetNote = { type, note -> noteCalls += type to note },
            )
        }
    }

    /** 断言某温区五档状态全部存在、落在视口内且点击热区非空。 */
    private fun assertAllStatusChipsDisplayed(zone: PantryStorageType) {
        val rootBounds = composeRule.onRoot().fetchSemanticsNode().boundsInRoot
        PantrySpaceStatus.entries.forEach { status ->
            val tag = "space_status_${zone.name}_${status.name}"
            composeRule.onNodeWithTag(tag).apply {
                assertIsDisplayed()
                val bounds = fetchSemanticsNode().boundsInRoot
                check(bounds.left >= rootBounds.left && bounds.right <= rootBounds.right) {
                    "$tag 越出视口：bounds=$bounds，root=$rootBounds"
                }
                check(!bounds.isEmpty) { "$tag 点击热区为空" }
            }
        }
    }

    @Test
    fun narrowViewport_allFiveStatusChipsVisibleClickable_selectableToFull() {
        mount(defaultSnapshot())

        composeRule.onNodeWithTag("space_overview_toggle").performClick()
        assertAllStatusChipsDisplayed(PantryStorageType.FRIDGE)

        composeRule.onNodeWithTag("space_status_FRIDGE_GETTING_FULL").performClick()
        composeRule.onNodeWithTag("space_status_FRIDGE_FULL").performClick()

        assertThat(statusCalls).containsExactly(
            PantryStorageType.FRIDGE to PantrySpaceStatus.GETTING_FULL,
            PantryStorageType.FRIDGE to PantrySpaceStatus.FULL,
        )
    }

    @Test
    @Config(sdk = [35], qualifiers = "w600dp-h891dp")
    fun defaultViewport_allFiveStatusChipsVisibleClickable_selectableToFull() {
        mount(defaultSnapshot())

        composeRule.onNodeWithTag("space_overview_toggle").performClick()
        assertAllStatusChipsDisplayed(PantryStorageType.FRIDGE)

        composeRule.onNodeWithTag("space_status_FRIDGE_FULL").performClick()

        assertThat(statusCalls).containsExactly(PantryStorageType.FRIDGE to PantrySpaceStatus.FULL)
    }

    @Test
    fun collapsedByDefault_headerVisible_zoneAndInflightHidden() {
        mount(defaultSnapshot())

        composeRule.onNodeWithTag("space_overview_bar").assertIsDisplayed()
        composeRule.onNodeWithTag("space_overview_toggle").assertIsDisplayed()
        composeRule.onNodeWithTag("space_zone_FRIDGE").assertDoesNotExist()
        composeRule.onNodeWithText("待收货线上团购（1）").assertDoesNotExist()
    }

    @Test
    fun expand_showsZonesAndInflightOrderEntries() {
        val inflight = listOf(
            InflightOrderEntry(
                orderId = "o-1",
                activityId = "a-1",
                merchantId = "m-1",
                merchantName = "线上面包房",
                itemNames = listOf("斑斓素米", "玄米青苹果米堡", "抹茶流心麻薯软欧"),
                totalItemCount = 5,
                shipLabel = "预计收货 12/15–12/16 · 顺丰特快/冷链",
            ),
        )
        mount(defaultSnapshot(inflight))

        composeRule.onNodeWithTag("space_overview_toggle").performClick()

        composeRule.waitForTag("space_zone_ROOM_TEMP").assertIsDisplayed()
        composeRule.onNodeWithTag("space_zone_FRIDGE").assertIsDisplayed()
        composeRule.onNodeWithTag("space_zone_FREEZER").assertIsDisplayed()
        composeRule.onNodeWithTag("space_inflight_card_o-1").assertIsDisplayed().performClick()
        assertThat(opened).isEqualTo("a-1")
        composeRule.onNodeWithText("线上面包房").assertIsDisplayed()
        composeRule.onNodeWithText("斑斓素米、玄米青苹果米堡、抹茶流心麻薯软欧").assertIsDisplayed()
        listOf("food_b01_rice_bread_pandan", "food_b02_apple", "food_g01_plate").forEach { key ->
            composeRule.onNodeWithTag(FoodArtTags.image(key), useUnmergedTree = true)
                .performScrollTo().assertIsDisplayed()
        }
        composeRule.onNodeWithText("5 件").assertIsDisplayed()
        composeRule.onNodeWithText("预计收货 12/15–12/16 · 顺丰特快/冷链").assertIsDisplayed()
    }

    @Test
    fun splitGroups_showInTransitAndAwaitingImportSectionsWithStatusPills() {
        val pending = listOf(
            InflightOrderEntry(
                orderId = "o-pending",
                activityId = "a-0",
                merchantId = "m-0",
                merchantName = "待发货面包房",
                itemNames = listOf("全麦包"),
                totalItemCount = 1,
                shipLabel = null,
                state = OrderFulfillmentState.PENDING_SHIPMENT,
            ),
        )
        val inflight = listOf(
            InflightOrderEntry(
                orderId = "o-in",
                activityId = "a-1",
                merchantId = "m-1",
                merchantName = "在途面包房",
                itemNames = listOf("贝果"),
                totalItemCount = 2,
                shipLabel = null,
                awaitingImport = false,
            ),
        )
        val received = listOf(
            InflightOrderEntry(
                orderId = "o-received",
                activityId = "a-2",
                merchantId = "m-2",
                merchantName = "待入库吐司社",
                itemNames = listOf("吐司"),
                totalItemCount = 1,
                shipLabel = null,
                awaitingImport = true,
                state = OrderFulfillmentState.AWAITING_IMPORT,
            ),
        )
        mount(defaultSnapshot(inflight, received, pending))

        composeRule.onNodeWithTag("space_overview_toggle").performClick()

        composeRule.onNodeWithText("待发货（1）").assertIsDisplayed()
        composeRule.onNodeWithText("运输中（1）").assertIsDisplayed()
        composeRule.onNodeWithText("待入库（1）").assertIsDisplayed()
        composeRule.onNodeWithTag("space_inflight_card_o-pending").assertIsDisplayed()
        composeRule.onNodeWithTag("space_inflight_card_o-in").assertIsDisplayed()
        composeRule.onNodeWithTag("space_inflight_card_o-received").assertIsDisplayed()
        composeRule.onNodeWithText("待发货").assertIsDisplayed()
        composeRule.onNodeWithText("运输中").assertIsDisplayed()
        composeRule.onNodeWithText("待入库").assertIsDisplayed()
        composeRule.onNodeWithText("现货 0 件 · 待发货 1 件 · 运输中 2 件 · 待入库 1 件").assertIsDisplayed()
    }

    @Test
    fun statusChipClick_invokesStatusCallback() {
        mount(defaultSnapshot())

        composeRule.onNodeWithTag("space_overview_toggle").performClick()
        composeRule.onNodeWithTag("space_status_FRIDGE_PLENTY").performClick()

        assertThat(statusCalls).containsExactly(PantryStorageType.FRIDGE to PantrySpaceStatus.PLENTY)
    }

    @Test
    fun noteAutosavesAndSaveButtonsAreRemoved() {
        mount(defaultSnapshot())

        composeRule.onNodeWithTag("space_overview_toggle").performClick()
        composeRule.onNodeWithTag("space_editor_toggle_FRIDGE").performClick()
        composeRule.onNodeWithTag("space_note_input_FRIDGE").performTextInput("剩一格冷藏层")
        composeRule.onNodeWithTag("space_editor_toggle_FRIDGE").performClick()
        composeRule.waitForIdle()
        assertThat(noteCalls).containsExactly(PantryStorageType.FRIDGE to "剩一格冷藏层")
        composeRule.onNodeWithTag("space_note_save_FRIDGE").assertDoesNotExist()
    }

    @Test
    fun zoneSummary_showsCapComparisonOnlyWhenCapSetAndSurfacesManualStatusAndNote() {
        val snapshot = PantrySpaceSnapshot(
            zones = listOf(
                ZoneSpaceSummary(
                    storageType = PantryStorageType.FRIDGE,
                    currentItemCount = 16,
                    manualStatus = PantrySpaceStatus.PLENTY,
                    softItemCap = 20,
                    capacityNote = "两层搁架",
                    effectiveStatus = PantrySpaceStatus.PLENTY,
                    remainingAgainstCap = 4,
                ),
                ZoneSpaceSummary(
                    storageType = PantryStorageType.FREEZER,
                    currentItemCount = 4,
                    manualStatus = PantrySpaceStatus.UNSET,
                    softItemCap = null,
                    capacityNote = null,
                    effectiveStatus = PantrySpaceStatus.UNSET,
                    remainingAgainstCap = null,
                ),
            ),
            inflightOrders = emptyList(),
        )
        mount(snapshot)

        composeRule.onNodeWithTag("space_overview_toggle").performClick()

        // 仅在设上限后显示「16 / 20 件」；未设上限只给现货件数，不从件数推断体积。
        composeRule.onNodeWithText("16 / 20 件").assertIsDisplayed()
        composeRule.onNodeWithText("4 件").assertIsDisplayed()
        // 备注优先展示在汇总行（手动状态由状态芯片组表达）。
        composeRule.onNodeWithText("备注：两层搁架").assertIsDisplayed()
    }

    @Test
    fun capAutosavesValidIntegerAndKeepsOriginalOnInvalidInput() {
        mount(defaultSnapshot())

        composeRule.onNodeWithTag("space_overview_toggle").performClick()
        composeRule.onNodeWithTag("space_editor_toggle_FREEZER").performClick()

        composeRule.onNodeWithTag("space_cap_input_FREEZER").performTextInput("6")
        composeRule.onNodeWithTag("space_editor_toggle_FREEZER").performClick()
        composeRule.waitForIdle()
        assertThat(capCalls).containsExactly(PantryStorageType.FREEZER to 6)
        composeRule.onNodeWithTag("space_cap_save_FREEZER").assertDoesNotExist()
        composeRule.onNodeWithTag("space_editor_toggle_FREEZER").performClick()
        composeRule.onNodeWithTag("space_cap_input_FREEZER").performTextInput("x")
        composeRule.onNodeWithTag("space_overview_toggle").performClick()
        composeRule.waitForIdle()
        assertThat(capCalls).containsExactly(PantryStorageType.FREEZER to 6)
    }
}
