package com.campuseats.storage

/**
 * 本场变动类型（B29 · 本场取餐点与变更）：记录一场开团活动从跟团到结束过程中，
 * 用户动作或本机证据触发的关键变化，供截单后回看「本场发生了什么」。
 *
 * 与配送三阶段（出发 / 将到 / 已到，属后续配送跟踪票）正交：本票只记录本场本人侧与
 * 明确证据触发的状态变化，不据此推断本人已到餐。
 */
enum class ActivityChangeKind(val displayName: String) {
    /** 标记已跟团（首次跟团）。 */
    JOINED("已跟团"),
    /** 本场实选取餐点发生变化（含首次选点与后续改点）。 */
    PICKUP_POINT_CHANGED("改点"),
    /** 取餐速记发生变化。 */
    NOTE_CHANGED("速记变更"),
    /** 配送 / 取餐时间被推迟（延迟）。 */
    DELIVERY_DELAYED("延迟"),
    /** 本期取消（用户跳过或明确取消接单）。 */
    CANCELED("取消"),
    /** 取餐完成 / 收货确认，本场结束。 */
    COMPLETED("已完成"),
    /** 明确停接（含自动停接与手动关闭）。 */
    CLOSED("停接"),
    /** 群内追加的配菜 / 菜单 / 供应变更说明，作为开团情报留存。 */
    SUPPLEMENT("群补充"),
    ;

    companion object {
        /** 旧备份 / 旧库缺枚举名时回退为停接之外的安全值；非法名一律不抛。 */
        fun fromName(name: String?): ActivityChangeKind =
            entries.firstOrNull { it.name == name } ?: CLOSED
    }
}

/** 变动证据来源：用户人工动作或本机捕获证据。 */
enum class ChangeEvidenceSource(val displayName: String) {
    MANUAL("人工"),
    CAPTURED("本机证据"),
    ;

    companion object {
        fun fromName(name: String?): ChangeEvidenceSource =
            entries.firstOrNull { it.name == name } ?: MANUAL
    }
}

/**
 * 一场活动的一条本场变动记录（GLOSSARY「开团活动」变更回看）。
 *
 * @property id 记录 id；备份往返由 id 保持稳定。
 * @property activityId 所属活动 id。
 * @property kind 变动类型。
 * @property recordedAtEpochMillis 该变动在本机被记录的时刻（证据到达 / 动作发生时刻优先）。
 * @property evidenceSource 触发来源。
 * @property detail 可读说明（如点名称、速记内容、延迟后的时刻）；可为空。
 * @property pointId 关联的实选取餐点 id；非点位变动时为 null。
 */
data class ActivityChangeEvent(
    val id: String,
    val activityId: String,
    val kind: ActivityChangeKind,
    val recordedAtEpochMillis: Long,
    val evidenceSource: ChangeEvidenceSource = ChangeEvidenceSource.MANUAL,
    val detail: String? = null,
    val pointId: String? = null,
) {
    /**
     * 去重指纹：同一场、同一类型、同一说明与点位只记一条；重复通知 / 重复提交不产生
     * 多条相同变动。指纹不含记录时刻，避免同一事实多次到达被当成不同变动。
     */
    fun fingerprint(): String = ActivityChangeEvents.fingerprint(activityId, kind, detail, pointId)
}

/**
 * 本场变动的纯规则：由前后两个活动快照 diff 出应记录的变动。零 Android 依赖，
 * 仓储层拿到 diff 结果后在同一事务内落库；终态（已完成 / 已取消）之后的迟到 diff 不回退。
 */
object ActivityChangeRecorder {

    /**
     * 对比 [previous]（保存前快照）与 [current]（保存后快照），返回需要新增的变动。
     *
     * 规则口径：
     * - 处置从非跟团进入已跟团 → [ActivityChangeKind.JOINED]；
     * - 实选取餐点变化 → [ActivityChangeKind.PICKUP_POINT_CHANGED]（首次选点也算改点）；
     * - 取餐速记变化 → [ActivityChangeKind.NOTE_CHANGED]；
     * - 配送 / 取餐时刻后移 → [ActivityChangeKind.DELIVERY_DELAYED]；
     * - 处置变为跳过 → [ActivityChangeKind.CANCELED]；
     * - 终态（已完成 / 取消 / 停接）之后不再追加同类型变动。
     */
    fun diff(
        previous: GroupBuyActivity?,
        current: GroupBuyActivity,
        nowEpochMillis: Long,
        evidenceSource: ChangeEvidenceSource,
    ): List<ActivityChangeEvent> {
        val events = mutableListOf<ActivityChangeEvent>()
        val base = previous
        if (base == null) return events

        // 已进入终态（跳过 / 停接 / 已完成取餐）后，迟到的重复 diff 不回补变动记录。
        val terminal = base.disposition == GroupBuyDisposition.SKIPPED ||
            base.isClosed || base.pickupAtEpochMillis != null
        if (terminal) return events

        if (current.disposition == GroupBuyDisposition.JOINED &&
            base.disposition != GroupBuyDisposition.JOINED
        ) {
            events += ActivityChangeEvent(
                id = "",
                activityId = current.id,
                kind = ActivityChangeKind.JOINED,
                recordedAtEpochMillis = nowEpochMillis,
                evidenceSource = evidenceSource,
            )
        }

        if (current.actualPickupPointId != null && current.actualPickupPointId != base.actualPickupPointId) {
            events += ActivityChangeEvent(
                id = "",
                activityId = current.id,
                kind = ActivityChangeKind.PICKUP_POINT_CHANGED,
                recordedAtEpochMillis = nowEpochMillis,
                evidenceSource = evidenceSource,
                pointId = current.actualPickupPointId,
            )
        }

        if (current.pickupNote != base.pickupNote && current.pickupNote != null) {
            events += ActivityChangeEvent(
                id = "",
                activityId = current.id,
                kind = ActivityChangeKind.NOTE_CHANGED,
                recordedAtEpochMillis = nowEpochMillis,
                evidenceSource = evidenceSource,
                detail = current.pickupNote,
            )
        }

        val laterDelivery = listOfNotNull(current.deliveryStartEpochMillis, current.deliveryEndEpochMillis)
            .maxOrNull()
        val priorDelivery = listOfNotNull(base.deliveryStartEpochMillis, base.deliveryEndEpochMillis)
            .maxOrNull()
        if (laterDelivery != null && priorDelivery != null && laterDelivery > priorDelivery) {
            events += ActivityChangeEvent(
                id = "",
                activityId = current.id,
                kind = ActivityChangeKind.DELIVERY_DELAYED,
                recordedAtEpochMillis = nowEpochMillis,
                evidenceSource = evidenceSource,
            )
        }

        if (current.disposition == GroupBuyDisposition.SKIPPED &&
            base.disposition != GroupBuyDisposition.SKIPPED
        ) {
            events += ActivityChangeEvent(
                id = "",
                activityId = current.id,
                kind = ActivityChangeKind.CANCELED,
                recordedAtEpochMillis = nowEpochMillis,
                evidenceSource = evidenceSource,
            )
        }

        return events
    }
}

internal object ActivityChangeEvents {
    fun fingerprint(
        activityId: String,
        kind: ActivityChangeKind,
        detail: String?,
        pointId: String?,
    ): String = listOf(
        activityId,
        kind.name,
        detail?.trim().orEmpty(),
        pointId.orEmpty(),
    ).joinToString("|")
}
