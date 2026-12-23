package com.campuseats.capture

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.campuseats.core.VisionEnvironment
import com.campuseats.core.VisionEntryDisabledException
import com.campuseats.core.VisionSupport
import com.campuseats.storage.ChannelEntryDraft
import com.campuseats.storage.ChannelPlatform
import com.campuseats.storage.MerchantDraft
import com.campuseats.storage.MerchantRepository
import com.campuseats.storage.MerchantStance
import com.campuseats.storage.SupplyMode
import com.campuseats.storage.db.CampusEatsDatabase
import com.campuseats.testutil.FakeClock
import com.campuseats.testutil.FakeL2ParserClient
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
class MealCaptureServiceTest {

    private lateinit var database: CampusEatsDatabase
    private lateinit var clock: FakeClock
    private lateinit var merchants: MerchantRepository
    private lateinit var service: MealCaptureService

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        database = Room.inMemoryDatabaseBuilder(context, CampusEatsDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        clock = FakeClock()
        merchants = MerchantRepository(database, clock)
        service = MealCaptureService(merchants = merchants, clock = clock)
    }

    @After
    fun tearDown() {
        database.close()
    }

    private suspend fun merchant(name: String, aliases: List<String> = emptyList()) =
        merchants.createMerchant(
            MerchantDraft(
                name = name,
                aliases = aliases,
                supplyMode = SupplyMode.DELIVERY,
                stance = MerchantStance.TO_EXPLORE,
                channels = listOf(
                    ChannelEntryDraft(
                        platform = ChannelPlatform.MEITUAN,
                        label = "美团店",
                        rawTarget = "https://dpurl.cn/$name",
                        isPreferred = true,
                    )
                ),
            )
        )

    @Test
    fun analyzeText_matchesMerchantByAliasAndBuildsDraft() = runTest {
        val merchant = merchant("甜品商家A", aliases = listOf("甜品商家A(分店A)"))
        val billText = """
            订单已送达
            闪购 甜品商家A(分店A)(分店A) >
            总优惠 ¥2.5
            实付 ¥8.5
            招牌菜A
        """.trimIndent()

        val result = service.analyzeText(billText).getOrThrow()

        assertThat(result.needsSelection).isFalse()
        val candidate = result.selectable.single()
        assertThat(candidate.matchedMerchant?.merchant?.id).isEqualTo(merchant.merchant.id)

        val draft = service.toDraft(candidate.order, merchant.merchant.id)
        assertThat(draft.merchantId).isEqualTo(merchant.merchant.id)
        assertThat(draft.paidPriceCents).isEqualTo(850)
        assertThat(draft.itemNames).contains("招牌菜A")
        assertThat(draft.couponNote).contains("总优惠")
        assertThat(draft.eatenAtEpochMillis).isEqualTo(clock.nowEpochMillis())
    }

    @Test
    fun analyzeText_multiOrderNeedsSelectionAndFlagsUnmatched() = runTest {
        merchant("甜品商家A")
        val billText = """
            全部订单
            甜品商家A >
            已完成
            招牌菜A
            ¥12.8
            陌生商家C >
            已完成
            招牌菜B
            ¥9.9
        """.trimIndent()

        val result = service.analyzeText(billText).getOrThrow()

        assertThat(result.needsSelection).isTrue()
        assertThat(result.selectable).hasSize(2)
        assertThat(result.needsMerchantBinding).isFalse()
        assertThat(result.selectable[0].matchedMerchant).isNotNull()
        assertThat(result.selectable[1].matchedMerchant).isNull()
    }

    @Test
    fun analyzeText_blankTextFails() = runTest {
        val result = service.analyzeText("   ")

        assertThat(result.isFailure).isTrue()
    }

    @Test
    fun rememberAlias_addsOnceAndSkipsDuplicates() = runTest {
        val merchant = merchant("甜品商家A")

        service.rememberAlias(merchant.merchant.id, "甜品商家A(分店A)")
        service.rememberAlias(merchant.merchant.id, "甜品商家A(分店A)")
        service.rememberAlias(merchant.merchant.id, "甜品商家A")

        val reloaded = merchants.observeMerchant(merchant.merchant.id).first()
        assertThat(reloaded?.merchant?.aliases).containsExactly("甜品商家A(分店A)")
    }

    @Test
    fun toDraft_carriesSourceScreenshotUriForLaterAttachedPreview() = runTest {
        val merchant = merchant("甜品商家A")
        val billText = """
            订单已送达
            甜品商家A >
            招牌菜A
            ¥8.5
        """.trimIndent()
        val order = service.analyzeText(billText).getOrThrow().selectable.single().order

        val draft = service.toDraft(order, merchant.merchant.id, sourcePhotoUri = "content://shot/1")

        assertThat(draft.sourcePhotoUri).isEqualTo("content://shot/1")
        assertThat(draft.photoPaths).isEmpty()
    }

    @Test
    fun matchMerchant_prefersExactThenBaseName() = runTest {
        val withBranch = merchant("商家X(分店A)")
        val all = merchants.observeMerchants().first()

        assertThat(service.matchMerchant("商家X(分店A)(分店A)", all)?.merchant?.id)
            .isEqualTo(withBranch.merchant.id)
        assertThat(service.matchMerchant("商家X", all)?.merchant?.id).isEqualTo(withBranch.merchant.id)
        assertThat(service.matchMerchant("陌生商家D", all)).isNull()
    }

    // ---------- 图片 AI 识图策略 ----------

    private fun visionEnv(
        visionEnabled: Boolean = true,
        configured: Boolean = true,
        support: VisionSupport = VisionSupport.SUPPORTED,
        online: Boolean = true,
    ) = VisionEnvironment(
        visionEnabled = visionEnabled,
        configured = configured,
        support = support,
        isOnline = online,
        visionPrivacyAcknowledged = true,
    )

    private fun visionService(env: VisionEnvironment, l2: FakeL2ParserClient) =
        MealCaptureService(
            merchants = merchants,
            clock = clock,
            resolveVision = { env },
            l2Client = l2,
            imageDataUrlProvider = { "data:image/jpeg;base64,TEST" },
        )

    private val aiBillText = """
        甜品商家A
        总优惠 ¥2.5
        实付 ¥8.5
        招牌菜A
    """.trimIndent()

    @Test
    fun directUpload_sendsImageAndMatchesMerchantWithoutLocalFallback() = runTest {
        merchant("甜品商家A")
        val l2 = FakeL2ParserClient(Result.success(aiBillText))
        val subject = visionService(visionEnv(), l2)

        val result = subject.analyze("content://shot/vision").getOrThrow()

        assertThat(l2.callCount).isEqualTo(1)
        assertThat(result.selectable).isNotEmpty()
        assertThat(result.fromAi).isTrue()
        assertThat(result.fallbackHint).isNull()
    }

    @Test
    fun offlineEntryDisabled_doesNotCallAi() = runTest {
        merchant("甜品商家A")
        val l2 = FakeL2ParserClient(Result.success(aiBillText))
        val subject = visionService(visionEnv(online = false), l2)

        val result = subject.analyze("content://shot/offline")

        assertThat(l2.callCount).isEqualTo(0)
        assertThat(result.isFailure).isTrue()
        assertThat(result.exceptionOrNull()).isInstanceOf(VisionEntryDisabledException::class.java)
    }

    @Test
    fun aiFailure_returnsFailureWithoutSilentLocalFallback() = runTest {
        merchant("甜品商家A")
        val l2 = FakeL2ParserClient(Result.failure(java.net.SocketTimeoutException("read timed out")))
        val subject = visionService(visionEnv(), l2)

        val result = subject.analyze("content://shot/fallback")

        assertThat(l2.callCount).isEqualTo(1)
        assertThat(result.isFailure).isTrue()
        // 失败如实反馈，不回退本地规则、不编造订单。
        assertThat(result.getOrNull()).isNull()
    }

    @Test
    fun notConfigured_disablesEntryWithoutAiCall() = runTest {
        val l2 = FakeL2ParserClient(Result.success(aiBillText))
        val subject = visionService(visionEnv(configured = false), l2)

        val result = subject.analyze("content://shot/disabled")

        assertThat(result.isFailure).isTrue()
        assertThat(result.exceptionOrNull()).isInstanceOf(VisionEntryDisabledException::class.java)
        assertThat(l2.callCount).isEqualTo(0)
    }
}
