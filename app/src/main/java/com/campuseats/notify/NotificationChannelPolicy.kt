package com.campuseats.notify

import com.campuseats.core.PlatformPackages
import com.campuseats.parser.FulfillmentNoticeDetector
import com.campuseats.parser.OrderStatusKeywords
import com.campuseats.parser.OrderStatusTemplate
import com.campuseats.storage.ChannelPlatform
import java.text.Normalizer

/** 渠道拒绝原因；拒绝捕获不影响用户独立设置的整群屏蔽。 */
enum class RejectReason {
    /** 非已收录的监听平台。 */
    UNKNOWN_PACKAGE,

    /** `voip_*` 音视频通话通道 / `call` 类别：绝对忽略。 */
    VOIP_CALL_CHANNEL,

    /** 不属于可监听的消息渠道（如微信提醒渠道、微店运营推送通道）。 */
    NOT_MESSAGE_CHANNEL,

    /** 用户已一键「忽略此来源」的群 / 客服 / 小程序。 */
    IGNORED_SOURCE,

    /** 微店平台运营消息渠道（`mipush|...|default`）。 */
    WEIDIAN_OPS_MESSAGE,

    /** 微店订单 / 物流状态消息（付款成功 / 派送中 / 已签收等）。 */
    WEIDIAN_LOGISTICS,

    /** 团购小程序（群接龙 / 快团团）订单状态回执（下单 / 提交 / 支付 / 付款 / 发货），非新开团。 */
    ORDER_STATUS_NOTICE,

    /** 履约送达通知（到了 / 取餐了 / 已送达），非新开团。 */
    FULFILLMENT_NOTICE,
}

/**
 * 渠道匹配结果：[ChannelDecision.Accepted] 表示来源与渠道均命中，可进入本地规则识别；
 * [ChannelDecision.Rejected] 表示按噪声静默丢弃，不落线索、不写捕获日志。
 */
sealed interface ChannelDecision {
    data class Accepted(
        val source: NotifySource,
        /** 规范化前的来源名（群名 / 客服名 / 小程序名 / 商家名），用于按来源屏蔽。 */
        val sourceKey: String,
        val channelTarget: String? = null,
    ) : ChannelDecision

    data class Rejected(val reason: RejectReason) : ChannelDecision
}

/**
 * 渠道匹配纯策略。
 *
 * 全部规则集中在本对象，零 Android 依赖、可在 JVM 直接测试：
 * - 微信按动态前缀 `message_channel_*` 或 `category == "msg"` 命中，`voip_*` / `call` 绝对排除；
 * - 企微、微店默认监听，微店排除运营渠道与订单 / 物流关键词；
 * - 用户屏蔽过的来源直接拒绝，不再触发关键词识别；
 * - `[N条]` 折叠前缀识别供正文清洗使用。
 */
class NotificationChannelPolicy {

    /** 识别微信折叠通知前缀，如 `[3条]张三: ...`。 */
    private val foldedPrefix = Regex("""^\s*\[\s*\d+\s*条\]""")

    fun decide(
        snapshot: NotificationSnapshot,
        policy: NotificationPolicy = NotificationPolicy(),
    ): ChannelDecision {
        val decision = when (snapshot.packageName) {
            WECHAT_PACKAGE -> decideWechat(snapshot)
            WEWORK_PACKAGE -> decideWecom(snapshot)
            WEIDIAN_PACKAGE -> decideWeidian(snapshot)
            MEITUAN_PACKAGE -> decideTakeout(snapshot)
            TAOBAO_PACKAGE -> decideTakeout(snapshot)
            else -> ChannelDecision.Rejected(RejectReason.UNKNOWN_PACKAGE)
        }
        val ignoredSubscription = decision is ChannelDecision.Accepted && decision.source == NotifySource.WEIDIAN &&
            snapshot.title?.trim() == "订阅消息" && isIgnored("订阅消息", policy)
        if (decision is ChannelDecision.Accepted && (ignoredSubscription || isIgnored(decision.sourceKey, policy))) {
            return ChannelDecision.Rejected(RejectReason.IGNORED_SOURCE)
        }
        return decision
    }

    /** 是否为微信 `[N条]` 多条折叠通知（只抓不清）。 */
    fun isFolded(snapshot: NotificationSnapshot): Boolean =
        foldedPrefix.containsMatchIn(snapshot.text ?: "")

    /** 剥离正文开头的 `[N条]` 折叠前缀，避免前缀污染候选商家名提取。 */
    fun stripFoldedPrefix(text: String): String =
        foldedPrefix.replaceFirst(text.trim(), "").trim()

    /** 是否为纯履约送达通知（噪声，不应生成线索）；折叠通知或含开团/预订信号时不一刀切误杀。 */
    fun isFulfillment(snapshot: NotificationSnapshot): Boolean {
        val text = snapshot.displayText
        if (FULFILLMENT_KEYWORDS.none { text.contains(it) }) return false
        if (isFolded(snapshot)) {
            val latest = stripFoldedPrefix(snapshot.text.orEmpty())
            if (latest.isNotEmpty() && FULFILLMENT_KEYWORDS.none { latest.contains(it) }) {
                return false
            }
        }
        return !FulfillmentNoticeDetector.hasBookingOfferSignal(text) &&
            !FulfillmentNoticeDetector.hasOfferPriceOrMenu(text)
    }

    /** 是否为团购小程序订单状态回执（平台来源 + 订单模板同时命中，非新开团）。 */
    private fun isOrderStatusNotice(sourceKey: String, snapshot: NotificationSnapshot): Boolean =
        OrderStatusTemplate.isOrderStatusNotification(sourceKey, snapshot.displayText)

    private fun decideWechat(snapshot: NotificationSnapshot): ChannelDecision {
        val channelId = snapshot.channelId.orEmpty()
        val category = snapshot.category.orEmpty()
        if (channelId.startsWith("voip_") ||
            category.equals("call", ignoreCase = true) ||
            category.equals("voip", ignoreCase = true)
        ) {
            return ChannelDecision.Rejected(RejectReason.VOIP_CALL_CHANNEL)
        }

        val isMessageChannel = channelId.startsWith("message_channel_") ||
            category.equals("msg", ignoreCase = true)
        if (!isMessageChannel) {
            return ChannelDecision.Rejected(RejectReason.NOT_MESSAGE_CHANNEL)
        }

        val title = snapshot.title?.trim().orEmpty()
        if (title == WECHAT_SERVICE_NOTICE_TITLE) {
            val sourceKey = prefixName(snapshot.text) ?: title
            if (isOrderStatusNotice(sourceKey, snapshot)) {
                return ChannelDecision.Rejected(RejectReason.ORDER_STATUS_NOTICE)
            }
            return ChannelDecision.Accepted(NotifySource.WECHAT_SERVICE_NOTICE, sourceKey)
        }

        if (isFulfillment(snapshot)) {
            return ChannelDecision.Rejected(RejectReason.FULFILLMENT_NOTICE)
        }
        if (isOrderStatusNotice(title, snapshot)) {
            return ChannelDecision.Rejected(RejectReason.ORDER_STATUS_NOTICE)
        }
        val sourceKey = title.ifBlank { NotifySource.WECHAT_GROUP.displayName }
        return ChannelDecision.Accepted(NotifySource.WECHAT_GROUP, sourceKey)
    }

    private fun decideWecom(snapshot: NotificationSnapshot): ChannelDecision {
        if (isFulfillment(snapshot)) {
            return ChannelDecision.Rejected(RejectReason.FULFILLMENT_NOTICE)
        }
        val sourceKey = snapshot.title?.trim().orEmpty()
            .ifBlank { NotifySource.WECOM_SERVICE.displayName }
        return ChannelDecision.Accepted(NotifySource.WECOM_SERVICE, sourceKey)
    }

    private fun decideWeidian(snapshot: NotificationSnapshot): ChannelDecision {
        val channelId = snapshot.channelId.orEmpty()
        if (channelId.endsWith("|default")) {
            return ChannelDecision.Rejected(RejectReason.WEIDIAN_OPS_MESSAGE)
        }
        if (LOGISTICS_KEYWORDS.any { snapshot.displayText.contains(it) }) {
            return ChannelDecision.Rejected(RejectReason.WEIDIAN_LOGISTICS)
        }

        // 订阅推送以平台区分同名微信群，不能因此继承群的 AI 授权。上新本身不代表开团。
        val shop = if (snapshot.title?.trim() == "订阅消息" && !snapshot.isGroupSummary) {
            followedShop.matchEntire(snapshot.resolvableBody)?.groupValues?.get(1)?.trim()?.ifBlank { null }
        } else null
        val sourceKey = shop?.let { "微店 · $it" } ?: prefixName(snapshot.text)
            ?: snapshot.title?.trim().orEmpty().ifBlank { NotifySource.WEIDIAN.displayName }
        return ChannelDecision.Accepted(NotifySource.WEIDIAN, sourceKey)
    }

    /** 外卖平台通知：渠道放行，交由外卖待办服务按独立授权判定；不与群团餐词表混跑。 */
    private fun decideTakeout(snapshot: NotificationSnapshot): ChannelDecision {
        val fallback = ChannelPlatform.byPackage(snapshot.packageName)?.displayName
            ?: ChannelPlatform.MEITUAN.displayName
        val sourceKey = snapshot.title?.trim().orEmpty().ifBlank { fallback }
        return ChannelDecision.Accepted(NotifySource.TAKEOUT_PLATFORM, sourceKey)
    }

    /** 取 `<名称>: <正文>` 冒号前的名称段；无冒号时返回 null。 */
    private fun prefixName(text: String?): String? {
        val raw = text?.trim().orEmpty()
        val idx = raw.indexOfFirst { it == ':' || it == '：' }
        return if (idx > 0) raw.substring(0, idx).trim().ifBlank { null } else null
    }

    private fun isIgnored(sourceKey: String, policy: NotificationPolicy): Boolean {
        val normalized = normalize(sourceKey)
        if (normalized.isEmpty()) return false
        return policy.ignoredSources.any { normalize(it) == normalized }
    }

    /** 来源名规范化：统一全半角、去空白、忽略大小写，避免同一群因空格或括号差异绕开屏蔽。 */
    fun normalize(raw: String?): String =
        raw?.let { Normalizer.normalize(it, Normalizer.Form.NFKC) }
            ?.trim()?.lowercase()?.replace(Regex("\\s+"), "").orEmpty()

    companion object {
        const val WECHAT_PACKAGE = PlatformPackages.WECHAT
        const val WEWORK_PACKAGE = PlatformPackages.WEWORK
        const val WEIDIAN_PACKAGE = PlatformPackages.WEIDIAN
        const val MEITUAN_PACKAGE = PlatformPackages.MEITUAN
        const val TAOBAO_PACKAGE = PlatformPackages.TAOBAO

        internal const val WECHAT_SERVICE_NOTICE_TITLE = "服务通知"

        private val followedShop = Regex("""您特别关注的【([^【】\r\n]{1,80})】刚刚上架了新品[！!。]?""")
        private val FULFILLMENT_KEYWORDS = OrderStatusKeywords.FULFILLMENT
        private val LOGISTICS_KEYWORDS = OrderStatusKeywords.LOGISTICS
    }
}
