package com.campuseats.notify

enum class DismissStatus { REQUESTED, CONFIRMED, UNCONFIRMED, SKIPPED, FAILED }

class DismissAttempt(
    val outcome: DismissOutcome,
    val instanceId: String? = null,
    val afterRecord: () -> Unit = {},
) {
    val status = when (outcome) {
        DismissOutcome.REQUESTED -> DismissStatus.REQUESTED
        DismissOutcome.DISMISSED -> DismissStatus.CONFIRMED
        DismissOutcome.NOT_PRESENT -> DismissStatus.SKIPPED
        DismissOutcome.UNAVAILABLE -> DismissStatus.FAILED
    }
}

/** 收起结果；用于审计记录保留 / 收起原因，不携带任何消息正文。 */
enum class DismissOutcome {
    REQUESTED,

    /** 精确匹配的通知已被收起。 */
    DISMISSED,

    /** 通知已不存在或已被新通知替换，未执行收起（其他通知不受影响）。 */
    NOT_PRESENT,

    /** 端口不可用（监听服务未绑定 / 系统拒绝），本次保留原通知。 */
    UNAVAILABLE,
}

/** 待收起通知的身份匹配请求；键 / 标签 / 实例 id 必须与捕获快照一致。 */
data class NotificationDismissRequest(
    val packageName: String,
    val key: String,
    val tag: String?,
    val id: Int,
    val postTimeMillis: Long? = null,
    val listenerSession: Long? = null,
    val conversationEvidence: WechatConversationEvidence? = null,
)

/**
 * 系统通知收起端口（接缝）：编排层只依赖本接口，JVM / Robolectric 测试用 Fake 记录调用，
 * 不触碰 NotificationManager 或监听服务。
 *
 * 实现侧必须按 [NotificationDismissRequest.key] 精确匹配同一条通知；
 * 通知已被替换或不存在时不得误收起其他通知。
 */
interface NotificationDismissPort {
    fun dismissTracked(request: NotificationDismissRequest): DismissAttempt = DismissAttempt(dismiss(request))

    fun dismiss(request: NotificationDismissRequest): DismissOutcome
}

/** 测试 / 装配兜底：不触碰任何系统通知。 */
object NoOpNotificationDismissPort : NotificationDismissPort {
    override fun dismiss(request: NotificationDismissRequest) = DismissOutcome.UNAVAILABLE
}
