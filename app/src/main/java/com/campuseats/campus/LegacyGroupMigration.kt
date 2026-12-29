package com.campuseats.campus

import androidx.room.withTransaction
import com.campuseats.recommend.RecommendationFilters
import com.campuseats.storage.MerchantFilter
import com.campuseats.storage.MerchantProfile
import com.campuseats.storage.UserPreferencesRepository
import com.campuseats.storage.backup.CampusListDraft
import com.campuseats.storage.backup.CampusListDraftStore
import com.campuseats.storage.backup.RulePackMerchant
import com.campuseats.storage.backup.backupJson
import com.campuseats.storage.db.CampusEatsDatabase
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString

// 纯筛选路径可从 Room 分组重建同一个 UUID，无需在每个候选上读取文件。
internal fun privateListId(legacyId: String): String =
    UUID.nameUUIDFromBytes("jinchi:legacy-group:$legacyId".toByteArray()).toString()

internal fun String.matchesGroup(selected: String): Boolean =
    this == selected || privateListId(this) == selected

// 日常候选只来自本机商家关系，独立推荐、同名商家均不能新增归属。
internal fun MerchantProfile.matchesGroup(selected: String?): Boolean =
    selected == null || groups.any { it.id.matchesGroup(selected) }

@Serializable
internal data class GroupMigrationState(
    val mapping: Map<String, String>,
    val complete: Boolean,
)

class LegacyGroupMigrationStore(private val markerDir: File) {
    private val marker = File(markerDir, "legacy-group-migration.json")

    internal fun read(): GroupMigrationState? {
        if (Files.notExists(marker.toPath())) return null
        return backupJson.decodeFromString<GroupMigrationState>(marker.readText()).also { state ->
            check(state.mapping.all { (id, target) -> privateListId(id) == target })
        }
    }

    internal fun write(state: GroupMigrationState) {
        markerDir.mkdirs()
        val temp = File.createTempFile("legacy-group", ".tmp", markerDir)
        try {
            temp.writeText(backupJson.encodeToString(state))
            Files.move(temp.toPath(), marker.toPath(),
                StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally {
            temp.delete()
        }
    }

    suspend fun mapping(): Map<String, String> = withContext(Dispatchers.IO) {
        read()?.takeIf { it.complete }?.mapping.orEmpty()
    }

    private suspend fun resolve(id: String?): String? =
        id?.let { mapping()[it] ?: it }

    suspend fun remap(filter: MerchantFilter): MerchantFilter =
        filter.copy(groupId = resolve(filter.groupId))

    suspend fun remap(filters: RecommendationFilters): RecommendationFilters =
        filters.copy(groupId = resolve(filters.groupId))
}

class LegacyGroupMigrator(
    private val database: CampusEatsDatabase,
    private val draftStore: CampusListDraftStore,
    // 当前两个筛选仅在界面状态中保存，UserPreferencesRepository 没有分组键。
    @Suppress("UNUSED_PARAMETER") preferencesRepository: UserPreferencesRepository,
    markerDir: File,
) {
    private val store = LegacyGroupMigrationStore(markerDir)

    suspend fun migrate(): Map<String, String> = withContext(Dispatchers.IO) {
        lock.withLock {
            val previous = store.read()
            if (previous?.complete == true) return@withLock previous.mapping

            val drafts = database.withTransaction {
                val dao = database.merchantDao()
                val merchants = dao.getAllMerchants().associateBy { it.id }
                val refs = dao.getAllCrossRefs().groupBy { it.groupId }
                database.customGroupDao().getAllGroups().sortedBy { it.sortOrder }.associate { group ->
                    val members = refs[group.id].orEmpty().associate { link ->
                        val merchant = merchants.getValue(link.merchantId)
                        merchant.id to RulePackMerchant(
                            name = merchant.name, supplyMode = merchant.supplyMode.code,
                            venueKind = merchant.venueKind.code, aliases = merchant.aliases,
                            canteen = merchant.canteen, floor = merchant.floor, stall = merchant.stall,
                        )
                    }
                    group.id to CampusListDraft(
                        id = privateListId(group.id), name = group.name, author = "", note = "",
                        merchants = members, sortOrder = group.sortOrder,
                        createdAtEpochMillis = group.createdAtEpochMillis, titleCustomized = true,
                    )
                }
            }
            val mapping = drafts.mapValues { it.value.id }
            check(mapping.values.toSet().size == mapping.size && mapping.values.none { it in mapping })
            val existing = draftStore.list().associateBy { it.id }
            for ((legacyId, draft) in drafts) {
                val saved = existing[draft.id] ?: continue
                check(previous?.mapping?.get(legacyId) == draft.id && saved.isPrivateList) {
                    "迁移目标食单 ID 已被占用"
                }
            }
            // 先预留 ID。中断后只补缺失文件，保留已经写入的食单及其后续编辑。
            store.write(GroupMigrationState(mapping, complete = false))
            for (draft in drafts.values) {
                if (draft.id !in existing) draftStore.insertMigrationDraft(draft)
            }
            database.withTransaction {
                val plans = database.priceCheckPlanDao()
                for (plan in plans.getAllPlans()) {
                    val target = mapping[plan.groupId ?: continue] ?: continue
                    plans.upsert(plan.copy(groupId = target))
                }
            }
            store.write(GroupMigrationState(mapping, complete = true))
            mapping
        }
    }

    private companion object {
        val lock = Mutex()
    }
}
