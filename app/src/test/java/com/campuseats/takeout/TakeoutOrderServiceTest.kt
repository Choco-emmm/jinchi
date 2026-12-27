package com.campuseats.takeout

import android.content.Context
import androidx.datastore.core.DataStoreFactory
import androidx.datastore.core.okio.OkioStorage
import androidx.datastore.preferences.core.PreferencesSerializer
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.campuseats.core.PlatformPackages
import com.campuseats.notify.NotificationSnapshot
import com.campuseats.parser.L2ParserClient
import com.campuseats.parser.ParseInput
import com.campuseats.storage.ChannelPlatform
import com.campuseats.storage.TakeoutOrderRepository
import com.campuseats.storage.UserPreferencesRepository
import com.campuseats.storage.db.CampusEatsDatabase
import com.campuseats.testutil.FakeClock
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import okio.FileSystem
import okio.Path.Companion.toOkioPath
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class TakeoutOrderServiceTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var database: CampusEatsDatabase
    private lateinit var clock: FakeClock
    private lateinit var repository: TakeoutOrderRepository
    private lateinit var preferences: UserPreferencesRepository
    private val fakeL2 = FakeL2()

    private class FakeL2(var result: Result<String> = Result.success("订单号 98765432")) : L2ParserClient {
        val calls = mutableListOf<ParseInput>()
        override suspend fun parse(input: ParseInput): Result<String> {
            calls.add(input)
            return result
        }
    }

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        database = Room.inMemoryDatabaseBuilder(context, CampusEatsDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        clock = FakeClock(1_760_000_000_000L)
        repository = TakeoutOrderRepository(database, clock)

        val prefsDir = tempFolder.newFolder("prefs")
        val scope = TestScope(UnconfinedTestDispatcher())
        val dataStore = DataStoreFactory.create(
            storage = OkioStorage(
                fileSystem = FileSystem.SYSTEM,
                serializer = PreferencesSerializer,
                producePath = { File(prefsDir, "campus_eats.preferences_pb").toOkioPath() },
            ),
            scope = scope,
        )
        preferences = UserPreferencesRepository(dataStore)
    }

    @After
    fun tearDown() {
        database.close()
    }

    private fun service(experimentalEnabled: Boolean = true) =
        TakeoutOrderService(repository, preferences, fakeL2, experimentalEnabled = experimentalEnabled)

    private fun snapshot(
        title: String?,
        text: String?,
        packageName: String = PlatformPackages.MEITUAN,
    ) = NotificationSnapshot(
        packageName = packageName,
        channelId = null,
        category = null,
        title = title,
        text = text,
        key = "takeout-test",
        tag = null,
        id = 1,
        postTimeMillis = clock.nowEpochMillis(),
    )

    @Test
    fun `disabled platform drops notification and persists nothing`() = runTest {
        val result = service().handle(snapshot("东门轻食", "商家已接单"))
        assertThat(result).isNull()
        assertThat(repository.getAll()).isEmpty()
        assertThat(fakeL2.calls).isEmpty()
    }

    @Test
    fun `enabled platform persists local order without AI call`() = runTest {
        preferences.setTakeoutPlatformEnabled(ChannelPlatform.MEITUAN, true)

        val result = service().handle(snapshot("东门轻食", "商家已接单 订单号 12345678"))

        assertThat(result).isInstanceOf(TakeoutApplyResult.Created::class.java)
        val orders = repository.getAll()
        assertThat(orders).hasSize(1)
        val order = orders.single()
        assertThat(order.platformOrderId).isEqualTo("12345678")
        assertThat(order.aiAssisted).isFalse()
        assertThat(fakeL2.calls).isEmpty()
    }

    @Test
    fun `AI off does not invoke client even when local order id is missing`() = runTest {
        preferences.setTakeoutPlatformEnabled(ChannelPlatform.MEITUAN, true)

        service().handle(snapshot("东门轻食", "商家已接单"))

        val orders = repository.getAll()
        assertThat(orders).hasSize(1)
        assertThat(orders.single().aiAssisted).isFalse()
        assertThat(fakeL2.calls).isEmpty()
    }

    @Test
    fun `phase 1 disables automatic AI egress even when text AI is enabled and order id is missing`() = runTest {
        preferences.setTakeoutPlatformEnabled(ChannelPlatform.MEITUAN, true)
        preferences.setAiTextParseEnabled(true)

        service().handle(snapshot("东门轻食", "商家已接单"))
        service().handle(snapshot("美团", "领券满 30 减 15，限时优惠"))

        val orders = repository.getAll()
        assertThat(orders).hasSize(1)
        val order = orders.single()
        assertThat(order.platformOrderId).isNull()
        assertThat(order.aiAssisted).isFalse()
        assertThat(fakeL2.calls).isEmpty()
    }

    @Test
    fun `group summary and identical ongoing refreshes are ignored without duplicating orders`() = runTest {
        preferences.setTakeoutPlatformEnabled(ChannelPlatform.MEITUAN, true)
        val svc = service()

        val summary = svc.handle(
            snapshot("美团", "2 条外卖通知").copy(isGroupSummary = true),
        )
        assertThat(summary).isInstanceOf(TakeoutApplyResult.NoChange::class.java)
        assertThat(repository.getAll()).isEmpty()

        val first = svc.handle(snapshot("东门轻食", "商家已接单").copy(isOngoing = true))
        val dup = svc.handle(snapshot("东门轻食", "商家已接单").copy(isOngoing = true))
        assertThat(first).isInstanceOf(TakeoutApplyResult.Created::class.java)
        assertThat(dup).isInstanceOf(TakeoutApplyResult.NoChange::class.java)
        assertThat(repository.getAll()).hasSize(1)
    }

    @Test
    fun `unknown and delivered-only signals persist no order`() = runTest {
        preferences.setTakeoutPlatformEnabled(ChannelPlatform.MEITUAN, true)

        service().handle(snapshot("美团外卖", "您的订单已送达"))
        service().handle(snapshot("美团外卖", "祝您用餐愉快"))

        assertThat(repository.getAll()).isEmpty()
    }

    @Test
    fun `preference defaults keep platform and text AI off`() = runTest {
        val prefs = preferences.observePreferences().first()
        assertThat(prefs.takeoutEnabledPlatforms).isEmpty()
        assertThat(prefs.aiTextParseEnabled).isFalse()
    }

    @Test
    fun `taobao disabled drops notification and persists nothing`() = runTest {
        val result = service().handle(
            snapshot("【淘宝闪购】北门粥铺", "商家已接单", PlatformPackages.TAOBAO),
        )
        assertThat(result).isNull()
        assertThat(repository.getAll()).isEmpty()
        assertThat(fakeL2.calls).isEmpty()
    }

    @Test
    fun `meituan enabled but taobao disabled drops the taobao notification`() = runTest {
        preferences.setTakeoutPlatformEnabled(ChannelPlatform.MEITUAN, true)

        val result = service().handle(
            snapshot("【淘宝闪购】北门粥铺", "商家已接单", PlatformPackages.TAOBAO),
        )

        assertThat(result).isNull()
        assertThat(repository.getAll()).isEmpty()
        assertThat(fakeL2.calls).isEmpty()
    }

    @Test
    fun `enabled taobao persists a taobao order without AI call`() = runTest {
        preferences.setTakeoutPlatformEnabled(ChannelPlatform.TAOBAO_SHANGOU, true)

        val result = service().handle(
            snapshot("【淘宝闪购】北门粥铺", "商家已接单 订单号 87654321", PlatformPackages.TAOBAO),
        )

        assertThat(result).isInstanceOf(TakeoutApplyResult.Created::class.java)
        val order = repository.getAll().single()
        assertThat(order.platform).isEqualTo(ChannelPlatform.TAOBAO_SHANGOU)
        assertThat(order.platformOrderId).isEqualTo("87654321")
        assertThat(order.aiAssisted).isFalse()
        assertThat(fakeL2.calls).isEmpty()
    }

    @Test
    fun `taobao phase 1 keeps zero automatic AI egress even when text AI is enabled`() = runTest {
        preferences.setTakeoutPlatformEnabled(ChannelPlatform.TAOBAO_SHANGOU, true)
        preferences.setAiTextParseEnabled(true)

        service().handle(
            snapshot("【淘宝闪购】北门粥铺", "商家已接单", PlatformPackages.TAOBAO),
        )
        service().handle(
            snapshot("淘宝", "您的快递已签收，快来评价", PlatformPackages.TAOBAO),
        )

        val order = repository.getAll().single()
        assertThat(order.platformOrderId).isNull()
        assertThat(order.aiAssisted).isFalse()
        assertThat(fakeL2.calls).isEmpty()
    }

    @Test
    fun `release gate drops takeout notifications even when platform switch was previously enabled`() = runTest {
        preferences.setTakeoutPlatformEnabled(ChannelPlatform.MEITUAN, true)
        preferences.setTakeoutPlatformEnabled(ChannelPlatform.TAOBAO_SHANGOU, true)

        val meituan = service(experimentalEnabled = false)
            .handle(snapshot("东门轻食", "商家已接单 订单号 12345678", PlatformPackages.MEITUAN))
        val taobao = service(experimentalEnabled = false)
            .handle(snapshot("【淘宝闪购】北门粥铺", "商家已接单 订单号 87654321", PlatformPackages.TAOBAO))

        assertThat(meituan).isNull()
        assertThat(taobao).isNull()
        assertThat(repository.getAll()).isEmpty()
        assertThat(fakeL2.calls).isEmpty()
    }
}
