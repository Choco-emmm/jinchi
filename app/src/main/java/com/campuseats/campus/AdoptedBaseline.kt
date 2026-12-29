package com.campuseats.campus

internal fun adoptedBaseline(
    previous: CatalogDelivery,
    latest: CatalogDelivery,
    added: Set<String>,
    removed: Set<String>,
    applied: Map<String, Set<ShareableField>>,
): CatalogDelivery {
    val previousIds = previous.entryIds.toSet()
    val latestIds = latest.entryIds.toSet()
    val previousMerchants = previous.entryIds.zip(previous.content.merchants).toMap()
    val latestMerchants = latest.entryIds.zip(latest.content.merchants).toMap()

    val entryIds = latest.entryIds.filter { it in previousIds || it in added } +
        previous.entryIds.filter { it !in latestIds && it !in removed }

    val merchants = entryIds.map { id ->
        val oldMerchant = previousMerchants[id]
        val newMerchant = latestMerchants[id]
        when {
            oldMerchant != null && newMerchant != null -> {
                val fields = applied[id].orEmpty()
                if (fields.isEmpty()) {
                    oldMerchant
                } else {
                    ShareableMerchantSnapshot.fromWorkMerchant(newMerchant).applyFields(oldMerchant, fields)
                }
            }
            newMerchant != null -> newMerchant
            else -> checkNotNull(oldMerchant) { "Missing previous merchant for $id" }
        }
    }

    val contactStates = entryIds.mapNotNull { id ->
        val fields = applied[id].orEmpty()
        val useLatest = id !in previousIds || ShareableField.CONTACTS in fields
        val source = if (useLatest) latest.contactStates else previous.contactStates
        if (source.containsKey(id)) id to source.getValue(id) else null
    }.toMap()

    return latest.copy(
        entryIds = entryIds,
        content = latest.content.copy(merchants = merchants),
        contactStates = contactStates,
        confirmToken = "",
    )
}

internal fun FollowedList.hasUpdate(version: Int): Boolean =
    followsUpdates && !isSkipped(version) && (version > adoptedVersion || version == adoptedVersion && pendingChanges)

internal fun FollowedList.scoped(delivery: CatalogDelivery): CatalogDelivery {
    if (scope.kind == FollowScopeKind.WHOLE_WORK) return delivery
    val ids = scope.coveredEntryIds()
    return delivery.copy(
        entryIds = delivery.entryIds.filter { it in ids },
        content = delivery.content.copy(merchants = delivery.content.merchants.filterIndexed { index, _ ->
            delivery.entryIds[index] in ids
        }),
        contactStates = delivery.contactStates.filterKeys { it in ids },
        confirmToken = "",
    )
}
