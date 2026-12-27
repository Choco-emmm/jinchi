package com.campuseats.campus

import androidx.test.core.app.ApplicationProvider
import com.campuseats.core.AppContainer
import com.campuseats.storage.UserPreferencesRepository
import com.campuseats.testutil.*
import kotlinx.coroutines.*
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

import com.campuseats.storage.backup.*
import com.campuseats.update.AppVersion
import com.google.common.truth.Truth.assertThat
import kotlinx.serialization.json.*
import org.junit.Test

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class DiscoveryTest {
    @get:Rule val temp = TemporaryFolder()
    private val entries = (1..20).map { CatalogMerchant("e$it", "午餐$it") }
    private val work = CatalogWork("work", "大学", "东区", "食堂", "甲", "", 2, 200, RULE_PACK_VERSION, AppVersion.current, entries)
    private val chosen = listOf("e1", "e9", "e17")

    @Test fun selectionOnlySendsPublicIdsAndRefusesSubstitutedRevision() = runBlocking {
        var revision = 2
        var leakedContact = false
        val service = CampusListService { path, body, token ->
            check(token == null)
            if (path == "catalog") {
                assertThat(body.keys).containsExactly("scopeVersion")
                assertThat(body["scopeVersion"]?.jsonPrimitive?.int).isEqualTo(2)
                buildJsonObject { put("works", Json.encodeToJsonElement(listOf(work))) }
            } else {
                check(path == "catalog/select")
                assertThat(body.keys).containsExactly("id", "contentVersion", "entryIds")
                assertThat(body["entryIds"]).isEqualTo(Json.encodeToJsonElement(chosen))
                val base = delivery(revision)
                val out = if (!leakedContact) base else base.copy(
                    content = base.content.copy(
                        merchants = base.content.merchants.mapIndexed { idx, m ->
                            if (idx == 0) m.copy(contacts = listOf(RulePackContact(phone = "13800000000"))) else m
                        },
                    ),
                )
                Json.encodeToJsonElement(out).jsonObject
            }
        }
        val item = service.catalog().single()
        assertThat(service.select(item, chosen).content.merchants).hasSize(3)
        leakedContact = true
        assertThat(runCatching { service.select(item, chosen) }.isFailure).isTrue()
        leakedContact = false
        revision++
        assertThat(runCatching { service.select(item, chosen) }.isFailure).isTrue()
    }

    @Test fun recommendationOnlyWorkSelectsWithoutMerchantIds() = runBlocking {
        val rec = ListRecommendation(
            id = "r1", kind = ListRecommendation.KIND_ITEM, name = "打抛饭",
            merchantName = "泰岛蛋", reason = "锅气足",
        )
        val recWork = work.copy(
            id = "work-rec", name = "只推一道菜", merchants = emptyList(), recommendations = listOf(rec),
        )
        var sentEmptyIds = false
        val service = CampusListService { path, body, _ ->
            check(path == "catalog/select")
            sentEmptyIds = body["entryIds"] == Json.encodeToJsonElement(emptyList<String>())
            assertThat(body.keys).containsExactly("id", "contentVersion", "entryIds")
            Json.encodeToJsonElement(
                CatalogDelivery(
                    id = recWork.id, contentVersion = recWork.contentVersion, updated = recWork.updated,
                    entryIds = emptyList(),
                    content = Submission(
                        school = recWork.school, campus = recWork.campus, name = recWork.name,
                        author = recWork.author, note = recWork.note, merchants = emptyList(),
                        schemaVersion = recWork.schemaVersion, senderAppVersion = recWork.senderAppVersion,
                        recommendations = listOf(rec),
                    ),
                    confirmToken = "confirm-rec",
                ),
            ).jsonObject
        }
        val delivery = service.select(recWork, emptyList())
        assertThat(sentEmptyIds).isTrue()
        assertThat(delivery.content.merchants).isEmpty()
        assertThat(delivery.content.recommendations).containsExactly(rec)
        // A work without independent recommendations still requires at least one merchant entry.
        assertThat(runCatching { service.select(work.copy(merchants = emptyList()), emptyList()) }.isFailure).isTrue()
    }

    @Test fun unsupportedSchemaVersionIsRejectedBeforeSelectCall() = runBlocking {
        var selectCalls = 0
        val service = CampusListService { path, _, _ ->
            if (path == "catalog/select") selectCalls++
            error("unexpected call $path")
        }
        val futureWork = work.copy(schemaVersion = RULE_PACK_VERSION + 1)
        val error = runCatching { service.select(futureWork, chosen) }.exceptionOrNull()
        assertThat(error).isInstanceOf(RulePackFileError::class.java)
        assertThat(error!!.message).contains("暂不支持此规则包格式")
        assertThat(selectCalls).isEqualTo(0)
    }

    @Test fun interruptedReceiptRollsBackAndRetryRecordsRealMerchants() = runBlocking {
        val db = TestFixtures.newInMemoryDb(ApplicationProvider.getApplicationContext())
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val app = AppContainer(
                clock = FakeClock(1760000000000L), database = db,
                preferencesRepository = UserPreferencesRepository(TestFixtures.newTestDataStore(temp.root, scope)),
                externalLaunchPort = FakeExternalLaunchPort(),
            )
            val incoming = delivery(2)
            val preview = app.previewCatalog(incoming)
            assertThat(app.backupService.exportFull().merchants).isEmpty()
            val sql = db.openHelper.writableDatabase
            sql.execSQL("CREATE TRIGGER interrupt BEFORE INSERT ON catalog_imports WHEN NEW.entryId='e9' BEGIN SELECT RAISE(ABORT,'storage full'); END")
            assertThat(runCatching { app.commitCatalog(incoming, preview) }.isFailure).isTrue()
            assertThat(app.backupService.exportFull().merchants).isEmpty()
            assertThat(db.catalogImportDao().all()).isEmpty()
            sql.execSQL("DROP TRIGGER interrupt")
            app.commitCatalog(incoming, preview)
            val local = db.catalogImportDao().all().single { it.entryId == "e9" }.merchantId
            app.merchantRepository.updateRuleNote(local, "本机规则")
            app.commitCatalog(incoming, app.previewCatalog(incoming))
            val saved = app.backupService.exportFull().merchants.associateBy { it.id }
            assertThat(saved).hasSize(3)
            assertThat(saved.getValue(local).ruleNote).isEqualTo("本机规则")
            val rows = db.catalogImportDao().all()
            assertThat(rows.map { it.entryId }).containsExactlyElementsIn(chosen)
            rows.forEach {
                assertThat(it.contentVersion).isEqualTo(2)
                assertThat(saved.getValue(it.merchantId).name).isEqualTo("午餐" + it.entryId.drop(1))
            }
        } finally {
            scope.cancel()
            db.close()
        }
    }

    private fun delivery(version: Int) = CatalogDelivery(work.id, version, work.updated, chosen,
        Submission(work.school, work.campus, work.name, work.author, work.note,
            entries.filter { it.id in chosen }.map { RulePackMerchant(it.name, "DELIVERY", ruleNote = "公开规则") },
            work.schemaVersion, work.senderAppVersion), confirmToken = "confirm-$version")

    @Test fun afterUpgradeOnlyResumePinnedEntriesFromTheSameRevision() = runBlocking {
        val old = PendingListImports(temp.root, AppVersion(1, "1"))
        val sender = AppVersion(2, "2")
        val pinned = CatalogRevision(work.id, 2, chosen)
        old.retain(PendingListImport(work.name, sender, pinned))
        val upgraded = PendingListImports(temp.root, sender)
        val saved = upgraded.entries().single()
        var published = work.copy(senderAppVersion = sender)
        var selections = 0
        val service = CampusListService { path, body, _ ->
            if (path == "catalog") {
                buildJsonObject { put("works", Json.encodeToJsonElement(listOf(published))) }
            } else {
                selections++
                assertThat(body["entryIds"]).isEqualTo(Json.encodeToJsonElement(chosen))
                val data = delivery(2)
                Json.encodeToJsonElement(data.copy(content = data.content.copy(senderAppVersion = sender))).jsonObject
            }
        }
        assertThat(service.resumeCatalog(upgraded, saved).contentVersion).isEqualTo(2)
        published = published.copy(contentVersion = 3)
        assertThat(runCatching { service.resumeCatalog(upgraded, saved) }.exceptionOrNull())
            .isInstanceOf(CampusServiceError::class.java)
        assertThat(selections).isEqualTo(1)
    }

    @Test fun recordCatalogImportSendsOnlyWorkIdAndAnonymousInstallToken(): Unit = runBlocking {
        var calls = 0
        val tokens = mutableSetOf<String>()
        val service = CampusListService { path, body, token ->
            check(path == "catalog/import")
            assertThat(token).isNull()
            assertThat(body.keys).containsExactly("workId", "deviceToken")
            assertThat(body.getValue("workId").jsonPrimitive.content).isEqualTo("work")
            val deviceToken = body.getValue("deviceToken").jsonPrimitive.content
            tokens += deviceToken
            calls++
            buildJsonObject { put("importCount", 1) }
        }
        val deviceA = java.util.UUID.randomUUID().toString()
        val deviceB = java.util.UUID.randomUUID().toString()
        assertThat(service.recordCatalogImport("work", deviceA)).isEqualTo(1)
        assertThat(service.recordCatalogImport("work", deviceA)).isEqualTo(1)
        assertThat(service.recordCatalogImport("work", deviceB)).isEqualTo(1)
        assertThat(calls).isEqualTo(3)
        assertThat(tokens).containsExactly(deviceA, deviceB)
    }
}
