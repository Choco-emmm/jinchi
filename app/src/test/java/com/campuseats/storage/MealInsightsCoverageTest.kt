package com.campuseats.storage

import com.campuseats.testutil.TestFixtures
import com.google.common.truth.Truth.assertThat
import org.junit.Test

/**
 * B08 记录分区价格覆盖：金额缺失时必须明确说明参考价基于多少条有价记录，
 * 不能把未录价的记录按 0 元计入；全量有价或全无价时不重复提示。
 */
class MealInsightsCoverageTest {

    private fun record(id: String, price: Long?) = TestFixtures.makeMealRecord(
        id = id,
        merchantId = "m-1",
        paidPriceCents = price,
    )

    @Test
    fun mixedPricedRecords_reportPricedCountAndCoverageNote() {
        val insights = MealInsights.from(
            "m-1",
            listOf(record("r-1", 1200), record("r-2", null), record("r-3", 1380)),
        )

        assertThat(insights.totalRecords).isEqualTo(3)
        assertThat(insights.pricedRecordCount).isEqualTo(2)
        assertThat(insights.coverageNote).isEqualTo("基于 2 条有价记录（共 3 条）")
    }

    @Test
    fun allPricedRecords_omitCoverageNote() {
        val insights = MealInsights.from(
            "m-1",
            listOf(record("r-1", 1200), record("r-2", 1380)),
        )

        assertThat(insights.pricedRecordCount).isEqualTo(2)
        assertThat(insights.coverageNote).isNull()
    }

    @Test
    fun noPricedRecords_pricedCountStaysZeroAndNoPriceBasisNote() {
        val insights = MealInsights.from(
            "m-1",
            listOf(record("r-1", null), record("r-2", null)),
        )

        assertThat(insights.totalRecords).isEqualTo(2)
        assertThat(insights.pricedRecordCount).isEqualTo(0)
        assertThat(insights.coverageNote).isNull()
    }
}
