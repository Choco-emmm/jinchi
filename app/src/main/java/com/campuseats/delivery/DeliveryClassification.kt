package com.campuseats.delivery

import com.campuseats.parser.TriggerAttachmentKind
import com.campuseats.storage.PickupPoint

/**
 * 配送通知里提到的点位与本人本场实选点的匹配关系。
 */
enum class DeliveryPointMatch(val displayName: String) {
    /** 提到的是本人本场实选取餐点。 */
    OWN_POINT("本人点位"),

    /** 提到的是本场其他取餐点（仅作配送进展，不向本人发到餐提醒）。 */
    OTHER_POINT("其他点位"),

    /** 同时提到多个点位 / 地点与场次歧义，无法归到唯一点位。 */
    AMBIGUOUS("歧义点位"),

    /** 未提到可识别的取餐点。 */
    UNMATCHED("未匹配"),
}

/**
 * 一条待判断的配送通知（纯数据，不含 Android 对象）。
 *
 * @param body 可读正文；图片占位标记保留在正文里供形态判断。
 * @param senderName 发送人昵称；不可读时为 null。
 * @param attachments 从正文 / 载体推断出的附件类型。
 * @param epochMillis 通知到达本机时刻。
 */
data class DeliveryNotice(
    val body: String,
    val senderName: String?,
    val attachments: Set<TriggerAttachmentKind>,
    val epochMillis: Long,
)

/**
 * 本场用于匹配的本人侧上下文：是否已跟团、本人实选取餐点与本场其他可选点。
 * 学校、群默认点、商家提供地点都不能代替本场实选点。
 */
data class DeliveryTarget(
    val joined: Boolean,
    val ownPoint: PickupPoint?,
    val otherPoints: List<PickupPoint> = emptyList(),
)

/**
 * 本地规则对一条配送通知的判定结果。
 *
 * @param stage 出发 / 将到 / 已到 / 未知。
 * @param pointMatch 点位匹配关系。
 * @param matchedPointId 命中的取餐点 id；未命中为 null。
 * @param matchedAlias 命中时实际用到的名称 / 别名。
 * @param evidenceKind 证据形态。
 * @param remindUser 是否应向本人发到餐提醒；其他点位、纯图片、歧义与未跟团均不提醒。
 * @param preserveOriginal 是否保留原通知（不收起）；纯图片、歧义、证据不足一律保留。
 * @param reason 可读判定原因，供处理记录与排查展示。
 */
data class DeliveryClassification(
    val stage: DeliveryStage,
    val pointMatch: DeliveryPointMatch,
    val matchedPointId: String?,
    val matchedAlias: String?,
    val evidenceKind: DeliveryEvidenceKind,
    val remindUser: Boolean,
    val preserveOriginal: Boolean,
    val reason: String,
) {
    /** 提醒只到「到本人点位」为止，绝不自动标记取餐完成。 */
    val isConfidentOwnArrival: Boolean get() = remindUser && pointMatch == DeliveryPointMatch.OWN_POINT
}
