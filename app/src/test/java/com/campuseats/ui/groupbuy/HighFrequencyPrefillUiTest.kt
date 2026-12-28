package com.campuseats.ui.groupbuy

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import com.campuseats.storage.*
import com.campuseats.testutil.scrollAndClickTag
import com.campuseats.testutil.setThemedContent
import com.campuseats.ui.pantry.PantryEditorDialog
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.ZoneOffset

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w320dp-h640dp")
class HighFrequencyPrefillUiTest {
    @get:Rule val ui = createComposeRule()
    private val zones = PantryStorageType.physicalZones.toSet()

    @Test fun quantityRefreshRespectsEditsAndSaveOnlyCarriesQuantity() {
        val count = mutableStateOf(4)
        var saved: GroupBuyOrderDraft? = null
        ui.setThemedContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 1.4f)) {
                GroupBuyOrderEditorDialog(
                    activityId = "new",
                    existing = null,
                    zoneId = ZoneOffset.UTC,
                    nowEpochMillis = 0L,
                    onDismiss = {},
                    onSave = { saved = it },
                    quantityHistory = OrderQuantityHistory(
                        listOf(prefillOrder(1, GroupBuyOrderItem("面包", count.value, 500L, 1))),
                        mapOf("new" to "m", "old" to "m"),
                    ),
                )
            }
        }
        val name = ui.onNodeWithTag("order_item_name_0")
        val quantity = ui.onNodeWithTag("order_item_qty_0")
        name.performScrollTo().performTextReplacement("面包")
        quantity.assertTextContains("4")
        name.performTextReplacement("牛奶")
        quantity.assertTextContains("1")
        name.performTextReplacement("面包")
        quantity.performScrollTo().performTextReplacement("7")
        ui.runOnIdle { count.value = 9 }
        quantity.assertTextContains("7")
        ui.runOnIdle { assertThat(saved).isNull() }
        ui.onNodeWithTag("order_save").performClick()
        ui.runOnIdle {
            val draft = checkNotNull(saved)
            assertThat(draft.items).containsExactly(GroupBuyOrderItem("面包", 7))
            assertThat(draft.totalPaidCents).isNull()
            assertThat(draft.orderImagePaths).isEmpty()
            assertThat(draft.pickupPointId).isNull()
            assertThat(draft.shipDateEpochDay).isNull()
            assertThat(draft.origin.orEmpty()).isEmpty()
        }
    }

    @Test fun pantrySelectionSurvivesRefreshAndCancelDoesNotSave() {
        val zone = mutableStateOf(PantryStorageType.FREEZER)
        var saves = 0
        var dismissed = false
        ui.setThemedContent {
            PantryEditorDialog(
                existing = null,
                merchants = emptyList(),
                todayEpochDay = 1,
                initialItemName = "面包",
                initialMerchantId = "m",
                onDismiss = { dismissed = true },
                onSave = { saves++ },
                zoneHistory = PantryZoneHistory(listOf(prefillBatch("面包", zone.value)), zones),
            )
        }
        ui.onNodeWithTag("pantry_storage_FREEZER").assertIsSelected()
        ui.scrollAndClickTag("pantry_storage_ROOM_TEMP")
        ui.runOnIdle { zone.value = PantryStorageType.FRIDGE }
        ui.onNodeWithTag("pantry_storage_ROOM_TEMP").assertIsSelected()
        ui.onNodeWithTag("pantry_cancel_button").performClick()
        ui.runOnIdle {
            assertThat(dismissed).isTrue()
            assertThat(saves).isEqualTo(0)
        }
    }

    @Test
    @Config(qualifiers = "w320dp-h640dp-night")
    fun importKeepsIndependentZonesAndManualChangeUntilConfirmation() {
        val order = prefillOrder(3, GroupBuyOrderItem("面包"), GroupBuyOrderItem("牛奶"))
        val milk = mutableStateOf(PantryStorageType.FRIDGE)
        var saved = emptyList<PantryItemDraft>()
        ui.setThemedContent {
            OrderPantryImportDialog(
                order = order,
                merchantId = "m",
                merchantName = "商家",
                todayEpochDay = 1,
                alreadyImported = false,
                onDismiss = {},
                onConfirm = { saved = it },
                zoneHistory = PantryZoneHistory(
                    listOf(prefillBatch("面包", PantryStorageType.ROOM_TEMP), prefillBatch("牛奶", milk.value)),
                    zones,
                ),
            )
        }
        ui.scrollAndClickTag("pantry_import_details_0")
        ui.onNodeWithTag("pantry_import_storage_0_ROOM_TEMP").assertIsSelected()
        ui.scrollAndClickTag("pantry_import_details_1")
        ui.onNodeWithTag("pantry_import_storage_1_FRIDGE").assertIsSelected()
        ui.scrollAndClickTag("pantry_import_storage_1_FREEZER")
        ui.runOnIdle { milk.value = PantryStorageType.ROOM_TEMP }
        ui.onNodeWithTag("pantry_import_storage_1_FREEZER").assertIsSelected()
        ui.runOnIdle { assertThat(saved).isEmpty() }
        ui.onNodeWithTag("import_order_confirm").performClick()
        ui.runOnIdle {
            assertThat(saved.map { it.storageType })
                .containsExactly(PantryStorageType.ROOM_TEMP, PantryStorageType.FREEZER).inOrder()
        }
    }
}
