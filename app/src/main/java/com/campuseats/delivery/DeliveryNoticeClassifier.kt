package com.campuseats.delivery

import com.campuseats.parser.PickupPointMatcher
import com.campuseats.parser.PickupPointNormalizer
import com.campuseats.parser.TriggerAttachmentKind

/**
 * 校园团餐配送通知本地分类器（B30 · 纯 Kotlin，零 Android 依赖，不碰库）。
 *
 * 规则口径（spec 第 33、45–50 条与多取餐点说明）：
 * - 按来源、场次、本人实选点与别名区分「出发 / 将到 / 已到」；先送到其他点只记为进展，
 *   不向本人发到餐提醒；
 * - 未确认通知习惯（[DeliveryMessageMode.UNKNOWN]）时，裸地点文字不作到餐依据，必须有明确
 *   到餐 / 将到语义；仅确认约定后才采信地点文字；
 * - 纯图片、多人连图、歧义通知一律保留原通知，不猜图内地点，也不要求用户转发图片；
 * - 不按历史配送顺序、固定间隔、预计时间或「已过半小时」推断本人已到餐；
 * - 判定结果只供提醒与进展记录，不自动标记取餐完成。
 */
object DeliveryNoticeClassifier {

    private val imageMarkers = listOf("[图片]", "[图片 ]", "[照片]")

    /** 出发 / 配送中信号。 */
    private val enRouteSignals = listOf(
        "已出发", "出发了", "发车了", "配送了", "开始配送", "送过来了", "已送出", "派送了", "出发",
    )

    /** 将到 / 临近信号。 */
    private val nearSignals = listOf(
        "快到了", "快到", "马上到", "即将到", "快要到", "快送到", "路上了", "临近", "接近",
    )

    /** 已到 / 放到点位信号。 */
    private val arrivedSignals = listOf(
        "送达", "已到了", "已送到", "送到了", "已送达", "送达了", "放在", "已放", "放好",
        "取餐了", "来取餐", "拿餐", "已存柜", "存柜", "已到", "到了",
    )

    private val matcher = PickupPointMatcher()

    fun classify(
        notice: DeliveryNotice,
        target: DeliveryTarget,
        convention: DeliveryConvention,
    ): DeliveryClassification {
        val rawBody = stripSenderPrefix(notice.body.trim(), notice.senderName)
        val hasImage = TriggerAttachmentKind.IMAGE in notice.attachments ||
            imageMarkers.any { rawBody.contains(it, ignoreCase = true) }
        val plainText = stripImageMarkers(rawBody)

        val evidenceKind = when {
            hasImage && plainText.isBlank() -> DeliveryEvidenceKind.IMAGE_ONLY
            hasImage -> DeliveryEvidenceKind.IMAGE_WITH_TEXT
            else -> DeliveryEvidenceKind.TEXT
        }

        // 纯图片：正文无可读地点 / 动作文字，保留原通知，不猜图内地点，不要求转图。
        if (evidenceKind == DeliveryEvidenceKind.IMAGE_ONLY) {
            return DeliveryClassification(
                stage = DeliveryStage.UNKNOWN,
                pointMatch = DeliveryPointMatch.UNMATCHED,
                matchedPointId = null,
                matchedAlias = null,
                evidenceKind = evidenceKind,
                remindUser = false,
                preserveOriginal = true,
                reason = "纯图片通知，不猜图内地点，保留原通知",
            )
        }

        // 指定送餐员：发送人不可读或不匹配时，不把该通知当作本人到餐证据，保留原通知。
        if (convention.hasCourier) {
            val sender = notice.senderName?.trim().orEmpty()
            val courier = convention.designatedCourier!!.trim()
            if (sender.isNotEmpty() && !sender.equals(courier, ignoreCase = true)) {
                return DeliveryClassification(
                    stage = DeliveryStage.UNKNOWN,
                    pointMatch = DeliveryPointMatch.UNMATCHED,
                    matchedPointId = null,
                    matchedAlias = null,
                    evidenceKind = evidenceKind,
                    remindUser = false,
                    preserveOriginal = true,
                    reason = "非指定送餐员 $courier，保留原通知",
                )
            }
        }

        val stage = detectStage(plainText)

        // 点位匹配：本人实选点优先，其次本场其他点；同时命中多个不同点判歧义。
        val ownMatches = target.ownPoint?.let { matcher.match(plainText, listOf(it)) }.orEmpty()
        val otherMatches = matcher.match(plainText, target.otherPoints)
        val pointMatch = when {
            ownMatches.isNotEmpty() && otherMatches.isEmpty() -> DeliveryPointMatch.OWN_POINT
            ownMatches.isEmpty() && otherMatches.isNotEmpty() -> DeliveryPointMatch.OTHER_POINT
            ownMatches.isNotEmpty() && otherMatches.isNotEmpty() -> DeliveryPointMatch.AMBIGUOUS
            else -> DeliveryPointMatch.UNMATCHED
        }
        // The event store keeps evidenceKind and pointId, not pointMatch. Never persist
        // a guessed destination when one notice refers to multiple points.
        if (pointMatch == DeliveryPointMatch.AMBIGUOUS) {
            return DeliveryClassification(
                stage = stage, pointMatch = pointMatch, matchedPointId = null, matchedAlias = null,
                evidenceKind = DeliveryEvidenceKind.AMBIGUOUS, remindUser = false, preserveOriginal = true,
                reason = "同时提到多个点位，保留原通知",
            )
        }
        val matched = ownMatches.firstOrNull() ?: otherMatches.firstOrNull()

        // 未确认通知习惯：裸地点文字不构成到餐依据；缺明确阶段语义时阶段保持未知。
        val hasStageVerb = stage != DeliveryStage.UNKNOWN
        if (!convention.mode.isConfirmed && !hasStageVerb) {
            return DeliveryClassification(
                stage = DeliveryStage.UNKNOWN,
                pointMatch = pointMatch,
                matchedPointId = matched?.point?.id,
                matchedAlias = matched?.matchedAlias,
                evidenceKind = evidenceKind,
                remindUser = false,
                preserveOriginal = true,
                reason = "未确认本群通知习惯，地点文字不作到餐依据，保留原通知",
            )
        }

        val isOwnPoint = pointMatch == DeliveryPointMatch.OWN_POINT
        val remindUser = target.joined && isOwnPoint &&
            (stage == DeliveryStage.NEAR || stage == DeliveryStage.ARRIVED)
        val preserveOriginal = !remindUser

        val reason = when (pointMatch) {
            DeliveryPointMatch.OWN_POINT -> when (stage) {
                DeliveryStage.ARRIVED -> "已到本人点位，仅记录到餐提醒，不自动取餐"
                DeliveryStage.NEAR -> "即将到本人点位"
                DeliveryStage.EN_ROUTE -> "已出发，仅记录配送进展"
                DeliveryStage.DELAYED, DeliveryStage.CANCELLED, DeliveryStage.PENDING -> stage.displayName
                DeliveryStage.UNKNOWN -> "本人点位未匹配到明确阶段语义"
            }
            DeliveryPointMatch.OTHER_POINT -> "先送到其他点位，仅记录进展，不提醒本人"
            DeliveryPointMatch.AMBIGUOUS -> "同时提到多个点位，歧义保留原通知"
            DeliveryPointMatch.UNMATCHED -> "未匹配到本场取餐点，保留原通知"
        }

        return DeliveryClassification(
            stage = stage,
            pointMatch = pointMatch,
            matchedPointId = matched?.point?.id,
            matchedAlias = matched?.matchedAlias,
            evidenceKind = evidenceKind,
            remindUser = remindUser,
            preserveOriginal = preserveOriginal,
            reason = reason,
        )
    }

    internal fun detectStage(text: String): DeliveryStage {
        if (Regex("没到|未到|还没|没送|未送|不取消|不退款|[吗？?]").containsMatchIn(text)) return DeliveryStage.UNKNOWN
        if (Regex("取消配送|取消订单|取消本场|本场取消|临时取消|取消送餐|不配送|不送了|退款|退钱|停送|取消团餐").containsMatchIn(text)) {
            return DeliveryStage.CANCELLED
        }
        if (Regex("延迟|延误|推迟|延后|晚到|晚[0-9]+分钟").containsMatchIn(text)) return DeliveryStage.DELAYED
        // 先判「将到」，避免其被更宽泛的「到了」「已到」子串提前归入「已到」。
        if (nearSignals.any { text.contains(it, ignoreCase = true) }) return DeliveryStage.NEAR
        if (arrivedSignals.any { text.contains(it, ignoreCase = true) }) return DeliveryStage.ARRIVED
        if (enRouteSignals.any { text.contains(it, ignoreCase = true) }) return DeliveryStage.EN_ROUTE
        return DeliveryStage.UNKNOWN
    }

    private fun stripSenderPrefix(body: String, sender: String?): String {
        if (sender != null && (body.startsWith("$sender:") || body.startsWith("$sender："))) {
            return body.drop(sender.length + 1).trim()
        }
        return body
    }

    /**
     * 绑定来源的配送跟踪旁路判定：是否存在已跟团未取餐活动由调用方判定。
     * 仅当送餐员昵称命中、明确到餐 / 点位词命中或纯图片线索时放行到配送分类器；
     * 不承担建团判定，调用方仍需先排除开团 / 价格菜单等建团信号。
     */
    internal fun looksLikeDeliveryClue(
        body: String,
        sender: String?,
        courier: String?,
        pointNames: List<String>,
    ): Boolean {
        val text = stripSenderPrefix(body.trim(), sender)
        if (!courier.isNullOrBlank() && !sender.isNullOrBlank() &&
            sender.trim().equals(courier.trim(), ignoreCase = true)
        ) return true
        if (imageMarkers.any { text.contains(it, ignoreCase = true) }) return true
        val plain = stripImageMarkers(text)
        val compact = plain.filterNot { it.isWhitespace() }
        if (pointNames.any { name ->
                val normalized = name.filterNot { it.isWhitespace() }
                normalized.isNotEmpty() && compact.contains(normalized, ignoreCase = true)
            }
        ) return true
        return detectStage(plain) != DeliveryStage.UNKNOWN
    }

    private fun stripImageMarkers(body: String): String {
        var out = body
        for (marker in imageMarkers) {
            out = out.replace(marker, "", ignoreCase = true)
        }
        return out.filterNot { it.isWhitespace() }
    }

    /** 供仓储 / 记录层复用的地点归一化入口。 */
    internal fun normalizeLocation(raw: String?): String = PickupPointNormalizer.normalize(raw)
}
