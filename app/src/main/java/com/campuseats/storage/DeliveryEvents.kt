package com.campuseats.storage

import com.campuseats.delivery.DeliveryEvidenceKind
import com.campuseats.delivery.DeliveryStage

/**
 * 一场校园团餐活动观察到的配送进展记录（B30 · 本地配送与图片保护）。
 *
 * 与 B29 本场变动记录正交：本记录只跟踪本机收到的配送阶段证据（出发 / 将到 / 已到），
 * 不据此推断本人已取餐，也不回写人工处置。重复到达的同一事实按指纹去重，只记一条。
 *
 * @property id 记录 id；备份往返由 id 保持稳定。
 * @property activityId 所属活动 id。
 * @property stage 配送阶段。
 * @property pointId 命中的取餐点 id；未命中为 null。
 * @property matchedAlias 命中时用到的名称 / 别名。
 * @property senderName 发送人昵称；不可读为 null。
 * @property evidenceKind 证据形态（文字 / 图文 / 纯图片 / 歧义）。
 * @property detail 可读说明或原文片段；可为空。
 * @property sourceKey 来源会话标识；便于按来源追溯。
 * @property recordedAtEpochMillis 证据到达本机时刻。
 */
data class DeliveryEvent(
    val id: String,
    val activityId: String,
    val stage: DeliveryStage,
    val pointId: String?,
    val matchedAlias: String?,
    val senderName: String?,
    val evidenceKind: DeliveryEvidenceKind,
    val detail: String?,
    val sourceKey: String?,
    val recordedAtEpochMillis: Long,
) {
    /**
     * 去重指纹：同一场、同阶段、同点位、同证据形态与同一说明只记一条；
     * 不含记录时刻，避免同一配送事实重复到达被当成新进展。
     */
    fun fingerprint(): String =
        DeliveryEvents.fingerprint(activityId, stage, pointId, evidenceKind, detail)
}

internal object DeliveryEvents {
    fun fingerprint(
        activityId: String,
        stage: DeliveryStage,
        pointId: String?,
        evidenceKind: DeliveryEvidenceKind,
        detail: String?,
    ): String = listOf(
        activityId,
        stage.name,
        pointId.orEmpty(),
        evidenceKind.name,
        detail?.trim().orEmpty(),
    ).joinToString("|")
}
