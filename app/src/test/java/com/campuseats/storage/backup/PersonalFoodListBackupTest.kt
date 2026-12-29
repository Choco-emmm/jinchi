package com.campuseats.storage.backup

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.campuseats.campus.CampusFollowStore
import com.campuseats.campus.CatalogDelivery
import com.campuseats.campus.FollowMode
import com.campuseats.campus.FollowedList
import com.campuseats.campus.SavedEntryFavorite
import com.campuseats.campus.SavedEntryFavoriteStore
import com.campuseats.campus.SavedEntryKey
import com.campuseats.campus.SavedEntryKind
import com.campuseats.campus.SavedEntryState
import com.campuseats.campus.SavedEntryTaste
import com.campuseats.campus.SavedPublicWork
import com.campuseats.campus.Submission
import com.campuseats.campus.WorkFavoriteStore
import com.campuseats.campus.shareCodes
import com.campuseats.storage.MerchantRepository
import com.campuseats.storage.db.CampusEatsDatabase
import com.campuseats.testutil.FakeClock
import com.campuseats.testutil.TestFixtures
import com.campuseats.update.AppVersion
import com.google.common.truth.Truth.assertThat
import java.io.File
import java.util.UUID
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

abstract class PersonalBackupFixture {
    @get:Rule val folder = TemporaryFolder()
    protected lateinit var db: CampusEatsDatabase
    protected lateinit var service: BackupService
    protected lateinit var drafts: CampusListDraftStore
    protected lateinit var entries: SavedEntryFavoriteStore
    protected lateinit var works: WorkFavoriteStore
    protected lateinit var follows: CampusFollowStore
    protected val preferences = InMemoryPersonalPreferencesBackupStore()
    protected val snapshots by lazy { DirectoryBackupFileStore(File(folder.root, "snapshots")) }
    protected val key = SavedEntryKey(SavedEntryKind.MERCHANT, "w", "e")
    private val clock = FakeClock(TestFixtures.DEFAULT_NOW_EPOCH_MILLIS)

    @Before
    fun open() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.databaseBuilder(context, CampusEatsDatabase::class.java, File(folder.root, "test.db").absolutePath)
            .allowMainThreadQueries().build()
        drafts = CampusListDraftStore(File(folder.root, "drafts"))
        entries = SavedEntryFavoriteStore(File(folder.root, "entries"))
        works = WorkFavoriteStore(File(folder.root, "works"))
        follows = CampusFollowStore(File(folder.root, "follows"))
        service = BackupService(
            db, clock, MerchantRepository(db, clock), preferences = preferences, followStore = follows,
            listStores = PersonalFoodListStores(drafts, entries, works),
        )
    }

    @After
    fun close() = db.close()

    protected fun fixture(): BackupFile {
        val row = RulePackMerchant("同名店", "CAMPUS_GROUP_MEAL")
        val draft = CampusListDraft(
            UUID.randomUUID().toString(), "午餐", "作者", "", mapOf("m" to row),
            entryOrder = listOf("m:m"), entryIds = mapOf("m" to "e"),
        )
        val baseline = CatalogDelivery(
            id = "w", contentVersion = 1, updated = 10L, entryIds = listOf("e"),
            content = Submission(
                school = "大学", campus = "校区", name = "午餐", author = "作者", note = "",
                merchants = listOf(row), schemaVersion = RULE_PACK_VERSION, senderAppVersion = AppVersion.current,
            ),
        )
        val favorite = SavedEntryFavorite(key, "同名店", "午餐")
        val merchant = MerchantDto("m", "同名店", emptyList(), row.supplyMode, groupIds = listOf("g"))
        return BackupFile(
            BACKUP_SCHEMA_VERSION, BackupMode.FULL, 10L,
            merchants = listOf(merchant, merchant.copy(id = "other")),
            groups = listOf(GroupDto("g", "午餐", 0)),
            priceCheckPlans = listOf(
                PriceCheckPlanDto("p", "查价", 600, listOf("MONDAY"), "g", listOf("m", "other"), true, true),
            ),
            catalogImports = listOf(CatalogImportDto("w", "e", "m", 1), CatalogImportDto("w2", "e", "m", 1)),
            followedLists = listOf(FollowedList("w", "午餐", "大学", "校区", "作者", 1, 10L, baseline)),
            personalLists = PersonalFoodListBackup(
                listOf(draft, draft.copy(id = UUID.randomUUID().toString()),
                    draft.copy(id = UUID.randomUUID().toString(), workId = "w", baseVersion = 1)),
                listOf(SavedEntryState(key, favorite, SavedEntryTaste.LIKE)),
                listOf(SavedPublicWork("w", "午餐", "作者", SavedPublicWork.ACTIVE, contentVersion = 1)),
            ),
            hideAmounts = true,
        )
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PersonalFoodListBackupTest : PersonalBackupFixture() {
    @Test
    fun exportStripsBindingsImagesAndNestedQrButKeepsTextAndTasteOnlyRows() = runTest {
        val draft = fixture().personalLists!!.drafts.first()
        val row = draft.merchants.getValue("m").copy(
            contacts = listOf(RulePackContact(phone = "文字电话", qrBase64 = "PRIVATE_QR")),
            recommendedDish = RecommendedDish("面", image = "PRIVATE_IMAGE"),
        )
        drafts.save(draft.copy(merchants = mapOf("m" to row), cover = ListCover(ListCover.KIND_PHOTO, image = "PRIVATE_COVER")))
        entries.setTaste(key, SavedEntryTaste.AVOID)
        val file = service.exportPersonalBackup()
        val injected = file.copy(
            channels = listOf(ChannelDto("c", "m", "WECHAT", "PRIVATE_CHANNEL", "PRIVATE_TARGET", false)),
            watchSources = listOf(WatchSourceDto("s", "m", "PRIVATE_GROUP", "GROUP_CHAT", true, createdAtEpochMillis = 1L)),
            merchantContacts = listOf(MerchantContactDto("c", "m", qrBase64 = "PRIVATE_CONTACT")),
            catalogImports = listOf(CatalogImportDto("w", "e", "m", 1,
                snapshot = backupJson.encodeToString(RulePackMerchant.serializer(), row))),
        )
        val text = service.encode(injected.portableLists())
        assertThat(text).contains(PERSONAL_FOOD_LIST_BACKUP)
        assertThat(text).contains("文字电话")
        listOf("PRIVATE_", "qrBase64", "watchSources", "channels", "apiKey", "permissions", "photoEntries")
            .forEach { assertThat(text).doesNotContain(it) }
        assertThat(service.decode(text).personalLists!!.entries.single().taste).isEqualTo(SavedEntryTaste.AVOID)
    }

    @Test
    fun publicEntrypointsRejectPersonalFilesEvenWithEmbeddedCode() = runTest {
        val file = fixture().portableLists()
        val bytes = service.encode(file).encodeToByteArray()
        assertThat(runCatching { service.previewTemplate(bytes) }.exceptionOrNull()?.message).isEqualTo(PERSONAL_LIST_ERROR)
        assertThat(runCatching { service.importTemplate(file) }.exceptionOrNull()?.message).isEqualTo(PERSONAL_LIST_ERROR)
        assertThat(classifyReceivedShare(bytes)).isEqualTo(ReceivedShare.Invalid(PERSONAL_LIST_ERROR))
        assertThat(shareCodes(service.encode(file) + "今吃食单【AAAAAAAAAAAAAAAAAAAAAAA】")).isEmpty()
    }

    @Test
    fun stableIdsKeepSameNamesMultipleMembershipsAndLocalEditsOnRepeat() = runTest {
        val file = fixture().portableLists()
        val local = file.personalLists!!.drafts.first().copy(name = "本机修改")
        drafts.save(local)
        entries.setTaste(key, SavedEntryTaste.AVOID)
        follows.save(file.followedLists.single().copy(mode = FollowMode.IMPORT_ONLY, endedEntries = listOf("e")))
        works.restore(listOf(requireNotNull(file.personalLists).works.single().copy(statusCode = SavedPublicWork.TAKEN_DOWN)), true)
        repeat(2) { service.importPersonalBackupIncremental(service.decode(service.encode(file))) }
        val result = service.exportPersonalBackup()
        assertThat(result.merchants.map { it.id }).containsExactly("m", "other")
        assertThat(result.catalogImports.map { it.workId }).containsExactly("w", "w2")
        assertThat(drafts.list()).hasSize(3)
        assertThat(drafts.list().first()).isEqualTo(local)
        assertThat(drafts.list().all { "m" in it.merchants }).isTrue()
        assertThat(entries.taste(key)).isEqualTo(SavedEntryTaste.AVOID)
        assertThat(entries.isFavorite(key)).isTrue()
        assertThat(works.get("w")?.statusCode).isEqualTo(SavedPublicWork.TAKEN_DOWN)
        assertThat(follows.get("w")?.followsUpdates).isFalse()
        assertThat(result.priceCheckPlans).isEqualTo(file.priceCheckPlans)
    }

    @Test
    fun stableSourceRemapsDraftOrderAndPlanWithoutCollapsingSameNameGroups() = runTest {
        val file = fixture().portableLists()
        val initial = file.copy(
            merchants = listOf(file.merchants.first().copy(id = "local", name = "本机店名", groupIds = listOf("local-g"))),
            groups = listOf(GroupDto("local-g", "午餐", 0)),
            catalogImports = listOf(file.catalogImports.first().copy(merchantId = "local")),
            priceCheckPlans = emptyList(),
            personalLists = PersonalFoodListBackup(emptyList(), emptyList(), emptyList()),
        )
        service.importPersonalBackupIncremental(initial)
        repeat(2) { service.importPersonalBackupIncremental(file) }
        val result = service.exportPersonalBackup()
        assertThat(result.groups.map { it.id }).containsExactly("g", "local-g")
        assertThat(result.merchants.single { it.id == "local" }.name).isEqualTo("本机店名")
        assertThat(result.catalogImports.map { it.merchantId }).containsExactly("local", "local")
        assertThat(result.priceCheckPlans.single().groupId).isEqualTo("g")
        assertThat(result.priceCheckPlans.single().merchantIds).containsExactly("local", "other")
        assertThat(drafts.list().all { it.entryOrder == listOf("m:local") && it.entryIds["local"] == "e" }).isTrue()
    }

    @Test
    fun legacyFullWithoutListFieldsStillDecodesAndPreservesDrafts() = runTest {
        val draft = fixture().personalLists!!.drafts.first()
        drafts.save(draft)
        val legacy = service.decode("""{"schemaVersion":1,"mode":"FULL","exportedAtEpochMillis":1}""")
        service.importFull(legacy, FullImportMode.RESTORE, snapshots)
        assertThat(drafts.list()).containsExactly(draft)
    }
}

