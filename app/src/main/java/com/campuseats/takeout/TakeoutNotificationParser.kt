package com.campuseats.takeout

/**
 * 一条平台通知的本地规则解析结果：信号类别 + 可提取的平台订单号 / 商家名 / 取餐点原文。
 *
 * 纯 Kotlin、零 Android 依赖；不读取通知历史，只对当前到达的单条通知做存在性匹配。
 * 平台真实字段以真机脱敏样本为准，本解析器的关键词骨架供 B33 复用与后续校准。
 */
data class TakeoutParsedSignal(
    val kind: TakeoutSignalKind,
    val platformOrderId: String? = null,
    val merchantName: String? = null,
    val pickupPointRaw: String? = null,
)

/**
 * 外卖通知本地规则识别器（ADR-0002 单一词表口径）。
 *
 * 匹配优先级：取消 → 取走 → 入柜 → 送达 → 接单 → 配送中。命中强终态信号时不再被后续弱信号改写。
 */
object TakeoutNotificationParser {

    private val cancelledKeywords = listOf(
        "订单已取消", "已取消", "取消订单", "已退款", "退款成功", "订单退款",
    )

    private val pickedUpKeywords = listOf("已取餐", "取餐完成", "已拿走", "已取走")

    private val droppedKeywords = listOf(
        "已放入", "已放到", "放在外卖柜", "外卖柜", "取餐架", "存柜", "已存柜",
        "放至取餐", "请凭取餐码", "凭取餐码取餐",
    )

    private val deliveredKeywords = listOf("已送达", "送达了", "已送到")

    private val acceptedKeywords = listOf("商家已接单", "已接单", "接单成功", "商家接单")

    private val inTransitKeywords = listOf(
        "配送中", "骑手已出发", "正在配送", "骑手接单", "骑手取餐中", "配送进行中",
    )

    private val orderIdRegex = Regex("(?:订单号|订单编号|订单#|尾号|订单)\\s*[:：]?\\s*([0-9]{6,})")

    /** 取餐点原文：先定位动作动词之后的地点短语；缺动词时再兜底匹配柜 / 架 / 校门点位。 */
    private val pickupAfterActionRegex = Regex(
        "(?:放入|放到|放在|存柜|存到|存进)([一-龥]{2,10}(?:外卖柜|取餐柜|取餐架|餐架|自提点|南门|北门|东门|西门|门口|楼下))",
    )
    private val pickupPointRegex = Regex(
        "([一-龥]{2,10}(?:外卖柜|取餐柜|取餐架|餐架|自提点|南门|北门|东门|西门|门口|楼下))",
    )

    /** 平台前缀噪声：通知标题里的「美团外卖」品牌名不作为商家名。 */
    private val platformNoisePrefixes = listOf("【美团外卖】", "美团外卖", "【美团】", "美团")

    fun classify(title: String?, text: String?): TakeoutParsedSignal {
        val body = listOfNotNull(title?.trim(), text?.trim())
            .filter { it.isNotEmpty() }
            .joinToString(" ")

        val orderId = orderIdRegex.find(body)?.groupValues?.get(1)
        val pickup = pickupAfterActionRegex.find(body)?.groupValues?.get(1)
            ?: pickupPointRegex.find(body)?.groupValues?.get(1)
        val merchant = cleanMerchant(title, text)

        val kind = when {
            cancelledKeywords.any { body.contains(it) } -> TakeoutSignalKind.CANCELLED
            pickedUpKeywords.any { body.contains(it) } -> TakeoutSignalKind.PICKED_UP
            droppedKeywords.any { body.contains(it) } -> TakeoutSignalKind.DROPPED_AT_PICKUP
            deliveredKeywords.any { body.contains(it) } -> TakeoutSignalKind.DELIVERED_NOTICE
            acceptedKeywords.any { body.contains(it) } -> TakeoutSignalKind.ORDER_ACCEPTED
            inTransitKeywords.any { body.contains(it) } -> TakeoutSignalKind.DELIVERY_IN_TRANSIT
            else -> TakeoutSignalKind.UNKNOWN
        }
        return TakeoutParsedSignal(kind, orderId, merchant, pickup)
    }

    private fun cleanMerchant(title: String?, text: String?): String? {
        val raw = title?.trim()?.takeIf { it.isNotEmpty() }
            ?: text?.trim()?.takeIf { it.isNotEmpty() }
            ?: return null
        var cleaned = raw
        for (prefix in platformNoisePrefixes) {
            cleaned = cleaned.removePrefix(prefix)
        }
        // 去掉常见的「：您的订单…」尾巴，标题段才是商家名。
        cleaned = cleaned.substringBefore('：').trim()
        return cleaned.takeIf { it.isNotBlank() && !it.contains("外卖") }
    }
}
