package com.campuseats.campus

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.campuseats.core.AppContainer
import com.campuseats.parser.WatchSourceType
import com.campuseats.storage.BookingRepeat
import com.campuseats.storage.BookingWindowRule
import com.campuseats.storage.CampusMealSlot
import com.campuseats.storage.UserPreferencesRepository
import com.campuseats.storage.backup.RULE_PACK_VERSION
import com.campuseats.storage.backup.RulePackContact
import com.campuseats.storage.backup.RulePackMerchant
import com.campuseats.testutil.FakeClock
import com.campuseats.testutil.FakeExternalLaunchPort
import com.campuseats.testutil.TestFixtures
import com.campuseats.update.AppVersion
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonObject
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class CampusFollowTest {
    @Test fun singleShopDoesNotReplaceOlderFollows() {
        val original = FollowScope(FollowScopeKind.SELECTED_DISHES, dishes = listOf(FollowedDish("a", "可颂")))
        val shop = FollowScope(FollowScopeKind.SELECTED_ENTRIES, entryIds = listOf("b"))
        val combined = original.includingShops(shop).includingShops(shop)
        assertThat(combined.entryIds).containsExactly("b")
        assertThat(combined.coveredEntryIds()).containsExactly("a", "b")
        assertThat(combined.covers("a", "可颂")).isTrue()
        assertThat(combined.covers("a", null)).isFalse()
        assertThat(combined.covers("b", null)).isTrue()
        assertThat(FollowScope().includingShops(shop)).isEqualTo(FollowScope())
    }

    @get:Rule val tempFolder = TemporaryFolder()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)

    private fun newContainer(followsDir: java.io.File, persistent: Boolean = false): AppContainer {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val clock = FakeClock(TestFixtures.DEFAULT_NOW_EPOCH_MILLIS)
        return AppContainer(
            clock = clock,
            database = if (persistent) androidx.room.Room.databaseBuilder(
                context, com.campuseats.storage.db.CampusEatsDatabase::class.java,
                "follow-${followsDir.name}.db",
            ).allowMainThreadQueries().build() else TestFixtures.newInMemoryDb(context),
            preferencesRepository = UserPreferencesRepository(
                TestFixtures.newTestDataStore(tempFolder.newFolder(), scope), clock,
            ),
            externalLaunchPort = FakeExternalLaunchPort(),
            campusFollowsDir = followsDir,
        )
    }

    private fun oldMerchant(name: String) = RulePackMerchant(
        name = name, supplyMode = "CAMPUS_GROUP_MEAL", ruleNote = "第8版规则",
        bookingWindowRules = listOf(lunchRule(cutoffMinute = 11 * 60)),
    )

    private fun work(version: Int, merchants: List<Pair<String, String>>) = CatalogWork(
        id = "work-updates", school = "大学", campus = "东区", name = "食堂合集",
        author = "作者甲", note = "说明", contentVersion = version, updated = 1_760_000_000L,
        schemaVersion = RULE_PACK_VERSION, senderAppVersion = AppVersion.current,
        merchants = merchants.map { CatalogMerchant(it.first, it.second) },
    )

    private fun delivery(version: Int, merchants: List<Pair<String, RulePackMerchant>>) = CatalogDelivery(
        id = "work-updates", contentVersion = version, updated = 1_760_000_000L,
        entryIds = merchants.map { it.first },
        content = Submission(
            school = "大学", campus = "东区", name = "食堂合集", author = "作者甲", note = "说明",
            merchants = merchants.map { it.second }, schemaVersion = RULE_PACK_VERSION,
            senderAppVersion = AppVersion.current,
        ),
    )

    private fun lunchRule(cutoffMinute: Int) = BookingWindowRule(
        id = "r-lunch", slot = CampusMealSlot.LUNCH, repeat = BookingRepeat.DAILY,
        openMinuteOfDay = 9 * 60, cutoffMinuteOfDay = cutoffMinute, pickupMinuteOfDay = 12 * 60,
    )

    @Test
    fun scopedPreviewNeverIncludesOtherShopsAndRetainsUnselectedChanges(): Unit = runBlocking {
        val dir = tempFolder.newFolder()
        val app = newContainer(dir)
        val a = oldMerchant("甲")
        val b = oldMerchant("乙")
        val base = delivery(1, listOf("a" to a, "b" to b))
        val updated = delivery(2, listOf("a" to a, "b" to b.copy(ruleNote = "仅乙变化")))
        val old = work(1, listOf("a" to "甲", "b" to "乙"))
        val latest = old.copy(contentVersion = 2)
        val followed = app.campusFollowStore.follow(
            old, base, 1L, FollowMode.FOLLOW_ONLY, FollowScope(FollowScopeKind.SELECTED_ENTRIES, listOf("a")),
        )
        val preview = app.campusCatalogUpdateService.preview(followed, latest, updated)
        assertThat(preview.latest.entryIds).containsExactly("a")
        assertThat(preview.hasChanges).isFalse()
        val next = delivery(3, listOf("a" to a.copy(ruleNote = "改了"), "c" to oldMerchant("丙")))
        val partial = adoptedBaseline(base, next, emptySet(), emptySet(), mapOf("a" to setOf(ShareableField.RULE_NOTE)))
        val diff = buildCatalogUpdatePreview(latest.copy(contentVersion = 3), partial, next)
        assertThat(diff.added.map { it.first }).containsExactly("c")
        assertThat(diff.removed.map { it.entryId }).containsExactly("b")
        assertThat(diff.updated).isEmpty()
    }

    @Test
    fun timeOnlyPreviewKeepsDeliveredContactsAndBothBaselinesAcrossReopen(): Unit = runBlocking {
        val dir = tempFolder.newFolder()
        val app = newContainer(dir, persistent = true)
        val shop = oldMerchant("甲店").copy(contacts = listOf(RulePackContact(phone = "13800001111")))
        val v8 = delivery(8, listOf("e1" to shop))
        val row = app.commitCatalog(v8, app.previewCatalog(v8)).rows.single()
        app.database.catalogImportDao().save(listOf(row.copy(
            snapshot = row.snapshot.replaceFirst("{", """{"groups":["旧分组"],"""),
        )))
        val shops = listOf("e1" to shop.name)
        val followed = app.campusFollowStore.follow(work(8, shops), v8, 1L)
        val v9 = delivery(9, listOf("e1" to shop.copy(
            contacts = emptyList(), bookingWindowRules = listOf(lunchRule(600)),
        )))
        val service = app.campusCatalogUpdateService
        val preview = service.preview(followed, work(9, shops), v9)
        val unknown = v9.copy(contactStates = mapOf("e1" to CatalogContactState("future", "rev9")))
        assertThat(service.preview(followed, work(9, shops), unknown).updated).isEqualTo(preview.updated)
        assertThat(preview.updated.single().changes.map { it.field }).containsExactly(ShareableField.BOOKING_WINDOWS)
        service.apply(work(9, shops), v9, CatalogUpdateSelection(updatedFields = mapOf(
            "e1" to setOf(ShareableField.BOOKING_WINDOWS, ShareableField.CONTACTS),
        )))
        assertThat(app.merchantContactRepository.listForMerchant(row.merchantId).single().phone).isEqualTo("13800001111")
        val saved = CampusFollowStore(dir).get(v8.id)!!.baseline.content.merchants.single()
        assertThat(saved.contacts).isEqualTo(shop.contacts)
        assertThat(saved.bookingWindowRules.single().cutoffMinuteOfDay).isEqualTo(600)
        app.database.close()
        val reopened = newContainer(dir, persistent = true)
        val imported = reopened.database.catalogImportDao().forWork(v8.id).single()
        assertThat(reopened.merchantContactRepository.listForMerchant(row.merchantId).single().phone)
            .isEqualTo("13800001111")
        reopened.database.close()
        assertThat(Json.decodeFromString<RulePackMerchant>(imported.snapshot).contacts).isEqualTo(shop.contacts)
    }

    @Test
    fun contactChangeRequiresExactReconfirmationAndPreservesIndependentRows(): Unit = runBlocking {
        val dir = tempFolder.newFolder()
        val app = newContainer(dir)
        val shop = oldMerchant("甲店").copy(contacts = listOf(RulePackContact(phone = "13800001111")))
        val other = oldMerchant("乙店")
        val shops = listOf("e1" to shop.name, "e2" to other.name)
        val v8 = delivery(8, listOf("e1" to shop, "e2" to other))
        val row = app.commitCatalog(v8, app.previewCatalog(v8)).rows.first { it.entryId == "e1" }
        val followed = app.campusFollowStore.follow(work(8, shops), v8, 1L)
        app.merchantContactRepository.save(com.campuseats.storage.MerchantContact(row.merchantId, phone = "13900008888"))
        val empty = shop.copy(contacts = emptyList())
        val states = mapOf("e1" to CatalogContactState("available", "rev2"))
        val v9 = delivery(9, listOf("e1" to empty, "e2" to other)).copy(contactStates = states)
        val service = app.campusCatalogUpdateService
        val preview = service.preview(followed, work(9, shops), v9)
        val change = preview.updated.single().cleanChanges.single()
        assertThat(change.field).isEqualTo(ShareableField.CONTACTS)
        assertThat(change.oldValue).doesNotContain("13800001111")
        val selected = CatalogUpdateSelection(updatedFields = mapOf("e1" to setOf(ShareableField.CONTACTS)))
        val offline = CampusListService { _, _, _ -> throw java.io.IOException() }
        assertThat(runCatching { service.apply(work(9, shops), v9, selected, offline) }.isFailure).isTrue()
        assertThat(CampusFollowStore(dir).get(v8.id)!!.adoptedVersion).isEqualTo(8)
        val replacement = shop.copy(contacts = listOf(RulePackContact(phone = "13800002222")))
        val remote = CampusListService { path, body, _ ->
            assertThat(body.getValue("entryIds").toString()).isEqualTo("""["e1"]""")
            val response = when (path) {
                "catalog/select" -> delivery(9, listOf("e1" to empty)).copy(confirmToken = "proof")
                "catalog/deliver" -> delivery(9, listOf("e1" to replacement))
                else -> error(path)
            }
            Json.encodeToJsonElement(response.copy(contactStates = states)).jsonObject
        }
        service.apply(work(9, shops), v9, selected, remote)
        assertThat(app.merchantContactRepository.listForMerchant(row.merchantId).map { it.phone })
            .containsExactly("13900008888", "13800002222")
        val saved = CampusFollowStore(dir).get(v8.id)!!.baseline
        assertThat(saved.content.merchants.first().contacts).isEqualTo(replacement.contacts)
        assertThat(saved.contactStates).isEqualTo(states)
    }

    @Test
    fun sharedNumberSurvivesFirstRemovalAndDisappearsAfterLastSource(): Unit = runBlocking {
        val app = newContainer(tempFolder.newFolder())
        val shop = oldMerchant("共用店").copy(contacts = listOf(RulePackContact(phone = "13800001111")))
        val works = listOf("甲食单", "乙食单").map { name ->
            val work = work(8, listOf("e1" to shop.name)).copy(id = name, name = name)
            val initial = delivery(8, listOf("e1" to shop))
            val incoming = initial.copy(id = name, content = initial.content.copy(name = name))
            val row = app.commitCatalog(incoming, app.previewCatalog(incoming)).rows.single()
            app.database.catalogImportDao().save(listOf(row.copy(
                snapshot = row.snapshot.replaceFirst("{", """{"groups":["旧分组"],"""),
            )))
            app.campusFollowStore.follow(work, incoming, 1L)
            work to row.merchantId
        }
        val localId = works.first().second
        assertThat(works.last().second).isEqualTo(localId)
        assertThat(app.merchantContactRepository.listForMerchant(localId).single().sourceLabel).isEqualTo("甲食单")
        works.forEachIndexed { index, (source, _) ->
            val blank = delivery(9, listOf("e1" to shop.copy(contacts = emptyList())))
            val removed = blank.copy(
                id = source.id, content = blank.content.copy(name = source.name),
                contactStates = mapOf("e1" to CatalogContactState("removed", "rev9")),
            )
            app.campusCatalogUpdateService.apply(
                source.copy(contentVersion = 9), removed,
                CatalogUpdateSelection(updatedFields = mapOf("e1" to setOf(ShareableField.CONTACTS))),
                CampusListService { _, _, _ -> Json.encodeToJsonElement(removed.copy(confirmToken = "proof")).jsonObject },
            )
            val remaining = app.merchantContactRepository.listForMerchant(localId)
            if (index == 0) assertThat(remaining.single().sourceLabel).isEqualTo("乙食单")
            else assertThat(remaining).isEmpty()
        }
        app.database.close()
    }

    @Test
    fun disabledWithinEditionRemovesOnlyConfirmedSourceAndKeepsLocalEdit(): Unit = runBlocking {
        val app = newContainer(tempFolder.newFolder())
        val shop = oldMerchant("甲店").copy(contacts = listOf(RulePackContact(phone = "13800001111")))
        val work = work(8, listOf("e1" to shop.name))
        val original = delivery(8, listOf("e1" to shop))
        val row = app.commitCatalog(original, app.previewCatalog(original)).rows.single()
        val followed = app.campusFollowStore.follow(work, original, 1L)
        val local = app.merchantContactRepository
        val contact = local.listForMerchant(row.merchantId).single()
        local.save(contact.copy(phone = "13800009999"))
        val stopped = delivery(8, listOf("e1" to shop.copy(contacts = emptyList()))).copy(
            contactStates = mapOf("e1" to CatalogContactState("disabled", "blocked")),
        )
        val service = app.campusCatalogUpdateService
        val conflict = service.preview(followed, work, stopped).conflicts.single()
        assertThat(conflict.conflictFields.single().field).isEqualTo(ShareableField.CONTACTS)
        val remote = CampusListService { _, _, _ ->
            Json.encodeToJsonElement(stopped.copy(confirmToken = "proof")).jsonObject
        }
        val selected = CatalogUpdateSelection(updatedFields = mapOf("e1" to setOf(ShareableField.CONTACTS)))
        service.apply(work, stopped, selected, remote)
        assertThat(local.listForMerchant(row.merchantId).single().phone).isEqualTo("13800009999")
        local.save(contact)
        val independent = com.campuseats.storage.MerchantContact(row.merchantId, phone = "13900008888")
        local.save(independent)
        val applied = service.apply(work, stopped, selected, remote)
        assertThat(applied.followed.baseline.content.merchants.single().contacts).isEmpty()
        assertThat(local.listForMerchant(row.merchantId)).containsExactly(independent)
        assertThat(service.apply(work, stopped, selected, remote).result.alreadyApplied).isTrue()
    }

    @Test
    fun disablingOneFieldKeepsAllowedWechatAndOtherSource(): Unit = runBlocking {
        val app = newContainer(tempFolder.newFolder())
        val shop = oldMerchant("甲店").copy(contacts = listOf(
            RulePackContact(wechatId = "allowed_shop", phone = "13800001111"),
        ))
        val original = delivery(8, listOf("e1" to shop))
        val row = app.commitCatalog(original, app.previewCatalog(original)).rows.single()
        val shops = listOf("e1" to shop.name)
        app.campusFollowStore.follow(work(8, shops), original, 1L)
        val independent = com.campuseats.storage.MerchantContact(row.merchantId, phone = "13900008888")
        val second = com.campuseats.storage.MerchantContact(row.merchantId, phone = "13900007777", sourceLabel = "乙食单")
        app.merchantContactRepository.save(independent)
        app.merchantContactRepository.save(second)
        val allowed = shop.copy(contacts = listOf(RulePackContact(wechatId = "allowed_shop")))
        val stopped = delivery(9, listOf("e1" to shop.copy(contacts = emptyList()))).copy(
            contactStates = mapOf("e1" to CatalogContactState("disabled", "partially-blocked")),
        )
        val remote = CampusListService { path, _, _ ->
            val result = if (path == "catalog/select") stopped.copy(confirmToken = "proof")
                else stopped.copy(content = stopped.content.copy(merchants = listOf(allowed)))
            Json.encodeToJsonElement(result).jsonObject
        }
        val selected = CatalogUpdateSelection(updatedFields = mapOf("e1" to setOf(ShareableField.CONTACTS)))
        val applied = app.campusCatalogUpdateService.apply(work(9, shops), stopped, selected, remote)
        assertThat(applied.followed.baseline.content.merchants.single().contacts).isEqualTo(allowed.contacts)
        val contacts = app.merchantContactRepository.listForMerchant(row.merchantId)
        assertThat(contacts).containsAtLeast(independent, second)
        assertThat(contacts.single { it.wechatId == "allowed_shop" }.phone).isEmpty()
        assertThat(contacts.map { it.phone }).doesNotContain("13800001111")
    }

    @Test
    fun selectiveUpdateKeepsManualTimeRemovedMerchantBindingAndIsIdempotentAcrossReopen() = runBlocking {
        val dir = tempFolder.newFolder("follows")
        val container = newContainer(dir)
        val v8 = delivery(8, listOf("e1" to oldMerchant("老张轻食"), "e2" to oldMerchant("被移除商家")))
        val work8 = work(8, listOf("e1" to "老张轻食", "e2" to "被移除商家"))
        val preview8 = container.previewCatalog(v8)
        val committed8 = container.commitCatalog(v8, preview8)
        val local1 = committed8.rows.single { it.entryId == "e1" }.merchantId
        val local2 = committed8.rows.single { it.entryId == "e2" }.merchantId
        container.merchantRepository.updateBookingWindowRules(local1, listOf(lunchRule(cutoffMinute = 10 * 60 + 15)))
        val source = container.watchSourceRepository.save(
            merchantId = local2, sourceName = "被移除商家群", sourceType = WatchSourceType.GROUP_CHAT,
        )
        val followed = container.campusFollowStore.follow(work8, v8, 1_760_000_000_000L)

        val newMerchant = RulePackMerchant(name = "新店", supplyMode = "CAMPUS_GROUP_MEAL", ruleNote = "第9版新增")
        val changedOld = oldMerchant("老张轻食").copy(
            ruleNote = "第9版规则",
            bookingWindowRules = listOf(lunchRule(cutoffMinute = 10 * 60)),
        )
        val v9 = delivery(9, listOf("e1" to changedOld, "e3" to newMerchant))
        val work9 = work(9, listOf("e1" to "老张轻食", "e3" to "新店"))
        val preview = container.campusCatalogUpdateService.preview(followed, work9, v9)
        assertThat(preview.added.map { it.second.name }).containsExactly("新店")
        assertThat(preview.updated.single().name).isEqualTo("老张轻食")
        assertThat(preview.updated.single().changes.map { it.field }).containsAtLeast(
            ShareableField.RULE_NOTE, ShareableField.BOOKING_WINDOWS,
        )
        assertThat(preview.removed.map { it.name }).containsExactly("被移除商家")

        val outcome = container.campusCatalogUpdateService.apply(
            work9, v9, CatalogUpdateSelection(addedEntryIds = setOf("e3")),
        )
        assertThat(outcome.result.added).containsExactly("新店")
        assertThat(outcome.result.updated).isEmpty()
        val names = container.merchantRepository.observeMerchantNameIndex().first()
        assertThat(names.values).contains("新店")
        assertThat(container.merchantRepository.getMerchant(local1)!!.merchant.bookingWindowRules.single().cutoffMinuteOfDay)
            .isEqualTo(10 * 60 + 15)
        assertThat(container.merchantRepository.getMerchant(local2)).isNotNull()
        assertThat(container.watchSourceRepository.listForMerchant(local2).map { it.id }).contains(source.id)
        assertThat(outcome.followed.adoptedVersion).isEqualTo(9)
        assertThat(outcome.followed.history.last().added).containsExactly("新店")
        assertThat(outcome.followed.history.last().skipped).hasSize(2)

        // Reopen with a fresh store and retry same version: no duplicate merchant, no further mutation.
        val reopened = CampusFollowStore(dir)
        val persisted = reopened.get("work-updates")!!
        assertThat(persisted.adoptedVersion).isEqualTo(9)
        assertThat(persisted.history.last().added).containsExactly("新店")
        val again = container.campusCatalogUpdateService.apply(
            work9, v9, CatalogUpdateSelection(addedEntryIds = setOf("e3")),
        )
        assertThat(again.result.alreadyApplied).isTrue()
        val count = container.merchantRepository.observeMerchantNameIndex().first()
            .values.count { it == "新店" }
        assertThat(count).isEqualTo(1)
    }

    @Test
    fun adoptingBasicInfoKeepsBothLocalGroupsAndTheirOrder() = runBlocking {
        val container = newContainer(tempFolder.newFolder("private-groups"))
        val v8 = delivery(8, listOf("e1" to oldMerchant("老张轻食")))
        val localId = container.commitCatalog(v8, container.previewCatalog(v8)).rows.single().merchantId
        container.campusFollowStore.follow(work(8, listOf("e1" to "老张轻食")), v8, 1L)
        val repo = container.merchantRepository
        val ids = listOf("私有乙", "私有甲").map { repo.createGroup(it).id }
        ids.forEach { repo.batchAssignGroup(listOf(localId), it, com.campuseats.storage.GroupAssignMode.ATTACH) }
        val before = container.backupService.exportFull()
        val v9 = delivery(9, listOf("e1" to oldMerchant("老张新店")))
        container.campusCatalogUpdateService.apply(
            work(9, listOf("e1" to "老张新店")), v9,
            CatalogUpdateSelection(updatedFields = mapOf("e1" to setOf(ShareableField.BASIC_INFO))),
        )
        val saved = container.backupService.exportFull()
        assertThat(saved.merchants.single().name).isEqualTo("老张新店")
        assertThat(saved.merchants.single().groupIds).containsExactlyElementsIn(ids).inOrder()
        assertThat(saved.groups).isEqualTo(before.groups)
        container.database.close()
    }

    @Test
    fun updatedFieldAppliesOnlyWhenLocalStillMatchesBaselineAndConflictKeepsManualValue() = runBlocking {
        val container = newContainer(tempFolder.newFolder("follows-2"))
        val v8 = delivery(8, listOf("e1" to oldMerchant("老张轻食")))
        val work8 = work(8, listOf("e1" to "老张轻食"))
        val committed = container.commitCatalog(v8, container.previewCatalog(v8))
        val localId = committed.rows.single().merchantId
        val followed = container.campusFollowStore.follow(work8, v8, 1L)

        val changed = oldMerchant("老张轻食").copy(
            ruleNote = "第9版规则",
            bookingWindowRules = listOf(lunchRule(cutoffMinute = 10 * 60)),
        )
        val v9 = delivery(9, listOf("e1" to changed))
        val work9 = work(9, listOf("e1" to "老张轻食"))

        // Only ruleNote is selected and local ruleNote still equals baseline: apply it, keep window baseline.
        val first = container.campusCatalogUpdateService.apply(
            work9, v9, CatalogUpdateSelection(updatedFields = mapOf("e1" to setOf(ShareableField.RULE_NOTE))),
        )
        assertThat(first.result.updated).containsExactly("老张轻食")
        val after = container.merchantRepository.getMerchant(localId)!!.merchant
        assertThat(after.ruleNote).isEqualTo("第9版规则")
        assertThat(after.bookingWindowRules.single().cutoffMinuteOfDay).isEqualTo(11 * 60)

        val partial = container.campusFollowStore.get("work-updates")!!
        val pending = container.campusCatalogUpdateService.preview(partial, work9, v9)
        assertThat(pending.updated.single().cleanChanges.map { it.field }).containsExactly(ShareableField.BOOKING_WINDOWS)
        val second = container.campusCatalogUpdateService.apply(
            work9, v9, CatalogUpdateSelection(updatedFields = mapOf("e1" to setOf(ShareableField.BOOKING_WINDOWS))),
        )
        assertThat(second.result.updated).containsExactly("老张轻食")
        assertThat(second.followed.pendingChanges).isFalse()
        assertThat(container.merchantRepository.getMerchant(localId)!!.merchant.bookingWindowRules.single().cutoffMinuteOfDay)
            .isEqualTo(10 * 60)

        // New follow at v10: local window manually changed, attempting to adopt the author's window is a conflict.
        val followed10 = container.campusFollowStore.get("work-updates")!!
        container.merchantRepository.updateBookingWindowRules(localId, listOf(lunchRule(10 * 60 + 30)))
        val v10Changed = changed.copy(bookingWindowRules = listOf(lunchRule(10 * 60 + 20)))
        val v10 = delivery(10, listOf("e1" to v10Changed))
        val work10 = work(10, listOf("e1" to "老张轻食"))
        val pre = container.campusCatalogUpdateService.preview(followed10, work10, v10)
        assertThat(pre.updated.single().changes.map { it.field }).containsExactly(ShareableField.BOOKING_WINDOWS)
        val conflict = container.campusCatalogUpdateService.apply(
            work10, v10, CatalogUpdateSelection(updatedFields = mapOf("e1" to setOf(ShareableField.BOOKING_WINDOWS))),
        )
        assertThat(conflict.result.updated).isEmpty()
        assertThat(conflict.result.skippedConflicts.single()).contains("保留本机")
        assertThat(container.merchantRepository.getMerchant(localId)!!.merchant.bookingWindowRules.single().cutoffMinuteOfDay)
            .isEqualTo(10 * 60 + 30)
    }

    @Test
    fun previewFlagsConflictsWhenLocalManualEditDivergesFromAdoptedBaseline(): Unit = runBlocking {
        val container = newContainer(tempFolder.newFolder("follows-c"))
        val v8 = delivery(8, listOf("e1" to oldMerchant("老张轻食")))
        val work8 = work(8, listOf("e1" to "老张轻食"))
        val committed = container.commitCatalog(v8, container.previewCatalog(v8))
        val localId = committed.rows.single().merchantId
        val followed = container.campusFollowStore.follow(work8, v8, 1L)

        // 本机人工修改预订窗口，偏离已采纳基线。
        container.merchantRepository.updateBookingWindowRules(localId, listOf(lunchRule(10 * 60 + 30)))

        val changed = oldMerchant("老张轻食").copy(
            ruleNote = "第9版规则",
            bookingWindowRules = listOf(lunchRule(10 * 60)),
        )
        val v9 = delivery(9, listOf("e1" to changed))
        val work9 = work(9, listOf("e1" to "老张轻食"))
        val preview = container.campusCatalogUpdateService.preview(followed, work9, v9)
        val entry = preview.updated.single()
        assertThat(entry.conflictFields.map { it.field }).containsExactly(ShareableField.BOOKING_WINDOWS)
        assertThat(entry.cleanChanges.map { it.field }).containsExactly(ShareableField.RULE_NOTE)
        assertThat(preview.summary.updated).isEqualTo(1)
        assertThat(preview.summary.conflicts).isEqualTo(1)
    }

    @Test
    fun skipAndEndedStateRoundtripsAndLegacyFileKeepsDefaults(): Unit = runBlocking {
        val dir = tempFolder.newFolder("roundtrip-b14")
        val store = CampusFollowStore(dir)
        val base = work(8, listOf("e1" to "老张轻食"))
        val baseDelivery = delivery(8, listOf("e1" to oldMerchant("老张轻食")))
        store.follow(base, baseDelivery, 1L, FollowMode.FOLLOW_AND_IMPORT)
        store.skipVersion(base.id, 8)
        store.markEnded(base.id, listOf("e2"), listOf(FollowedDish("e3", "招牌奶茶")))

        val reopened = CampusFollowStore(dir).get(base.id)!!
        assertThat(reopened.skippedVersions).containsExactly(8)
        assertThat(reopened.endedEntries).containsExactly("e2")
        assertThat(reopened.endedDishes).containsExactly(FollowedDish("e3", "招牌奶茶"))
        assertThat(reopened.isSkipped(8)).isTrue()
        assertThat(reopened.hasEndedDish(FollowedDish("e3", "招牌奶茶"))).isTrue()

        // 旧版 JSON（无 skip/ended 字段）解码回落默认空集合。
        val legacyJson = """
            {
              "workId": "legacy", "name": "旧清单", "school": "大学", "campus": "东区",
              "author": "旧作者", "adoptedVersion": 3, "followedAtEpochMillis": 1,
              "baseline": {
                "id": "legacy", "contentVersion": 3, "updated": 1,
                "entryIds": [], "content": {
                  "school": "大学", "campus": "东区", "name": "旧清单", "author": "旧作者",
                  "note": "", "merchants": [], "schemaVersion": $RULE_PACK_VERSION,
                  "senderAppVersion": { "code": 1, "name": "1.0" }
                }
              },
              "history": []
            }
        """.trimIndent()
        val legacy = Json { ignoreUnknownKeys = true }.decodeFromString<FollowedList>(legacyJson)
        assertThat(legacy.skippedVersions).isEmpty()
        assertThat(legacy.endedEntries).isEmpty()
        assertThat(legacy.endedDishes).isEmpty()
    }

    @Test
    fun applyFailureRollsBackFollowStateLocalEditsBindingsAndLeavesNoPartialWrite() {
        runBlocking {
        val dir = tempFolder.newFolder("follows-rollback")
        val container = newContainer(dir)
        val v8 = delivery(8, listOf("e1" to oldMerchant("老张轻食"), "e2" to oldMerchant("被移除商家")))
        val work8 = work(8, listOf("e1" to "老张轻食", "e2" to "被移除商家"))
        val committed8 = container.commitCatalog(v8, container.previewCatalog(v8))
        val local1 = committed8.rows.single { it.entryId == "e1" }.merchantId
        val local2 = committed8.rows.single { it.entryId == "e2" }.merchantId
        // 本机人工修改与群/来源绑定：失败回退必须原样保留。
        container.merchantRepository.updateBookingWindowRules(local1, listOf(lunchRule(cutoffMinute = 10 * 60 + 15)))
        val source = container.watchSourceRepository.save(
            merchantId = local2, sourceName = "被移除商家群", sourceType = WatchSourceType.GROUP_CHAT,
        )
        container.campusFollowStore.follow(work8, v8, 1_760_000_000_000L)

        val newMerchant = RulePackMerchant(name = "新店", supplyMode = "CAMPUS_GROUP_MEAL", ruleNote = "第9版新增")
        val changedOld = oldMerchant("老张轻食").copy(
            ruleNote = "第9版规则",
            bookingWindowRules = listOf(lunchRule(cutoffMinute = 10 * 60)),
        )
        val v9 = delivery(9, listOf("e1" to changedOld, "e3" to newMerchant))
        val work9 = work(9, listOf("e1" to "老张轻食", "e3" to "新店"))

        // 在新增条目落库之后、采纳更新之前注入模拟失败。
        val failingService = CampusCatalogUpdateService(
            container.database, container.backupService, container.campusFollowStore, container.clock,
        ) { throw IllegalStateException("simulated mid-apply failure") }

        val failure = runCatching {
            failingService.apply(work9, v9, CatalogUpdateSelection(addedEntryIds = setOf("e3")))
        }.exceptionOrNull()
        assertThat(failure).isInstanceOf(IllegalStateException::class.java)

        // 关注记录仍停留在旧版本，未写入历史或采纳字段。
        val persisted = container.campusFollowStore.get(work8.id)!!
        assertThat(persisted.adoptedVersion).isEqualTo(8)
        assertThat(persisted.history).isEmpty()
        assertThat(persisted.skippedVersions).isEmpty()
        assertThat(persisted.endedEntries).isEmpty()

        // 本机人工修改、商家与群/来源绑定原样保留。
        assertThat(container.merchantRepository.getMerchant(local1)!!.merchant.bookingWindowRules.single().cutoffMinuteOfDay)
            .isEqualTo(10 * 60 + 15)
        assertThat(container.merchantRepository.getMerchant(local2)).isNotNull()
        assertThat(container.watchSourceRepository.listForMerchant(local2).map { it.id }).contains(source.id)

        // 无部分写入：新增商家与新增导入行都不存在，导入行回到初始 e1/e2。
        val names = container.merchantRepository.observeMerchantNameIndex().first()
        assertThat(names.values).doesNotContain("新店")
        val imports = container.database.catalogImportDao().forWork(work8.id)
        assertThat(imports.map { it.entryId }).containsExactly("e1", "e2")
        }
    }

    @Test
    fun cancelOrEmptySelectionLeavesFollowStateLocalDataAndImportsUntouched() {
        runBlocking {
        val dir = tempFolder.newFolder("follows-cancel")
        val container = newContainer(dir)
        val v8 = delivery(8, listOf("e1" to oldMerchant("老张轻食"), "e2" to oldMerchant("被移除商家")))
        val work8 = work(8, listOf("e1" to "老张轻食", "e2" to "被移除商家"))
        val committed8 = container.commitCatalog(v8, container.previewCatalog(v8))
        val local1 = committed8.rows.single { it.entryId == "e1" }.merchantId
        val local2 = committed8.rows.single { it.entryId == "e2" }.merchantId
        container.merchantRepository.updateBookingWindowRules(local1, listOf(lunchRule(cutoffMinute = 10 * 60 + 15)))
        val source = container.watchSourceRepository.save(
            merchantId = local2, sourceName = "被移除商家群", sourceType = WatchSourceType.GROUP_CHAT,
        )
        container.campusFollowStore.follow(work8, v8, 1L)

        val changedOld = oldMerchant("老张轻食").copy(ruleNote = "第9版规则")
        val newMerchant = RulePackMerchant(name = "新店", supplyMode = "CAMPUS_GROUP_MEAL")
        val v9 = delivery(9, listOf("e1" to changedOld, "e3" to newMerchant))
        val work9 = work(9, listOf("e1" to "老张轻食", "e3" to "新店"))

        // 空选择等价于取消确认：校验直接失败，不产生任何写入。
        val failure = runCatching {
            container.campusCatalogUpdateService.apply(work9, v9, CatalogUpdateSelection())
        }.exceptionOrNull()
        assertThat(failure).isInstanceOf(IllegalStateException::class.java)

        val persisted = container.campusFollowStore.get(work8.id)!!
        assertThat(persisted.adoptedVersion).isEqualTo(8)
        assertThat(persisted.history).isEmpty()
        assertThat(container.merchantRepository.getMerchant(local1)!!.merchant.bookingWindowRules.single().cutoffMinuteOfDay)
            .isEqualTo(10 * 60 + 15)
        assertThat(container.merchantRepository.getMerchant(local2)).isNotNull()
        assertThat(container.watchSourceRepository.listForMerchant(local2).map { it.id }).contains(source.id)
        val names = container.merchantRepository.observeMerchantNameIndex().first()
        assertThat(names.values).doesNotContain("新店")
        val imports = container.database.catalogImportDao().forWork(work8.id)
        assertThat(imports.map { it.entryId }).containsExactly("e1", "e2")
        }
    }

    @org.junit.After
    fun tearDown() {
        scope.cancel()
    }
}