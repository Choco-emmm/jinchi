package com.campuseats.takeout

import com.campuseats.storage.ChannelPlatform
import com.google.common.truth.Truth.assertThat
import org.junit.Test

/**
 * 合成通知样例只用于本地规则行为回归；平台真实字段以真机脱敏样本为准，
 * 合成样例通过不代表平台实测通过（spec Testing Decisions）。
 */
class TakeoutNotificationParserTest {

    @Test
    fun `classifies accepted order with order id and merchant`() {
        val signal = TakeoutNotificationParser.classify(
            title = "东门轻食",
            text = "您的订单已接单，订单号 12345678，请耐心等待",
        )
        assertThat(signal.kind).isEqualTo(TakeoutSignalKind.ORDER_ACCEPTED)
        assertThat(signal.platformOrderId).isEqualTo("12345678")
        assertThat(signal.merchantName).isEqualTo("东门轻食")
    }

    @Test
    fun `classifies rider in transit`() {
        val signal = TakeoutNotificationParser.classify("东门轻食", "骑手已出发，正在配送")
        assertThat(signal.kind).isEqualTo(TakeoutSignalKind.DELIVERY_IN_TRANSIT)
    }

    @Test
    fun `classifies dropped at pickup locker and keeps pickup raw text`() {
        val signal = TakeoutNotificationParser.classify(
            title = "南门糖水铺",
            text = "您的外卖已放入南门外卖柜，请凭取餐码取餐",
        )
        assertThat(signal.kind).isEqualTo(TakeoutSignalKind.DROPPED_AT_PICKUP)
        assertThat(signal.pickupPointRaw).isEqualTo("南门外卖柜")
        assertThat(signal.merchantName).isEqualTo("南门糖水铺")
    }

    @Test
    fun `classifies delivered notice without pickup point`() {
        val signal = TakeoutNotificationParser.classify("东门轻食", "您的订单已送达")
        assertThat(signal.kind).isEqualTo(TakeoutSignalKind.DELIVERED_NOTICE)
    }

    @Test
    fun `classifies cancelled order`() {
        val signal = TakeoutNotificationParser.classify("东门轻食", "订单已取消，已退款")
        assertThat(signal.kind).isEqualTo(TakeoutSignalKind.CANCELLED)
    }

    @Test
    fun `classifies picked up confirmation`() {
        val signal = TakeoutNotificationParser.classify("东门轻食", "已取餐，感谢惠顾")
        assertThat(signal.kind).isEqualTo(TakeoutSignalKind.PICKED_UP)
    }

    @Test
    fun `unknown chatter stays unknown`() {
        val signal = TakeoutNotificationParser.classify("东门轻食", "今天天气不错")
        assertThat(signal.kind).isEqualTo(TakeoutSignalKind.UNKNOWN)
    }

    @Test
    fun `strips platform brand prefix from merchant name`() {
        val signal = TakeoutNotificationParser.classify("【美团外卖】北门粥铺", "已接单")
        assertThat(signal.merchantName).isEqualTo("北门粥铺")
    }

    @Test
    fun `taobao accepted order carries platform and strips brand prefix`() {
        val signal = TakeoutNotificationParser.classify(
            title = "【淘宝闪购】北门粥铺",
            text = "您的订单已接单，订单号 87654321",
            platform = ChannelPlatform.TAOBAO_SHANGOU,
        )
        assertThat(signal.kind).isEqualTo(TakeoutSignalKind.ORDER_ACCEPTED)
        assertThat(signal.platformOrderId).isEqualTo("87654321")
        assertThat(signal.merchantName).isEqualTo("北门粥铺")
        assertThat(signal.platform).isEqualTo(ChannelPlatform.TAOBAO_SHANGOU)
    }

    @Test
    fun `taobao dropped and cancelled notices classify separately`() {
        val dropped = TakeoutNotificationParser.classify(
            title = "【淘宝闪购】奶茶店",
            text = "您的外卖已放入南门取餐架，请凭取餐码取餐",
            platform = ChannelPlatform.TAOBAO_SHANGOU,
        )
        assertThat(dropped.kind).isEqualTo(TakeoutSignalKind.DROPPED_AT_PICKUP)
        assertThat(dropped.pickupPointRaw).isEqualTo("南门取餐架")
        assertThat(dropped.platform).isEqualTo(ChannelPlatform.TAOBAO_SHANGOU)

        val cancelled = TakeoutNotificationParser.classify(
            title = "【淘宝闪购】奶茶店",
            text = "订单已取消，已退款",
            platform = ChannelPlatform.TAOBAO_SHANGOU,
        )
        assertThat(cancelled.kind).isEqualTo(TakeoutSignalKind.CANCELLED)
        assertThat(cancelled.platform).isEqualTo(ChannelPlatform.TAOBAO_SHANGOU)
    }

    @Test
    fun `signal defaults to meituan for backward compatibility`() {
        val signal = TakeoutNotificationParser.classify("东门轻食", "商家已接单")
        assertThat(signal.platform).isEqualTo(ChannelPlatform.MEITUAN)
    }
}
