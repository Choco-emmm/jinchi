package com.campuseats

import android.app.Application
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.Settings
import androidx.test.core.app.ApplicationProvider
import com.campuseats.notify.AndroidNotificationGateway
import com.campuseats.reminder.AndroidGroupBuyReminderPort
import com.campuseats.reminder.GroupBuyReminderMessage
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

@RunWith(RobolectricTestRunner::class)
class InstallIdentityTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()

    @Test
    fun debugInstallHasDistinctIdentityAndResolvesShareToOriginalClass() {
        assertThat(app.packageName).isEqualTo("cn.choconote.jinchi.debug")
        assertThat(app.applicationInfo.loadLabel(app.packageManager).toString()).isEqualTo("今吃调试版")
        val share = Intent(Intent.ACTION_SEND).setType("image/png").setPackage(app.packageName)
        assertThat(share.resolveActivity(app.packageManager)?.flattenToString())
            .isEqualTo("cn.choconote.jinchi.debug/com.campuseats.MainActivity")
    }

    @Test
    fun multiImageShareReachesSameInstallAsSingleImageShare() {
        val share = Intent(Intent.ACTION_SEND_MULTIPLE).setType("image/png").setPackage(app.packageName)
        assertThat(share.resolveActivity(app.packageManager))
            .isEqualTo(ComponentName(app, MainActivity::class.java))
    }

    @Suppress("DEPRECATION")
    @Test
    fun cameraAndUpdatesHaveSeparateProvidersOwnedByThisInstall() {
        val pm = app.packageManager
        val camera = checkNotNull(pm.resolveContentProvider("${app.packageName}.camera", PackageManager.GET_META_DATA))
        val updates = checkNotNull(pm.resolveContentProvider("${app.packageName}.updates", PackageManager.GET_META_DATA))
        assertThat(camera.name).isNotEqualTo(updates.name)
        assertThat(camera.packageName).isEqualTo(app.packageName)
        assertThat(camera.exported).isFalse()
        assertThat(camera.grantUriPermissions).isTrue()
        assertThat(camera.metaData.getInt("android.support.FILE_PROVIDER_PATHS")).isEqualTo(R.xml.camera_file_paths)
    }

    @Test
    fun oldPackageListenerGrantDoesNotAuthorizeNewInstall() {
        val listener = "com.campuseats.notify.CampusEatsNotificationListenerService"
        val key = "enabled_notification_listeners"
        Settings.Secure.putString(app.contentResolver, key, "com.campuseats/$listener")
        val gateway = AndroidNotificationGateway(app)
        assertThat(gateway.isPermissionGranted()).isFalse()
        assertThat(gateway.openPermissionSettings()).isTrue()
        val component = shadowOf(app).nextStartedActivity
            .getStringExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME)
        assertThat(component).isEqualTo("${app.packageName}/$listener")
        Settings.Secure.putString(app.contentResolver, key, component)
        assertThat(gateway.isPermissionGranted()).isTrue()
    }

    @Test
    fun testReminderUsesActualHighImportanceChannelWithoutFakeActivity() {
        val port = AndroidGroupBuyReminderPort(app)
        port.sendTestReminder()
        val manager = checkNotNull(app.getSystemService(NotificationManager::class.java))
        val posted = manager.activeNotifications.single().notification
        assertThat(posted.channelId).isEqualTo(AndroidGroupBuyReminderPort.CHANNEL_ID)
        assertThat(manager.getNotificationChannel(posted.channelId).importance)
            .isEqualTo(NotificationManager.IMPORTANCE_HIGH)
        assertThat(posted.actions.orEmpty()).isEmpty()
        assertThat(port.openChannelSettings()).isTrue()
        val intent = shadowOf(app).nextStartedActivity
        assertThat(intent.getStringExtra(Settings.EXTRA_CHANNEL_ID)).isEqualTo(posted.channelId)
    }

    @Test
    fun notificationAndChannelActionTargetCurrentInstallation() {
        AndroidGroupBuyReminderPort(app).notifyNow(GroupBuyReminderMessage("one", "开团", "午餐", listOf("lunch")))
        val manager = checkNotNull(app.getSystemService(NotificationManager::class.java))
        val notification = manager.activeNotifications.single().notification
        assertThat(shadowOf(notification.contentIntent).savedIntent.component?.packageName).isEqualTo(app.packageName)
        val action = shadowOf(notification.actions.single().actionIntent).savedIntent
        assertThat(action.component?.packageName).isEqualTo(app.packageName)
        assertThat(action.action).isEqualTo("${app.packageName}.action.LAUNCH_GROUP_ACTIVITY")
    }
}
