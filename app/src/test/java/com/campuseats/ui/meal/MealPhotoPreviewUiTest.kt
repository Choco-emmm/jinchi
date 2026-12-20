package com.campuseats.ui.meal

import com.campuseats.ui.components.FoodArtTags
import android.graphics.Bitmap
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.campuseats.capture.MealPhotoPort
import com.campuseats.storage.MealInsights
import com.campuseats.storage.MealRecord
import com.campuseats.storage.MealRecordDraft
import com.campuseats.storage.MerchantProfile
import com.campuseats.storage.StanceSuggestion
import com.campuseats.testutil.TestFixtures
import com.campuseats.testutil.waitForNode
import com.campuseats.testutil.waitForTag
import com.campuseats.testutil.waitForText
import com.google.common.truth.Truth.assertThat
import java.io.File
import java.time.ZoneId
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h1900dp")
class MealPhotoPreviewUiTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val zone = ZoneId.of("Asia/Shanghai")
    private val now = TestFixtures.DEFAULT_NOW_EPOCH_MILLIS

    private fun profile(id: String = "m-1", name: String = "打卡商家"): MerchantProfile =
        TestFixtures.merchantProfile(id = id, name = name)

    private class FakePhotoPort : MealPhotoPort {
        val importedUris = mutableListOf<String>()
        override suspend fun importCompressed(imageUri: String): String {
            importedUris += imageUri
            return "/private/shot-${imageUri.hashCode()}.jpg"
        }
    }

    private fun editorRecord(photos: List<String>) = TestFixtures.mealRecord(
        id = "r-1",
        merchantId = "m-1",
        photoPaths = photos,
    )

    @Test
    fun editor_tapThumbnailOpensPreviewAndArrowsSwitchPages() {
        val record = editorRecord(listOf("/private/a.jpg", "/private/b.jpg"))
        composeRule.setContent {
            MealRecordEditorScreen(
                merchant = profile(),
                existing = record,
                nowEpochMillis = now,
                zoneId = zone,
                photoPort = FakePhotoPort(),
                onBack = {},
                onSave = {},
                onDelete = {},
            )
        }

        composeRule.onNodeWithTag("meal_photo_0").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("meal_photo_1").performScrollTo().assertIsDisplayed()

        // 点缩略图只打开预览，不触发删除
        composeRule.onNodeWithTag("meal_photo_0").performClick()
        composeRule.waitForNode(hasTestTag("photo_preview_dialog"))
        val dlg = composeRule.onNodeWithTag("photo_preview_dialog").fetchSemanticsNode()
        println("DIALOG_BOUNDS=${dlg.boundsInRoot} placed=${dlg.layoutInfo.isPlaced}")
        composeRule.onNodeWithTag("photo_preview_dialog").assertIsDisplayed()
        composeRule.onNodeWithTag("photo_preview_caption").assertIsDisplayed()
        composeRule.onNodeWithText("第 1 / 2 张").assertIsDisplayed()

        composeRule.onNodeWithTag("photo_preview_next").performClick()
        composeRule.waitForIdle()
        composeRule.waitForText("第 2 / 2 张").assertIsDisplayed()

        composeRule.onNodeWithTag("photo_preview_prev").performClick()
        composeRule.waitForIdle()
        composeRule.waitForText("第 1 / 2 张").assertIsDisplayed()

        composeRule.onNodeWithTag("photo_preview_close").performClick()
        composeRule.onNodeWithTag("photo_preview_dialog").assertDoesNotExist()
        // 预览关闭后两张图仍在
        composeRule.onNodeWithTag("meal_photo_0").assertIsDisplayed()
        composeRule.onNodeWithTag("meal_photo_1").assertIsDisplayed()
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun editor_readablePhotoReplacesArt_untilRemovedWithoutChangingMeal() {
        val meal = editorRecord(listOf(photo())).copy(itemNames = listOf("斑斓素米"))
        var saved: MealRecordDraft? = null
        composeRule.setContent {
            MealRecordEditorScreen(
                merchant = profile(), existing = meal, nowEpochMillis = now, zoneId = zone,
                photoPort = FakePhotoPort(), onBack = {}, onSave = { saved = it },
            )
        }
        val art = composeRule.onNodeWithTag(FoodArtTags.image("food_b01_rice_bread_pandan"), useUnmergedTree = true)
        composeRule.onNode(hasContentDescription("回看图 1"), true).performScrollTo().assertIsDisplayed()
        art.assertDoesNotExist()
        composeRule.onNodeWithTag("meal_photo_delete_0").performScrollTo().performClick()
        composeRule.onNodeWithTag("meal_photo_delete_confirm").performClick()
        art.performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("save_meal_button").performScrollTo().performClick()
        val draft = requireNotNull(saved)
        assertThat(draft.photoPaths).isEmpty()
        assertThat(draft.itemNames).isEqualTo(meal.itemNames)
        assertThat(draft.merchantId).isEqualTo(meal.merchantId)
        assertThat(draft.paidPriceCents).isEqualTo(meal.paidPriceCents)
    }

    @Test
    fun editor_deleteChipAsksConfirm_cancelKeeps_confirmRemoves() {
        val record = editorRecord(listOf("/private/a.jpg", "/private/b.jpg"))
        var saved: MealRecordDraft? = null
        composeRule.setContent {
            MealRecordEditorScreen(
                merchant = profile(),
                existing = record,
                nowEpochMillis = now,
                zoneId = zone,
                photoPort = FakePhotoPort(),
                onBack = {},
                onSave = { saved = it },
                onDelete = {},
            )
        }

        composeRule.onNodeWithTag("meal_photo_delete_0").performScrollTo().performClick()
        composeRule.waitForTag("meal_photo_delete_dialog").assertIsDisplayed()
        composeRule.onNodeWithTag("meal_photo_delete_cancel").performClick()
        composeRule.waitForTag("meal_photo_0").assertIsDisplayed()
        composeRule.onNodeWithTag("meal_photo_1").assertIsDisplayed()

        composeRule.onNodeWithTag("meal_photo_delete_0").performClick()
        composeRule.onNodeWithTag("meal_photo_delete_confirm").performClick()
        // 原第一张已移除，剩余一张重排到索引 0，不再存在索引 1
        composeRule.onAllNodesWithTag("meal_photo_1").assertCountEquals(0)
        composeRule.onNodeWithTag("meal_photo_0").assertIsDisplayed()

        composeRule.onNodeWithTag("save_meal_button").performScrollTo().performClick()
        assertThat(requireNotNull(saved).photoPaths).containsExactly("/private/b.jpg")
    }

    private fun photo(): String {
        val file = File.createTempFile("meal", ".png").apply { deleteOnExit() }
        file.outputStream().use {
            Bitmap.createBitmap(12, 12, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG, 100, it)
        }
        return file.path
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun ledger_sameItemOnlyShowsOwnPhoto_andFallsBackForMissingCorruptAndUnknown() {
        val name = "限定".repeat(21) + "斑斓素米"
        val meal = TestFixtures.mealRecord(id = "fresh", itemNames = listOf(name), photoPaths = listOf(photo()))
        val corrupt = File.createTempFile("broken", ".png").apply { deleteOnExit(); writeText("broken") }
        val first = androidx.compose.runtime.mutableStateOf(meal.copy(photoPaths = emptyList()))
        val others = listOf(
            meal.copy(id = "missing", photoPaths = listOf("/missing.png")),
            meal.copy(id = "broken", photoPaths = listOf(corrupt.path)),
            meal.copy(id = "plain", photoPaths = emptyList()),
            TestFixtures.mealRecord(id = "unknown", merchantId = null, itemNames = listOf("111")),
        )
        composeRule.setContent {
            MealLedgerSection(listOf(first.value) + others, mapOf("m-1" to "吐司店"), zone, {})
        }
        fun row(id: String) = hasAnyAncestor(hasTestTag("ledger_record_$id"))
        val art = hasTestTag(FoodArtTags.image("food_b01_rice_bread_pandan"))
        composeRule.onNode(row("fresh") and art, true).assertIsDisplayed()
        composeRule.runOnIdle { first.value = meal }
        composeRule.onNode(row("fresh") and hasContentDescription("回看图 1"), true).assertIsDisplayed()
        composeRule.onNode(row("fresh") and art, true).assertDoesNotExist()
        for (id in listOf("missing", "broken", "plain")) {
            composeRule.onNode(row(id) and art, true).assertIsDisplayed()
        }
        composeRule.onNode(row("unknown") and hasTestTag(FoodArtTags.image("food_g01_plate")), true).assertIsDisplayed()
        composeRule.onNodeWithText("111", useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun dailyReceipt_usesOnlyIllustrationsAndKeepsTotals() {
        val meal = editorRecord(listOf(photo())).copy(itemNames = listOf("斑斓素米"))
        val second = meal.copy(id = "second", itemNames = listOf("111"), paidPriceCents = null)
        val date = java.time.Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        composeRule.setContent { MealLedgerSection(listOf(meal, second), mapOf("m-1" to "打卡商家"), zone, {}) }
        val receipt = hasAnyAncestor(hasTestTag("ledger_day_$date"))
        composeRule.onNode(receipt and hasTestTag(FoodArtTags.image("food_b01_rice_bread_pandan")), true).assertIsDisplayed()
        composeRule.onNode(receipt and hasTestTag(FoodArtTags.image("food_g01_plate")), true).assertIsDisplayed()
        composeRule.onNode(receipt and hasContentDescription("回看图 1"), true).assertDoesNotExist()
        composeRule.onNodeWithText("2 餐 · ¥18.50").assertIsDisplayed()
    }

    @Test
    fun ledger_tapThumbnailOpensPreview() {
        val record = TestFixtures.mealRecord(
            id = "r-ledger",
            merchantId = "m-1",
            photoPaths = listOf("/private/a.jpg", "/private/b.jpg"),
        )
        composeRule.setContent {
            MealLedgerSection(
                records = listOf(record),
                merchantNames = mapOf("m-1" to "打卡商家"),
                zoneId = zone,
                onEditRecord = {},
            )
        }

        composeRule.onNodeWithTag("${FoodArtTags.ledgerPhoto("r-ledger")}_0").performScrollTo().performClick()
        composeRule.waitForTag("photo_preview_dialog").assertIsDisplayed()
        composeRule.onNodeWithText("第 1 / 2 张").assertIsDisplayed()
        composeRule.onNodeWithTag("photo_preview_next").performClick()
        composeRule.waitForIdle()
        composeRule.waitForText("第 2 / 2 张").assertIsDisplayed()
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun merchantRecords_tapThumbnailOpensPreview() {
        val record = TestFixtures.mealRecord(
            id = "r-merchant",
            itemNames = listOf("斑斓素米"),
            merchantId = "m-1",
            photoPaths = listOf("/private/a.jpg"),
        )
        val insights = MealInsights.from("m-1", listOf(record))
        val suggestion = StanceSuggestion.from(
            com.campuseats.storage.MerchantStance.FAVORITE,
            record,
        )

        composeRule.setContent {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                MerchantRecordsSection(
                    profile = profile(),
                    records = listOf(record),
                    insights = insights,
                    suggestion = suggestion,
                    zoneId = zone,
                    onAddRecord = {},
                    onEditRecord = {},
                    onAcceptSuggestion = {},
                )
            }
        }

        composeRule.onNodeWithTag(FoodArtTags.image("food_b01_rice_bread_pandan"), useUnmergedTree = true)
            .performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("merchant_record_photo_0_0").performScrollTo().performClick()
        composeRule.waitForTag("photo_preview_dialog").assertIsDisplayed()
        composeRule.onNodeWithText("第 1 / 1 张").assertIsDisplayed()
    }

    @Test
    fun captureSourcePhoto_keptByDefault_isImportedAsFirstPhoto() {
        val port = FakePhotoPort()
        var saved: MealRecordDraft? = null
        val prefill = MealRecordDraft(
            merchantId = "m-1",
            itemNames = listOf("招牌菜A"),
            sourcePhotoUri = "content://screenshot/order-1.png",
        )
        composeRule.setContent {
            MealRecordEditorScreen(
                merchant = profile(),
                existing = null,
                nowEpochMillis = now,
                zoneId = zone,
                photoPort = port,
                prefill = prefill,
                onBack = {},
                onSave = { saved = it },
            )
        }

        composeRule.onNodeWithTag("meal_keep_source_photo").assertIsDisplayed()
        composeRule.onNodeWithTag("save_meal_button").performScrollTo().performClick()
        composeRule.waitForIdle()

        assertThat(port.importedUris).containsExactly("content://screenshot/order-1.png")
        val photos = requireNotNull(saved).photoPaths
        assertThat(photos).hasSize(1)
        assertThat(photos.first()).startsWith("/private/shot-")
    }

    @Test
    fun captureSourcePhoto_canceled_doesNotImport() {
        val port = FakePhotoPort()
        var saved: MealRecordDraft? = null
        val prefill = MealRecordDraft(
            merchantId = "m-1",
            itemNames = listOf("招牌菜A"),
            sourcePhotoUri = "content://screenshot/order-2.png",
        )
        composeRule.setContent {
            MealRecordEditorScreen(
                merchant = profile(),
                existing = null,
                nowEpochMillis = now,
                zoneId = zone,
                photoPort = port,
                prefill = prefill,
                onBack = {},
                onSave = { saved = it },
            )
        }

        composeRule.onNodeWithTag("meal_keep_source_photo").performClick()
        composeRule.onNodeWithTag("save_meal_button").performScrollTo().performClick()
        composeRule.waitForIdle()

        assertThat(port.importedUris).isEmpty()
        assertThat(requireNotNull(saved).photoPaths).isEmpty()
    }
}
