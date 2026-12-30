package com.campuseats.notify

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowPowerManager
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AndroidWakeLockPortTest {

    private lateinit var context: Context
    private lateinit var port: AndroidWakeLockPort

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        port = AndroidWakeLockPort(context)
    }

    @Test
    fun acquireWithTimeout_holdsPartialWakeLock() {
        val lease = checkNotNull(port.acquire(10_000L))

        val lock = ShadowPowerManager.getLatestWakeLock()
        assertThat(lock).isNotNull()
        assertThat(lock.isHeld).isTrue()
        lease.close()
        assertThat(lock.isHeld).isFalse()
    }

    @Test
    fun manifest_requestsWakeLockPermission() {
        val info = context.packageManager.getPackageInfo(
            context.packageName,
            android.content.pm.PackageManager.GET_PERMISSIONS,
        )
        assertThat(info.requestedPermissions?.toList())
            .contains(android.Manifest.permission.WAKE_LOCK)
    }

    @Test
    fun releaseAfterAcquire_isIdempotentWithoutDoubleReleaseCrash() {
        val lease = checkNotNull(port.acquire(10_000L))
        lease.close()
        lease.close()
    }

    @Test
    fun reAcquireAfterRelease_worksAgain() {
        repeat(2) { checkNotNull(port.acquire(10_000L)).close() }

        assertThat(ShadowPowerManager.getLatestWakeLock().isHeld).isFalse()
    }

    @Test
    fun concurrentHandlers_keepWakeLockUntilLastOneReleases() {
        val first = checkNotNull(port.acquire(10_000L))
        val firstLock = ShadowPowerManager.getLatestWakeLock()
        val second = checkNotNull(port.acquire(10_000L))
        val secondLock = ShadowPowerManager.getLatestWakeLock()
        assertThat(firstLock).isNotSameInstanceAs(secondLock)
        first.close()
        first.close()
        assertThat(firstLock.isHeld).isFalse()
        assertThat(secondLock.isHeld).isTrue()
        second.close()
        assertThat(secondLock.isHeld).isFalse()
    }

    @Test
    fun timeoutAndLateCleanup_doNotReleaseAnotherNotification() {
        val first = checkNotNull(port.acquire(10_000L))
        val firstLock = ShadowPowerManager.getLatestWakeLock()
        val second = checkNotNull(port.acquire(10_000L))
        val secondLock = ShadowPowerManager.getLatestWakeLock()
        firstLock.release() // 模拟系统先释放
        first.close()
        assertThat(secondLock.isHeld).isTrue()
        second.close()
        assertThat(secondLock.isHeld).isFalse()
    }

    @Test
    fun concurrentCloseOfSameHandle_doesNotReleaseOtherNotification() {
        val lease = checkNotNull(port.acquire(10_000L))
        val firstLock = ShadowPowerManager.getLatestWakeLock()
        val other = checkNotNull(port.acquire(10_000L))
        val otherLock = ShadowPowerManager.getLatestWakeLock()
        race { lease.close() }
        assertThat(firstLock.isHeld).isFalse()
        assertThat(otherLock.isHeld).isTrue()
        other.close()
        assertThat(otherLock.isHeld).isFalse()
    }

    @Test
    fun manyConcurrentAcquireReleaseCycles_neverThrowOrLeaveLockHeld() {
        race {
            repeat(200) {
                checkNotNull(port.acquire(10_000L)).close()
            }
        }
        assertThat(ShadowPowerManager.getLatestWakeLock().isHeld).isFalse()
    }

    private fun race(action: () -> Unit) {
        val errors = Collections.synchronizedList(mutableListOf<Throwable>())
        val start = CountDownLatch(1)
        val workers = (0 until 8).map {
            thread {
                runCatching {
                    check(start.await(5, TimeUnit.SECONDS))
                    action()
                }.onFailure { errors += it }
            }
        }
        start.countDown()
        workers.forEach { it.join(20_000L) }

        assertThat(workers.none { it.isAlive }).isTrue()
        assertThat(errors).isEmpty()
    }
}
