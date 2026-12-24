package com.campuseats.storage

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.campuseats.storage.db.CampusEatsDatabase
import com.campuseats.testutil.FakeClock
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * B21（issue #515）线上规律持久化测试：
 * 写入 / 重开恢复、草稿缺省沿用既有、不定期回落旧值、备份往返口径。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class MerchantOnlineScheduleRepositoryTest {

    private lateinit var database: CampusEatsDatabase
    private lateinit var clock: FakeClock
    private lateinit var repository: MerchantRepository

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        database = Room.inMemoryDatabaseBuilder(context, CampusEatsDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        clock = FakeClock(1_760_000_000_000L)
        repository = MerchantRepository(database, clock)
    }

    @After
    fun tearDown() {
        database.close()
    }

    private fun draft(name: String) = MerchantDraft(
        name = name,
        supplyMode = SupplyMode.ONLINE_BAKERY,
        channels = emptyList(),
    )

    @Test
    fun persistedOnlineScheduleSurvivesDatabaseReopen() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        fun open() = Room.databaseBuilder(context, CampusEatsDatabase::class.java, "online-schedule-reopen.db")
            .allowMainThreadQueries().build()

        val rule = OnlineScheduleRule(
            pattern = OnlineRepeat.WEEKLY,
            weekDays = listOf(2, 5),
            openMinuteOfDay = 10 * 60,
            cutoffMinuteOfDay = 12 * 60,
            shipDayOffset = 1,
        )
        val first = open()
        val merchants = MerchantRepository(first, clock)
        val merchantId = merchants.createMerchant(draft("线上贝果")).merchant.id
        merchants.updateOnlineScheduleRule(merchantId, rule)
        first.close()

        val second = open()
        try {
            val restored = MerchantRepository(second, clock).observeMerchant(merchantId).first()!!
            assertThat(restored.merchant.onlineScheduleRule).isEqualTo(rule)
            assertThat(restored.merchant.onlineScheduleRule.isConfigured).isTrue()
        } finally {
            second.close()
        }
    }

    @Test
    fun draftWithoutOnlineScheduleKeepsExistingRule() = runTest {
        val created = repository.createMerchant(draft("线上贝果"))
        val rule = OnlineScheduleRule(
            pattern = OnlineRepeat.MONTHLY,
            monthDays = listOf(8, 22),
            openMinuteOfDay = 9 * 60,
        )
        repository.updateOnlineScheduleRule(created.merchant.id, rule)

        // 普通资料保存（草稿不带线上规律）不得清掉既有规律。
        repository.updateMerchant(
            MerchantDraft(
                id = created.merchant.id,
                name = "线上贝果改名",
                supplyMode = SupplyMode.ONLINE_BAKERY,
                channels = emptyList(),
            )
        )

        val fetched = repository.observeMerchant(created.merchant.id).first()!!
        assertThat(fetched.merchant.onlineScheduleRule).isEqualTo(rule)
    }

    @Test
    fun irregularRuleClearsPredictionSource() = runTest {
        val created = repository.createMerchant(draft("线上贝果"))
        repository.updateOnlineScheduleRule(
            created.merchant.id,
            OnlineScheduleRule(
                pattern = OnlineRepeat.WEEKLY,
                weekDays = listOf(1, 3),
                openMinuteOfDay = 10 * 60,
            ),
        )
        repository.updateOnlineScheduleRule(created.merchant.id, OnlineScheduleRule())

        val fetched = repository.observeMerchant(created.merchant.id).first()!!
        assertThat(fetched.merchant.onlineScheduleRule.isConfigured).isFalse()
    }

    @Test
    fun oldMerchantWithoutRuleDefaultsToIrregular() = runTest {
        val created = repository.createMerchant(draft("老商家"))
        val fetched = repository.observeMerchant(created.merchant.id).first()!!
        assertThat(fetched.merchant.onlineScheduleRule.pattern).isEqualTo(OnlineRepeat.IRREGULAR)
        assertThat(fetched.merchant.onlineScheduleRule.isConfigured).isFalse()
    }
}
