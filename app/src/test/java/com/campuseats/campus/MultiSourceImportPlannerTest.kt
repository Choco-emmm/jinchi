package com.campuseats.campus

import android.content.Context
import com.campuseats.core.AppContainer
import com.campuseats.storage.MerchantDraft
import com.campuseats.storage.SupplyMode
import com.campuseats.storage.UserPreferencesRepository
import com.campuseats.storage.backup.RULE_PACK_VERSION
import com.campuseats.storage.backup.RulePackContact
import com.campuseats.storage.backup.RulePackMerchant
import com.campuseats.storage.db.CatalogImport
import com.campuseats.testutil.*
import com.campuseats.update.AppVersion
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * B12 多来源导入编排：本机商家库比对、受保护字段识别、已导入标记与取消不写库。
 * 落库沿用既有单来源事务路径（由 CatalogDeliveryUiTest 覆盖合并 / 独立 / 保留本机）。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w360dp-h900dp")
class MultiSourceImportPlannerTest {
    @get:Rule val temp = TemporaryFolder()

    private val context: Context get() =
        androidx.test.core.app.ApplicationProvider.getApplicationContext()

    private val entries = listOf(
        CatalogMerchant("e1", "新开店"),
        CatalogMerchant("e2", "本机老店"),
    )
    private val items = listOf(
        CatalogEntry(id = "e1", name = "新开店", supplyMode = "CAMPUS_GROUP_MEAL"),
        CatalogEntry(id = "e2", name = "本机老店", supplyMode = "CAMPUS_GROUP_MEAL"),
    )
    private val work = CatalogWork(
        id = "work-1", school = "大学", campus = "东区", name = "午餐合集", author = "甲",
        note = "新生常吃", contentVersion = 2, updated = 1_760_000_000L,
        schemaVersion = RULE_PACK_VERSION, senderAppVersion = AppVersion.current,
        merchants = entries, items = items,
    )

    private val dbs = mutableListOf<com.campuseats.storage.db.CampusEatsDatabase>()
    private val scopes = mutableListOf<CoroutineScope>()

    @After
    fun closeExtras() {
        scopes.forEach { it.cancel() }
        dbs.forEach { it.close() }
        scopes.clear(); dbs.clear()
    }

    private fun newContainer(service: CampusListService): AppContainer {
        val db = TestFixtures.newInMemoryDb(context)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        dbs += db; scopes += scope
        return AppContainer(
            clock = FakeClock(1_760_000_000_000L),
            database = db,
            preferencesRepository = UserPreferencesRepository(TestFixtures.newTestDataStore(temp.newFolder(), scope)),
            externalLaunchPort = FakeExternalLaunchPort(),
            campusListService = service,
            pendingImportsDir = temp.root.resolve("pending"),
            currentVersion = AppVersion.current,
        )
    }

    private fun deliveryFor(ids: List<String>, contacts: Map<String, List<RulePackContact>> = emptyMap()) =
        CatalogDelivery(
            id = work.id, contentVersion = work.contentVersion, updated = work.updated,
            entryIds = ids, confirmToken = "token",
            content = Submission(
                school = work.school, campus = work.campus, name = work.name, author = work.author,
                note = work.note,
                merchants = ids.map { id ->
                    RulePackMerchant(
                        name = entries.single { it.id == id }.name,
                        supplyMode = "DELIVERY", ruleNote = "公开规则",
                        contacts = contacts[id].orEmpty(),
                    )
                },
                schemaVersion = work.schemaVersion, senderAppVersion = work.senderAppVersion,
            ),
        )

    private fun service() = CampusListService { _, body, _ ->
        when (body["id"]?.jsonPrimitive?.content ?: "catalog") {
            "work-1" -> {
                val ids = body.getValue("entryIds").jsonArray.map { it.jsonPrimitive.content }
                Json.encodeToJsonElement(deliveryFor(ids)).jsonObject
            }
            else -> buildJsonObject { put("works", Json.encodeToJsonElement(listOf(work))) }
        }
    }

    @Test
    fun aggregateFlagsProtectedLocalFieldsAndImportedBeforeWithoutWritingOnCancel() {
        runBlocking {
            val container = newContainer(service())
            // 本机老店带个人备注 / 评价 / 本机价格，并已有一条导入记录。
            val localId = container.merchantRepository.createMerchant(
                MerchantDraft(
                    name = "本机老店", supplyMode = SupplyMode.CAMPUS_GROUP_MEAL,
                    notes = "本人备注", personalReview = "本人印象", menuText = "本人价格",
                    channels = emptyList(),
                ),
            ).merchant.id
            container.database.catalogImportDao().save(
                listOf(CatalogImport(work.id, "e2", localId, work.contentVersion,
                    work.school, work.campus, work.name, work.author, "{}")),
            )

            val planner = MultiSourceImportPlanner(container)
            val deliveries = planner.prepare(listOf(MultiSourcePick(work, listOf("e1", "e2"))))
            val preview = planner.aggregate(deliveries)

            val byName = preview.rows.associateBy { it.name }
            val fresh = byName.getValue("新开店")
            val existing = byName.getValue("本机老店")

            assertThat(fresh.diff).isEqualTo(ImportDiffKind.ADD)
            assertThat(fresh.match.importedBefore).isFalse()
            assertThat(fresh.match.protectedFields).isEmpty()

            assertThat(existing.diff).isEqualTo(ImportDiffKind.OVERWRITE)
            assertThat(existing.match.importedBefore).isTrue()
            assertThat(existing.match.protectedFields)
                .containsAtLeast(ProtectedImportField.NOTE, ProtectedImportField.RATING, ProtectedImportField.PRICE)
            assertThat(existing.match.localMerchantId).isEqualTo(localId)

            // 跨来源出处保留作者与采用版次。
            assertThat(existing.sources.single().author).isEqualTo("甲")
            assertThat(existing.sources.single().contentVersion).isEqualTo(2)

            // 默认只勾安全新增；覆盖候选不被默认选中。
            val defaultSelected = preview.defaultSelected()
            assertThat(defaultSelected).contains(fresh.key)
            assertThat(defaultSelected).doesNotContain(existing.key)

            // 取消（不调用 commit）：本机数据与导入记录均不被改动。
            assertThat(container.database.merchantDao().getAllMerchants()).hasSize(1)
            assertThat(container.database.catalogImportDao().all()).hasSize(1)
        }
    }

    @Test
    fun selectedPicksMapBackToSourceWorkAndEntry() {
        runBlocking {
            val container = newContainer(service())
            val planner = MultiSourceImportPlanner(container)
            val deliveries = planner.prepare(listOf(MultiSourcePick(work, listOf("e1", "e2"))))
            val preview = planner.aggregate(deliveries)
            val keys = preview.rows.map { it.key }.toSet()
            val refs = preview.sourcePicks(keys)
            assertThat(refs).hasSize(2)
            assertThat(refs.all { it.workId == work.id }).isTrue()
            assertThat(refs.map { it.entryId }).containsExactly("e1", "e2")
        }
    }
}
