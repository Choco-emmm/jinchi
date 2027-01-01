package com.campuseats.campus

import com.campuseats.storage.backup.CampusListDraftStore
import com.campuseats.storage.backup.RulePackCatalog
import com.campuseats.storage.backup.RulePackMerchant
import com.campuseats.storage.backup.CampusListDraft
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import com.campuseats.storage.backup.BackupService

/** 商家保存和重新进入我的食单共用一个同步队列。每次都读取最新值，不重放旧快照。 */
class LinkedListSync(
    private val backup: BackupService,
    private val store: CampusListDraftStore,
    private val account: AuthorAccount,
    private val published: CampusRuleSyncService,
) {
    private val lock = Mutex()

    suspend fun syncLocal(): Int = lock.withLock {
        val owner = account.author.value?.id
        fun eligible(list: CampusListDraft) = list.workId == null &&
            (list.owner == null || list.owner == owner && owner == account.author.value?.id)
        val lists = store.list().filter { eligible(it) && it.merchants.isNotEmpty() }
        if (lists.isEmpty()) return@withLock 0
        val local = backup.rulePackCatalog().choices.filterNot { it.isArchived }.associateBy { it.id }
        lists.count { list ->
            store.updateIfPresent(list.id) { latest ->
                if (!eligible(latest)) return@updateIfPresent null
                val next = latest.merchants.mapValues { (id, saved) ->
                    val choice = local[id] ?: return@mapValues saved
                    val current = ShareableMerchantSnapshot.fromLocal(choice)
                    val old = ShareableMerchantSnapshot.fromWorkMerchant(saved)
                    val overrides = latest.localOverrides[id].orEmpty()
                    val changed = automaticFields.filterTo(mutableSetOf()) {
                        it.name !in overrides && current.canonicalFieldValue(it) != old.canonicalFieldValue(it)
                    }
                    if (changed.isEmpty()) return@mapValues saved
                    current.applyFields(saved, changed).copy(channels = saved.channels)
                }
                if (next == latest.merchants) null else latest.copy(merchants = next)
            } != null
        }
    }

    suspend fun onMerchantSaved() {
        syncLocal()
        if (account.author.value == null) {
            account.restoreIfNeeded()
            if (account.author.value != null) syncLocal()
        }
        val owner = account.author.value?.id ?: return
        syncPublished(owner)
    }

    suspend fun syncPublished(owner: String): Int = lock.withLock {
        if (account.author.value?.id != owner) 0 else published.syncPublished(owner)
    }
}

/** 规则包编辑器里的差异只属于这份食单。改回商家库值后重新跟随商家。 */
internal fun localOverrides(
    catalog: RulePackCatalog,
    entries: Map<String, RulePackMerchant>,
): Map<String, Set<String>> = buildMap {
    for (choice in catalog.choices) {
        val entry = entries[choice.id] ?: continue
        val local = ShareableMerchantSnapshot.fromLocal(choice)
        val edited = ShareableMerchantSnapshot.fromWorkMerchant(entry)
        val overrides = automaticFields.filter {
            local.canonicalFieldValue(it) != edited.canonicalFieldValue(it)
        }.mapTo(mutableSetOf()) { it.name }
        if (overrides.isNotEmpty()) put(choice.id, overrides)
    }
}
