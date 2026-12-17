package com.campuseats.parser

import com.campuseats.core.Clock

/**
 * 纯履约到货 / 存柜通知硬拦截（纯 Kotlin，零 Android 依赖）。
 *
 * 命中强履约信号（马上到 / 已到 / 已存柜 / 外卖柜 / 已送达 / 尾号取餐 / 拿餐等），且不含
 * 开团动作词、价格 / 商品片段、未来截单时刻时，判定为纯履约通知：本地规则直接忽略，
 * 不新建任何开团活动。带开团信号与取餐说明的正常开团通知不被误拦。
 */
object FulfillmentNoticeDetector {

    /** 强履约 / 取餐信号；仅作存在性判断，不作为开团动作。 */
    private val signals = listOf(
        "马上到", "已到了", "已到", "到了",
        "取餐了", "来取餐", "取餐啦", "拿餐", "取餐柜", "已存柜", "存柜", "外卖柜",
        "已送达", "送达了", "尾号取餐",
    )

    private val deliveryUpdateMarkers = listOf("配送改到", "配送调整到", "配送时间改为", "配送改为")

    fun isDeliveryChange(text: String): Boolean = deliveryUpdateMarkers.any { text.contains(it) }

    private val pickupCredential = Regex("""下单(?:时)?(?:填写的|的)?\s*手机(?:号|号码)?\s*尾号""")
    private val priceRegex = Regex("""\d+\s*(?:元|块|¥|￥)""")

    private val menuWords = listOf(
        "菜单", "套餐", "口味", "品名", "配料", "奶酪球", "吐司", "贝果",
    )

    /**
     * 是否为纯履约通知：有履约信号，且无开团动作、无价格商品、无未来截单时刻。
     * [clock] 仅用于截单时刻的未来判定，不读取系统当前时间。
     */
    fun isPureFulfillment(text: String, clock: Clock): Boolean {
        val hasDeliveryUpdate = isDeliveryChange(text)
        val hasExplicitOffer = GroupBuyKeywords.hasOpenAction(text) ||
            priceRegex.containsMatchIn(text) || menuWords.any { text.contains(it) }
        if (hasDeliveryUpdate && !hasExplicitOffer) return true
        if (!signals.any { text.contains(it) }) return false
        if (GroupBuyKeywords.hasOpenAction(text.replace(pickupCredential, ""))) return false
        if (priceRegex.containsMatchIn(text) || menuWords.any { text.contains(it) }) return false
        if (FutureCutoffDetector.hasCutoffMoment(text)) return false
        return true
    }
}
