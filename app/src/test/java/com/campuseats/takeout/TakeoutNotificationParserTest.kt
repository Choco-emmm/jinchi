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

    @Test
    fun `rider pickup stays in transit and never triggers user picked up`() {
        val signal = TakeoutNotificationParser.classify(
            title = "东门轻食",
            text = "订单号12345678 骑手已取餐，正在配送",
        )
        assertThat(signal.kind).isEqualTo(TakeoutSignalKind.DELIVERY_IN_TRANSIT)
        assertThat(signal.platformOrderId).isEqualTo("12345678")
    }

    @Test
    fun `prospective locker mention and locker guide do not create awaiting pickup`() {
        val prospective = TakeoutNotificationParser.classify(
            title = "东门轻食",
            text = "订单号12345678 骑手正在配送，预计放入东区外卖柜",
        )
        assertThat(prospective.kind).isEqualTo(TakeoutSignalKind.DELIVERY_IN_TRANSIT)
        assertThat(prospective.pickupPointRaw).isNull()

        val guide = TakeoutNotificationParser.classify(
            title = "美团外卖",
            text = "外卖柜使用指南，一键开柜更方便",
        )
        assertThat(guide.kind).isEqualTo(TakeoutSignalKind.UNKNOWN)
        assertThat(guide.merchantName).isNull()
    }

    @Test
    fun `locker drop keeps cabinet label and strips pickup code credential`() {
        val signal = TakeoutNotificationParser.classify(
            title = "东门轻食",
            text = "订单号12345678 已放入东区外卖柜 A12，取餐码 8899",
        )
        assertThat(signal.kind).isEqualTo(TakeoutSignalKind.DROPPED_AT_PICKUP)
        assertThat(signal.pickupPointRaw).isEqualTo("东区外卖柜 A12")
    }

    @Test
    fun `direct dropoff arrival extracts pickup point and classifies delivered notice`() {
        val signal = TakeoutNotificationParser.classify(
            title = "东门轻食",
            text = "外卖已到达，请前往南门取餐点取餐",
        )
        assertThat(signal.kind).isEqualTo(TakeoutSignalKind.DELIVERED_NOTICE)
        assertThat(signal.pickupPointRaw).isEqualTo("南门取餐点")
    }

    @Test
    fun `partial refund and compensation do not classify as full cancellation`() {
        val partial = TakeoutNotificationParser.classify("东门轻食", "订单号12345678 部分退款已到账")
        assertThat(partial.kind).isNotEqualTo(TakeoutSignalKind.CANCELLED)

        val comp = TakeoutNotificationParser.classify("东门轻食", "慢必赔红包已退款至账户")
        assertThat(comp.kind).isNotEqualTo(TakeoutSignalKind.CANCELLED)
    }

    @Test
    fun `status only title does not become merchant name`() {
        val signal = TakeoutNotificationParser.classify("订单配送中", "骑手已取餐，正在为您配送")
        assertThat(signal.kind).isEqualTo(TakeoutSignalKind.DELIVERY_IN_TRANSIT)
        assertThat(signal.merchantName).isNull()
    }

    @Test
    fun `rider change titles do not become merchant name`() {
        listOf("骑手变更", "更换骑手", "骑手改派", "配送员变更", "骑手转单").forEach { title ->
            val signal = TakeoutNotificationParser.classify(title, "为您继续配送")
            assertThat(signal.kind).isEqualTo(TakeoutSignalKind.DELIVERY_IN_TRANSIT)
            assertThat(signal.merchantName).isNull()
        }
    }

    @Test
    fun `taobao ignores ordinary e-commerce parcel notices without takeout cues`() {
        listOf(
            "【订单物流】" to "您的包裹已放入菜鸟驿站，请凭取件码取件",
            "淘宝" to "顺丰快递已放入丰巢快递柜",
            "【订单物流】" to "您的快递已到达南门菜鸟驿站",
        ).forEach { (title, text) ->
            val signal = TakeoutNotificationParser.classify(
                title = title,
                text = text,
                platform = ChannelPlatform.TAOBAO_SHANGOU,
            )
            assertThat(signal.kind).isEqualTo(TakeoutSignalKind.UNKNOWN)
        }

        val flashBuyDrop = TakeoutNotificationParser.classify(
            title = "【淘宝闪购】奶茶店",
            text = "您的外卖已放入南门取餐架",
            platform = ChannelPlatform.TAOBAO_SHANGOU,
        )
        assertThat(flashBuyDrop.kind).isEqualTo(TakeoutSignalKind.DROPPED_AT_PICKUP)
        assertThat(flashBuyDrop.pickupPointRaw).isEqualTo("南门取餐架")
    }
}
