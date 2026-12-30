package com.campuseats.order

import com.campuseats.storage.CourierType
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import java.time.LocalDate

class OrderScreenshotParsingTest {

    @Test
    fun cleansTagsAndPunctuationButKeepsSpecificationsAndNonemptyFallback() {
        assertThat(cleanOrderItemName("【新品】、抹茶   [燕麦球]—")).isEqualTo("抹茶 燕麦球")
        assertThat(cleanOrderItemName("[2盒]限时优惠")).isEqualTo("2盒")
        assertThat(cleanOrderItemName("「贝果」")).isEqualTo("贝果")
        assertThat(cleanOrderItemName("『咖啡面包』香气浓郁")).isEqualTo("咖啡面包")
        assertThat(cleanOrderItemName("  【】  ")).isEqualTo("【】")
    }

    @Test
    fun aiKeepsProductAndWeightWithoutTrailingCopy() {
        val parsed = requireNotNull(OrderAiResultParser.parse(
            """{"items":[{"name":"【黑芝麻酸奶南瓜蛋黄肉松170g】醇香黑芝麻...","quantity":2,"unitPriceCents":1500}]}""",
            LocalDate.of(2026, 1, 1),
        ))
        assertThat(parsed.items).containsExactly(OrderPrefillItem("黑芝麻酸奶南瓜蛋黄肉松170g", 2, 1500))
    }

    @Test
    fun offlineCleansBothQuantityFormatsBeforeReturningItems() {
        val parsed = OrderOfflineParser.parse(
            "【酸奶贝果170g】香甜可口 x2 ¥12.00\n[新品]抹茶燕麦球 1份 ￥8",
            LocalDate.of(2026, 1, 1),
        )
        assertThat(parsed.items).containsExactly(
            OrderPrefillItem("酸奶贝果170g", 2, 1200),
            OrderPrefillItem("抹茶燕麦球", 1, 800),
        ).inOrder()
    }

    @Test
    fun missingOrContradictorySpecDoesNotDropOrEnrichPurchaseLines() {
        val parsed = requireNotNull(OrderAiResultParser.parse(
            """{"items":[
                {"name":"111","unitPriceCents":100,"foodType":"米堡","flavor":"青苹果"},
                {"name":"222","unitPriceCents":200,"foodType":"米堡","flavor":"青苹果","specText":"芒果米堡"},
                {"name":"333","unitPriceCents":300,"specText":"米堡"}
            ]}""",
            LocalDate.of(2026, 1, 1),
        ))
        assertThat(parsed.items).containsExactly(
            OrderPrefillItem("111", 1, 100),
            OrderPrefillItem("222", 1, 200),
            OrderPrefillItem("333", 1, 300),
        ).inOrder()
    }

    @Test
    fun sameNameAndQuantityDoNotMergePurchaseLinesAtDifferentPrices() {
        val parsed = OrderOfflineParser.parse(
            "贝果 x2 ¥12.00\n贝果 x2 ¥15.00",
            LocalDate.of(2026, 1, 1),
        )

        assertThat(parsed.items.map { it.unitPriceCents }).containsExactly(1200L, 1500L).inOrder()
    }

    @Test
    fun offlineParserReadsItemsTotalDateCourierAndOrigin() {
        val text = """
            吐司 x2 ¥13.80
            碱水结 3份 ¥8.5
            实付 ¥44.00
            发货 2025-10-12
            顺丰冷链
            发货地：杭州
            店铺名称：麦香面包坊
        """.trimIndent()

        val prefill = OrderOfflineParser.parse(text, today = LocalDate.of(2025, 10, 1))

        assertThat(prefill.items).hasSize(2)
        assertThat(prefill.items[0].name).isEqualTo("吐司")
        assertThat(prefill.items[0].quantity).isEqualTo(2)
        assertThat(prefill.items[0].unitPriceCents).isEqualTo(1380L)
        assertThat(prefill.items[1].name).isEqualTo("碱水结")
        assertThat(prefill.items[1].quantity).isEqualTo(3)
        assertThat(prefill.items[1].unitPriceCents).isEqualTo(850L)
        assertThat(prefill.totalPaidCents).isEqualTo(4400L)
        assertThat(prefill.shipDateEpochDay).isEqualTo(LocalDate.of(2025, 10, 12).toEpochDay())
        assertThat(prefill.courier).isEqualTo(CourierType.SF_EXPRESS_COLD)
        assertThat(prefill.origin).isEqualTo("杭州")
        assertThat(prefill.merchantName).isEqualTo("麦香面包坊")
    }

    @Test
    fun offlineParserRollsShortShipDateIntoNextYear() {
        val prefill = OrderOfflineParser.parse(
            "可颂 x1 ¥9.9\n发货 3-2",
            today = LocalDate.of(2025, 12, 20),
        )

        assertThat(prefill.shipDateEpochDay).isEqualTo(LocalDate.of(2026, 3, 2).toEpochDay())
    }

    @Test
    fun offlineParserReturnsEmptyWhenNothingRecognizable() {
        val prefill = OrderOfflineParser.parse("今晚八点前截单，记得私聊我", today = LocalDate.of(2025, 10, 1))

        assertThat(prefill.items).isEmpty()
        assertThat(prefill.totalPaidCents).isNull()
        assertThat(prefill.shipDateEpochDay).isNull()
        assertThat(prefill.courier).isNull()
        assertThat(prefill.origin).isNull()
        assertThat(prefill.merchantName).isNull()
        assertThat(prefill.isEmpty).isTrue()
    }

    @Test
    fun aiParserAcceptsFencedJsonAndConvertsYuanTotal() {
        val raw = """
            好的，结果如下：
            ```json
            {"items":[{"name":"吐司","unitPriceCents":1380}],"totalYuan":27.6,
             "shipDate":"10-12","courier":"顺丰冷链","origin":"杭州","merchantName":"麦香面包坊"}
            ```
        """.trimIndent()

        val prefill = OrderAiResultParser.parse(raw, today = LocalDate.of(2025, 10, 1))

        assertThat(prefill).isNotNull()
        requireNotNull(prefill)
        assertThat(prefill.items.single().quantity).isEqualTo(1)
        assertThat(prefill.items.single().unitPriceCents).isEqualTo(1380L)
        assertThat(prefill.totalPaidCents).isEqualTo(2760L)
        assertThat(prefill.shipDateEpochDay).isEqualTo(LocalDate.of(2025, 10, 12).toEpochDay())
        assertThat(prefill.courier).isEqualTo(CourierType.SF_EXPRESS_COLD)
        assertThat(prefill.origin).isEqualTo("杭州")
        assertThat(prefill.merchantName).isEqualTo("麦香面包坊")
    }

    @Test
    fun aiParserCanReturnMerchantSuggestionWithoutInventingItems() {
        val parsed = OrderAiResultParser.parse("""{"merchantName":"麦香面包坊"}""", today)

        assertThat(parsed).isNotNull()
        assertThat(requireNotNull(parsed).merchantName).isEqualTo("麦香面包坊")
        assertThat(requireNotNull(parsed).items).isEmpty()
    }

    @Test
    fun aiParserMapsBareCourierCompanyNames() {
        val raw = """{"items":[{"name":"盐可颂","quantity":1,"unitPriceCents":1200}],"courier":"中通"}"""

        val prefill = OrderAiResultParser.parse(raw, today)

        assertThat(prefill).isNotNull()
        assertThat(requireNotNull(prefill).courier).isEqualTo(CourierType.STANDARD)
    }

    @Test
    fun aiParserRejectsJsonWithoutItemsOrTotal() {
        assertThat(OrderAiResultParser.parse("""{"courier":"顺丰"}""", today)).isNull()
        assertThat(OrderAiResultParser.parse("抱歉我不确定这张图", today)).isNull()
    }

    private val today: LocalDate = LocalDate.of(2025, 10, 1)
}
