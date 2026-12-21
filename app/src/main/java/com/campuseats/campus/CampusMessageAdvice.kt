package com.campuseats.campus

import com.campuseats.storage.backup.MessageAccessAdvice
import com.campuseats.storage.backup.RulePackMerchant
import com.campuseats.storage.db.CatalogImport
import kotlinx.serialization.json.Json

/** 从已导入清单快照得到的作者建议，仅用于商家详情参考展示。 */
data class MerchantMessageAdviceSource(
    val workId: String,
    val workName: String,
    val author: String,
    val advice: MessageAccessAdvice,
)

private val adviceJson = Json { ignoreUnknownKeys = true }

fun CatalogImport.messageAdviceSource(): MerchantMessageAdviceSource? {
    val advice = runCatching {
        adviceJson.decodeFromString<RulePackMerchant>(snapshot).messageAccess?.normalized()
    }.getOrNull()?.takeIf { it.isPresent } ?: return null
    return MerchantMessageAdviceSource(workId, name, author, advice)
}

fun List<CatalogImport>.messageAdviceSources(): List<MerchantMessageAdviceSource> =
    mapNotNull { it.messageAdviceSource() }
        .distinctBy { Triple(it.workId, it.author, it.advice) }