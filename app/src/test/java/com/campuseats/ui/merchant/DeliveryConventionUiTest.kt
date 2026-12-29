package com.campuseats.ui.merchant

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import com.campuseats.delivery.DeliveryMessageMode
import com.campuseats.parser.ParseMode
import com.campuseats.parser.TriggerAttachmentKind
import com.campuseats.parser.TriggerMode
import com.campuseats.parser.WatchSourceType
import com.campuseats.storage.WatchSource
import com.campuseats.testutil.TestFixtures
import com.campuseats.testutil.scrollAndClickTag
import com.campuseats.testutil.setThemedContent
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 商家详情来源编辑：配送通知习惯（文字 / 图片附文字 / 只发图片 / 未知）与指定送餐员可保存。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class DeliveryConventionUiTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val profile = TestFixtures.merchantProfile(id = "m-1", name = "栗子面包团")

    private var submittedMode: DeliveryMessageMode? = null
    private var submittedCourier: String? = "unset"

    private fun source() = WatchSource(
        id = "ws-1",
        merchantId = "m-1",
        sourceName = "午团群",
        sourceType = WatchSourceType.GROUP_CHAT,
        enabled = true,
        triggerMode = TriggerMode.CONDITIONAL,
        parseMode = ParseMode.AI_ENHANCED,
        triggerAtAll = false,
        triggerSenders = emptyList(),
        triggerAttachments = emptyList(),
        triggerKeywords = listOf("开团"),
        createdAtEpochMillis = 1L,
    )

    @Test
    fun deliveryConvention_savedFromSourceEditDialog() {
        mount(source())

        composeRule.scrollAndClickTag("detail_source_card_0")
        composeRule.onNodeWithTag("detail_source_edit_delivery_mode_IMAGE_WITH_TEXT")
            .performScrollTo().performClick()
        composeRule.onNodeWithTag("detail_source_edit_delivery_courier")
            .performScrollTo()
            .performTextReplacement("送餐员阿强")

        composeRule.onNodeWithTag("detail_source_edit_save").performClick()
        composeRule.onNodeWithText("同意并保存").performClick()
        composeRule.waitForIdle()

        assertThat(submittedMode).isEqualTo(DeliveryMessageMode.IMAGE_WITH_TEXT)
        assertThat(submittedCourier).isEqualTo("送餐员阿强")
    }

    @Test
    fun unknownModeWithoutCourier_preservesUnknownAndNullCourier() {
        mount(source())

        composeRule.scrollAndClickTag("detail_source_card_0")
        composeRule.onNodeWithTag("detail_source_edit_save").performClick()
        composeRule.onNodeWithText("同意并保存").performClick()
        composeRule.waitForIdle()

        assertThat(submittedMode).isEqualTo(DeliveryMessageMode.UNKNOWN)
        assertThat(submittedCourier).isNull()
    }

    private fun mount(src: WatchSource) {
        submittedMode = null
        submittedCourier = "unset"
        composeRule.setThemedContent {
            MerchantDetailScreen(
                profile = profile,
                onBack = {},
                onEdit = {},
                onUpdateStance = {},
                onToggleArchive = {},
                onSoftDelete = {},
                onLaunchChannel = {},
                onLaunchNoteUrl = {},
                watchSources = listOf(src),
                pickupPoints = emptyList(),
                onUpdateWatchSource = { _, _, _, _ -> },
                onAddPickupPoint = { null },
                onUpdateWatchTriggerConfig = { _, _, _, _, _, _, _ -> },
                onUpdateDeliveryConvention = { _, mode, courier ->
                    submittedMode = mode
                    submittedCourier = courier
                },
            )
        }
        composeRule.scrollAndClickTag("merchant_detail_tab_notes")
    }
}
