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
    fun boundListenerMatchingNotification_isDismissed() {
        service.onListenerConnected()
        val shadow = Shadows.shadowOf(service)
        val key = shadow.addActiveNotification("com.example.chat", 7, Notification())
        val request = NotificationDismissRequest("com.example.chat", key, null, 7)

        assertThat(port.dismiss(request)).isEqualTo(DismissOutcome.DISMISSED)
    }

    @Test
    fun changedKeyPackageOrId_isNotPresentAndDoesNotDismissOthers() {
        service.onListenerConnected()
        val shadow = Shadows.shadowOf(service)
        val key = shadow.addActiveNotification("com.example.chat", 7, Notification())

        assertThat(port.dismiss(NotificationDismissRequest("com.example.chat", "0|other|tag|8|null", null, 7)))
            .isEqualTo(DismissOutcome.NOT_PRESENT)
        assertThat(port.dismiss(NotificationDismissRequest("com.other", key, null, 7)))
            .isEqualTo(DismissOutcome.NOT_PRESENT)
        assertThat(port.dismiss(NotificationDismissRequest("com.example.chat", key, null, 8)))
            .isEqualTo(DismissOutcome.NOT_PRESENT)
        assertThat(service.activeNotifications.map { it.key }).containsExactly(key)
    }

    @Test
    fun unboundListener_isUnavailable() {
        service.onListenerConnected()
        service.onListenerDisconnected()
        val request = NotificationDismissRequest("com.example.chat", "0|com.example.chat|tag|7|null", null, 7)

        assertThat(port.dismiss(request)).isEqualTo(DismissOutcome.UNAVAILABLE)
    }
}