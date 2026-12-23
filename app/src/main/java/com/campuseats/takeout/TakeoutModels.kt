package com.campuseats.takeout

import com.campuseats.storage.ChannelPlatform
import kotlinx.serialization.Serializable

/**
 * 外卖订单状态机。
 *
 * 进行中：[PENDING_DELIVERY] 已接单待配送；[AWAITING_PICKUP] 已放到外卖柜 / 取餐架待本人取走。
 * 终态：[PICKED_UP] 用户确认取走；[CANCELLED] 订单取消。终态之后的迟到消息不得复活。
 */
enum class TakeoutOrderStatus {
    PENDING_DELIVERY,
    AWAITING_PICKUP,
    PICKED_UP,
    CANCELLED,
}

/** 本地规则从一条平台通知中识别出的信号类别。 */
enum class TakeoutSignalKind {
    /** 商家已接单。 */
    ORDER_ACCEPTED,

    /** 骑手已出发 / 配送中（可作为遗漏接单时的补建证据）。 */
    DELIVERY_IN_TRANSIT,

    /** 已放入外卖柜 / 取餐架等需自取地点。 */
    DROPPED_AT_PICKUP,

    /** 仅有「已送达」字样，未指明自取地点，不证明本人已取走。 */
    DELIVERED_NOTICE,

    /** 订单取消 / 退款。 */
    CANCELLED,

    /** 用户侧确认已取走。 */
    PICKED_UP,

    /** 不可识别信号。 */
    UNKNOWN,
}

/** 单笔外卖商品快照；缺可靠单价时为 null，不按零元记账。 */
@Serializable
data class TakeoutOrderItem(
    val name: String,
    val quantity: Int,
    val unitPriceCents: Long? = null,
)

/**
 * 一笔外卖待办订单。
 *
 * 平台与外部订单号用于可靠区分同一商家的多笔订单；缺可靠订单标识时不与人工登记强行合并，
 * 歧义留给用户确认（与人工单匹配的接线归 B34）。
 */
data class TakeoutOrder(
    val id: String,
    val platform: ChannelPlatform,
    val platformOrderId: String?,
    val merchantName: String?,
    val items: List<TakeoutOrderItem> = emptyList(),
    val status: TakeoutOrderStatus,
    val pickupPointRaw: String? = null,
    val acceptedAtEpochMillis: Long? = null,
    val droppedAtEpochMillis: Long? = null,
    val pickedUpAtEpochMillis: Long? = null,
    val cancelledAtEpochMillis: Long? = null,
    /** 是否由另行授权的 AI 辅助解析；本地规则解析为 false。 */
    val aiAssisted: Boolean = false,
    val createdAtEpochMillis: Long,
    val updatedAtEpochMillis: Long,
) {
    val isTerminal: Boolean
        get() = status == TakeoutOrderStatus.PICKED_UP || status == TakeoutOrderStatus.CANCELLED

    val isActive: Boolean
        get() = !isTerminal
}
