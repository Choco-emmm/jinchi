package com.campuseats.notify

import com.campuseats.core.Clock
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Deferred
import java.util.UUID

/** 会话由监听服务校验。只保留实例身份，不保留通知内容。 */
class NotificationDismissTracker(
    private val clock: Clock,
    private val isActive: ((NotificationDismissRequest) -> Boolean)? = null,
) {
    class Pending internal constructor(internal val started: Long) {
        internal var failed = false
        val instanceId = UUID.randomUUID().toString()
        internal val result = CompletableDeferred<DismissStatus>()
        val completion: Deferred<DismissStatus> get() = result
    }

    private val pending = mutableMapOf<NotificationDismissRequest, Pending>()
    private val recent = linkedSetOf<NotificationDismissRequest>()

    @Synchronized
    fun request(request: NotificationDismissRequest, cancel: (String) -> Unit): Pending? {
        val target = request.copy(listenerSession = null)
        if (target.postTimeMillis == null || target in pending || target in recent) return null
        posted(target)
        val ticket = Pending(clock.nowEpochMillis())
        pending[target] = ticket
        try {
            cancel(target.key)
        } catch (_: Exception) {
            ticket.failed = true
            finish(target, DismissStatus.FAILED)
        }
        return ticket
    }

    @Synchronized
    fun posted(request: NotificationDismissRequest) {
        val target = request.copy(listenerSession = null)
        pending.keys.filter {
            it.packageName == target.packageName && it.key == target.key && it != target
        }.forEach { finish(it, DismissStatus.SKIPPED) }
    }

    @Synchronized
    fun removed(request: NotificationDismissRequest, listenerCancel: Boolean) {
        val target = request.copy(listenerSession = null)
        val ticket = pending[target] ?: return
        val status = when {
            !listenerCancel -> DismissStatus.SKIPPED
            clock.nowEpochMillis() - ticket.started >= TIMEOUT_MS -> DismissStatus.UNCONFIRMED
            else -> try {
                if (isActive?.invoke(target) == true) DismissStatus.UNCONFIRMED else DismissStatus.CONFIRMED
            } catch (_: Exception) {
                DismissStatus.FAILED
            }
        }
        finish(target, status)
    }

    @Synchronized
    fun timeout(ticket: Pending) {
        val target = pending.entries.firstOrNull { it.value === ticket }?.key ?: return
        finish(target, DismissStatus.UNCONFIRMED)
    }

    @Synchronized
    fun disconnect() {
        pending.keys.toList().forEach { finish(it, DismissStatus.FAILED) }
    }

    private fun finish(target: NotificationDismissRequest, status: DismissStatus) {
        val ticket = pending.remove(target) ?: return
        recent.add(target)
        if (recent.size > 512) recent.remove(recent.first())
        ticket.result.complete(status)
    }

    companion object {
        const val TIMEOUT_MS = 5_000L
    }
}
