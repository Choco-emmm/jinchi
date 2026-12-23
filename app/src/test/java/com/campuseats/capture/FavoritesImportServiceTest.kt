package com.campuseats.capture

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.campuseats.core.VisionEnvironment
import com.campuseats.core.VisionEntryDisabledException
import com.campuseats.core.VisionSupport
import com.campuseats.parser.L2NotConfiguredException
import com.campuseats.storage.ChannelEntryDraft
import com.campuseats.storage.ChannelPlatform
import com.campuseats.storage.MerchantDraft
import com.campuseats.storage.MerchantRepository
import com.campuseats.storage.MerchantStance
import com.campuseats.storage.SupplyMode
import com.campuseats.storage.UserPreferencesRepository
import com.campuseats.storage.db.CampusEatsDatabase
import com.campuseats.testutil.FakeClock
import com.campuseats.testutil.FakeL2ParserClient
import com.campuseats.testutil.FakeSecretStore
import com.campuseats.testutil.TestFixtures
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class FavoritesImportServiceTest {

    @get:org.junit.Rule
    val tempFolder = TemporaryFolder()

    private lateinit var database: CampusEatsDatabase
    private lateinit var repository: MerchantRepository
    private lateinit var preferences: UserPreferencesRepository
    private lateinit var dataStoreScope: TestScope
    private lateinit var l2Client: FakeL2ParserClient
    private lateinit var secretStore: FakeSecretStore
    private lateinit var service: FavoritesImportService
    private lateinit var existingMerchantId: String

    @Before
    fun setUp() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        database = Room.inMemoryDatabaseBuilder(context, CampusEatsDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val clock = FakeClock(1_760_000_000_000L)
        repository = MerchantRepository(database, clock)
        val existing = repository.createMerchant(
            MerchantDraft(
                name = "甜品商家A",
                supplyMode = SupplyMode.DELIVERY,
                stance = MerchantStance.FAVORITE,
                channels = listOf(
                    ChannelEntryDraft(
                        platform = ChannelPlatform.MEITUAN,
                        label = "美团店",
                        rawTarget = "https://dpurl.cn/demo-a",
                        isPreferred = true,
                    )
                ),
            )
        )
        existingMerchantId = existing.merchant.id

        dataStoreScope = TestScope(UnconfinedTestDispatcher())
        val dataStore: DataStore<Preferences> = TestFixtures.newTestDataStore(
            directory = tempFolder.newFolder("prefs"),
            scope = dataStoreScope,
        )
        preferences = UserPreferencesRepository(dataStore)
        l2Client = FakeL2ParserClient()
        secretStore = FakeSecretStore()
        service = FavoritesImportService(
            merchants = repository,
            preferences = preferences,
            secretStore = secretStore,
            l2Client = l2Client,
        )
    }

    @After
    fun tearDown() {
        dataStoreScope.cancel()
        database.close()
    }

    private fun visionEnv(
        visionEnabled: Boolean = true,
        configured: Boolean = true,
        support: VisionSupport = VisionSupport.SUPPORTED,
        online: Boolean = true,
        privacy: Boolean = true,
    ) = VisionEnvironment(
        visionEnabled = visionEnabled,
        configured = configured,
        support = support,
        isOnline = online,
        visionPrivacyAcknowledged = privacy,
    )

    private fun visionService(
        env: VisionEnvironment,
        l2: FakeL2ParserClient,
        provider: suspend (String) -> String? = { "data:image/jpeg;base64,TEST" },
    ) = FavoritesImportService(
        merchants = repository,
        preferences = preferences,
        secretStore = secretStore,
        l2Client = l2,
        resolveVision = { env },
        imageDataUrlProvider = provider,
    )

    private fun json(platform: String, merchants: List<Triple<String, Double, String>>): String =
        buildString {
            append("""{"platform":"$platform","merchants":[""")
            merchants.forEachIndexed { index, (name, confidence, evidence) ->
                if (index > 0) append(",")
                append("""{"name":"$name","confidence":$confidence,"evidence":"$evidence"}""")
            }
            append("]}")
        }

    @Test
    fun multiScreenshotImport_mergesSameNameAndCreatesOthersWithDeliveryToExploreDefaults() = runTest {
        val l2 = FakeL2ParserClient(script = listOf(
            Result.success(json("MEITUAN", listOf(
                Triple("甜品商家A", 0.95, "首屏店名"),
                Triple("半糖烘焙", 0.8, "第二行店名"),
            ))),
            Result.success(json("TAOBAO_SHANGOU", listOf(
                Triple("山野面包房", 0.9, "闪购店名"),
            ))),
        ))
        val subject = visionService(visionEnv(), l2)

        val analysis = subject.analyze(listOf("uri-1", "uri-2")).getOrThrow()
        val preview = service.buildPreview(analysis)

        assertThat(preview.map { it.name })
            .containsExactly("甜品商家A", "半糖烘焙", "山野面包房")
        assertThat(preview.first { it.name == "甜品商家A" }.existingMerchantId)
            .isEqualTo(existingMerchantId)
        assertThat(preview.first { it.name == "山野面包房" }.platform)
            .isEqualTo(FavoritesPlatform.TAOBAO_SHANGOU)

        val summary = service.save(
            preview.map { item ->
                FavoritesImportDecision(
                    item = item,
                    selected = true,
                    name = item.name,
                    mergeIntoMerchantId = item.existingMerchantId,
                )
            }
        )

        assertThat(summary.created).isEqualTo(2)
        assertThat(summary.merged).isEqualTo(1)

        val existing = repository.observeMerchant(existingMerchantId).first()!!
        assertThat(existing.channels.map { it.platform })
            .containsExactly(ChannelPlatform.MEITUAN, ChannelPlatform.MEITUAN)
        assertThat(existing.channels.last().rawTarget).isEqualTo("甜品商家A")
        // 库内同名商家保留原印象，导入不覆盖。
        assertThat(existing.merchant.stance).isEqualTo(MerchantStance.FAVORITE)

        val created = repository.observeMerchants().first().single { it.merchant.name == "半糖烘焙" }
        assertThat(created.merchant.supplyMode).isEqualTo(SupplyMode.DELIVERY)
        assertThat(created.merchant.stance).isEqualTo(MerchantStance.TO_EXPLORE)
        assertThat(created.channels.single().platform).isEqualTo(ChannelPlatform.MEITUAN)
        assertThat(created.channels.single().rawTarget).isEqualTo("半糖烘焙")

        val taobao = repository.observeMerchants().first().single { it.merchant.name == "山野面包房" }
        assertThat(taobao.channels.single().platform).isEqualTo(ChannelPlatform.TAOBAO_SHANGOU)
    }

    @Test
    fun existingMerchant_keepsOriginalStance_evenWhenPreviewChoseOtherStance() = runTest {
        val avoided = repository.createMerchant(
            MerchantDraft(
                name = "避雷老店",
                supplyMode = SupplyMode.DELIVERY,
                stance = MerchantStance.AVOID,
                channels = listOf(
                    ChannelEntryDraft(
                        platform = ChannelPlatform.MEITUAN,
                        label = "美团店",
                        rawTarget = "https://dpurl.cn/demo-avoid",
                        isPreferred = true,
                    )
                ),
            )
        )

        val previewItem = FavoritesImportPreviewItem(
            key = "meituan|避雷老店|1",
            name = "避雷老店",
            platform = FavoritesPlatform.MEITUAN,
            existingMerchantId = avoided.merchant.id,
            existingMerchantName = avoided.merchant.name,
            existingStance = MerchantStance.AVOID,
        )
        // 预览里即便选了「收藏」，合并入库也必须保留库内原印象「避雷」。
        val summary = service.save(
            listOf(
                FavoritesImportDecision(
                    item = previewItem,
                    selected = true,
                    name = previewItem.name,
                    mergeIntoMerchantId = avoided.merchant.id,
                    stance = MerchantStance.FAVORITE,
                )
            )
        )

        assertThat(summary.merged).isEqualTo(1)
        val after = repository.observeMerchant(avoided.merchant.id).first()!!
        assertThat(after.merchant.stance).isEqualTo(MerchantStance.AVOID)
        assertThat(after.channels.map { it.rawTarget }).contains("避雷老店")
    }

    @Test
    fun newMerchant_importsStanceChosenInPreview() = runTest {
        val previewItem = FavoritesImportPreviewItem(
            key = "meituan|城市咖啡|1",
            name = "城市咖啡",
            platform = FavoritesPlatform.MEITUAN,
        )

        service.save(
            listOf(
                FavoritesImportDecision(
                    item = previewItem,
                    selected = true,
                    name = previewItem.name,
                    mergeIntoMerchantId = null,
                    stance = MerchantStance.NEUTRAL,
                )
            )
        )

        val created = repository.observeMerchants().first().single { it.merchant.name == "城市咖啡" }
        assertThat(created.merchant.stance).isEqualTo(MerchantStance.NEUTRAL)
    }

    @Test
    fun unselectedAndBlankNames_areSkipped() = runTest {
        val l2 = FakeL2ParserClient(Result.success(json("MEITUAN", listOf(
            Triple("甜品商家A", 0.9, "首屏"),
            Triple("半糖烘焙", 0.85, "次行"),
        ))))
        val subject = visionService(visionEnv(), l2)
        val preview = service.buildPreview(subject.analyze(listOf("uri-1")).getOrThrow())

        val summary = service.save(
            listOf(
                FavoritesImportDecision(preview[0], selected = false, name = preview[0].name, mergeIntoMerchantId = null),
                FavoritesImportDecision(preview[1], selected = true, name = "  ", mergeIntoMerchantId = null),
            )
        )

        assertThat(summary.total).isEqualTo(0)
        assertThat(summary.skipped).isEqualTo(2)
    }

    @Test
    fun partialReadFailure_stillReturnsCandidatesWithWarning() = runTest {
        val l2 = FakeL2ParserClient(Result.success(json("MEITUAN", listOf(
            Triple("半糖烘焙", 0.85, "店名"),
        ))))
        val subject = visionService(visionEnv(), l2) { uri ->
            if (uri == "bad") null else "data:image/jpeg;base64,TEST"
        }

        val analysis = subject.analyze(listOf("good", "bad")).getOrThrow()

        assertThat(analysis.candidates.map { it.name }).containsExactly("半糖烘焙")
        assertThat(analysis.warnings).isNotEmpty()
    }

    @Test
    fun aiFailure_returnsFailureWithoutLocalFallback() = runTest {
        val l2 = FakeL2ParserClient(Result.failure(java.net.SocketTimeoutException("read timed out")))
        val subject = visionService(visionEnv(), l2)

        val result = subject.analyze(listOf("uri-fav-3"))

        assertThat(l2.callCount).isEqualTo(1)
        assertThat(result.isFailure).isTrue()
        assertThat(result.getOrNull()).isNull()
    }

    @Test
    fun entryDisabled_notEnabled_doesNotCallAi() = runTest {
        val l2 = FakeL2ParserClient(Result.success(json("MEITUAN", listOf(Triple("半糖烘焙", 0.8, "x")))))
        val subject = visionService(visionEnv(visionEnabled = false), l2)

        val result = subject.analyze(listOf("uri-fav-4"))

        assertThat(result.isFailure).isTrue()
        assertThat(result.exceptionOrNull()).isInstanceOf(VisionEntryDisabledException::class.java)
        assertThat(l2.callCount).isEqualTo(0)
    }

    @Test
    fun entryDisabled_notConfigured_doesNotCallAi() = runTest {
        val l2 = FakeL2ParserClient(Result.success(json("MEITUAN", listOf(Triple("半糖烘焙", 0.8, "x")))))
        val subject = visionService(visionEnv(configured = false), l2)

        val result = subject.analyze(listOf("uri-fav-5"))

        assertThat(result.isFailure).isTrue()
        assertThat(result.exceptionOrNull()).isInstanceOf(VisionEntryDisabledException::class.java)
        assertThat(l2.callCount).isEqualTo(0)
    }

    @Test
    fun entryDisabled_offline_doesNotCallAi() = runTest {
        val l2 = FakeL2ParserClient(Result.success(json("MEITUAN", listOf(Triple("半糖烘焙", 0.8, "x")))))
        val subject = visionService(visionEnv(online = false), l2)

        val result = subject.analyze(listOf("uri-fav-6"))

        assertThat(result.isFailure).isTrue()
        assertThat(result.exceptionOrNull()).isInstanceOf(VisionEntryDisabledException::class.java)
        assertThat(l2.callCount).isEqualTo(0)
    }

    @Test
    fun entryDisabled_notAuthorized_doesNotCallAi() = runTest {
        val l2 = FakeL2ParserClient(Result.success(json("MEITUAN", listOf(Triple("半糖烘焙", 0.8, "x")))))
        val subject = visionService(visionEnv(privacy = false), l2)

        val result = subject.analyze(listOf("uri-fav-7"))

        assertThat(result.isFailure).isTrue()
        assertThat(result.exceptionOrNull()).isInstanceOf(VisionEntryDisabledException::class.java)
        assertThat(l2.callCount).isEqualTo(0)
    }

    @Test
    fun noiseCandidatesFilteredAndNotDefaultSelected_platformNullStaysUnchecked() = runTest {
        val l2 = FakeL2ParserClient(Result.success(buildString {
            append("""{"platform":null,"merchants":[""")
            append("""{"name":"半糖烘焙","confidence":0.85,"evidence":"店名"},""")
            append("""{"name":"4.8分","confidence":0.9,"evidence":"评分标签"},""")
            append("""{"name":"月售1200","confidence":0.9,"evidence":"销量标签"},""")
            append("""{"name":"低可信小店","confidence":0.4,"evidence":"不确定"},""")
            append("""{"name":"南门糖水铺","confidence":0.8,"evidence":"平台缺失"}""")
            append("]}")
        }))
        val subject = visionService(visionEnv(), l2)

        val analysis = subject.analyze(listOf("uri-noise")).getOrThrow()
        val preview = service.buildPreview(analysis)

        // 评分 / 月售等噪音行被本地兜底过滤。
        assertThat(preview.map { it.name })
            .containsExactly("半糖烘焙", "低可信小店", "南门糖水铺")
        val byName = preview.associateBy { it.name }
        // 库内未命中 + 高可信 + 平台明确才默认勾选。
        assertThat(byName["半糖烘焙"]!!.defaultSelected).isFalse()
        // 低可信不默认勾选。
        assertThat(byName["低可信小店"]!!.defaultSelected).isFalse()
        // 平台 null 保守不勾选。
        assertThat(byName["南门糖水铺"]!!.defaultSelected).isFalse()
        assertThat(byName["南门糖水铺"]!!.platform).isNull()
    }

    @Test
    fun crossImageDuplicates_deduplicatedKeepHigherConfidence() = runTest {
        val l2 = FakeL2ParserClient(script = listOf(
            Result.success(json("MEITUAN", listOf(Triple("半糖烘焙", 0.6, "低可信")))),
            Result.success(json("MEITUAN", listOf(Triple("半糖烘焙", 0.9, "高可信")))),
        ))
        val subject = visionService(visionEnv(), l2)

        val analysis = subject.analyze(listOf("uri-a", "uri-b")).getOrThrow()

        val match = analysis.candidates.single { it.name == "半糖烘焙" }
        assertThat(match.confidence).isEqualTo(0.9f)
    }

    // ---------- AI 文本辅助解析 ----------

    @Test
    fun assistWithAi_textParseDisabled_failsBeforeAnyRequest() = runTest {
        val result = service.assistWithAi("美团收藏\n半糖烘焙", null)

        assertThat(result.isFailure).isTrue()
        assertThat(l2Client.callCount).isEqualTo(0)
    }

    @Test
    fun assistWithAi_withoutConfig_failsBeforeAnyRequest() = runTest {
        preferences.setAiTextParseEnabled(true)

        val result = service.assistWithAi("美团收藏\n半糖烘焙", null)

        assertThat(result.exceptionOrNull()).isInstanceOf(L2NotConfiguredException::class.java)
        assertThat(l2Client.callCount).isEqualTo(0)
    }

    @Test
    fun assistWithAi_configured_parsesStoreNamesAndRedactsFirst() = runTest {
        preferences.setAiTextParseEnabled(true)
        preferences.updateL2Config("https://api.example.com/v1", "demo-model")
        secretStore.write("sk-demo")
        l2Client.response = Result.success(json("TAOBAO_SHANGOU", listOf(
            Triple("山野面包房", 0.9, "店名"),
            Triple("城市咖啡", 0.85, "店名"),
        )))

        val candidates = service.assistWithAi("淘宝宝贝收藏 13800001111\n山野面包房", null).getOrThrow()

        assertThat(candidates.map { it.name }).containsExactly("山野面包房", "城市咖啡")
        assertThat(candidates.map { it.platform }.toSet())
            .containsExactly(FavoritesPlatform.TAOBAO_SHANGOU)
        assertThat(l2Client.calls.single().text).doesNotContain("13800001111")
        assertThat(l2Client.calls.single().systemPrompt).contains("店名原文")
    }
}
