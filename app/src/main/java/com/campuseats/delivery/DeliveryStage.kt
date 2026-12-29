package com.campuseats.delivery

/**
 * 校园团餐配送阶段（B30 · 本地配送与图片保护）。
 *
 * 阶段只由本机已落库的明确证据派生，不按历史顺序、固定间隔或预计时间推断本人已到餐；
 * 「已到」也只表示该点位的送达通知，不自动标记本人取餐完成。
 */
enum class DeliveryStage(val displayName: String) {
    /** 已出发 / 配送中。 */
    EN_ROUTE("出发"),

    /** 快到 / 即将抵达本人点位。 */
    NEAR("将到"),

    /** 已送到本人点位。 */
    ARRIVED("已到"),

    DELAYED("配送延迟"),
    CANCELLED("取消或退款"),
    PENDING("待确认归属"),

    /** 证据不足，阶段无法判断。 */
    UNKNOWN("未知"),

    ;

    companion object {
        /** 旧库 / 旧备份缺枚举名时回退 [UNKNOWN]，非法名一律不抛。 */
        fun fromRaw(raw: String?): DeliveryStage =
            entries.firstOrNull { it.name == raw } ?: UNKNOWN
    }
}

/**
 * 一条配送通知携带的证据形态；用于区分纯图片、图文与歧义通知，图片内容不做 OCR / 视觉猜测。
 */
enum class DeliveryEvidenceKind(val displayName: String) {
    /** 仅有可读文字。 */
    TEXT("文字"),

    /** 图片旁附可读文字。 */
    IMAGE_WITH_TEXT("图片附文字"),

    /** 纯图片（正文只有图片占位，无可读地点 / 动作文字）。 */
    IMAGE_ONLY("只发图片"),

    /** 地点 / 场次有歧义，无法归到唯一点位。 */
    AMBIGUOUS("歧义"),

    ;

    companion object {
        fun fromRaw(raw: String?): DeliveryEvidenceKind =
            entries.firstOrNull { it.name == raw } ?: AMBIGUOUS
    }
}
