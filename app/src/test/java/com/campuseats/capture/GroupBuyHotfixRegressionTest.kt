package com.campuseats.capture

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.campuseats.parser.LocalKeywordCategory
import com.campuseats.parser.ParseMode
import com.campuseats.parser.StoredKeywordList
import com.campuseats.parser.TriggerMode
import com.campuseats.parser.WatchSourceType
import com.campuseats.storage.BookingState
import com.campuseats.storage.CaptureLeadRepository
import com.campuseats.storage.ChannelEntryDraft
import com.campuseats.storage.ChannelPlatform
import com.campuseats.storage.GroupBuyActivityDraft
import com.campuseats.storage.GroupBuyRepository
import com.campuseats.storage.MerchantDraft
import com.campuseats.storage.MerchantRepository
import com.campuseats.storage.MerchantStance
import com.campuseats.storage.SupplyMode
import com.campuseats.storage.WatchSourceRepository
import com.campuseats.storage.db.CampusEatsDatabase
import com.campuseats.storage.db.WatchSourceEntity
import com.campuseats.testutil.FakeClock
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.ZoneId

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class GroupBuyHotfixRegressionTest {

    private val zone: ZoneId = ZoneId.of("Asia/Shanghai")
    private lateinit var database: CampusEatsDatabase
    private lateinit var merchants: MerchantRepository
    private lateinit var groupBuys: GroupBuyRepository
    private lateinit var leadRepository: CaptureLeadRepository

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        database = Room.inMemoryDatabaseBuilder(context, CampusEatsDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val clock = FakeClock(ms(2026, 12, 27, 12, 0), zone)
        merchants = MerchantRepository(database, clock)
        groupBuys = GroupBuyRepository(database, clock)
        leadRepository = CaptureLeadRepository(database, clock, groupBuys)
    }

    @After
    fun tearDown() {
        database.close()
    }

    private fun ms(y: Int, m: Int, d: Int, hh: Int, mm: Int): Long =
        LocalDate.of(y, m, d).atTime(hh, mm).atZone(zone).toInstant().toEpochMilli()

    @Test
    fun anyNotificationWithEmptyOpen_openAndCutoffNotice_autoPromotesInsteadOfFutureCutoff() = runTest {
        val clock = FakeClock(ms(2026, 12, 27, 12, 12), zone)
        val seed = StoredKeywordList.seed()
        val watchSources = WatchSourceRepository(database, clock, flowOf(seed))
        val profile = merchants.createMerchant(
            MerchantDraft(
                name = "测试吐司铺",
                supplyMode = SupplyMode.ONLINE_BAKERY,
                stance = MerchantStance.TO_EXPLORE,
                channels = listOf(
                    ChannelEntryDraft(
                        platform = ChannelPlatform.WECHAT_GROUP,
                        label = "群接龙",
                        rawTarget = "group-toast",
                        isPreferred = true,
                    ),
                ),
            ),
        )
        watchSources.save(
            merchantId = profile.merchant.id,
            sourceName = "测试吐司群",
            sourceType = WatchSourceType.GROUP_CHAT,
            keywordList = StoredKeywordList(
                open = emptyList(),
                stop = seed.stop,
                block = seed.block,
                followsGlobal = setOf(LocalKeywordCategory.STOP, LocalKeywordCategory.BLOCK),
            ),
            triggerMode = TriggerMode.ANY_NOTIFICATION,
            parseMode = ParseMode.LOCAL_ONLY,
        )
        val service = GroupBuyCaptureService(
            merchants = merchants,
            leadRepository = leadRepository,
            groupBuyRepository = groupBuys,
            clock = clock,
            globalKeywordsProvider = { seed },
            watchSources = watchSources,
        )

        val outcome = service.ingestNotification(
            groupKey = "测试吐司群",
            messageId = "msg-toast-1",
            text = "【测试吐司铺】12月第5期新品来了，12月27日中午12点开团，12月30日下午14点截团",
            epochMillis = clock.nowEpochMillis(),
            channelTarget = "group-toast",
        )

        assertThat(outcome).isInstanceOf(GroupBuyCaptureOutcome.AutoPromoted::class.java)
        val promoted = outcome as GroupBuyCaptureOutcome.AutoPromoted
        assertThat(promoted.reason).doesNotContain("未来截单预告")
        val activity = promoted.activities.single()
        assertThat(activity.bookingState).isNotEqualTo(BookingState.UNCERTAIN_INTENT)
        assertThat(activity.bookingState).isNotEqualTo(BookingState.UNKNOWN)
        assertThat(activity.openAtEpochMillis).isEqualTo(ms(2026, 12, 27, 12, 0))
        assertThat(activity.cutoffAtEpochMillis).isEqualTo(ms(2026, 12, 30, 14, 0))
    }

    @Test
    fun sameDayEarlyCutoff_withDirtyStopWordsInOpen_updatesExistingCutoffWithoutDuplicate() = runTest {
        val clock = FakeClock(ms(2026, 12, 27, 13, 55), zone)
        val seed = StoredKeywordList.seed()
        val watchSources = WatchSourceRepository(database, clock, flowOf(seed))
        val profile = merchants.createMerchant(
            MerchantDraft(
                name = "测试面包坊",
                supplyMode = SupplyMode.CAMPUS_GROUP_MEAL,
                stance = MerchantStance.TO_EXPLORE,
                channels = listOf(
                    ChannelEntryDraft(
                        platform = ChannelPlatform.WECHAT_GROUP,
                        label = "群接龙",
                        rawTarget = "group-bread",
                        isPreferred = true,
                    ),
                ),
            ),
        )
        val existing = groupBuys.upsert(
            GroupBuyActivityDraft(
                merchantId = profile.merchant.id,
                summary = "今日面包团",
                openAtEpochMillis = ms(2026, 12, 26, 23, 41),
                cutoffAtEpochMillis = ms(2026, 12, 27, 16, 30),
                pickupAtEpochMillis = null,
                autoCaptured = true,
            ),
        )
        database.watchSourceDao().upsert(
            WatchSourceEntity(
                id = "ws-dirty-bread",
                merchantId = profile.merchant.id,
                sourceName = "测试面包群",
                sourceType = WatchSourceType.GROUP_CHAT,
                enabled = true,
                ignoredKeywords = emptyList(),
                keywordList = StoredKeywordList(
                    open = listOf("开团", "截单", "停接", "截团"),
                    stop = listOf("截单", "停接", "截团"),
                    block = emptyList(),
                    followsGlobal = emptySet(),
                ),
                triggerMode = TriggerMode.CONDITIONAL,
                triggerKeywords = listOf("开团", "截单", "停接", "截团"),
                parseMode = ParseMode.LOCAL_ONLY,
                createdAtEpochMillis = clock.nowEpochMillis() - 86_400_000L,
            ),
        )
        val service = GroupBuyCaptureService(
            merchants = merchants,
            leadRepository = leadRepository,
            groupBuyRepository = groupBuys,
            clock = clock,
            globalKeywordsProvider = { seed },
            watchSources = watchSources,
        )

        val outcome = service.ingestNotification(
            groupKey = "测试面包群",
            messageId = "msg-bread-cutoff",
            text = "今天面包 14:25 就截单了哈",
            epochMillis = clock.nowEpochMillis(),
            channelTarget = "group-bread",
        )

        assertThat(outcome).isInstanceOf(GroupBuyCaptureOutcome.CutoffUpdated::class.java)
        val updated = (outcome as GroupBuyCaptureOutcome.CutoffUpdated).activity
        assertThat(updated.id).isEqualTo(existing.id)
        assertThat(updated.cutoffAtEpochMillis).isEqualTo(ms(2026, 12, 27, 14, 25))
        assertThat(groupBuys.observeActivities().first()).hasSize(1)
    }
}
