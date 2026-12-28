package com.campuseats.campus

import com.campuseats.storage.backup.CampusListDraft
import com.campuseats.storage.backup.normalizeListRecommendations
import java.util.UUID

/**
 * Copies a published public list into an independent local draft without following or importing it.
 * Public delivery contains no contacts; provenance is kept in the draft and explicitly submitted.
 */
fun buildCopiedDraft(delivery: CatalogDelivery): CampusListDraft {
    require(delivery.entryIds.size == delivery.content.merchants.size)
    val keys = delivery.entryIds.map { "source:$it" }
    require(keys.distinct().size == keys.size)
    val merchants = delivery.entryIds.zip(delivery.content.merchants).associate { (entryId, merchant) ->
        "source:$entryId" to merchant.copy(
            section = null, contacts = emptyList(), channels = emptyList(), messageAccess = merchant.messageAccess?.normalized(),
        )
    }
    return CampusListDraft(
        id = UUID.randomUUID().toString(),
        name = delivery.content.name,
        author = "",
        note = delivery.content.note,
        merchants = merchants,
        school = delivery.content.school,
        campus = delivery.content.campus,
        sourceWorkId = delivery.id,
        sourceAuthor = delivery.content.author,
        sourceName = delivery.content.name,
        sourceVersion = delivery.contentVersion,
        sourceEntryIds = delivery.entryIds.associate { "source:$it" to it },
        sourceBaseline = delivery,
        themes = delivery.content.themes,
        cover = delivery.content.cover,
        recommendations = normalizeListRecommendations(delivery.content.recommendations).map { it.copy(section = null) },
    ).withOrganization(delivery.content, keys)
}