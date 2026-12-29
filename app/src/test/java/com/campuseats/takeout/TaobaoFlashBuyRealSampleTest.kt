package com.campuseats.takeout

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.campuseats.notify.NotificationSnapshot
import com.campuseats.storage.ChannelPlatform
import com.campuseats.storage.TakeoutOrderRepository
import com.campuseats.storage.UserPreferencesRepository
import com.campuseats.testutil.FakeClock
import com.campuseats.testutil.TestFixtures
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class TaobaoFlashBuyRealSampleTest {
    @get:Rule val temp = TemporaryFolder()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @After
    fun tearDown() {
        scope.cancel()
    }

    private fun focusSnapshot(
        key: String,
        title: String,
        text: String,
        baseTitle: String,
        baseContent: String,
        subContent: String,
        orderId: String = "8076430413899850113",
        postTime: Long,
    ) = NotificationSnapshot(
        packageName = "com.taobao.taobao",
        channelId = "mipush|com.taobao.taobao|136561",
        category = null,
        tag = null,
        id = 1,
        key = key,
        title = title,
        text = text,
        expandedText = null,
        postTimeMillis = postTime,
        liveFocusPayload = """
            {"param_v2":{"business":"food_delivery","orderId":"$orderId","baseInfo":{"title":"$baseTitle","content":"$baseContent","subContent":"$subContent"}}}
        """.trimIndent(),
    )

    @Test
    fun realTaobaoFlashBuyLifecycleKeepsSingleOrderWithMerchantAndReachesAwaitingPickup() = runBlocking {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val db = TestFixtures.newInMemoryDb(ctx)
        val clock = FakeClock(1_798_439_575_000L)
        val prefs = UserPreferencesRepository(TestFixtures.newTestDataStore(temp.newFolder(), scope))
        prefs.setTakeoutPlatformEnabled(ChannelPlatform.TAOBAO_SHANGOU, true)
        val repo = TakeoutOrderRepository(db, clock)
        val service = TakeoutOrderService(repo, prefs)

        // [53] Waiting for acceptance must stay UNKNOWN and create no order.
        val waitAccept = service.handle(
            focusSnapshot(
                key = "k1",
                title = "预计5分钟后接单",
                text = "等待商家接单",
                baseTitle = "预计<font color='#0FAD50'>5分钟后</font>接单",
                baseContent = "等待商家接单",
                subContent = "森林子·果蔬茶(南亭店)",
                postTime = clock.nowEpochMillis(),
            ),
        )
        assertThat(waitAccept).isInstanceOf(TakeoutApplyResult.NoChange::class.java)
        assertThat(repo.getAll()).isEmpty()

        // [54] Accepted with HTML <font> tag and merchant inside baseInfo.subContent.
        clock.advanceByMillis(1000L)
        val accepted = service.handle(
            focusSnapshot(
                key = "k1",
                title = "预计17:20-17:40送达",
                text = "商家已接单",
                baseTitle = "预计<font color='#0FAD50'>17:20-17:40</font>送达",
                baseContent = "商家已接单",
                subContent = "森林子·果蔬茶(南亭店)",
                postTime = clock.nowEpochMillis(),
            ),
        )
        assertThat(accepted).isInstanceOf(TakeoutApplyResult.Created::class.java)
        val afterAccept = repo.getAll().single()
        assertThat(afterAccept.platform).isEqualTo(ChannelPlatform.TAOBAO_SHANGOU)
        assertThat(afterAccept.platformOrderId).isEqualTo("8076430413899850113")
        assertThat(afterAccept.merchantName).isEqualTo("森林子·果蔬茶(南亭店)")
        assertThat(afterAccept.status).isEqualTo(TakeoutOrderStatus.PENDING_DELIVERY)

        // [60] Unpaid auto-cancel countdown must NOT cancel the active order.
        clock.advanceByMillis(700_000L)
        service.handle(
            focusSnapshot(
                key = "k1",
                title = "订单将在14:46自动取消",
                text = "等待支付",
                baseTitle = "订单将在<font color='#0FAD50'>14:46</font>自动取消",
                baseContent = "等待支付",
                subContent = "森林子·果蔬茶(南亭店)",
                postTime = clock.nowEpochMillis(),
            ),
        )
        assertThat(repo.getAll().single().status).isEqualTo(TakeoutOrderStatus.PENDING_DELIVERY)

        // [61] Plain logistics push "已经送出" parses merchant from body, never title.
        val outSignal = TakeoutNotificationParser.classify(
            title = "【订单物流】淘宝闪购订单通知",
            text = "你的森林子·果蔬茶(南亭店)订单已经送出，点击查看详情>>",
            platform = ChannelPlatform.TAOBAO_SHANGOU,
        )
        assertThat(outSignal.kind).isEqualTo(TakeoutSignalKind.DELIVERY_IN_TRANSIT)
        assertThat(outSignal.merchantName).isEqualTo("森林子·果蔬茶(南亭店)")

        // [62] 3h10m later, plain delivered push updates the SAME order to AWAITING_PICKUP.
        clock.advanceByMillis(3L * 3600_000L + 10L * 60_000L)
        val delivered = service.handle(
            NotificationSnapshot(
                packageName = "com.taobao.taobao",
                channelId = "mipush|com.taobao.taobao|103507",
                category = null,
                tag = null,
                id = 3,
                key = "k3",
                title = "【订单物流】淘宝闪购订单通知",
                text = "你的森林子·果蔬茶(南亭店)订单已送达，点击查看详情>>",
                expandedText = null,
                postTimeMillis = clock.nowEpochMillis(),
            ),
        )
        assertThat(delivered).isInstanceOf(TakeoutApplyResult.Updated::class.java)
        val finalOrder = repo.getAll().single()
        assertThat(finalOrder.id).isEqualTo(afterAccept.id)
        assertThat(finalOrder.status).isEqualTo(TakeoutOrderStatus.AWAITING_PICKUP)
        assertThat(finalOrder.droppedAtEpochMillis).isNotNull()
        db.close()
    }
}
