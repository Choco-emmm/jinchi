package com.campuseats.ui.groupbuy

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import com.campuseats.order.OrderPrefill
import com.campuseats.order.OrderPrefillItem
import com.campuseats.order.OrderRecognition
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class OrderEditorImagesUiTest {
    @get:Rule val compose = createComposeRule()
    private val fields = OrderEditorFields(null)
    private val first = OrderRecognition(
        imagePath = "first",
        rawText = "",
        redactedText = "",
        redactedFieldCount = 0,
        offline = OrderPrefill(),
        aiPrefill = OrderPrefill(
            items = listOf(OrderPrefillItem("贝果", 1, 800), OrderPrefillItem("抹茶170G", 2, 1200)),
            totalPaidCents = 3200,
        ),
    )

    private fun showItems() {
        compose.setContent {
            MaterialTheme {
                Column(Modifier.verticalScroll(rememberScrollState())) { OrderEditorItems(fields) }
            }
        }
    }

    @Test
    fun blankRecognitionTextHidesRawOcrButton() {
        fields.applyRecognition(first.copy(rawText = "订单原文"))
        showItems()
        compose.onNodeWithText("展开 OCR 原文").assertExists()
        for (raw in listOf("", "  \n")) {
            compose.runOnIdle { fields.applyRecognition(first.copy(rawText = raw)) }
            compose.onNodeWithText("展开 OCR 原文").assertDoesNotExist()
            compose.onNodeWithTag("order_toggle_raw_ocr").assertDoesNotExist()
        }
    }

    @Test
    fun secondScreenshotAppendsOnlyNewRowsAndKeepsFirstQuantityAndTotal() {
        fields.applyRecognition(first)
        showItems()
        val second = first.copy(
            imagePath = "second",
            aiPrefill = OrderPrefill(
                items = listOf(OrderPrefillItem(" 抹茶170g ", 1, 1200), OrderPrefillItem("燕麦球", 1, 600)),
                totalPaidCents = 1800,
                origin = "杭州",
            ),
        )
        compose.runOnIdle { fields.applyRecognition(second) }
        compose.onNodeWithTag("order_item_name_0").assertTextContains("贝果")
        compose.onNodeWithTag("order_item_name_1").assertTextContains("抹茶170G")
        compose.onNodeWithTag("order_item_qty_1").assertTextContains("2")
        compose.onNodeWithTag("order_item_name_2").assertTextContains("燕麦球")
        compose.onNodeWithTag("order_item_name_3").assertDoesNotExist()
        compose.runOnIdle {
            assertThat(fields.scanStatusHint).isEqualTo("已追加 1 项商品，请核对")
            assertThat(fields.totalText).isEqualTo(com.campuseats.core.Money.formatYuanPlain(3200L))
            assertThat(fields.origin).isEqualTo("杭州")
            fields.applyRecognition(second)
            assertThat(fields.scanStatusHint).isEqualTo("未发现新商品（已自动去重），请核对")
        }
    }
}
