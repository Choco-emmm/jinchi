package com.campuseats.capture

import com.campuseats.core.Clock
import com.campuseats.core.SystemClock
import com.campuseats.parser.CaptureAction
import com.campuseats.parser.FulfillmentNoticeDetector
import com.campuseats.parser.GroupBuyL1Parser
import com.campuseats.parser.L1ParseResult
import com.campuseats.parser.MerchantMatcher
import com.campuseats.parser.OpenIntentClassifier
import com.campuseats.parser.ParsedSlot
import com.campuseats.parser.StoredKeywordList
import com.campuseats.parser.TimeBucket
import com.campuseats.parser.WatchSourceType
import com.campuseats.parser.resolveKeywords
import com.campuseats.storage.MerchantMatchTier
import com.campuseats.storage.MerchantProfile

/**
 * 识别试跑消息类型（spec 第 126 条）。试跑只做只读预览，不建活动、不发提醒。
 */
enum class MessageTrialType(val displayName: String) {
    OPEN("开团"),
    CUTOFF("截单 / 预告"),
    STOP_CLOSED("停接"),
    DELIVERY("配送进展"),
    CHAT("闲聊"),
    UNKNOWN("待确认"),
}

/**
 * 试跑解析出的一条适用时间线索：用餐日、餐次与开团 / 截单 / 取餐时刻。
 * 缺项保留 null，不拿零点或全天占位。
 */
data class MessageTrialSlot(
    val dateEpochDay: Long?,
    val mealSlotLabel: String?,
    val openMinuteOfDay: Int?,
    val cutoffMinuteOfDay: Int?,
    val pickupMinuteOfDay: Int?,
)

/**
 * 一次识别试跑的只读结果。
 *
 * @param matchedMerchantId 命中的本机商家；未匹配到为 null（留待用户改选确认）。
 * @param insufficient 样本不足：正文没有任何可识别线索，界面展示「等待首次消息」。
 */
data class MessageTrialResult(
    val text: String,
    val matchedMerchantId: String?,
    val matchedMerchantName: String?,
    val matchTierLabel: String?,
    val type: MessageTrialType,
    val slots: List<MessageTrialSlot>,
    val evidence: String,
    val insufficient: Boolean,
)

/**
 * 群消息识别试跑（B16 · 纯 Kotlin，零 Android / 零仓储依赖）。
 *
 * 复用本地规则解析主干与三级商家匹配：粘贴开团 / 停接 / 配送 / 闲聊消息后，
 * 给出匹配商家、消息类型、适用日期、餐次与时刻等预览字段。整个过程只读，
 * 不写库、不建活动、不调度提醒；AI 托管 / 智能增强的外发路径不在试跑内触发。
 */
class MessageTrialAnalyzer(
    private val parser: GroupBuyL1Parser = GroupBuyL1Parser(),
    private val matcher: MerchantMatcher = MerchantMatcher(),
) {

    fun analyze(
        text: String,
        merchants: List<MerchantProfile>,
        clock: Clock = SystemClock(),
        sourceName: String? = null,
        sourceType: WatchSourceType? = null,
        groupKeywords: StoredKeywordList? = null,
    ): MessageTrialResult {
        val cleaned = text.trim()
        if (cleaned.isEmpty()) {
            return MessageTrialResult(
                text = "",
                matchedMerchantId = null,
                matchedMerchantName = null,
                matchTierLabel = null,
                type = MessageTrialType.UNKNOWN,
                slots = emptyList(),
                evidence = "等待首次消息",
                insufficient = true,
            )
        }

        val keywords = resolveKeywords(StoredKeywordList.seed(), groupKeywords)
        val l1 = parser.parse(cleaned, clock, keywords, sourceType)
        val evidence = OpenIntentClassifier.examine(
            cleaned,
            keywords,
            l1.slots,
            l1.explicitDate,
            l1.specificTime,
        )
        val match = matcher.match(l1.candidateMerchantName, sourceName, merchants)

        val deliverySignal = FulfillmentNoticeDetector.isPureFulfillment(cleaned, clock) ||
            FulfillmentNoticeDetector.isDeliveryChange(cleaned)
        val type = classify(l1, deliverySignal)
        val slots = l1.slots.map { it.toTrialSlot() }

        val hasSignal = match != null ||
            slots.isNotEmpty() ||
            evidence.openKeywordHit != null ||
            l1.action != CaptureAction.NEUTRAL ||
            evidence.atAll ||
            evidence.cardOrLink ||
            evidence.explicitDate ||
            evidence.specificTime ||
            evidence.mealBucket ||
            evidence.priceOrMenu ||
            evidence.question ||
            deliverySignal
        val insufficient = !hasSignal

        return MessageTrialResult(
            text = cleaned,
            matchedMerchantId = match?.profile?.merchant?.id,
            matchedMerchantName = match?.profile?.merchant?.name,
            matchTierLabel = match?.let { it.tier.label() },
            type = if (insufficient) MessageTrialType.UNKNOWN else type,
            slots = slots,
            evidence = evidence.describe(),
            insufficient = insufficient,
        )
    }

    private fun classify(
        l1: L1ParseResult,
        deliverySignal: Boolean,
    ): MessageTrialType = when {
        l1.action == CaptureAction.OPEN -> MessageTrialType.OPEN
        l1.action == CaptureAction.COUNTDOWN_CUTOFF || l1.action == CaptureAction.FUTURE_CUTOFF ->
            MessageTrialType.CUTOFF
        l1.action == CaptureAction.STOP_CLOSED -> MessageTrialType.STOP_CLOSED
        deliverySignal -> MessageTrialType.DELIVERY
        else -> MessageTrialType.CHAT
    }

    private fun ParsedSlot.toTrialSlot(): MessageTrialSlot = MessageTrialSlot(
        dateEpochDay = dateEpochDay,
        mealSlotLabel = bucket.label(),
        openMinuteOfDay = openMinuteOfDay,
        cutoffMinuteOfDay = cutoffMinuteOfDay,
        pickupMinuteOfDay = pickupMinuteOfDay,
    )

    private fun TimeBucket.label(): String = when (this) {
        TimeBucket.MORNING -> "早餐"
        TimeBucket.NOON -> "午餐"
        TimeBucket.EVENING -> "晚餐"
        TimeBucket.ALL_DAY -> "餐次待定"
    }

    private fun MerchantMatchTier.label(): String = when (this) {
        MerchantMatchTier.CHANNEL_BINDING -> "渠道绑定"
        MerchantMatchTier.NAME_ALIAS -> "名称 / 别名"
        MerchantMatchTier.FUZZY -> "模糊匹配"
    }
}
