package com.campuseats.storage

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.campuseats.storage.db.CampusEatsDatabase
import com.campuseats.testutil.FakeClock
import com.campuseats.takeout.TakeoutOrderStatus
import com.campuseats.takeout.TakeoutParsedSignal
import com.campuseats.takeout.TakeoutSignalKind
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class TakeoutOrderRepositoryTest {

    private lateinit var database: CampusEatsDatabase
    private lateinit var clock: FakeClock
    private lateinit var repository: TakeoutOrderRepository

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        database = Room.inMemoryDatabaseBuilder(context, CampusEatsDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        clock = FakeClock(1_760_000_000_000L)
        repository = TakeoutOrderRepository(database, clock)
    }

    @After
    fun tearDown() {
        database.close()
    }

    private fun accepted(orderId: String? = "12345678", merchant: String? = "东门轻食") =
        TakeoutParsedSignal(TakeoutSignalKind.ORDER_ACCEPTED, orderId, merchant)

    private fun acceptedTaobao(orderId: String? = "12345678", merchant: String? = "东门轻食") =
        TakeoutParsedSignal(
            TakeoutSignalKind.ORDER_ACCEPTED,
            orderId,
            merchant,
            platform = ChannelPlatform.TAOBAO_SHANGOU,
        )

    @Test
    fun `accepted signal persists an active pending delivery order`() = runTest {
        val result = repository.applySignal(accepted())
        assertThat(result).isInstanceOf(com.campuseats.takeout.TakeoutApplyResult.Created::class.java)

        val orders = repository.getAll()
        assertThat(orders).hasSize(1)
        val order = orders.single()
        assertThat(order.status).isEqualTo(TakeoutOrderStatus.PENDING_DELIVERY)
        assertThat(order.platform).isEqualTo(ChannelPlatform.MEITUAN)
        assertThat(order.acceptedAtEpochMillis).isEqualTo(clock.nowEpochMillis())
        assertThat(order.aiAssisted).isFalse()
    }

    @Test
    fun `duplicate accepted receipt does not create a second order`() = runTest {
        repository.applySignal(accepted())
        val second = repository.applySignal(accepted())
        assertThat(second).isInstanceOf(com.campuseats.takeout.TakeoutApplyResult.Updated::class.java)
        assertThat(repository.getAll()).hasSize(1)
    }

    @Test
    fun `two orders from same store are tracked separately by reliable order id`() = runTest {
        repository.applySignal(accepted("11111111"))
        repository.applySignal(accepted("22222222"))
        val orders = repository.getAll().sortedBy { it.platformOrderId }
        assertThat(orders).hasSize(2)
        assertThat(orders.map { it.platformOrderId }).containsExactly("11111111", "22222222")
    }

    @Test
    fun `missing order id falls back to merchant name match to avoid duplicate`() = runTest {
        repository.applySignal(accepted(orderId = null))
        val second = repository.applySignal(accepted(orderId = null))
        assertThat(second).isInstanceOf(com.campuseats.takeout.TakeoutApplyResult.Updated::class.java)
        assertThat(repository.getAll()).hasSize(1)
    }

    @Test
    fun `taobao accepted order persists with taobao platform`() = runTest {
        val result = repository.applySignal(acceptedTaobao())
        val order = (result as com.campuseats.takeout.TakeoutApplyResult.Created).order
        assertThat(order.platform).isEqualTo(ChannelPlatform.TAOBAO_SHANGOU)
        assertThat(order.status).isEqualTo(TakeoutOrderStatus.PENDING_DELIVERY)
    }

    @Test
    fun `cross-platform same store orders are not merged when order id is missing`() = runTest {
        // 同店、都缺可靠订单号：美团一笔、淘宝闪购一笔，不得按商家名跨平台串单。
        repository.applySignal(accepted(orderId = null, merchant = "连锁同店"))
        repository.applySignal(acceptedTaobao(orderId = null, merchant = "连锁同店"))

        val orders = repository.getAll()
        assertThat(orders).hasSize(2)
        assertThat(orders.map { it.platform }).containsExactly(
            ChannelPlatform.MEITUAN, ChannelPlatform.TAOBAO_SHANGOU,
        )
    }

    @Test
    fun `active counts are reported separately by platform`() = runTest {
        repository.applySignal(accepted(orderId = null, merchant = "连锁同店"))
        repository.applySignal(acceptedTaobao(orderId = null, merchant = "连锁同店"))

        val counts = repository.activeCountByPlatform().first()
        assertThat(counts[ChannelPlatform.MEITUAN]).isEqualTo(1)
        assertThat(counts[ChannelPlatform.TAOBAO_SHANGOU]).isEqualTo(1)
    }

    @Test
    fun `confirm picked up marks terminal and writes no meal record`() = runTest {
        val created = repository.applySignal(accepted())
        val order = (created as com.campuseats.takeout.TakeoutApplyResult.Created).order

        val picked = repository.confirmPickedUp(order.id)
        assertThat(picked).isNotNull()
        assertThat(picked!!.status).isEqualTo(TakeoutOrderStatus.PICKED_UP)
        assertThat(picked.pickedUpAtEpochMillis).isEqualTo(clock.nowEpochMillis())

        // 仓储不写用餐记录；终态订单在进行中流里消失。
        val active = repository.observeActive().first()
        assertThat(active).isEmpty()
    }

    @Test
    fun `cancelled terminal blocks late resurrection signal`() = runTest {
        val created = repository.applySignal(accepted())
        val order = (created as com.campuseats.takeout.TakeoutApplyResult.Created).order
        repository.markCancelled(order.id)

        val late = repository.applySignal(
            TakeoutParsedSignal(TakeoutSignalKind.DROPPED_AT_PICKUP, "12345678", "东门轻食", "南门外卖柜"),
        )
        assertThat(late).isInstanceOf(com.campuseats.takeout.TakeoutApplyResult.NoChange::class.java)
        val stored = repository.getAll().single()
        assertThat(stored.status).isEqualTo(TakeoutOrderStatus.CANCELLED)
    }

    @Test
    fun `ai assisted flag is persisted when independently authorized`() = runTest {
        val result = repository.applySignal(accepted(), aiAssisted = true)
        val order = (result as com.campuseats.takeout.TakeoutApplyResult.Created).order
        assertThat(order.aiAssisted).isTrue()
    }

    @Test
    fun `restore upsert all is idempotent on repeated import`() = runTest {
        val created = repository.applySignal(accepted())
        val order = (created as com.campuseats.takeout.TakeoutApplyResult.Created).order

        repository.upsertAll(listOf(order))
        repository.upsertAll(listOf(order))

        val restored = repository.getAll()
        assertThat(restored).hasSize(1)
        assertThat(restored.single().id).isEqualTo(order.id)
    }
}
