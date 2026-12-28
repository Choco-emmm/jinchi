package com.campuseats.campus

import com.campuseats.update.AppVersion
import com.google.common.truth.Truth.assertThat
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonObject
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class WorkFavoritesTest {
    @get:Rule val folder = TemporaryFolder()

    private val work = CatalogWork(
        id = "original", school = "大学", campus = "东区", name = "午餐", author = "小李",
        note = "不缓存正文", contentVersion = 1, updated = 1L, schemaVersion = 1,
        senderAppVersion = AppVersion(1, "1"), merchants = listOf(CatalogMerchant("m", "面馆")),
        region = "城东",
    )

    @Test fun duplicateSavePreservesOfflineSummary() = runBlocking {
        val store = WorkFavoriteStore(folder.root)
        val first = store.save(work, 42L)
        assertThat(store.save(work, 99L)).isEqualTo(first)
        val offline = WorkFavoriteStore(folder.root).list().single()
        assertThat(offline).isEqualTo(
            SavedPublicWork(
                "original", "午餐", "小李", "ACTIVE", "大学", "东区",
                work.effectiveScopeKind(), "城东", 1, 1, 42L,
            ),
        )
        val raw = folder.root.listFiles()!!.single().readText()
        assertThat(raw).doesNotContain("不缓存正文")
        assertThat(raw).doesNotContain("面馆")
    }

    private val requests = AtomicInteger()
    @Volatile private var status = 200
    @Volatile private var response = "{}"

    private fun withCatalog(test: suspend (CampusListService) -> Unit) {
        val service = CampusListService { path, _, _ ->
            check(path == "catalog") { "Unexpected path: $path" }
            requests.incrementAndGet()
            if (status != 200) throw CampusServiceError(status, "server_error")
            Json.parseToJsonElement(response).jsonObject
        }
        runBlocking { test(service) }
    }

    @Test fun refreshUsesOnlyPublishedVersionAndPreservesSaveTime() = withCatalog { service ->
        val store = WorkFavoriteStore(folder.root)
        store.save(work, 42L)
        val published = work.copy(contentVersion = 2, name = "新午餐")
        response = buildJsonObject {
            put("works", Json.encodeToJsonElement(listOf(published)))
            put("pending", Json.encodeToJsonElement(work.copy(contentVersion = 3)))
        }.toString()
        assertThat(refreshSavedPublicWork(work.id, store, service)).isEqualTo(published)
        val offline = WorkFavoriteStore(folder.root).list().single()
        assertThat(offline.contentVersion).isEqualTo(2)
        assertThat(offline.name).isEqualTo("新午餐")
        assertThat(offline.savedAtEpochMillis).isEqualTo(42L)
    }

    @Test fun networkAndCatalogErrorsKeepActiveSummary() = withCatalog { service ->
        val store = WorkFavoriteStore(folder.root)
        val saved = store.save(work)
        for (code in listOf(503, 404, 200)) {
            status = code
            assertThat(refreshSavedPublicWork(work.id, store, service)).isNull()
            assertThat(store.get(work.id)).isEqualTo(saved)
        }
        val offline = CampusListService { _, _, _ -> throw IOException("offline") }
        assertThat(refreshSavedPublicWork(work.id, store, offline)).isNull()
        assertThat(store.get(work.id)).isEqualTo(saved)
    }

    @Test fun onlyMatchingExplicitRemovalRetiresSavedWork() = runBlocking {
        val store = WorkFavoriteStore(folder.root)
        val saved = store.save(work)
        var removed = "another-work"
        var calls = 0
        val service = CampusListService { path, body, _ ->
            check(path == "catalog")
            check(body["checkWorkId"] == kotlinx.serialization.json.JsonPrimitive(work.id))
            calls++
            buildJsonObject {
                put("works", kotlinx.serialization.json.JsonArray(emptyList()))
                put("removedWorkId", kotlinx.serialization.json.JsonPrimitive(removed))
            }
        }
        assertThat(refreshSavedPublicWork(work.id, store, service)).isNull()
        assertThat(store.get(work.id)).isEqualTo(saved)
        removed = work.id
        assertThat(refreshSavedPublicWork(work.id, store, service)).isNull()
        assertThat(store.get(work.id)).isEqualTo(
            SavedPublicWork(work.id, work.name, work.author, SavedPublicWork.TAKEN_DOWN)
        )
        assertThat(refreshSavedPublicWork(work.id, store, service)).isNull()
        assertThat(calls).isEqualTo(2)
    }

    @Test fun confirmedRemovalLocksIdentityAndLeavesItemFavoriteAlone() = withCatalog { service ->
        val store = WorkFavoriteStore(folder.root)
        val items = MenuItemFavoriteStore(folder.root)
        val item = items.add(FavoriteMenuItem(work.id, work.name, "r", "dish", "面"))
        val saved = store.save(work)
        response = buildJsonObject {
            put("works", Json.encodeToJsonElement(listOf(work.copy(id = "other"))))
        }.toString()
        assertThat(refreshSavedPublicWork(work.id, store, service)).isNull()
        assertThat(store.get(work.id)).isEqualTo(saved)
        val marker = SavedPublicWork(work.id, work.name, work.author, "TAKEN_DOWN")
        assertThat(store.markTakenDown(work.id)).isEqualTo(marker)
        val reopened = WorkFavoriteStore(folder.root)
        assertThat(reopened.save(work)).isEqualTo(marker)
        val raw = folder.root.listFiles()!!.single { it.name.startsWith("work-") }.readText()
        assertThat(Json.parseToJsonElement(raw).jsonObject.keys)
            .containsExactly("workId", "name", "author", "statusCode")
        assertThat(refreshSavedPublicWork(work.id, reopened, service)).isNull()
        assertThat(requests.get()).isEqualTo(1)
        assertThat(items.list()).containsExactly(item)
        assertThat(reopened.remove(work.id)).isTrue()
        assertThat(reopened.list()).isEmpty()
        assertThat(items.list()).containsExactly(item)
    }
}
