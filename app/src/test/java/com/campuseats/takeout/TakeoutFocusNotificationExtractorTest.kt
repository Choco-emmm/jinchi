package com.campuseats.takeout

import com.campuseats.core.PlatformPackages
import com.campuseats.notify.NotificationSnapshot
import com.google.common.truth.Truth.assertThat
import org.junit.Test

class TakeoutFocusNotificationExtractorTest {

    @Test
    fun extractsXiaomiHyperOsParamV2AndSkipsVisualMetadata() {
        val payload = """
            {
              "param_v2": {
                "business": "delivery",
                "orderId": "20261227000199",
                "timeout": 720,
                "enableFloat": true,
                "aodTitle": "预计12:30送达",
                "aodPic": "miui.focus.pic_aod",
                "baseInfo": {
                  "type": 1,
                  "title": "骑手正在送餐",
                  "content": "距您500米，预计12:30送达",
                  "colorTitle": "#FF6600"
                },
                "hintInfo": {
                  "type": 1,
                  "title": "订单配送中"
                },
                "param_island": {
                  "islandProperty": 1,
                  "bigIslandArea": {
                    "imageTextInfoLeft": {
                      "type": 1,
                      "textInfo": {
                        "title": "美团外卖",
                        "content": "送餐中"
                      }
                    }
                  },
                  "smallIslandArea": {
                    "textInfo": {
                      "title": "距您500米"
                    }
                  }
                }
              }
            }
        """.trimIndent()

        val extracted = TakeoutFocusNotificationExtractor.extract(payload)
        assertThat(extracted).isNotNull()
        assertThat(extracted!!.business).isEqualTo("delivery")
        assertThat(extracted.orderId).isEqualTo("20261227000199")
        assertThat(extracted.isCancelled).isFalse()
        assertThat(extracted.title).isEqualTo("骑手正在送餐")
        assertThat(extracted.content).isEqualTo("距您500米，预计12:30送达")
        assertThat(extracted.hintTitle).isEqualTo("订单配送中")
        assertThat(extracted.aodTitle).isEqualTo("预计12:30送达")
        assertThat(extracted.combinedText).contains("骑手正在送餐")
        assertThat(extracted.combinedText).contains("距您500米，预计12:30送达")
        assertThat(extracted.diagnosticFields.keys).doesNotContain("baseInfo.colorTitle")
        assertThat(extracted.diagnosticFields.keys).doesNotContain("aodPic")
        assertThat(extracted.diagnosticFields.values).doesNotContain("#FF6600")
        assertThat(extracted.diagnosticFields.values).doesNotContain("miui.focus.pic_aod")
    }

    @Test
    fun malformedJsonFallsBackToRawTextAndBlankReturnsNull() {
        assertThat(TakeoutFocusNotificationExtractor.extract(null)).isNull()
        assertThat(TakeoutFocusNotificationExtractor.extract("   ")).isNull()

        val fallback = TakeoutFocusNotificationExtractor.extract("not-json 商家已接单")
        assertThat(fallback).isNotNull()
        assertThat(fallback!!.combinedText).isEqualTo("not-json 商家已接单")
        assertThat(fallback.diagnosticFields["raw"]).isEqualTo("not-json 商家已接单")
    }

    @Test
    fun resolveEffectiveTitleAndBodyStripsMeituanPlaceholderWhenFocusTextExists() {
        val snapshot = NotificationSnapshot(
            packageName = PlatformPackages.MEITUAN,
            channelId = "mipush|com.sankuai.meituan|102328",
            category = null,
            title = "您的外卖订单正在进行中",
            text = "您可前往订单详情页查看具体进展",
            key = "k1",
            tag = null,
            id = 1,
            postTimeMillis = 1L,
            liveFocusPayload = """{"param_v2":{"business":"delivery","baseInfo":{"title":"外卖已送达","content":"请前往南门取餐点"}}}""",
        )

        val (effectiveTitle, effectiveBody) = TakeoutFocusNotificationExtractor.resolveEffectiveTitleAndBody(snapshot)
        assertThat(effectiveTitle).isEqualTo("外卖已送达")
        assertThat(effectiveBody).contains("外卖已送达")
        assertThat(effectiveBody).contains("请前往南门取餐点")
        assertThat(effectiveBody).doesNotContain("您可前往订单详情页查看具体进展")
        assertThat(effectiveBody).doesNotContain("您的外卖订单正在进行中")
    }

    @Test
    fun extractsMerchantCandidateFromRealMeituanTopLevelParamV2() {
        val payload = """
            {
              "param_v2": {
                "orderId": "1234567890123456789",
                "title": "预计17:10-17:30送达",
                "content": "Fresh Box波奇饭·沙拉•减脂•健身餐（大学城店）",
                "desc1": "商品配送中",
                "param_island": {
                  "bigIslandArea": {
                    "imageTextInfoLeft": { "textInfo": { "title": "配送中" } },
                    "textInfo": { "title": "17:30", "content": "送达" }
                  }
                }
              }
            }
        """.trimIndent()
        val extracted = TakeoutFocusNotificationExtractor.extract(payload)!!
        assertThat(extracted.merchantCandidate).isEqualTo("Fresh Box波奇饭·沙拉•减脂•健身餐（大学城店）")
        assertThat(extracted.orderId).isEqualTo("1234567890123456789")

        val snap = NotificationSnapshot(
            packageName = PlatformPackages.MEITUAN,
            channelId = "mipush|com.sankuai.meituan|102328",
            category = null,
            title = "您的外卖订单正在进行中",
            text = "您可前往订单详情页查看具体进展",
            key = "k-real",
            tag = null,
            id = 1,
            postTimeMillis = 1L,
            liveFocusPayload = payload,
        )
        val (effectiveTitle, effectiveBody) = TakeoutFocusNotificationExtractor.resolveEffectiveTitleAndBody(snap)
        assertThat(effectiveTitle).isEqualTo("Fresh Box波奇饭·沙拉•减脂•健身餐（大学城店）")
        assertThat(effectiveBody).contains("商品配送中")
    }
}
