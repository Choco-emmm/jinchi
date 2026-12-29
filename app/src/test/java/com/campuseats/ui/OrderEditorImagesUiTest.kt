package com.campuseats.ui

import android.net.Uri
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.core.app.ActivityOptionsCompat
import com.campuseats.parser.L2ParserClient
import com.campuseats.parser.ParseInput
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import com.campuseats.capture.MealPhotoPort
import com.campuseats.core.VisionDecision
import com.campuseats.core.VisionEntryDisabledReason
import com.campuseats.core.VisionEnvironment
import com.campuseats.core.VisionSupport
import com.campuseats.order.OrderRecognitionService
import com.campuseats.storage.GroupBuyOrder
import com.campuseats.storage.GroupBuyOrderDraft
import com.campuseats.storage.GroupBuyOrderItem
import com.campuseats.testutil.FakeClock
import com.campuseats.testutil.FakeL2ParserClient
import com.campuseats.testutil.setThemedContent
import com.campuseats.ui.groupbuy.GroupBuyOrderEditorDialog
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.ZoneId

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class OrderEditorImagesUiTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val zone = ZoneId.of("Asia/Shanghai")
    private val now = 1_760_000_000_000L

    private fun order(vararg images: String) = GroupBuyOrder(
        id = "o-1",
        activityId = "a-1",
        items = listOf(GroupBuyOrderItem(name = "吐司", quantity = 1, unitPriceCents = 1380)),
        totalPaidCents = null,
        totalManuallyOverridden = false,
        shipDateEpochDay = null,
        courier = null,
        origin = null,
        notes = "切 6 片",
        orderImagePaths = images.toList(),
        createdAtEpochMillis = now,
        updatedAtEpochMillis = now,
    )

    private fun photoPort(): MealPhotoPort = object : MealPhotoPort {
        override suspend fun importCompressed(imageUri: String): String = "/private/${imageUri.hashCode()}.jpg"
    }

    private fun recognition() = OrderRecognitionService(
        l2Client = FakeL2ParserClient(Result.success("""{"totalPaidCents":1380}""")),
        clock = FakeClock(now),
        resolveVision = {
            VisionEnvironment(
                visionEnabled = true,
                configured = true,
                support = VisionSupport.SUPPORTED,
                isOnline = true,
            )
        },
    )

    @Test
    fun existingImagesRenderDeleteRemovesOneAndSaveKeepsRest() {
        var saved: GroupBuyOrderDraft? = null
        composeRule.setThemedContent {
            GroupBuyOrderEditorDialog(
                activityId = "a-1",
                existing = order("/private/a.jpg", "/private/b.jpg"),
                zoneId = zone,
                nowEpochMillis = now,
                photoPort = photoPort(),
                recognition = recognition(),
                aiConfigured = true,
                onDismiss = {},
                onSave = { saved = it },
            )
        }

        composeRule.onNodeWithTag("order_image_0").assertIsDisplayed()
        composeRule.onNodeWithTag("order_image_1").assertIsDisplayed()
        composeRule.onNodeWithTag("order_image_delete_0").performClick()
        composeRule.onAllNodesWithTag("order_image_1").assertCountEquals(0)
        composeRule.onNodeWithTag("order_save").performClick()

        assertThat(saved).isNotNull()
        assertThat(requireNotNull(saved).orderImagePaths).containsExactly("/private/b.jpg")
    }

    @Test
    fun addPhotoChipHiddenAtSixImageLimit() {
        composeRule.setThemedContent {
            GroupBuyOrderEditorDialog(
                activityId = "a-1",
                existing = order(*(1..6).map { "/private/$it.jpg" }.toTypedArray()),
                zoneId = zone,
                nowEpochMillis = now,
                photoPort = photoPort(),
                recognition = recognition(),
                aiConfigured = true,
                onDismiss = {},
                onSave = {},
            )
        }

        composeRule.onNodeWithTag("order_image_0").assertIsDisplayed()
        composeRule.onAllNodesWithTag("order_add_photo").assertCountEquals(0)
    }

    @Test
    fun scanEntryAbsentWhenRecognitionNotWired() {
        composeRule.setThemedContent {
            GroupBuyOrderEditorDialog(
                activityId = "a-1",
                existing = order(),
                zoneId = zone,
                nowEpochMillis = now,
                onDismiss = {},
                onSave = {},
            )
        }

        composeRule.onAllNodesWithTag("order_scan_screenshot").assertCountEquals(0)
        composeRule.onAllNodesWithTag("order_add_photo").assertCountEquals(0)
    }

    @Test
    fun aiOnlyNotConfigured_disablesEntryAndOpensSettings() {
        var opened = false
        composeRule.setThemedContent {
            GroupBuyOrderEditorDialog(
                activityId = "a-1",
                existing = order(),
                zoneId = zone,
                nowEpochMillis = now,
                photoPort = photoPort(),
                recognition = recognition(),
                aiConfigured = false,
                visionDecision = VisionDecision.EntryDisabled(VisionEntryDisabledReason.NOT_CONFIGURED),
                onOpenAiSettings = { opened = true },
                onDismiss = {},
                onSave = {},
            )
        }

        composeRule.onNodeWithTag("order_scan_screenshot").assertIsDisplayed()
        composeRule.onNodeWithTag("order_scan_screenshot").assertIsEnabled()
        composeRule.onNodeWithTag("order_scan_screenshot").performClick()
        composeRule.onNodeWithTag("vision_guide_open_settings").assertIsDisplayed().performClick()

        assertThat(opened).isTrue()
    }

    private fun fakeRegistryOwner(pickedUri: Uri) = object : ActivityResultRegistryOwner {
        override val activityResultRegistry: ActivityResultRegistry = object : ActivityResultRegistry() {
            override fun <I, O> onLaunch(
                requestCode: Int,
                contract: ActivityResultContract<I, O>,
                input: I,
                options: ActivityOptionsCompat?,
            ) {
                @Suppress("UNCHECKED_CAST")
                dispatchResult(requestCode, pickedUri as O)
            }
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun scanShowsBusyIndicatorDuringAiRecognitionThenShowsSuccessStatus() {
        val deferred = CompletableDeferred<Result<String>>()
        val delayedClient = object : L2ParserClient {
            override suspend fun parse(input: ParseInput): Result<String> = deferred.await()
        }
        val service = OrderRecognitionService(
            l2Client = delayedClient,
            clock = FakeClock(now),
            resolveVision = {
                VisionEnvironment(
                    visionEnabled = true,
                    configured = true,
                    support = VisionSupport.SUPPORTED,
                    isOnline = true,
                    visionPrivacyAcknowledged = true,
                )
            },
            imageDataUrlProvider = { "data:image/jpeg;base64,AAAA" },
            imageDispatcher = UnconfinedTestDispatcher(),
        )
        composeRule.setThemedContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides fakeRegistryOwner(Uri.parse("content://test/order.jpg"))) {
                GroupBuyOrderEditorDialog(
                    activityId = "a-1",
                    existing = null,
                    zoneId = zone,
                    nowEpochMillis = now,
                    photoPort = photoPort(),
                    recognition = service,
                    aiConfigured = true,
                    visionDecision = VisionDecision.DirectUpload,
                    onDismiss = {},
                    onSave = {},
                )
            }
        }

        composeRule.onNodeWithTag("order_scan_screenshot").performClick()
        composeRule.waitForIdle()

        // AI 请求尚未返回时，按钮保持禁用且显示识别中提示。
        composeRule.onNodeWithTag("order_scan_screenshot").assertIsNotEnabled()
        composeRule.onNodeWithTag("order_scan_busy_hint").assertIsDisplayed()

        deferred.complete(Result.success("""{"items":[{"name":"核桃吐司","quantity":1,"unitPriceCents":2200}],"totalPaidCents":2200}"""))
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("order_scan_screenshot").assertIsEnabled()
        composeRule.onAllNodesWithTag("order_scan_busy_hint").assertCountEquals(0)
        composeRule.onNodeWithTag("order_scan_status").assertIsDisplayed().assertTextContains("已识别并填充订单信息", substring = true)
        composeRule.onNodeWithTag("order_item_name_0").assertTextContains("核桃吐司")
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun scanFailureClearsBusyAndShowsErrorBelowScanButton() {
        val failingClient = FakeL2ParserClient(Result.failure(RuntimeException("服务超时")))
        val service = OrderRecognitionService(
            l2Client = failingClient,
            clock = FakeClock(now),
            resolveVision = {
                VisionEnvironment(
                    visionEnabled = true,
                    configured = true,
                    support = VisionSupport.SUPPORTED,
                    isOnline = true,
                    visionPrivacyAcknowledged = true,
                )
            },
            imageDataUrlProvider = { "data:image/jpeg;base64,AAAA" },
            imageDispatcher = UnconfinedTestDispatcher(),
        )
        composeRule.setThemedContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides fakeRegistryOwner(Uri.parse("content://test/order-fail.jpg"))) {
                GroupBuyOrderEditorDialog(
                    activityId = "a-1",
                    existing = null,
                    zoneId = zone,
                    nowEpochMillis = now,
                    photoPort = photoPort(),
                    recognition = service,
                    aiConfigured = true,
                    visionDecision = VisionDecision.DirectUpload,
                    onDismiss = {},
                    onSave = {},
                )
            }
        }

        composeRule.onNodeWithTag("order_scan_screenshot").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("order_scan_screenshot").assertIsEnabled()
        composeRule.onAllNodesWithTag("order_scan_busy_hint").assertCountEquals(0)
        composeRule.onNodeWithTag("order_scan_error").assertIsDisplayed().assertTextContains("服务超时", substring = true)
    }
}
