package com.campuseats.capture

/** Only short, affirmative status notices bypass open-keyword triggers. */
internal object BookingStatusNotice {
    private val stop = Regex("""(?:已经|现已|已)?停止接(?:龙|单)|(?:午餐|晚餐|本|整|这场)团(?:已|已经)?取消""")
    private val resume = Regex("""(?:继续接(?:龙|单)|重新开放|恢复接单)""")
    private val personalOrder = Regex("""(?:我|有人|个人)取消|取消(?:了)?(?:订单|一份|\d+份)""")
    private val uncertain = Regex("[?？]|是否|不要|并未|没有|尚未|不再|不能|如果|如需|不会|未停止|请勿|不可")
    private val scheduled = Regex("明天|后天|将于|即将|届时|稍后|之后|以后|[0-9一二三四五六七八九十]+[点:：]")
    fun ambiguousStop(text: String) = (stop.containsMatchIn(text) || resume.containsMatchIn(text)) &&
        !continues(text) && !personal(text) &&
        (uncertain.containsMatchIn(text) || scheduled.containsMatchIn(text) || text.length > 60 || ("午餐" in text && "晚餐" in text))
    fun personal(text: String) = personalOrder.containsMatchIn(text)
    fun continues(text: String) = resume.containsMatchIn(text) && !uncertain.containsMatchIn(text) &&
        !scheduled.containsMatchIn(text) && text.length <= 60
    fun reopens(text: String) = continues(text) && ("重新开放" in text || "恢复接单" in text)
    fun stops(text: String) = stop.containsMatchIn(text) && !uncertain.containsMatchIn(text) &&
        !personal(text) && !continues(text) && text.length <= 60 && !("午餐" in text && "晚餐" in text)
    fun matches(text: String) = personal(text) || continues(text) || stops(text) || ambiguousStop(text)
}
