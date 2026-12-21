package com.campuseats.parser

import com.campuseats.testutil.FakeClock
import com.google.common.truth.Truth.assertThat
import org.junit.Test

/** 纯履约拦截边界：地点词「外卖柜」不能单独把带取餐指引的开团公告判成到货通知。 */
class FulfillmentNoticeDetectorTest {

    private val clock = FakeClock(1_760_000_000_000L)

    @Test
    fun pickupGuideMentioningLockerAloneIsNotPureFulfillment() {
        val text = "@所有人 轻食只有午餐有哦❗ 早餐配送7点30-45华工→广工❗ 午餐❗，11:30-11:45左右 " +
            "⭐群里发送达图片 ⭐面包常温密封保存2天~ ⭐明天暂无豆浆 " +
            "⭐【自提点商品区拍学校/外卖柜】，其他校门【结算选外送】⭐明天晚餐:咖喱鸡"

        assertThat(FulfillmentNoticeDetector.isPureFulfillment(text, clock)).isFalse()
    }

    @Test
    fun lockerWithPickupContextRemainsPureFulfillment() {
        assertThat(FulfillmentNoticeDetector.isPureFulfillment("已放外卖柜，取餐码 1234", clock)).isTrue()
        assertThat(
            FulfillmentNoticeDetector.isPureFulfillment("@所有人 三饭已存黄色美团外卖柜，下单手机尾号取餐", clock),
        ).isTrue()
    }

    @Test
    fun lockerLocationAloneIsNotFulfillmentSignal() {
        assertThat(FulfillmentNoticeDetector.isPureFulfillment("外卖柜在二饭旁边", clock)).isFalse()
    }
}