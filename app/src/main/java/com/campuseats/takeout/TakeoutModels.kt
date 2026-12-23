package com.campuseats.takeout

import com.campuseats.storage.ChannelPlatform
import com.campuseats.storage.MealSlot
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

/**
 * 外卖订单与本人餐次的归属判定（B34）。
 *
 * - [UNCONFIRMED]：尚未确认归属；默认状态，不推进翻牌。
 * - [OWN_MEAL]：用户已确认这笔属于本人当前目标餐次；可推进默认翻牌。
 * - [OTHER_PERSON]：替室友 / 他人下单；不推进本人翻牌，也不写本人用餐记录。
 * - [DRINK]：单点饮料；不构成一餐，不推进翻牌。
 */
enum class TakeoutOrderRole(val displayName: String) {
    UNCONFIRMED("未确认"),
    OWN_MEAL("本人餐次"),
    OTHER_PERSON("他人的单"),
    DRINK("单点饮料"),
    ;

    companion object {
        /** 备份 / 旧数据回退：未知枚举值回落 [UNCONFIRMED]，不抛异常。 */
        fun fromRaw(raw: String?): TakeoutOrderRole =
            raw?.let { runCatching { valueOf(it) }.getOrNull() } ?: UNCONFIRMED
    }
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
 * 歧义留给用户确认（B34）。
 *
 * 餐次归属字段（[mealDateEpochDay] / [mealSlot] / [mealConfirmed] / [role]）只在用户确认后写入；
 * 配送、实际取走、记一餐彼此独立，确认取走不自动写用餐记录。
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
    /** 是否为用户手动登记的订单；人工登记的字段不被后续通知回执覆盖。 */
    val manual: Boolean = false,
    /** 归属的用餐日（epoch day）；未归属为 null。 */
    val mealDateEpochDay: Long? = null,
    /** 归属餐次；未归属为 null。 */
    val mealSlot: MealSlot? = null,
    /** 用户是否已确认这笔属于本人目标餐次。 */
    val mealConfirmed: Boolean = false,
    /** 归属判定；未确认时为 [TakeoutOrderRole.UNCONFIRMED]。 */
    val role: TakeoutOrderRole = TakeoutOrderRole.UNCONFIRMED,
    val createdAtEpochMillis: Long,
    val updatedAtEpochMillis: Long,
) {
    val isTerminal: Boolean
        get() = status == TakeoutOrderStatus.PICKED_UP || status == TakeoutOrderStatus.CANCELLED

    val isActive: Boolean
        get() = !isTerminal

    /**
     * 是否应推进默认翻牌：仅当用户已确认这笔属于本人某一餐（[TakeoutOrderRole.OWN_MEAL] 且
     * [mealConfirmed]）才推进。代他人下单、单点饮料、未确认 / 单纯跳转都不推进。
     */
    val advancesToNextMeal: Boolean
        get() = role == TakeoutOrderRole.OWN_MEAL && mealConfirmed
}
