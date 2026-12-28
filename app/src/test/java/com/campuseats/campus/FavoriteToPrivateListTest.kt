package com.campuseats.campus

import com.campuseats.storage.backup.CampusListDraftStore
import com.campuseats.storage.backup.ListRecommendation
import com.campuseats.storage.backup.RulePackMerchant
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class FavoriteToPrivateListTest {
    @get:Rule val folder = TemporaryFolder()

    private fun reopen() = CampusListDraftStore(folder.root.resolve("drafts"))

    private val item = FavoriteMenuItem(
        workId = "work", workName = "午餐", author = "小王", recommendationId = "dish",
        kind = ListRecommendation.KIND_ITEM, name = "牛肉面", merchantName = "面馆",
        placeName = "一食堂", priceText = "12 元", reason = "汤好喝",
    )

    @Test
    fun privateOwnerIsPreservedAndOtherAccountsCannotAdd() = runBlocking {
        val store = reopen()
        val id = store.addFavoriteToPrivateLists(item, newListNames = listOf("午餐"), owner = "one").single()
        assertThat(store.list().single().owner).isEqualTo("one")
        val failed = runCatching {
            store.addFavoriteToPrivateLists(item, listOf(id), listOf("晚餐"), owner = "two")
        }
        assertThat(failed.exceptionOrNull()).isInstanceOf(IllegalArgumentException::class.java)
        assertThat(store.list()).hasSize(1)
    }

    @Test
    fun existingAndNewListsShareOnlyThePublicSnapshot() = runBlocking<Unit> {
        val store = reopen()
        val first = store.createPrivate("私人甲", 1)
        val ids = store.addFavoriteToPrivateLists(item, listOf(first.id, first.id), listOf("私人乙"), 2)
        val drafts = reopen().list()
        assertThat(ids).containsExactlyElementsIn(drafts.map { it.id })
        assertThat(ids).hasSize(2)
        val rec = drafts.first().recommendations.single()
        assertThat(rec).isEqualTo(
            ListRecommendation(
                id = rec.id, name = "牛肉面", merchantName = "面馆", placeName = "一食堂",
                priceText = "12 元", reason = "来自 午餐 · 小王\n汤好喝",
            ),
        )
        for (draft in drafts) {
            assertThat(draft.isPrivateList).isTrue()
            assertThat(draft.recommendations).containsExactly(rec)
            assertThat(draft.merchants).isEmpty()
            assertThat(draft.entryIds).isEmpty()
            assertThat(draft.sourceEntryIds).isEmpty()
            assertThat(draft.sourceBaseline).isNull()
        }
        assertThat(folder.root.list()!!.toList()).containsExactly("drafts")
    }

    @Test
    fun duplicateDoesNotRewriteOrCountButDifferentWorkCanReuseEntryId() = runBlocking {
        val store = reopen()
        val ids = store.addFavoriteToPrivateLists(item, newListNames = listOf("甲", "乙"), nowEpochMillis = 1)
        val before = store.list()
        assertThat(reopen().addFavoriteToPrivateLists(item.copy(name = "改名"), ids, nowEpochMillis = 2)).isEmpty()
        assertThat(store.list()).isEqualTo(before)
        assertThat(store.addFavoriteToPrivateLists(item.copy(workId = "other"), ids)).isEqualTo(ids)
        for (draft in reopen().list()) {
            assertThat(draft.recommendations.map { it.id }.distinct()).hasSize(2)
        }
    }

    @Test
    fun mixedOrderSurvivesReopenAndDuplicate() = runBlocking {
        val store = reopen()
        val id = store.createPrivate("周末", 1).id
        val merchant = RulePackMerchant(name = "早餐店", supplyMode = "ON_SITE")
        store.addLocalMerchant(id, "local", merchant, 2)
        val place = item.copy(kind = "PLACE", recommendationId = "hall", name = "一食堂")
        store.addFavoriteToPrivateLists(place, listOf(id))
        val draft = store.list().single()
        val hall = draft.recommendations.single()
        store.save(draft.copy(entryOrder = listOf("r:${hall.id}", "m:local")))
        val stall = place.copy(kind = "STALL", recommendationId = "stall", name = "面档")
        for (favorite in listOf(stall, item, place)) {
            store.addFavoriteToPrivateLists(favorite, listOf(id))
        }
        val saved = reopen().list().single()
        assertThat(saved.merchants).isEqualTo(mapOf("local" to merchant))
        val entries = saved.recommendations
        assertThat(entries.map { it.name }).containsExactly("一食堂", "面档", "牛肉面").inOrder()
        assertThat(entries.map { it.kind }).containsExactly("PLACE", "PLACE", "ITEM").inOrder()
        assertThat(saved.entryOrder).containsExactly(
            "r:${hall.id}", "m:local", "r:${entries[1].id}", "r:${entries[2].id}",
        ).inOrder()
    }

    @Test
    fun unfavoriteLocalRemovalAndListDeletionLeaveOtherCopyIntact() = runBlocking<Unit> {
        val favorites = MenuItemFavoriteStore(folder.newFolder("favorites"))
        val store = reopen()
        val first = store.createPrivate("甲", 1).id
        store.addLocalMerchant(first, "local", RulePackMerchant("面馆", "ON_SITE"), 2)
        store.addFavoriteToPrivateLists(favorites.add(item), listOf(first), listOf("乙"))
        val other = store.list().single { it.id != first }
        val rec = other.recommendations.single()
        assertThat(favorites.remove(item.workId, item.recommendationId)).isTrue()
        assertThat(favorites.list()).isEmpty()
        store.removeLocalMerchant(first, "local", 3)
        assertThat(reopen().list().all { it.recommendations == listOf(rec) }).isTrue()
        store.removeRecommendation(first, rec.id, 4)
        assertThat(reopen().list().single { it.id == first }.recommendations).isEmpty()
        assertThat(reopen().list().single { it.id == other.id }).isEqualTo(other)
        store.delete(first)
        assertThat(reopen().list()).containsExactly(other)
    }

    @Test
    fun revisionRejectedBeforeAnyListIsChangedOrCreated() = runBlocking {
        val store = reopen()
        val privateId = store.createPrivate("甲", 1).id
        val revision = store.createPrivate("修订", 2).copy(workId = "published")
        store.save(revision)
        val before = store.list()
        val result = runCatching {
            store.addFavoriteToPrivateLists(item, listOf(privateId, revision.id), listOf("乙"))
        }
        assertThat(result.exceptionOrNull()).isInstanceOf(IllegalArgumentException::class.java)
        assertThat(reopen().list()).isEqualTo(before)
    }
}