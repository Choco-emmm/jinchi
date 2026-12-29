package com.campuseats.takeout

import com.campuseats.storage.ChannelPlatform

/**
 * 一条平台通知的本地规则解析结果：信号类别 + 可提取的平台订单号 / 商家名 / 外卖放置点原文。
 *
 * 纯 Kotlin、零 Android 依赖；不读取通知历史，只对当前到达的单条通知做存在性匹配。
 * 遵循 ADR-0030：区分骑手取餐与本人拿到、区分部分退款/赔付与整单取消、区分外卖放置点与取餐凭证。
 */
data class TakeoutParsedSignal(
    val kind: TakeoutSignalKind,
    val platformOrderId: String? = null,
    val merchantName: String? = null,
    val pickupPointRaw: String? = null,
    /** 信号归属平台；缺省沿用美团以兼容既有调用方与测试。 */
    val platform: ChannelPlatform = ChannelPlatform.MEITUAN,
)

/**
 * 外卖通知本地规则识别器（ADR-0030）。
 *
 * 严格排除广告/指南/预计将来时态与部分赔付退款，避免误建假单或误杀正常待办。
 */
object TakeoutNotificationParser {

    /** 营销、使用指南与非履约活动噪声：命中即直接归为 UNKNOWN。 */
    private val promoOrGuideKeywords = listOf(
        "使用指南", "怎么用", "如何取", "操作教程", "攻略",
        "优惠券", "领券", "满减", "神券", "限时特惠", "活动推荐", "邀请评价", "写评价",
    )

    /** 淘宝普通电商快递/包裹噪声词：未明确出现外卖/闪购/骑手线索时一律忽略，防止误建假单。 */
    private val taobaoParcelNoiseKeywords = listOf(
        "快递", "包裹", "菜鸟", "驿站", "丰巢", "快递柜",
        "已签收", "已发货", "派送中", "派件中", "揽收", "中转", "分拨",
        "韵达", "圆通", "中通", "申通", "顺丰", "极兔", "邮政", "京东物流",
    )
    private val taobaoTakeoutCueKeywords = listOf("闪购", "外卖", "骑手")

    /** 部分退款、餐损赔付或慢必赔：不得触发整单取消终态。 */
    private val partialRefundKeywords = listOf(
        "部分退款", "餐损", "慢必赔", "准时宝", "赔付", "红包退回", "退差价", "售后补偿", "补偿红包",
    )

    /** 明确整单取消 / 拒单 / 全额退款关闭。 */
    private val fullCancelledKeywords = listOf(
        "订单已取消", "已取消订单", "取消订单", "商家已拒单", "商家拒单",
        "已为您取消", "全额退款", "已全额退款", "订单退款成功", "订单已退款",
    )

    /** 骑手从商家取走餐品：属于配送中进展，绝不能误判为用户已拿到。 */
    private val riderPickupKeywords = listOf(
        "骑手已取餐", "骑手取餐", "配送员已取餐", "小哥已取餐", "已到店取餐", "骑手已取货", "骑手正在取餐",
        "取到商品", "已取到", "骑手已取到",
    )

    /** 用户侧取餐完成表达（仅在排除骑手主语后识别；状态机仍要求用户手动确认终态）。 */
    private val userPickedUpKeywords = listOf(
        "您已取餐", "您已取走", "已从外卖柜取出", "取餐完成", "已拿走", "已取走",
    )

    /** 将来时态预计提示：不代表已经放柜或已经送达。 */
    private val prospectiveKeywords = listOf(
        "预计放入", "预计存", "将放入", "即将放入", "拟放入",
        "预计送至", "预计送达", "预计到达", "即将送达", "预计放到",
    )

    /** 明确已完成放柜 / 放架动作（禁止使用裸词「外卖柜 / 取餐架」以免误伤指南与预计文案）。 */
    private val droppedKeywords = listOf(
        "已放入", "已放到", "已存入", "已存柜", "已放至", "放至取餐",
        "已放外卖柜", "已放取餐架", "放在外卖柜", "放在取餐架", "已送至外卖柜", "已送至取餐架",
    )

    /** 校园最常见的直接放到对应取餐点并提示外卖已送达 / 已到达。 */
    private val deliveredKeywords = listOf(
        "外卖已送达", "外卖已到达", "外卖已到", "餐品已送达", "骑手已送达",
        "订单已送达", "商品已送达", "已送达", "送达了", "已送到", "已到达", "已送至",
    )

    /** 等待支付 / 等待接单：未进入履约态，避免误命中「商家接单」或「自动取消」子串。 */
    private val pendingWaitKeywords = listOf(
        "等待支付", "待支付", "等待商家接单", "待接单",
    )

    private val acceptedKeywords = listOf(
        "商家已接单", "已接单", "接单成功", "商家接单", "商家备餐中", "备餐中", "商家已出餐",
    )

    private val inTransitKeywords = listOf(
        "配送中", "骑手已出发", "正在配送", "骑手接单", "骑手已接单", "骑手取餐中", "配送进行中",
        "骑手正在送餐", "骑手送餐中", "正在送餐", "骑手已到店", "骑手正在赶往商家", "骑手赶往商家",
        "为您继续配送", "继续配送", "商品配送中", "已经送出", "已送出",
    )

    private val orderIdRegex = Regex("(?:订单号|订单编号|订单#|订单)\\s*[:：]?\\s*([0-9]{6,})")
    private val bodyMerchantFromPickupRegex = Regex("您的商品已从\\s*(.+?)\\s*取到")
    private val bodyMerchantFromTaobaoRegex = Regex("(?:你|您)的\\s*(.+?)\\s*订单(?:已经|已)(?:送出|送达|接单|取消)")

    /** 剔除高敏取餐凭证，防止被误当作外卖放置点提取。 */
    private val credentialStripRegex = Regex(
        "(?:取餐码|开柜码|核销码|取件码|验证码|密码|尾号)\\s*[:：#]?\\s*[A-Za-z0-9\\-]{2,12}",
    )

    /** 外卖放置点：优先定位完成态动词后的位置短语，支持附带简洁柜位编号（如东区外卖柜 A12 / 3号柜）。 */
    private val pickupAfterActionRegex = Regex(
        "(?:已放入|已放到|已存入|已存进|已放至|已送至|放入|放到|放在|存柜|存到|存进)" +
            "([一-龥A-Za-z0-9]{2,10}(?:外卖柜|取餐柜|取餐架|餐架|自提点|取餐点|南门|北门|东门|西门|门口|楼下|围栏)" +
            "(?:\\s*[A-Za-z0-9\\-]{1,6}(?:号柜|号格|格|号)?)?)",
    )
    private val pickupPointRegex = Regex(
        "([一-龥]{2,10}(?:外卖柜|取餐柜|取餐架|餐架|自提点|取餐点|南门|北门|东门|西门|门口|楼下|围栏)" +
            "(?:\\s*[A-Za-z0-9\\-]{1,6}(?:号柜|号格|格|号)?)?)",
    )

    /** 平台前缀噪声：通知标题里的品牌名不作为商家名；按平台各自维护。 */
    private val noisePrefixesByPlatform: Map<ChannelPlatform, List<String>> = mapOf(
        ChannelPlatform.MEITUAN to listOf("【美团外卖】", "美团外卖", "【美团】", "美团"),
        ChannelPlatform.TAOBAO_SHANGOU to listOf(
            "【订单物流】", "【淘宝闪购】", "淘宝闪购", "【闪购】", "闪购", "【淘宝】", "淘宝",
        ),
    )

    /** 纯状态/提醒标题：绝不能当作商家名写入，避免跨店按状态词串单。 */
    private val statusOnlyTitleHints = listOf(
        "商家已接单", "已接单", "骑手已接单", "骑手已取餐", "骑手正在配送", "正在配送", "订单配送中",
        "配送中", "已送达", "已到达", "已放入", "订单已取消", "取消订单", "配送通知", "订单状态",
        "取餐提醒", "送达提醒", "外卖柜", "取餐架", "使用指南", "优惠", "红包", "领券",
        "您的外卖订单正在进行中", "外卖订单正在进行中", "订单正在进行中", "订单进行中",
        "商品已送达", "商品配送中", "骑手已取到", "取到商品", "预计",
        "骑手正在送餐", "骑手送餐中", "正在送餐", "骑手已到店", "骑手赶往商家", "继续配送",
        "骑手变更", "更换骑手", "骑手改派", "配送员变更", "骑手转单",
        "订单通知", "订单物流",
    )

    fun classify(
        title: String?,
        text: String?,
        platform: ChannelPlatform = ChannelPlatform.MEITUAN,
    ): TakeoutParsedSignal {
        val body = listOfNotNull(title?.trim(), text?.trim())
            .filter { it.isNotEmpty() }
            .joinToString(" ")
        if (body.isBlank()) {
            return TakeoutParsedSignal(TakeoutSignalKind.UNKNOWN, platform = platform)
        }
        if (promoOrGuideKeywords.any { body.contains(it) }) {
            return TakeoutParsedSignal(TakeoutSignalKind.UNKNOWN, platform = platform)
        }
        if (platform == ChannelPlatform.TAOBAO_SHANGOU &&
            taobaoParcelNoiseKeywords.any { body.contains(it) } &&
            taobaoTakeoutCueKeywords.none { body.contains(it) }
        ) {
            return TakeoutParsedSignal(TakeoutSignalKind.UNKNOWN, platform = platform)
        }

        val orderId = orderIdRegex.find(body)?.groupValues?.get(1)
        val isPartialRefund = partialRefundKeywords.any { body.contains(it) }
        val isProspective = prospectiveKeywords.any { body.contains(it) }
        val isRiderPickup = riderPickupKeywords.any { body.contains(it) }
        val hasCompletedDrop = !isProspective && droppedKeywords.any { body.contains(it) }
        val hasDelivered = !isProspective && deliveredKeywords.any { body.contains(it) }
        val hasFullCancelled = !isPartialRefund && fullCancelledKeywords.any { body.contains(it) }
        if (pendingWaitKeywords.any { body.contains(it) } && !hasCompletedDrop && !hasDelivered && !hasFullCancelled) {
            return TakeoutParsedSignal(TakeoutSignalKind.UNKNOWN, orderId, null, null, platform)
        }

        val kind = when {
            hasFullCancelled ->
                TakeoutSignalKind.CANCELLED
            isRiderPickup ->
                TakeoutSignalKind.DELIVERY_IN_TRANSIT
            !body.contains("骑手") && !body.contains("配送员") && !body.contains("小哥") &&
                (userPickedUpKeywords.any { body.contains(it) } || body.contains("已取餐")) ->
                TakeoutSignalKind.PICKED_UP
            hasCompletedDrop ->
                TakeoutSignalKind.DROPPED_AT_PICKUP
            hasDelivered ->
                TakeoutSignalKind.DELIVERED_NOTICE
            acceptedKeywords.any { body.contains(it) } ->
                TakeoutSignalKind.ORDER_ACCEPTED
            inTransitKeywords.any { body.contains(it) } ->
                TakeoutSignalKind.DELIVERY_IN_TRANSIT
            else -> TakeoutSignalKind.UNKNOWN
        }

        if (kind == TakeoutSignalKind.UNKNOWN) {
            return TakeoutParsedSignal(TakeoutSignalKind.UNKNOWN, orderId, null, null, platform)
        }

        val pickup = if (kind == TakeoutSignalKind.DROPPED_AT_PICKUP || kind == TakeoutSignalKind.DELIVERED_NOTICE) {
            extractPickupPoint(body)
        } else {
            null
        }
        val merchant = cleanMerchant(title, platform)
            ?: text?.let { bodyMerchantFromPickupRegex.find(it)?.groupValues?.get(1) }
                ?.let { cleanMerchant(it, platform) }
            ?: text?.let { bodyMerchantFromTaobaoRegex.find(it)?.groupValues?.get(1) }
                ?.let { cleanMerchant(it, platform) }
        return TakeoutParsedSignal(kind, orderId, merchant, pickup, platform)
    }

    private fun extractPickupPoint(body: String): String? {
        val sanitized = credentialStripRegex.replace(body, " ")
        val raw = pickupAfterActionRegex.find(sanitized)?.groupValues?.get(1)
            ?: pickupPointRegex.find(sanitized)?.groupValues?.get(1)
            ?: return null
        return raw.trim()
            .replace(Regex("^(?:请尽快前往|请前往|请及时前往|请到|请至|前往|已放入|已放至|已放到|放入|放至|放到|送至|送到)"), "")
            .trim()
            .trimEnd('，', ',', '。', '；', ';', '、')
            .takeIf { it.isNotBlank() }
    }

    private fun cleanMerchant(
        title: String?,
        platform: ChannelPlatform,
    ): String? {
        val raw = title?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        var cleaned = raw
        for (prefix in noisePrefixesByPlatform[platform].orEmpty()) {
            cleaned = cleaned.removePrefix(prefix).trim()
        }
        cleaned = cleaned.substringBefore('：').substringBefore(':').trim()
        if (cleaned.isBlank()) return null
        if (cleaned.contains("外卖")) return null
        if (statusOnlyTitleHints.any { cleaned.contains(it) }) return null
        return cleaned
    }
}
