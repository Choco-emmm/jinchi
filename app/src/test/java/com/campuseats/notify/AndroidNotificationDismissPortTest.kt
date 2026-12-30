package com.campuseats.notify

import android.app.Application
import android.app.Notification
import com.google.common.truth.Truth.assertThat
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config

/**
 * 系统收起端口：仅在监听服务已绑定、且通知键 / 包名 / 实例 id 都精确匹配时收起；
 * 服务未绑定或通知已被替换时返回对应结果，不误动其他通知。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class AndroidNotificationDismissPortTest {

    private lateinit var service: CampusEatsNotificationListenerService
    private lateinit var port: AndroidNotificationDismissPort

    @Before
    fun setUp() {
        service = Robolectric.buildService(CampusEatsNotificationListenerService::class.java).create().get()
        port = AndroidNotificationDismissPort()
    }

    @After
    fun tearDown() {
        service.onListenerDisconnected()
    }

    @Test
    fun boundListenerMatchingNotification_onlyRequestsDismissal() {
        service.onListenerConnected()
        val shadow = Shadows.shadowOf(service)
        val key = shadow.addActiveNotification("com.example.chat", 7, Notification())
        val request = NotificationDismissRequest("com.example.chat", key, service.activeNotifications.single().tag, 7)

        val attempt = port.dismissTracked(request)
        assertThat(attempt.outcome).isEqualTo(DismissOutcome.REQUESTED)
        assertThat(attempt.status).isEqualTo(DismissStatus.REQUESTED)
        assertThat(attempt.instanceId).isNotNull()
    }

    @Test
    fun changedKeyPackageOrId_isNotPresentAndDoesNotDismissOthers() {
        service.onListenerConnected()
        val shadow = Shadows.shadowOf(service)
        val key = shadow.addActiveNotification("com.example.chat", 7, Notification())

        val tag = service.activeNotifications.single().tag
        assertThat(port.dismiss(NotificationDismissRequest("com.example.chat", "0|other|tag|8|null", tag, 7)))
            .isEqualTo(DismissOutcome.NOT_PRESENT)
        assertThat(port.dismiss(NotificationDismissRequest("com.other", key, tag, 7)))
            .isEqualTo(DismissOutcome.NOT_PRESENT)
        assertThat(port.dismiss(NotificationDismissRequest("com.example.chat", key, tag, 8)))
            .isEqualTo(DismissOutcome.NOT_PRESENT)
        assertThat(service.activeNotifications.map { it.key }).containsExactly(key)
    }

    @Test
    fun replacementTagAndPreviousConnectionCannotDismissActiveInstance() {
        service.onListenerConnected()
        val key = Shadows.shadowOf(service).addActiveNotification("com.example.chat", 7, Notification())
        val active = service.activeNotifications.single()
        val request = NotificationDismissRequest(
            active.packageName, key, active.tag, active.id, active.postTime, service.listenerSession,
        )
        assertThat(port.dismiss(request.copy(postTimeMillis = active.postTime - 1))).isEqualTo(DismissOutcome.NOT_PRESENT)
        assertThat(port.dismiss(request.copy(tag = "changed"))).isEqualTo(DismissOutcome.NOT_PRESENT)
        service.onListenerDisconnected()
        assertThat(port.dismiss(request)).isEqualTo(DismissOutcome.UNAVAILABLE)
        service.onListenerConnected()
        assertThat(port.dismiss(request)).isEqualTo(DismissOutcome.UNAVAILABLE)
        assertThat(service.activeNotifications.single().key).isEqualTo(key)
    }

    @Test
    fun unboundListener_isUnavailable() {
        service.onListenerConnected()
        service.onListenerDisconnected()
        val request = NotificationDismissRequest("com.example.chat", "0|com.example.chat|tag|7|null", null, 7)

        assertThat(port.dismiss(request)).isEqualTo(DismissOutcome.UNAVAILABLE)
    }
}