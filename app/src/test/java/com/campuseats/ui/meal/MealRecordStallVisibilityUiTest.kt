package com.campuseats.ui.meal

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import com.campuseats.storage.MealRecord
import com.campuseats.storage.MealRecordDraft
import com.campuseats.storage.Merchant
import com.campuseats.storage.MerchantProfile
import com.campuseats.storage.MerchantSchedule
import com.campuseats.storage.MerchantStance
import com.campuseats.storage.OnSiteKind
import com.campuseats.storage.SupplyMode
import com.google.common.truth.Truth.assertThat
import java.time.ZoneId
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** 记一餐表单：档口仅隶属于食堂，非食堂商家/临时外卖摊隐藏档口字段且不丢失历史 stall 值。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class MealRecordStallVisibilityUiTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val zone = ZoneId.of("Asia/Shanghai")
    private val now = 1_760_000_000_000L

    private fun profile(
        id: String,
        name: String,
        supplyMode: SupplyMode,
        venueKind: OnSiteKind = OnSiteKind.GENERIC,
        canteen: String? = null,
        schedule: MerchantSchedule = MerchantSchedule.PERMANENT,
    ): MerchantProfile = MerchantProfile(
        merchant = Merchant(
            id = id,
            name = name,
            aliases = emptyList(),
            supplyMode = supplyMode,
            venueKind = venueKind,
            stance = MerchantStance.TO_EXPLORE,
            noteUrl = null,
            canteen = canteen,
            schedule = schedule,
            isArchived = false,
            deletedAtEpochMillis = null,
            createdAtEpochMillis = now,
            updatedAtEpochMillis = now,
        ),
        channels = emptyList(),
        groups = emptyList(),
    )

    private val sichuan = profile(
        id = "m-sichuan",
        name = "四川凉拌菜",
        supplyMode = SupplyMode.DELIVERY,
        schedule = MerchantSchedule.TEMPORARY,
    )

    private val canteen = profile(
        id = "m-canteen",
        name = "三饭食堂",
        supplyMode = SupplyMode.ON_SITE,
        venueKind = OnSiteKind.CANTEEN,
        canteen = "三饭",
    )

    private fun mount(
        merchants: List<MerchantProfile> = listOf(sichuan, canteen),
        existing: MealRecord? = null,
        onSave: (MealRecordDraft) -> Unit = {},
    ) {
        composeRule.setContent {
            MealRecordEditorScreen(
                existing = existing,
                nowEpochMillis = now,
                zoneId = zone,
                availableMerchants = merchants,
                onBack = {},
                onSave = onSave,
            )
        }
    }

    @Test
    fun temporaryDeliveryMerchant_hidesStallField() {
        mount()
        composeRule.onNodeWithTag("meal_merchant_toggle").performScrollTo().performClick()
        composeRule.onNodeWithTag("meal_merchant_chip_${sichuan.merchant.id}")
            .performScrollTo().performClick()
        composeRule.onNodeWithTag("meal_stall_input").assertDoesNotExist()
    }

    @Test
    fun canteenMerchant_showsAndAcceptsStallInput() {
        mount()
        composeRule.onNodeWithTag("meal_merchant_toggle").performScrollTo().performClick()
        composeRule.onNodeWithTag("meal_merchant_chip_${canteen.merchant.id}")
            .performScrollTo().performClick()
        composeRule.onNodeWithTag("meal_stall_input").performScrollTo().assertIsDisplayed()
            .performTextInput("泰岛蛋")
        composeRule.onNodeWithTag("meal_stall_input").assertTextContains("泰岛蛋")
    }

    @Test
    fun hiddenStallField_keepsHistoricalStallValueOnSave() {
        val existing = MealRecord(
            id = "meal-1",
            merchantId = sichuan.merchant.id,
            channelEntryId = null,
            eatenAtEpochMillis = now - 3_600_000L,
            mealSlot = null,
            itemNames = listOf("凉拌菜"),
            paidPriceCents = 1200,
            couponNote = null,
            sentiment = null,
            reviewNote = null,
            photoPaths = emptyList(),
            stall = "南门小摊",
            createdAtEpochMillis = now - 3_600_000L,
            updatedAtEpochMillis = now - 3_600_000L,
        )
        var saved: MealRecordDraft? = null
        mount(existing = existing, onSave = { saved = it })

        composeRule.onNodeWithTag("meal_stall_input").assertDoesNotExist()
        composeRule.onNodeWithTag("save_meal_button").performScrollTo().performClick()
        assertThat(requireNotNull(saved).stall).isEqualTo("南门小摊")
    }
}
