package com.campuseats.notify

import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.Shadows.shadowOf

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AndroidKeepAlivePortTest {

    private lateinit var context: Context
    private lateinit var port: AndroidKeepAlivePort

    private val notificationManager: NotificationManager
        get() = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

    @Test
    fun duplicateEnableStartsOneServiceAndDisableStopsIt() {
        val app = shadowOf(context.applicationContext as android.app.Application)
        port.setKeepAliveNotification(true)
        port.setKeepAliveNotification(true)
        val service = app.nextStartedService
        assertThat(service).isNotNull()
        assertThat(app.nextStartedService).isNull()
        port.setKeepAliveNotification(false)
        assertThat(app.nextStoppedService.component).isEqualTo(service.component)
    }

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        port = AndroidKeepAlivePort(context)
    }

    @Test
    fun enabled_postsOngoingKeepAliveNotification() {
        port.setKeepAliveNotification(enabled = true)

        val controller = org.robolectric.Robolectric.buildService(GroupWatchService::class.java).create()
        controller.get().onStartCommand(null, 0, 1)
        val posted = shadowOf(notificationManager).allNotifications
        assertThat(posted).hasSize(1)
        val ongoing = posted.first().flags and Notification.FLAG_ONGOING_EVENT != 0
        assertThat(ongoing).isTrue()
        controller.destroy()
        assertThat(shadowOf(notificationManager).allNotifications).isEmpty()
    }

    @Test
    fun disabled_cancelsKeepAliveNotification() {
        port.setKeepAliveNotification(enabled = true)
        port.setKeepAliveNotification(enabled = false)

        assertThat(shadowOf(notificationManager).allNotifications).isEmpty()
    }

    @Test
    fun disabledWithoutPriorPost_doesNotThrow() {
        port.setKeepAliveNotification(enabled = false)
    }
}
