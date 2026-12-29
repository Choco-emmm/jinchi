package com.campuseats.notify

import com.campuseats.testutil.FakeClock
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.Test

class NotificationDismissTrackerTest {
    private val clock = FakeClock(100L)
    private val target = NotificationDismissRequest("chat", "key", null, 7, 10L)
    private val tracker = NotificationDismissTracker(clock)

    @Test
    fun onlyExactListenerRemovalConfirmsOnce() = runTest {
        tracker.removed(target, true)
        val ticket = checkNotNull(tracker.request(target) { assertThat(it).isEqualTo(target.key) })
        tracker.removed(target.copy(tag = ""), true)
        tracker.removed(target.copy(id = 8), true)
        tracker.removed(target.copy(packageName = "other"), true)
        assertThat(ticket.completion.isCompleted).isFalse()
        tracker.removed(target, true)
        tracker.removed(target, false)
        tracker.timeout(ticket)
        assertThat(ticket.completion.await()).isEqualTo(DismissStatus.CONFIRMED)
        assertThat(tracker.request(target) { error("duplicate") }).isNull()
    }

    @Test
    fun stillActiveMissingAndLateCallbacksNeverConfirm() = runTest {
        val active = NotificationDismissTracker(clock) { true }
        val first = checkNotNull(active.request(target) {})
        active.removed(target, true)
        assertThat(first.completion.await()).isEqualTo(DismissStatus.UNCONFIRMED)
        val missing = checkNotNull(tracker.request(target) {})
        val other = target.copy(key = "other")
        val late = checkNotNull(tracker.request(other) {})
        clock.advanceByMillis(NotificationDismissTracker.TIMEOUT_MS)
        tracker.timeout(missing)
        tracker.removed(other, true)
        assertThat(missing.completion.await()).isEqualTo(DismissStatus.UNCONFIRMED)
        assertThat(late.completion.await()).isEqualTo(DismissStatus.UNCONFIRMED)
    }

    @Test
    fun swipeAndReplacementSkipAndOldRemovalCannotConfirmNewRequest() = runTest {
        val first = checkNotNull(tracker.request(target) {})
        tracker.removed(target, false)
        tracker.removed(target, true)
        assertThat(first.completion.await()).isEqualTo(DismissStatus.SKIPPED)
        val next = target.copy(postTimeMillis = 11L)
        val second = checkNotNull(tracker.request(next) {})
        val replacement = next.copy(id = 8)
        tracker.posted(replacement)
        assertThat(second.completion.await()).isEqualTo(DismissStatus.SKIPPED)
        val third = checkNotNull(tracker.request(replacement) {})
        tracker.removed(next, true)
        assertThat(third.completion.isCompleted).isFalse()
        tracker.posted(replacement.copy(postTimeMillis = 12L))
        assertThat(third.completion.await()).isEqualTo(DismissStatus.SKIPPED)
    }

    @Test
    fun permissionFailureDisconnectAndReconnect() = runTest {
        val denied = checkNotNull(tracker.request(target) { throw SecurityException() })
        assertThat(denied.completion.await()).isEqualTo(DismissStatus.FAILED)
        val old = target.copy(postTimeMillis = 11L)
        val pending = checkNotNull(tracker.request(old) {})
        tracker.disconnect()
        val fresh = target.copy(postTimeMillis = 12L)
        val current = checkNotNull(tracker.request(fresh) {})
        tracker.removed(old, true)
        assertThat(pending.completion.await()).isEqualTo(DismissStatus.FAILED)
        assertThat(current.completion.isCompleted).isFalse()
        tracker.removed(fresh, true)
        assertThat(current.completion.await()).isEqualTo(DismissStatus.CONFIRMED)
    }
}
