package com.campuseats.storage.backup

import com.campuseats.campus.CatalogDelivery
import com.campuseats.campus.SavedEntryFavoriteStore
import com.campuseats.campus.SavedEntryState
import com.campuseats.campus.SavedPublicWork
import com.campuseats.campus.WorkFavoriteStore
import java.util.UUID
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString

const val PERSONAL_FOOD_LIST_BACKUP = "PERSONAL_FOOD_LIST_BACKUP"
internal const val PERSONAL_LIST_ERROR = "这是个人食单备份，请从个人食单备份入口增量合并，不能作为公开食单分享"

@Serializable
data class PersonalFoodListBackup(
    val drafts: List<CampusListDraft>,
    val entries: List<SavedEntryState>,
    val works: List<SavedPublicWork>,
) {
    internal fun validate() {
        require(drafts.all { UUID.fromString(it.id).toString() == it.id } &&
            drafts.distinctBy { it.id }.size == drafts.size &&
            entries.distinctBy { it.key }.size == entries.size &&
            entries.all { it.favorite == null || it.favorite.key == it.key } &&
            works.all { it.workId.isNotBlank() } && works.distinctBy { it.workId }.size == works.size
        ) { "个人食单备份的标识或关联损坏" }
    }

    internal fun portable() = copy(drafts = drafts.map { draft ->
        draft.copy(
            cover = draft.cover?.portable(),
            merchants = draft.merchants.mapValues { it.value.portable() },
            sourceBaseline = draft.sourceBaseline?.portable(),
        )
    })
}

class PersonalFoodListStores(
    private val drafts: CampusListDraftStore,
    private val entries: SavedEntryFavoriteStore,
    private val works: WorkFavoriteStore,
) {
    internal suspend fun read() = PersonalFoodListBackup(drafts.backupDrafts(), entries.backupRows(), works.backupWorks())

    internal suspend fun write(data: PersonalFoodListBackup, replace: Boolean) {
        drafts.restore(data.drafts, replace)
        entries.restoreRows(data.entries, replace)
        works.restore(data.works, replace)
    }
}

// 同一公开条目在两台设备上可有不同本机商家 ID。只采用唯一的作品 + 条目匹配。
internal fun BackupFile.remapMerchants(localIds: Set<String>, sources: List<CatalogImportDto>): BackupFile {
    val local = sources.associate { (it.workId to it.entryId) to it.merchantId }
    val mapping = catalogImports.groupBy { it.merchantId }.mapNotNull { (id, rows) ->
        if (id in localIds) return@mapNotNull null
        val target = rows.mapNotNull { local[it.workId to it.entryId] }.distinct().singleOrNull()
        if (target != null && target in localIds) id to target else null
    }.toMap()
    if (mapping.isEmpty()) return this
    fun resolve(id: String) = mapping[id] ?: id
    fun <V> Map<String, V>.remap() = mapKeys { resolve(it.key) }.also {
        require(it.size == size) { "同一食单中存在冲突的来源关联" }
    }
    val data = requireNotNull(personalLists)
    return copy(
        merchants = merchants.map { it.copy(id = resolve(it.id)) },
        places = places.map { it.copy(merchantId = it.merchantId?.let(::resolve)) },
        menuItems = menuItems.map { it.copy(merchantId = resolve(it.merchantId)) },
        merchantContacts = merchantContacts.map { it.copy(merchantId = resolve(it.merchantId)) },
        catalogImports = catalogImports.map { it.copy(merchantId = resolve(it.merchantId)) },
        priceCheckPlans = priceCheckPlans.map { it.copy(merchantIds = it.merchantIds.map(::resolve).distinct()) },
        personalLists = data.copy(drafts = data.drafts.map { draft ->
            draft.copy(
                merchants = draft.merchants.remap(),
                entryIds = draft.entryIds.remap(),
                sourceEntryIds = draft.sourceEntryIds.remap(),
                merchantSections = draft.merchantSections.remap(),
                entryOrder = draft.entryOrder.map { if (it.startsWith("m:")) "m:" + resolve(it.drop(2)) else it },
            )
        }),
    )
}

private fun ListCover.portable() = copy(
    kind = if (kind == ListCover.KIND_PHOTO) ListCover.KIND_COLLAGE else kind,
    image = null,
)

private fun RulePackMerchant.portable() = copy(
    channels = emptyList(),
    groupTemplates = emptyList(),
    messageAccess = null,
    contacts = contacts.map { it.copy(qrBase64 = "") },
    recommendedDish = recommendedDish?.copy(image = null),
)

private fun CatalogDelivery.portable() = copy(
    confirmToken = "",
    importReceipt = "",
    shareCode = null,
    contactStates = emptyMap(),
    content = content.copy(
        cover = content.cover?.portable(),
        merchants = content.merchants.map { it.portable() },
    ),
)

// 导入也走白名单，避免伪造模式夹带 FULL 字段。出处快照是旧版嵌套 JSON，不能直接透传。
internal fun BackupFile.portableLists() = BackupFile(
    schemaVersion = schemaVersion,
    mode = BackupMode.PERSONAL_FOOD_LIST_BACKUP,
    exportedAtEpochMillis = exportedAtEpochMillis,
    personalLists = requireNotNull(personalLists).portable(),
    localProfile = localProfile,
    merchants = merchants,
    places = places,
    menuItems = menuItems,
    groups = groups,
    pickupPoints = pickupPoints,
    priceCheckPlans = priceCheckPlans,
    merchantContacts = merchantContacts.map { it.copy(qrBase64 = "") },
    catalogImports = catalogImports.map { row ->
        val merchant = runCatching { backupJson.decodeFromString<RulePackMerchant>(row.snapshot) }.getOrNull()
        row.copy(snapshot = merchant?.let { backupJson.encodeToString(it.portable()) }.orEmpty())
    },
    followedLists = followedLists.map { follow ->
        follow.copy(
            baseline = follow.baseline.portable(),
            scope = follow.scope.copy(
                dishBaselines = follow.scope.dishBaselines.mapValues { it.value.copy(image = null) },
            ),
        )
    },
)

