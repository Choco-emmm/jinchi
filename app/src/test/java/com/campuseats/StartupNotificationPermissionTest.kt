package com.campuseats

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = CampusEatsApplication::class)
class StartupNotificationPermissionTest {
    @Test fun startupDoesNotRequestNotificationPermission() {
        Robolectric.buildActivity(MainActivity::class.java).create().use { controller ->
            assertThat(shadowOf(controller.get()).lastRequestedPermission).isNull()
        }
    }
}
