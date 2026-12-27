package com.campuseats.takeout

import com.campuseats.storage.ChannelPlatform
import com.campuseats.storage.MealSlot
import com.google.common.truth.Truth.assertThat
import org.junit.Test

class TakeoutOrderStateMachineTest {

    private var idCounter = 0
    private fun nextId(): String = "order-${idCounter++}"

    private fun signal(
        kind: TakeoutSignalKind,
        orderId: String? = null,
        merchant: String? = "东门轻食",
        pickup: String? = null,
    ) = TakeoutParsedSignal(kind, orderId, merchant, pickup)

    private fun accept(orderId: String? = "12345678") =
        signal(TakeoutSignalKind.ORDER_ACCEPTED, orderId)

    @Test
    fun `happy path accepted to dropped to picked up keeps a single todo`() {
        // 11:30 接单 → 11:50 入南门柜 → 12:10 确认取走，全程最多一条待办。
        val accepted = TakeoutOrderStateMachine.apply(null, accept(), 1_000, ::nextId)
        assertThat(accepted).isInstanceOf(TakeoutApplyResult.Created::class.java)
        val first = (accepted as TakeoutApplyResult.Created).order
        assertThat(first.status).isEqualTo(TakeoutOrderStatus.PENDING_DELIVERY)
        assertThat(first.acceptedAtEpochMillis).isEqualTo(1_000)

        val dropped = TakeoutOrderStateMachine.apply(
            first,
            signal(TakeoutSignalKind.DROPPED_AT_PICKUP, "12345678", pickup = "南门外卖柜"),
            2_000,
            ::nextId,
        )
        val second = (dropped as TakeoutApplyResult.Updated).order
        assertThat(second.status).isEqualTo(TakeoutOrderStatus.AWAITING_PICKUP)
        assertThat(second.pickupPointRaw).isEqualTo("南门外卖柜")
        assertThat(second.droppedAtEpochMillis).isEqualTo(2_000)
        assertThat(second.id).isEqualTo(first.id)

        val pickedNotification = TakeoutOrderStateMachine.apply(
            second,
            signal(TakeoutSignalKind.PICKED_UP, "12345678"),
            3_000,
            ::nextId,
        )
        // ADR-0030：任何平台通知不自动置为本人已拿到终态，需由用户在首页手动点击我拿到了确认。
        assertThat(pickedNotification).isInstanceOf(TakeoutApplyResult.NoChange::class.java)
        assertThat(second.status).isEqualTo(TakeoutOrderStatus.AWAITING_PICKUP)
    }

    @Test
    fun `delivered notice on active order advances to awaiting pickup`() {
        val first = (TakeoutOrderStateMachine.apply(null, accept(), 1_000, ::nextId)
            as TakeoutApplyResult.Created).order
        val delivered = TakeoutOrderStateMachine.apply(
            first,
            signal(TakeoutSignalKind.DELIVERED_NOTICE, "12345678", pickup = "南门取餐点"),
            2_000,
            ::nextId,
        )
        val updated = (delivered as TakeoutApplyResult.Updated).order
        assertThat(updated.status).isEqualTo(TakeoutOrderStatus.AWAITING_PICKUP)
        assertThat(updated.pickupPointRaw).isEqualTo("南门取餐点")
        assertThat(updated.droppedAtEpochMillis).isEqualTo(2_000)
    }

    @Test
    fun `duplicate accepted receipt does not create a second order`() {
        val first = (TakeoutOrderStateMachine.apply(null, accept(), 1_000, ::nextId)
            as TakeoutApplyResult.Created).order
        val second = TakeoutOrderStateMachine.apply(first, accept(), 1_010, ::nextId)
        assertThat(second).isInstanceOf(TakeoutApplyResult.Updated::class.java)
        assertThat((second as TakeoutApplyResult.Updated).order.id).isEqualTo(first.id)
    }

    @Test
    fun `two orders from same store are tracked separately by reliable order id`() {
        val first = (TakeoutOrderStateMachine.apply(
            null, accept("11111111"), 1_000, ::nextId,
        ) as TakeoutApplyResult.Created).order
        val second = (TakeoutOrderStateMachine.apply(
            null, accept("22222222"), 1_010, ::nextId,
        ) as TakeoutApplyResult.Created).order
        assertThat(first.platformOrderId).isEqualTo("11111111")
        assertThat(second.platformOrderId).isEqualTo("22222222")
        assertThat(first.id).isNotEqualTo(second.id)
    }

    @Test
    fun `cancelled terminal blocks late resurrection messages`() {
        val active = (TakeoutOrderStateMachine.apply(null, accept(), 1_000, ::nextId)
            as TakeoutApplyResult.Created).order
        val cancelled = TakeoutOrderStateMachine.apply(
            active, signal(TakeoutSignalKind.CANCELLED), 1_100, ::nextId,
        )
        val terminal = (cancelled as TakeoutApplyResult.Updated).order
        assertThat(terminal.status).isEqualTo(TakeoutOrderStatus.CANCELLED)

        // 取消后迟到的入柜 / 接单消息不得复活。
        val lateDropped = TakeoutOrderStateMachine.apply(
            terminal, signal(TakeoutSignalKind.DROPPED_AT_PICKUP, pickup = "南门外卖柜"),
            1_200, ::nextId,
        )
        assertThat(lateDropped).isInstanceOf(TakeoutApplyResult.NoChange::class.java)
        assertThat((lateDropped as TakeoutApplyResult.NoChange).reason).contains("终态")
        val lateAccepted = TakeoutOrderStateMachine.apply(
            terminal, accept(), 1_300, ::nextId,
        )
        assertThat(lateAccepted).isInstanceOf(TakeoutApplyResult.NoChange::class.java)
    }

    @Test
    fun `picked up terminal blocks late accepted and delivered messages`() {
        val active = (TakeoutOrderStateMachine.apply(null, accept(), 1_000, ::nextId)
            as TakeoutApplyResult.Created).order
        val picked = active.copy(
            status = TakeoutOrderStatus.PICKED_UP,
            pickedUpAtEpochMillis = 1_100,
        )

        val late = TakeoutOrderStateMachine.apply(
            picked, signal(TakeoutSignalKind.DELIVERED_NOTICE), 1_200, ::nextId,
        )
        assertThat(late).isInstanceOf(TakeoutApplyResult.NoChange::class.java)
        assertThat(picked.status).isEqualTo(TakeoutOrderStatus.PICKED_UP)
    }

    @Test
    fun `out of order dropped first then accepted does not downgrade status`() {
        val dropped = TakeoutOrderStateMachine.apply(
            null,
            signal(TakeoutSignalKind.DROPPED_AT_PICKUP, "12345678", pickup = "南门外卖柜"),
            1_000,
            ::nextId,
        )
        val first = (dropped as TakeoutApplyResult.Created).order
        assertThat(first.status).isEqualTo(TakeoutOrderStatus.AWAITING_PICKUP)

        val accepted = TakeoutOrderStateMachine.apply(
            first, accept(), 1_010, ::nextId,
        )
        val second = (accepted as TakeoutApplyResult.Updated).order
        assertThat(second.status).isEqualTo(TakeoutOrderStatus.AWAITING_PICKUP)
        assertThat(second.acceptedAtEpochMillis).isEqualTo(1_010)
    }

    @Test
    fun `first delivered-only message suggests meal record but creates no order`() {
        val result = TakeoutOrderStateMachine.apply(
            null, signal(TakeoutSignalKind.DELIVERED_NOTICE), 1_000, ::nextId,
        )
        assertThat(result).isInstanceOf(TakeoutApplyResult.MealRecordSuggested::class.java)
    }

    @Test
    fun `delivery in transit can backfill an accepted order`() {
        val result = TakeoutOrderStateMachine.apply(
            null, signal(TakeoutSignalKind.DELIVERY_IN_TRANSIT, "12345678"), 1_000, ::nextId,
        )
        val order = (result as TakeoutApplyResult.Created).order
        assertThat(order.status).isEqualTo(TakeoutOrderStatus.PENDING_DELIVERY)
        assertThat(order.platform).isEqualTo(ChannelPlatform.MEITUAN)
    }

    @Test
    fun `taobao accepted order keeps the taobao platform`() {
        val result = TakeoutOrderStateMachine.apply(
            null,
            TakeoutParsedSignal(
                TakeoutSignalKind.ORDER_ACCEPTED,
                "87654321",
                "北门粥铺",
                platform = ChannelPlatform.TAOBAO_SHANGOU,
            ),
            1_000,
            ::nextId,
        )
        val order = (result as TakeoutApplyResult.Created).order
        assertThat(order.platform).isEqualTo(ChannelPlatform.TAOBAO_SHANGOU)
        assertThat(order.status).isEqualTo(TakeoutOrderStatus.PENDING_DELIVERY)
    }

    @Test
    fun `dropped evidence backfills an order awaiting pickup`() {
        val result = TakeoutOrderStateMachine.apply(
            null,
            signal(TakeoutSignalKind.DROPPED_AT_PICKUP, "12345678", pickup = "南门外卖柜"),
            1_000,
            ::nextId,
        )
        val order = (result as TakeoutApplyResult.Created).order
        assertThat(order.status).isEqualTo(TakeoutOrderStatus.AWAITING_PICKUP)
        assertThat(order.pickupPointRaw).isEqualTo("南门外卖柜")
    }

    @Test
    fun `cancelled without existing order creates nothing`() {
        val result = TakeoutOrderStateMachine.apply(
            null, signal(TakeoutSignalKind.CANCELLED, "12345678"), 1_000, ::nextId,
        )
        assertThat(result).isInstanceOf(TakeoutApplyResult.NoChange::class.java)
    }

    @Test
    fun `picked up without existing order creates nothing`() {
        val result = TakeoutOrderStateMachine.apply(
            null, signal(TakeoutSignalKind.PICKED_UP, "12345678"), 1_000, ::nextId,
        )
        assertThat(result).isInstanceOf(TakeoutApplyResult.NoChange::class.java)
    }

    @Test
    fun `auto receipt keeps manual record fields`() {
        val manual = TakeoutOrder(
            id = "o-manual",
            platform = ChannelPlatform.MEITUAN,
            platformOrderId = "77777777",
            merchantName = "人工登记的店",
            items = listOf(TakeoutOrderItem("手工意面", 1)),
            status = TakeoutOrderStatus.PENDING_DELIVERY,
            manual = true,
            mealSlot = MealSlot.LUNCH,
            mealConfirmed = true,
            role = TakeoutOrderRole.OWN_MEAL,
            createdAtEpochMillis = 1_000,
            updatedAtEpochMillis = 1_000,
        )
        val result = TakeoutOrderStateMachine.apply(
            manual,
            TakeoutParsedSignal(TakeoutSignalKind.ORDER_ACCEPTED, "77777777", "回执商家"),
            1_010,
            ::nextId,
        )
        val updated = (result as TakeoutApplyResult.Updated).order
        assertThat(updated.merchantName).isEqualTo("人工登记的店")
        assertThat(updated.items).containsExactly(TakeoutOrderItem("手工意面", 1))
        assertThat(updated.mealSlot).isEqualTo(MealSlot.LUNCH)
        assertThat(updated.manual).isTrue()
    }
}
