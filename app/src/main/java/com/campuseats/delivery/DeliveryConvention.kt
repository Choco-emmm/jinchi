package com.campuseats.delivery

/**
 * 某发团来源平时怎么通知到餐（B30 · 逐群通知习惯）。
 *
 * - [TEXT]：通知以纯文字写出地点与到餐语义；
 * - [IMAGE_WITH_TEXT]：图片旁附地点 / 到餐文字；
 * - [IMAGE_ONLY]：只发图片，正文无可读文字；
 * - [UNKNOWN]：尚未确认该群通知习惯（默认值）。
 *
 * 未确认约定（[UNKNOWN]）时，地点文字 alone 不能作为到餐依据，必须有明确的到餐 / 将到语义；
 * 仅在已确认约定后，才把符合约定的地点文字用作到餐判断。
 */
enum class DeliveryMessageMode(val displayName: String) {
    TEXT("文字"),
    IMAGE_WITH_TEXT("图片附文字"),
    IMAGE_ONLY("只发图片"),
    UNKNOWN("未知"),

    ;

    /** 是否已由用户明确确认通知习惯；未确认前不采信裸地点文字。 */
    val isConfirmed: Boolean get() = this != UNKNOWN

    companion object {
        /** 旧库 / 旧备份缺枚举名时回退 [UNKNOWN]，非法名一律不抛。 */
        fun fromRaw(raw: String?): DeliveryMessageMode =
            entries.firstOrNull { it.name == raw } ?: UNKNOWN
    }
}

/**
 * 逐群配送约定：通知习惯 + 指定送餐员（可选）。缺省为未约定、未指定送餐员。
 *
 * @property mode 该群平时的到餐通知形态；未确认时要求明确语义。
 * @property designatedCourier 指定送餐员昵称；为空表示不限制发送人。
 */
data class DeliveryConvention(
    val mode: DeliveryMessageMode = DeliveryMessageMode.UNKNOWN,
    val designatedCourier: String? = null,
) {
    val hasCourier: Boolean get() = !designatedCourier.isNullOrBlank()

    companion object {
        val DEFAULT = DeliveryConvention()
    }
}
