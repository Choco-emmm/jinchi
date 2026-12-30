package com.campuseats.notify

/**
 * 生产收起端口：经已绑定的监听服务核对通知栏活跃会话，仅当 [NotificationDismissRequest]
 * 的键、包名与实例 id 都与捕获快照一致时，才收起这一条通知。
 *
 * 监听服务未绑定、通知已被替换或不存在时，不调用任何取消接口，避免误收起其他通知。
 */
class AndroidNotificationDismissPort : NotificationDismissPort {

    override fun dismiss(request: NotificationDismissRequest): DismissOutcome = dismissTracked(request).outcome

    override fun dismissTracked(request: NotificationDismissRequest): DismissAttempt {
        val service = CampusEatsNotificationListenerService.boundService ?: return DismissAttempt(DismissOutcome.UNAVAILABLE)
        val session = service.listenerSession
        if (session == 0L || (request.listenerSession != null && request.listenerSession != session)) {
            return DismissAttempt(DismissOutcome.UNAVAILABLE)
        }
        val active = runCatching { service.activeNotifications }.getOrNull() ?: return DismissAttempt(DismissOutcome.UNAVAILABLE)
        val match = active.singleOrNull { it.key == request.key } ?: return DismissAttempt(DismissOutcome.NOT_PRESENT)
        if (match.packageName != request.packageName || match.id != request.id || match.tag != request.tag ||
            (request.postTimeMillis != null && match.postTime != request.postTimeMillis) ||
            (match.notification.flags and android.app.Notification.FLAG_GROUP_SUMMARY) != 0
        ) {
            return DismissAttempt(DismissOutcome.NOT_PRESENT)
        }
        request.conversationEvidence?.let { expected ->
            if (!WechatFoldedEvidenceEvaluator.stillMatches(expected, service.snapshotOf(match))) {
                return DismissAttempt(DismissOutcome.NOT_PRESENT)
            }
        }
        if (service !== CampusEatsNotificationListenerService.boundService || session != service.listenerSession) {
            return DismissAttempt(DismissOutcome.UNAVAILABLE)
        }
        // 删除回调只能提供实例身份，跟踪器不保留会话字段。
        return service.requestDismiss(request.copy(postTimeMillis = match.postTime, conversationEvidence = null), session)
    }
}
