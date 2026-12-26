package com.campuseats.campus

import com.campuseats.storage.backup.CampusListDraftStore
import com.campuseats.storage.backup.ListRecommendation
import com.campuseats.storage.backup.RULE_PACK_VERSION
import com.campuseats.storage.backup.RulePackMerchant
import com.campuseats.update.AppVersion
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class CampusCopyTest {
    @get:Rule val tempFolder = TemporaryFolder()

    private fun delivery(count: Int = 46): CatalogDelivery {
        val ids = (1..count).map { "orig-$it" }
        return CatalogDelivery(
            id = "work-origin",
            contentVersion = 8,
            updated = 1_760_000_000L,
            entryIds = ids,
            content = Submission(
                school = "示例大学", campus = "东区", name = "东区合集", author = "原作者甲", note = "原说明",
                merchants = ids.mapIndexed { index, _ ->
                    RulePackMerchant(name = "商家${index + 1}", supplyMode = "CAMPUS_GROUP_MEAL")
                },
                schemaVersion = RULE_PACK_VERSION, senderAppVersion = AppVersion.current,
            ),
        )
    }

    @Test
    fun copiesRecommendationOnlyDeliveryAndKeepsRecommendations() = runBlocking<Unit> {
        val rec = ListRecommendation(
            id = "r1", kind = ListRecommendation.KIND_ITEM, name = "打抛饭",
            merchantName = "泰岛蛋", reason = "锅气足",
        )
        val original = CatalogDelivery(
            id = "work-rec", contentVersion = 1, updated = 1_760_000_000L, entryIds = emptyList(),
            content = Submission(
                school = "示例大学", campus = "东区", name = "只推一道菜", author = "原作者", note = "",
                merchants = emptyList(), schemaVersion = RULE_PACK_VERSION,
                senderAppVersion = AppVersion.current, recommendations = listOf(rec),
            ),
        )
        val draft = buildCopiedDraft(original)
        assertThat(draft.merchants).isEmpty()
        assertThat(draft.recommendations).containsExactly(rec)
    }

    @Test
    fun copiesAsIndependentDraftWithOriginAndEntrySourcesThenPublishesOwnVersion() = runBlocking {
        val original = delivery()
        val draft = buildCopiedDraft(original)
        assertThat(draft.merchants).hasSize(46)
        assertThat(draft.author).isEmpty()
        assertThat(draft.sourceWorkId).isEqualTo("work-origin")
        assertThat(draft.sourceAuthor).isEqualTo("原作者甲")
        assertThat(draft.sourceName).isEqualTo("东区合集")
        assertThat(draft.sourceVersion).isEqualTo(8)
        assertThat(draft.sourceEntryIds).hasSize(46)
        assertThat(draft.sourceBaseline).isEqualTo(original)
        assertThat(draft.entryIds).isEmpty()
        assertThat(draft.workId).isNull()

        val store = CampusListDraftStore(tempFolder.newFolder("drafts"))
        store.save(draft)
        val reopened = store.list().single()
        assertThat(reopened.sourceWorkId).isEqualTo("work-origin")
        assertThat(reopened.sourceEntryIds["source:orig-1"]).isEqualTo("orig-1")
        assertThat(reopened.sourceBaseline!!.entryIds).hasSize(46)

        // Independent edits: add 15 local merchants to reach 61, then submit under own signature.
        val additions = (1..15).associate { index ->
            "local-new-$index" to RulePackMerchant(name = "新增${index}", supplyMode = "DELIVERY")
        }
        val edited = reopened.copy(
            name = "我的东区合集", author = "", merchants = reopened.merchants + additions,
        )
        val submission = edited.forReview("新作者乙")
        assertThat(submission.author).isEqualTo("新作者乙")
        assertThat(submission.merchants).hasSize(61)
        assertThat(submission.derivedFrom).isEqualTo(
            DerivedOrigin("work-origin", 8, "原作者甲", "东区合集"),
        )
        assertThat(submission.entrySources).hasSize(61)
        assertThat(submission.entrySources.take(46)).isEqualTo((1..46).map { "orig-$it" })
        assertThat(submission.entrySources.drop(46)).containsExactlyElementsIn(List(15) { "" })
        assertThat(submission.merchants.take(46).all { it.contacts.isEmpty() }).isTrue()
        // Original public delivery remains 46 entries under original author.
        assertThat(original.content.merchants).hasSize(46)
        assertThat(original.content.author).isEqualTo("原作者甲")

        val published = AuthorWork(
            id = "work-derived", status = "published", reason = "", contentVersion = 1,
            content = submission, entryIds = (1..61).map { "new-entry-$it" },
        )
        val correction = published.correction("owner-1")
        assertThat(correction.sourceWorkId).isEqualTo("work-origin")
        assertThat(correction.sourceVersion).isEqualTo(8)
        assertThat(correction.sourceEntryIds.values.take(46)).isEqualTo((1..46).map { "orig-$it" })
        assertThat(correction.sourceEntryIds).hasSize(46)

        // Public catalog wire can decode derived origin metadata.
        val work = Json { ignoreUnknownKeys = true }.parseToJsonElement(
            """{"id":"work-derived","school":"示例大学","campus":"东区","name":"我的东区合集","author":"新作者乙","note":"","contentVersion":1,"updated":1,"schemaVersion":2,"senderAppVersion":{"code":1,"name":"1.0"},"merchants":[],"derivedFrom":{"workId":"work-origin","version":8,"author":"原作者甲","name":"东区合集"}}""",
        ).jsonObject
        assertThat(work["derivedFrom"]!!.jsonObject["author"]!!.toString()).contains("原作者甲")
    }
}