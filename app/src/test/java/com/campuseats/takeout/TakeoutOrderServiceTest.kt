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

    private fun service(
        allowedPlatforms: Set<ChannelPlatform> = setOf(
            ChannelPlatform.MEITUAN,
            ChannelPlatform.TAOBAO_SHANGOU,
        ),
    ) = TakeoutOrderService(repository, preferences, fakeL2, allowedPlatforms = allowedPlatforms)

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
    fun `enabled taobao ignores ordinary parcel notice without persisting or calling AI`() = runTest {
        preferences.setTakeoutPlatformEnabled(ChannelPlatform.TAOBAO_SHANGOU, true)
        preferences.setAiTextParseEnabled(true)

        val result = service().handle(
            snapshot("【订单物流】", "您的包裹已放入菜鸟驿站，请凭取件码取件", PlatformPackages.TAOBAO),
        )

        assertThat(result).isInstanceOf(TakeoutApplyResult.NoChange::class.java)
        assertThat(repository.getAll()).isEmpty()
        assertThat(fakeL2.calls).isEmpty()
    }

    @Test
    fun `release gate allows meituan when enabled and still drops taobao`() = runTest {
        preferences.setTakeoutPlatformEnabled(ChannelPlatform.MEITUAN, true)
        preferences.setTakeoutPlatformEnabled(ChannelPlatform.TAOBAO_SHANGOU, true)

        val svc = service(allowedPlatforms = setOf(ChannelPlatform.MEITUAN))
        val meituan = svc.handle(snapshot("东门轻食", "商家已接单 订单号 12345678", PlatformPackages.MEITUAN))
        val taobao = svc.handle(snapshot("【淘宝闪购】北门粥铺", "商家已接单 订单号 87654321", PlatformPackages.TAOBAO))

        assertThat(meituan).isInstanceOf(TakeoutApplyResult.Created::class.java)
        assertThat(taobao).isNull()
        assertThat(repository.getAll()).hasSize(1)
        assertThat(repository.getAll().single().platform).isEqualTo(ChannelPlatform.MEITUAN)
        assertThat(fakeL2.calls).isEmpty()
    }

    @Test
    fun `replays real Xiaomi HyperOS Meituan sequence from rider pickup through delivery`() = runTest {
        preferences.setTakeoutPlatformEnabled(ChannelPlatform.MEITUAN, true)
        val svc = service()
        val merchant = "Fresh Box波奇饭·沙拉•减脂•健身餐（大学城店）"

        // 1-3: 余额赔付、余额支出、空通知全部安全忽略
        svc.handle(snapshot("余额收入提醒", "4.00元赔付已到账，点击查看>"))
        svc.handle(snapshot("余额支出提醒", "您的余额支出10.00元，点击查看>"))
        svc.handle(snapshot("", ""))
        assertThat(repository.getAll()).isEmpty()

        // 4: 普通通知「骑手已取到商品」（无 orderId）
        val pickup = svc.handle(
            snapshot("骑手已取到商品", "您的商品已从${merchant}取到，将尽快为您送达。"),
        )
        assertThat(pickup).isInstanceOf(TakeoutApplyResult.Created::class.java)
        assertThat(repository.getAll().single().merchantName).isEqualTo(merchant)

        // 5: 超级岛连推 4 次相同「商品配送中」（带 19 位 orderId）-> 合并回填同一单，其余 3 次去重
        val inTransitPayload = """
            {"param_v2":{"orderId":"1234567890123456789","title":"预计17:10-17:30送达","content":"$merchant","desc1":"商品配送中"}}
        """.trimIndent()
        fun focusSnap(payload: String) = NotificationSnapshot(
            packageName = PlatformPackages.MEITUAN,
            channelId = "mipush|com.sankuai.meituan|102328",
            category = null,
            title = "您的外卖订单正在进行中",
            text = "您可前往订单详情页查看具体进展",
            key = "0|com.sankuai.meituan|102328|real-focus|1",
            tag = null,
            id = 1,
            postTimeMillis = clock.nowEpochMillis(),
            liveFocusPayload = payload,
        )
        val firstTransit = svc.handle(focusSnap(inTransitPayload))
        assertThat(firstTransit).isInstanceOf(TakeoutApplyResult.Updated::class.java)
        repeat(3) {
            val dup = svc.handle(focusSnap(inTransitPayload))
            assertThat(dup).isInstanceOf(TakeoutApplyResult.NoChange::class.java)
        }
        assertThat(repository.getAll()).hasSize(1)
        assertThat(repository.getAll().single().platformOrderId).isEqualTo("1234567890123456789")

        // 6: GroupSummary 忽略
        val summary = svc.handle(snapshot("新消息", "你有一条新消息").copy(isGroupSummary = true))
        assertThat(summary).isInstanceOf(TakeoutApplyResult.NoChange::class.java)

        // 7: 超级岛送达通知推进至 AWAITING_PICKUP（不自动结单）
        val deliveredPayload = """
            {"param_v2":{"orderId":"1234567890123456789","title":"商品已送达","content":"$merchant","desc1":"祝您用餐愉快"}}
        """.trimIndent()
        val delivered = svc.handle(focusSnap(deliveredPayload))
        assertThat(delivered).isInstanceOf(TakeoutApplyResult.Updated::class.java)

        val order = repository.getAll().single()
        assertThat(order.status).isEqualTo(TakeoutOrderStatus.AWAITING_PICKUP)
        assertThat(order.merchantName).isEqualTo(merchant)
        assertThat(order.platformOrderId).isEqualTo("1234567890123456789")
        assertThat(order.aiAssisted).isFalse()
        assertThat(fakeL2.calls).isEmpty()
    }

    @Test
    fun `hyperos focus payload updates same placeholder notification key from accepted to awaiting pickup`() = runTest {
        preferences.setTakeoutPlatformEnabled(ChannelPlatform.MEITUAN, true)
        val svc = service()

        fun focusSnap(payload: String) = NotificationSnapshot(
            packageName = PlatformPackages.MEITUAN,
            channelId = "mipush|com.sankuai.meituan|102328",
            category = null,
            title = "您的外卖订单正在进行中",
            text = "您可前往订单详情页查看具体进展",
            key = "0|com.sankuai.meituan|102328|same|1",
            tag = null,
            id = 1,
            postTimeMillis = clock.nowEpochMillis(),
            liveFocusPayload = payload,
        )

        val accepted = svc.handle(
            focusSnap(
                """{"param_v2":{"business":"delivery","orderId":"202612270001","baseInfo":{"title":"商家已接单","content":"正在备餐"}}}""",
            ),
        )
        assertThat(accepted).isInstanceOf(TakeoutApplyResult.Created::class.java)

        val inTransit = svc.handle(
            focusSnap(
                """{"param_v2":{"business":"delivery","orderId":"202612270001","baseInfo":{"title":"骑手正在送餐","content":"距您300米"}}}""",
            ),
        )
        assertThat(inTransit).isInstanceOf(TakeoutApplyResult.NoChange::class.java)
        assertThat((inTransit as TakeoutApplyResult.NoChange).reason).isNotEqualTo("重复通知已去重")

        val delivered = svc.handle(
            focusSnap(
                """{"param_v2":{"business":"delivery","orderId":"202612270001","baseInfo":{"title":"外卖已送达","content":"请前往南门取餐点"}}}""",
            ),
        )
        assertThat(delivered).isInstanceOf(TakeoutApplyResult.Updated::class.java)

        val order = repository.getAll().single()
        assertThat(order.status).isEqualTo(TakeoutOrderStatus.AWAITING_PICKUP)
        assertThat(order.pickupPointRaw).isEqualTo("南门取餐点")
        assertThat(order.platformOrderId).isEqualTo("202612270001")
        assertThat(order.merchantName).isNotEqualTo("您的外卖订单正在进行中")
        assertThat(order.aiAssisted).isFalse()
        assertThat(fakeL2.calls).isEmpty()
    }
}
