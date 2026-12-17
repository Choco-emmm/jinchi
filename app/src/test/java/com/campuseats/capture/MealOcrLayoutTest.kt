package com.campuseats.capture

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class MealOcrLayoutTest {
    @Test fun alignsPricesEvenWhenMlKitReturnsTheAmountColumnFirst() {
        val lines = listOf(
            BillLine("¥20", 230, 90, 18), BillLine("¥16.50", 230, 150, 18),
            BillLine("测试餐厅 >", 50, 30, 18), BillLine("已完成", 50, 60, 18),
            BillLine("鸡腿饭", 50, 92, 18), BillLine("实付", 50, 151, 18),
        )
        val order = BillParser.parse(readBillLines(lines)).orders.single()
        assertThat(order.itemNames).containsExactly("鸡腿饭")
        assertThat(order.paidPriceCents).isEqualTo(1650L)
    }

    @Test fun singleColumnRestoresOrderAfterQuarterTurn() {
        val labels = listOf("测试餐厅 >", "已完成", "鸡腿饭", "实付 ¥12")
        for (quarter in 0..3) {
            val lines = labels.mapIndexed { i, label ->
                val v = 30 * i
                when (quarter) {
                    0 -> BillLine(label, 0, v, 18, 0)
                    1 -> BillLine(label, -v, 0, 18, 1)
                    2 -> BillLine(label, 0, -v, 18, 2)
                    else -> BillLine(label, v, 0, 18, 3)
                }
            }
            assertThat(readBillLines(lines.reversed())).isEqualTo(labels.joinToString("\n"))
        }
    }
}
