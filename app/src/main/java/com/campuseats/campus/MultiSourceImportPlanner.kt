package com.campuseats.campus

import com.campuseats.core.AppContainer
import com.campuseats.storage.backup.MatchDecision
import com.campuseats.storage.backup.TemplateImportPreview

/** 一份来源在多来源导入中的选定范围：作品 + 其选定条目 ID（精确范围）。 */
data class MultiSourcePick(val work: CatalogWork, val entryIds: List<String>)

/** 预览阶段的一份已核对交付：来源作品、服务端交付包与本机比对后的预览结果。 */
internal data class MultiSourceDelivery(
    val work: CatalogWork,
    val delivery: CatalogDelivery,
    val preview: TemplateImportPreview,
)

/**
 * B12 多来源增量导入编排（spec 90、96–100、139–142，ADR-0024）。
 *
 * 把若干公开清单的选定条目汇聚到同一预览：逐来源按当前版次与精确范围换取交付包，
 * 与本机商家库比对并标注来源、差异与是否已导入；确认后再逐来源换取获准联系方式、
 * 本机再次查重并在事务内落库。个人备注、评价、本机价格、群绑定与授权不被来源覆盖。
 *
 * 落库仍复用既有单来源事务路径（[AppContainer.commitCatalog]），本编排只负责跨来源
 * 汇聚、选择范围映射、歧义决策转发与逐来源调度，不引入第二套写入逻辑。既有复查要求
 * 预览覆盖该交付包全部条目，因此进入提交范围的来源按其交付包整体落库，不拆分单条。
 */
internal class MultiSourceImportPlanner(private val container: AppContainer) {

    /** 逐来源向服务端请求当前版次、精确范围的交付包，并与本机库比对。 */
    suspend fun prepare(picks: List<MultiSourcePick>): List<MultiSourceDelivery> =
        picks.filter { it.entryIds.isNotEmpty() }.map { pick ->
            val delivery = container.campusListService.select(pick.work, pick.entryIds)
            val preview = container.previewCatalog(delivery)
            MultiSourceDelivery(pick.work, delivery, preview)
        }

    /** 汇总多份交付为本机商家库比对后的统一多来源预览。 */
    suspend fun aggregate(deliveries: List<MultiSourceDelivery>): MultiSourceImportPreview {
        val imports = container.database.catalogImportDao().all()
        val importedMerchantIds = imports.mapNotNull { it.merchantId }.toSet()
        val importedKeys = imports.map { it.workId to it.entryId }.toSet()
        val watchSources = container.database.watchSourceDao().getAll()
        val authorizedMerchantIds = watchSources.filter { it.enabled }.mapNotNull { it.merchantId }.toSet()

        val localMatch = LinkedHashMap<String, LocalImportMatch>()
        for (delivery in deliveries) {
            val entriesById = delivery.work.items.associateBy { it.id }
            delivery.preview.merchants.forEachIndexed { index, diff ->
                val entryId = delivery.delivery.entryIds.getOrNull(index) ?: return@forEachIndexed
                val entry = entriesById[entryId] ?: return@forEachIndexed
                val key = multiSourceObjectKey(delivery.work, entry)
                val target = diff.target
                val merchant = target?.merchant
                val protectedFields = protectedFieldsOf(
                    hasNotes = !merchant?.notes.isNullOrBlank(),
                    hasReview = !merchant?.personalReview.isNullOrBlank(),
                    hasPrice = !merchant?.menuText.isNullOrBlank(),
                    hasGroupBinding = !target?.groups.isNullOrEmpty() || !target?.channels.isNullOrEmpty(),
                    hasAuthorization = merchant != null && merchant.id in authorizedMerchantIds,
                )
                localMatch[key] = LocalImportMatch(
                    localMerchantId = merchant?.id,
                    importedBefore = merchant?.id in importedMerchantIds ||
                        (delivery.work.id to entryId) in importedKeys,
                    protectedFields = protectedFields,
                    candidateCount = diff.candidates.size.coerceAtLeast(if (merchant != null) 1 else 0),
                )
            }
        }
        return buildMultiSourcePreview(deliveries.map { it.work }, localMatch)
    }

    /**
     * 确认导入：按勾选的来源出处逐来源换取获准联系方式、本机复查后事务落库。
     *
     * @param deliveries [prepare] 返回的逐来源交付。
     * @param preview 统一预览，用于把行勾选与歧义决策映射回各来源条目。
     * @param selected 勾选的统一预览行 key 集合。
     * @param decisions 行 key 到歧义决策（合并 / 独立 / 跳过）的映射；未决歧义不参与提交。
     *
     * 取消（不调用本方法）不会写入任何本机数据。
     */
    suspend fun commit(
        deliveries: List<MultiSourceDelivery>,
        preview: MultiSourceImportPreview,
        selected: Set<String>,
        decisions: Map<String, MatchDecision> = emptyMap(),
    ): List<CatalogCommitResult> {
        // 勾选行 → 各来源条目（作品 + 条目 ID），供决策映射回底层交付包。
        val refsByWork = preview.rows
            .filter { it.key in selected }
            .flatMap { row -> row.sources.map { row.key to it } }
            .groupBy { (_, ref) -> ref.workId }

        return deliveries.mapNotNull { delivery ->
            val chosen = refsByWork[delivery.work.id].orEmpty()
            if (chosen.isEmpty()) return@mapNotNull null

            val decisionsBySourceId = LinkedHashMap<String, MatchDecision>()
            chosen.forEach { (rowKey, ref) ->
                val index = delivery.delivery.entryIds.indexOf(ref.entryId)
                if (index < 0) return@forEach
                val row = preview.rows.firstOrNull { it.key == rowKey }
                val decision = decisions[rowKey] ?: return@forEach
                val localId = row?.match?.localMerchantId
                decisionsBySourceId[index.toString()] = when (decision) {
                    is MatchDecision.Merge -> if (localId != null) MatchDecision.Merge(localId) else MatchDecision.Separate
                    MatchDecision.Separate -> MatchDecision.Separate
                    MatchDecision.Skip -> MatchDecision.Skip
                }
            }

            val reviewedIds = delivery.delivery.entryIds.indices.map { it.toString() }.toSet()
            val reviewed = container.backupService.reviewTemplate(
                delivery.preview, reviewedIds, decisionsBySourceId,
            )
            val delivered = container.campusListService.deliverContacts(delivery.delivery)
            val checked = container.recheckCatalogDelivery(reviewed, delivered)
            container.commitCatalog(delivered, checked)
        }
    }
}
