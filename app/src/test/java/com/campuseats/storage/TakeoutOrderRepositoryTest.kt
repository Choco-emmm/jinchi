package com.campuseats.storage

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.campuseats.storage.db.CampusEatsDatabase
import com.campuseats.testutil.FakeClock
import com.campuseats.takeout.TakeoutApplyResult
import com.campuseats.takeout.TakeoutNotificationParser
import com.campuseats.takeout.TakeoutOrderItem
import com.campuseats.takeout.TakeoutOrderRole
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
    fun `missing order id creates separate orders on second accept and refuses ambiguous updates`() = runTest {
        // ADR-0030：缺订单号时新的「商家已接单」独立建单防同店双单串单；多单存在时不自动改写或误取消。
        repository.applySignal(accepted(orderId = null))
        val second = repository.applySignal(accepted(orderId = null))
        assertThat(second).isInstanceOf(TakeoutApplyResult.Created::class.java)
        assertThat(repository.getAll()).hasSize(2)

        val ambiguousDeliver = repository.applySignal(
            TakeoutParsedSignal(TakeoutSignalKind.DELIVERED_NOTICE, null, "东门轻食"),
        )
        assertThat(ambiguousDeliver).isInstanceOf(TakeoutApplyResult.NoChange::class.java)
        assertThat(repository.getAll().all { it.status == TakeoutOrderStatus.PENDING_DELIVERY }).isTrue()

        val ambiguousCancel = repository.applySignal(
            TakeoutParsedSignal(TakeoutSignalKind.CANCELLED, null, "东门轻食"),
        )
        assertThat(ambiguousCancel).isInstanceOf(TakeoutApplyResult.NoChange::class.java)
        assertThat(repository.getAll().all { it.isActive }).isTrue()
    }

    @Test
    fun `anonymous accepted receipt joins the unique active order instead of creating a duplicate`() = runTest {
        val first = repository.applySignal(accepted(orderId = null, merchant = "俞小茶"))
        assertThat(first).isInstanceOf(TakeoutApplyResult.Created::class.java)
        val second = repository.applySignal(accepted(orderId = null, merchant = null))

        assertThat(second).isInstanceOf(TakeoutApplyResult.Updated::class.java)
        val order = repository.getAll().single()
        assertThat(order.merchantName).isEqualTo("俞小茶")
        assertThat(order.status).isEqualTo(TakeoutOrderStatus.PENDING_DELIVERY)
    }

    @Test
    fun `named accepted receipt backfills the unique anonymous active order instead of creating a duplicate`() = runTest {
        val first = repository.applySignal(accepted(orderId = null, merchant = null))
        assertThat(first).isInstanceOf(TakeoutApplyResult.Created::class.java)
        val second = repository.applySignal(accepted(orderId = null, merchant = "俞小茶"))

        assertThat(second).isInstanceOf(TakeoutApplyResult.Updated::class.java)
        val order = repository.getAll().single()
        assertThat(order.merchantName).isEqualTo("俞小茶")
        val delivered = repository.applySignal(
            TakeoutParsedSignal(TakeoutSignalKind.DELIVERED_NOTICE, null, "俞小茶", "南门取餐点"),
        )
        assertThat(delivered).isInstanceOf(TakeoutApplyResult.Updated::class.java)
        assertThat(repository.getAll().single().status).isEqualTo(TakeoutOrderStatus.AWAITING_PICKUP)
    }

    @Test
    fun `anonymous accepted receipt never creates a third card when multiple active orders exist`() = runTest {
        repository.applySignal(accepted(orderId = "11111111", merchant = "俞小茶"))
        repository.applySignal(accepted(orderId = null, merchant = "东门轻食"))
        val anonymous = repository.applySignal(accepted(orderId = null, merchant = null))

        assertThat(anonymous).isInstanceOf(TakeoutApplyResult.NoChange::class.java)
        assertThat(repository.getAll()).hasSize(2)
    }

    @Test
    fun `named accepted receipt with new id fills anonymous order and preserves user fields`() = runTest {
        val first = (repository.applySignal(accepted(null, null)) as TakeoutApplyResult.Created).order
        val linked = first.copy(items = listOf(TakeoutOrderItem("意面", 1)), mealSlot = MealSlot.LUNCH)
        repository.upsertAll(listOf(linked))
        clock.advanceByMillis(60_000L)

        val result = repository.applySignal(accepted())
        assertThat(result).isInstanceOf(TakeoutApplyResult.Updated::class.java)
        assertThat(repository.getAll().single()).isEqualTo(
            linked.copy(platformOrderId = "12345678", merchantName = "东门轻食", updatedAtEpochMillis = clock.nowEpochMillis()),
        )
    }

    @Test
    fun `new accepted identity does not claim the only anonymous card among several orders`() = runTest {
        val first = (repository.applySignal(accepted(null, null)) as TakeoutApplyResult.Created).order
        repository.upsertAll(listOf(first.copy(id = "other", merchantName = "另一家")))
        val before = repository.getAll()

        for (orderId in listOf(null, "12345678")) {
            val result = repository.applySignal(accepted(orderId))
            assertThat(result).isInstanceOf(TakeoutApplyResult.NoChange::class.java)
        }
        assertThat(repository.getAll()).containsExactlyElementsIn(before)
    }

    @Test
    fun `legacy generic delivery with first id updates only compatible named card`() = runTest {
        val first = (repository.applySignal(accepted(null)) as TakeoutApplyResult.Created).order
        val other = first.copy(id = "other", merchantName = null, platformOrderId = "87654321")
        repository.upsertAll(listOf(other))

        repository.applySignal(TakeoutParsedSignal(TakeoutSignalKind.DELIVERED_NOTICE, "12345678", null))

        val delivered = repository.getById(first.id)!!
        assertThat(delivered.status).isEqualTo(TakeoutOrderStatus.AWAITING_PICKUP)
        assertThat(delivered.platformOrderId).isEqualTo("12345678")
        assertThat(repository.getById(other.id)).isEqualTo(other)
    }

    @Test
    fun `legacy pair waits for identifying evidence and never removes anonymous record`() = runTest {
        val first = (repository.applySignal(accepted(null)) as TakeoutApplyResult.Created).order
        val anonymous = first.copy(id = "legacy", merchantName = null)
        repository.upsertAll(listOf(anonymous))
        for (orderId in listOf(null, "12345678")) {
            val result = repository.applySignal(TakeoutParsedSignal(TakeoutSignalKind.DELIVERED_NOTICE, orderId, null))
            assertThat(result).isInstanceOf(TakeoutApplyResult.NoChange::class.java)
        }
        assertThat(repository.getAll()).containsExactly(first, anonymous)

        repository.applySignal(TakeoutParsedSignal(TakeoutSignalKind.DELIVERED_NOTICE, "12345678", first.merchantName))
        assertThat(repository.getById(first.id)?.status).isEqualTo(TakeoutOrderStatus.AWAITING_PICKUP)
        assertThat(repository.getById(anonymous.id)).isEqualTo(anonymous)
    }

    @Test
    fun `new id cannot claim a stale anonymous order or a different platform`() = runTest {
        val first = (repository.applySignal(accepted(null, null)) as TakeoutApplyResult.Created).order
        repository.applySignal(acceptedTaobao())
        clock.advanceByMillis(91 * 60_000L)
        repository.applySignal(accepted())
        assertThat(repository.getAll()).hasSize(3)
        assertThat(repository.getById(first.id)).isEqualTo(first)
    }

    @Test
    fun `first reliable id waits for same store manual confirmation before touching anonymous card`() = runTest {
        repository.applySignal(accepted(null, null))
        repository.createManual(ChannelPlatform.MEITUAN, null, "东门轻食", emptyList(), null, null)
        val before = repository.getAll()

        assertThat(repository.applySignal(accepted())).isInstanceOf(TakeoutApplyResult.AmbiguousMatch::class.java)
        assertThat(repository.getAll()).containsExactlyElementsIn(before)
    }

    @Test
    fun `missing order id updates unique active order on delivered notice`() = runTest {
        repository.applySignal(accepted(orderId = null, merchant = "东门轻食"))
        val delivered = repository.applySignal(
            TakeoutParsedSignal(TakeoutSignalKind.DELIVERED_NOTICE, null, "东门轻食", "南门取餐点"),
        )
        assertThat(delivered).isInstanceOf(TakeoutApplyResult.Updated::class.java)
        val order = repository.getAll().single()
        assertThat(order.status).isEqualTo(TakeoutOrderStatus.AWAITING_PICKUP)
        assertThat(order.pickupPointRaw).isEqualTo("南门取餐点")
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

    @Test
    fun `manual order persists manual flag and meal linkage`() = runTest {
        val manual = repository.createManual(
            ChannelPlatform.MEITUAN, null, "人工店",
            listOf(TakeoutOrderItem("手工意面", 1)), 10_000L, MealSlot.LUNCH,
        )

        assertThat(manual.manual).isTrue()
        assertThat(manual.mealDateEpochDay).isEqualTo(10_000L)
        assertThat(manual.mealSlot).isEqualTo(MealSlot.LUNCH)
        assertThat(manual.role).isEqualTo(TakeoutOrderRole.UNCONFIRMED)
        assertThat(repository.getAll()).hasSize(1)
    }

    @Test
    fun `reliable order id updates same order and keeps manual record`() = runTest {
        repository.createManual(
            ChannelPlatform.MEITUAN, "77777777", "人工店",
            listOf(TakeoutOrderItem("手工意面", 1)), null, null,
        )

        val res = repository.applySignal(accepted("77777777", "回执商家"))
        assertThat(res).isInstanceOf(TakeoutApplyResult.Updated::class.java)

        val stored = repository.getAll().single()
        assertThat(stored.merchantName).isEqualTo("人工店")
        assertThat(stored.items.single().name).isEqualTo("手工意面")
        assertThat(stored.manual).isTrue()
    }

    @Test
    fun `same store within window is ambiguous and does not write a second order`() = runTest {
        repository.createManual(
            ChannelPlatform.MEITUAN, null, "人工店", emptyList(), null, null,
        )

        val res = repository.applySignal(accepted(orderId = null, merchant = "人工店"))
        assertThat(res).isInstanceOf(TakeoutApplyResult.AmbiguousMatch::class.java)
        assertThat(repository.getAll()).hasSize(1)
    }

    @Test
    fun `accept ambiguous match merges reliable order id`() = runTest {
        repository.createManual(
            ChannelPlatform.MEITUAN, null, "人工店", emptyList(), null, null,
        )
        val ambiguous = repository.applySignal(accepted(orderId = null, merchant = "人工店"))
                as TakeoutApplyResult.AmbiguousMatch

        val merged = repository.acceptAmbiguousMatch(
            ambiguous.manualId,
            TakeoutParsedSignal(TakeoutSignalKind.ORDER_ACCEPTED, "99999999", "人工店"),
        )
        assertThat(merged!!.platformOrderId).isEqualTo("99999999")
        assertThat(merged.manual).isTrue()
    }

    @Test
    fun `late receipt outside window creates a new order and does not merge manual`() = runTest {
        repository.createManual(
            ChannelPlatform.MEITUAN, null, "人工店", emptyList(), null, null,
        )
        clock.advanceByMillis(2 * 60 * 60_000L)

        val res = repository.applySignal(accepted(orderId = null, merchant = "人工店"))
        assertThat(res).isInstanceOf(TakeoutApplyResult.Created::class.java)
        assertThat(repository.getAll()).hasSize(2)
    }

    @Test
    fun `two orders in same meal coexist`() = runTest {
        repository.createManual(ChannelPlatform.MEITUAN, "111", "店A", emptyList(), 10_000L, MealSlot.LUNCH)
        repository.createManual(ChannelPlatform.MEITUAN, "222", "店B", emptyList(), 10_000L, MealSlot.LUNCH)

        val orders = repository.getAll()
        assertThat(orders).hasSize(2)
        assertThat(orders.map { it.mealSlot }).containsExactly(MealSlot.LUNCH, MealSlot.LUNCH)
    }

    @Test
    fun `cancelling one leaves the other and late message does not resurrect`() = runTest {
        val first = (repository.applySignal(accepted("11111111")) as TakeoutApplyResult.Created).order
        repository.applySignal(accepted("22222222"))
        repository.markCancelled(first.id)

        val late = repository.applySignal(
            TakeoutParsedSignal(TakeoutSignalKind.DROPPED_AT_PICKUP, "11111111", "东门轻食", "南门外卖柜"),
        )
        assertThat(late).isInstanceOf(TakeoutApplyResult.NoChange::class.java)

        val active = repository.getAll().filter { it.isActive }
        assertThat(active.map { it.platformOrderId }).containsExactly("22222222")
    }

    @Test
    fun `confirm own meal marks it and advances`() = runTest {
        val order = repository.createManual(
            ChannelPlatform.MEITUAN, "333", "店", emptyList(), null, null,
        )

        val updated = repository.confirmOwnMeal(order.id, 10_000L, MealSlot.LUNCH)
        assertThat(updated!!.role).isEqualTo(TakeoutOrderRole.OWN_MEAL)
        assertThat(updated.mealConfirmed).isTrue()
        assertThat(updated.advancesToNextMeal).isTrue()
    }

    @Test
    fun `other person and drink clear meal and do not advance`() = runTest {
        val order = repository.createManual(
            ChannelPlatform.MEITUAN, "333", "店", emptyList(), null, null,
        )
        val confirmed = repository.confirmOwnMeal(order.id, 10_000L, MealSlot.LUNCH)

        val other = repository.markOtherPerson(confirmed!!.id)
        assertThat(other!!.role).isEqualTo(TakeoutOrderRole.OTHER_PERSON)
        assertThat(other.mealConfirmed).isFalse()
        assertThat(other.advancesToNextMeal).isFalse()

        val drink = repository.markDrink(confirmed.id)
        assertThat(drink!!.role).isEqualTo(TakeoutOrderRole.DRINK)
        assertThat(drink.advancesToNextMeal).isFalse()
    }

    @Test
    fun `relink meal corrects the linkage`() = runTest {
        val order = repository.createManual(
            ChannelPlatform.MEITUAN, "333", "店", emptyList(), null, null,
        )

        val relinked = repository.relinkMeal(order.id, 10_001L, MealSlot.DINNER, confirmed = false)
        assertThat(relinked!!.mealDateEpochDay).isEqualTo(10_001L)
        assertThat(relinked.mealSlot).isEqualTo(MealSlot.DINNER)
        assertThat(relinked.mealConfirmed).isFalse()
    }

    @Test
    fun `anonymous in-transit rider-change and named drop merge into one active order`() = runTest {
        val first = repository.applySignal(
            TakeoutParsedSignal(
                kind = TakeoutSignalKind.DELIVERY_IN_TRANSIT,
                platformOrderId = null,
                merchantName = null,
                platform = ChannelPlatform.MEITUAN,
            ),
        )
        assertThat(first).isInstanceOf(TakeoutApplyResult.Created::class.java)

        val riderChange = repository.applySignal(
            TakeoutNotificationParser.classify("骑手变更", "骑手正在为您继续配送", ChannelPlatform.MEITUAN),
        )
        assertThat(riderChange).isInstanceOf(TakeoutApplyResult.NoChange::class.java)

        val dropped = repository.applySignal(
            TakeoutNotificationParser.classify("天天见面蒸鲜坊", "已放入南门外卖柜", ChannelPlatform.MEITUAN),
        )
        assertThat(dropped).isInstanceOf(TakeoutApplyResult.Updated::class.java)

        val all = repository.getAll()
        assertThat(all).hasSize(1)
        assertThat(all.single().merchantName).isEqualTo("天天见面蒸鲜坊")
        assertThat(all.single().status).isEqualTo(TakeoutOrderStatus.AWAITING_PICKUP)
    }

    @Test
    fun `anonymous rider-change does not create third card when multiple orders active`() = runTest {
        repository.applySignal(
            TakeoutParsedSignal(TakeoutSignalKind.ORDER_ACCEPTED, "100001", "甲店", platform = ChannelPlatform.MEITUAN),
        )
        repository.applySignal(
            TakeoutParsedSignal(TakeoutSignalKind.ORDER_ACCEPTED, "100002", "乙店", platform = ChannelPlatform.MEITUAN),
        )

        val res = repository.applySignal(
            TakeoutNotificationParser.classify("骑手变更", "为您继续配送", ChannelPlatform.MEITUAN),
        )
        assertThat(res).isInstanceOf(TakeoutApplyResult.NoChange::class.java)
        assertThat(repository.getAll()).hasSize(2)
    }
}
