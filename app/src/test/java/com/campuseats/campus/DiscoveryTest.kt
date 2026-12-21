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
        val service = CampusListService { path, body, token ->
            check(token == null)
            if (path == "catalog") {
                check(body.isEmpty())
                buildJsonObject { put("works", Json.encodeToJsonElement(listOf(work))) }
            } else {
                check(path == "catalog/select")
                assertThat(body.keys).containsExactly("id", "contentVersion", "entryIds")
                assertThat(body["entryIds"]).isEqualTo(Json.encodeToJsonElement(chosen))
                Json.encodeToJsonElement(delivery(revision)).jsonObject
            }
        }
        val item = service.catalog().single()
        assertThat(service.select(item, chosen).content.merchants).hasSize(3)
        revision++
        assertThat(runCatching { service.select(item, chosen) }.isFailure).isTrue()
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
            app.commitCatalog(incoming, app.previewCatalog(incoming))
            val saved = app.backupService.exportFull().merchants.associateBy { it.id }
            assertThat(saved).hasSize(3)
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
            entries.filter { it.id in chosen }.map { RulePackMerchant(it.name, "DELIVERY") },
            work.schemaVersion, work.senderAppVersion))
}
