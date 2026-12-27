package com.campuseats.ui.lists

import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.runtime.key
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import com.campuseats.storage.backup.CampusListDraft
import com.campuseats.storage.backup.ListRecommendation
import com.campuseats.storage.backup.RulePackMerchant

/** 食单中的统一条目视图（商家条目或独立单品/场所推荐），与供给形态（SupplyMode）完全正交。 */
sealed interface FoodListEntry {
    val entryKey: String
    val displayName: String

    data class MerchantEntry(
        val localId: String,
        val merchant: RulePackMerchant,
    ) : FoodListEntry {
        override val entryKey: String get() = FoodListSections.merchantEntryKey(localId)
        override val displayName: String get() = merchant.name.ifBlank { "未命名商家" }
    }

    data class RecommendationEntry(
        val recommendation: ListRecommendation,
    ) : FoodListEntry {
        override val entryKey: String get() = FoodListSections.recEntryKey(recommendation.id)
        override val displayName: String get() = recommendation.name.ifBlank { "未命名推荐" }
    }
}

/** 按章节聚合后的条目分组；[sectionName] 为 null 表示未分组。 */
data class SectionGroup(
    val sectionName: String?,
    val entries: List<FoodListEntry>,
)

/** 删除章节时，原章节内条目的显式去向。 */
sealed interface RemoveSectionDestination {
    /** 移回未分组（保留全部条目）。 */
    data object Unsectioned : RemoveSectionDestination

    /** 移入另一个已存在的章节（保留全部条目）。 */
    data class ExistingSection(val sectionName: String) : RemoveSectionDestination
}

/**
 * 食单章节与推荐排序纯逻辑（C07 · #649）。
 *
 * - 短清单与历史未分章清单默认无章节，零额外操作；
 * - 章节仅用于组织食单内容，与商家 [com.campuseats.storage.SupplyMode] 完全独立，且不提供分章节分享入口；
 * - 删除章节必须由作者显式指定原条目的去向（未分组或其他已有章节），绝不删除真实商家、推荐、其他食单或收藏；
 * - 调整任一章节时，不改动其他章节或无关草稿字段。
 */
object FoodListSections {
    const val MERCHANT_KEY_PREFIX = "m:"
    const val REC_KEY_PREFIX = "r:"
    const val UNSECTIONED_LABEL = "未分组"

    fun merchantEntryKey(localId: String): String = "$MERCHANT_KEY_PREFIX$localId"

    fun recEntryKey(recId: String): String = "$REC_KEY_PREFIX$recId"

    fun normalizedSections(sections: List<String>): List<String> =
        sections.map { it.trim() }.filter { it.isNotEmpty() }.distinct()

    fun hasSections(draft: CampusListDraft): Boolean = normalizedSections(draft.sections).isNotEmpty()

    /** 返回按 [CampusListDraft.entryOrder] 排列的全部有效条目；未列入的条目保持原有相对顺序接在后面。 */
    fun orderedEntries(draft: CampusListDraft): List<FoodListEntry> {
        val entriesByKey = LinkedHashMap<String, FoodListEntry>()
        draft.merchants.forEach { (id, merchant) ->
            entriesByKey[merchantEntryKey(id)] = FoodListEntry.MerchantEntry(id, merchant)
        }
        draft.recommendations.forEach { rec ->
            entriesByKey[recEntryKey(rec.id)] = FoodListEntry.RecommendationEntry(rec)
        }
        if (draft.entryOrder.isEmpty()) return entriesByKey.values.toList()

        val result = ArrayList<FoodListEntry>(entriesByKey.size)
        val seen = HashSet<String>(entriesByKey.size)
        for (key in draft.entryOrder) {
            val entry = entriesByKey[key] ?: continue
            if (seen.add(key)) {
                result += entry
            }
        }
        for ((key, entry) in entriesByKey) {
            if (seen.add(key)) {
                result += entry
            }
        }
        return result
    }

    /** 查询指定条目的当前有效章节名；若未分组或所属章节已不存在则返回 null。 */
    fun sectionOf(draft: CampusListDraft, entryKey: String): String? {
        val valid = normalizedSections(draft.sections).toSet()
        if (valid.isEmpty()) return null
        val raw = when {
            entryKey.startsWith(MERCHANT_KEY_PREFIX) ->
                draft.merchantSections[entryKey.removePrefix(MERCHANT_KEY_PREFIX)]
            entryKey.startsWith(REC_KEY_PREFIX) ->
                draft.recommendationSections[entryKey.removePrefix(REC_KEY_PREFIX)]
            else -> null
        }?.trim()
        return raw?.takeIf { it in valid }
    }

    /**
     * 按章节分组条目：
     * - 未建章节时返回单组 `SectionGroup(null, orderedEntries)`；
     * - 已建章节时按 [CampusListDraft.sections] 顺序返回各章节，若有未分组条目则附在末尾。
     */
    fun groupedEntries(draft: CampusListDraft, includeEmptySections: Boolean = true): List<SectionGroup> {
        val ordered = orderedEntries(draft)
        val sections = normalizedSections(draft.sections)
        if (sections.isEmpty()) {
            return listOf(SectionGroup(sectionName = null, entries = ordered))
        }
        val buckets = LinkedHashMap<String, MutableList<FoodListEntry>>()
        sections.forEach { buckets[it] = mutableListOf() }
        val unsectioned = mutableListOf<FoodListEntry>()
        for (entry in ordered) {
            val sec = sectionOf(draft, entry.entryKey)
            if (sec != null && sec in buckets) {
                buckets.getValue(sec).add(entry)
            } else {
                unsectioned.add(entry)
            }
        }
        val groups = mutableListOf<SectionGroup>()
        for ((name, items) in buckets) {
            if (includeEmptySections || items.isNotEmpty()) {
                groups += SectionGroup(sectionName = name, entries = items)
            }
        }
        if (unsectioned.isNotEmpty()) {
            groups += SectionGroup(sectionName = null, entries = unsectioned)
        }
        return groups
    }

    fun countInSection(draft: CampusListDraft, sectionName: String?): Int =
        orderedEntries(draft).count { sectionOf(draft, it.entryKey) == sectionName }

    fun createSection(draft: CampusListDraft, rawName: String): CampusListDraft {
        val cleaned = rawName.trim()
        if (cleaned.isEmpty() || cleaned == UNSECTIONED_LABEL) return draft
        val current = normalizedSections(draft.sections)
        if (cleaned in current) return draft
        return draft.copy(sections = current + cleaned)
    }

    fun renameSection(draft: CampusListDraft, oldName: String, rawNewName: String): CampusListDraft {
        val newName = rawNewName.trim()
        val current = normalizedSections(draft.sections)
        if (newName.isEmpty() || newName == UNSECTIONED_LABEL || oldName == newName || oldName !in current || newName in current) {
            return draft
        }
        val nextSections = current.map { if (it == oldName) newName else it }
        val nextMerchantSections = draft.merchantSections.mapValues { (_, sec) ->
            if (sec == oldName) newName else sec
        }
        val nextRecSections = draft.recommendationSections.mapValues { (_, sec) ->
            if (sec == oldName) newName else sec
        }
        return draft.copy(
            sections = nextSections,
            merchantSections = nextMerchantSections,
            recommendationSections = nextRecSections,
        )
    }

    fun reorderSections(draft: CampusListDraft, orderedSectionNames: List<String>): CampusListDraft {
        val current = normalizedSections(draft.sections)
        if (current.size <= 1) return draft
        val head = orderedSectionNames.map { it.trim() }.filter { it in current }.distinct()
        val full = head + current.filterNot { it in head }
        if (full == current) return draft
        return draft.copy(sections = full)
    }

    fun moveSection(draft: CampusListDraft, sectionName: String, delta: Int): CampusListDraft {
        val current = normalizedSections(draft.sections).toMutableList()
        val idx = current.indexOf(sectionName)
        if (idx < 0) return draft
        val target = (idx + delta).coerceIn(0, current.lastIndex)
        if (target == idx) return draft
        val moved = current.removeAt(idx)
        current.add(target, moved)
        return draft.copy(sections = current)
    }

    /**
     * 删除章节并按作者显式选择的 [destination] 保留全部条目；绝不删除任何商家或推荐。
     */
    fun removeSection(
        draft: CampusListDraft,
        sectionName: String,
        destination: RemoveSectionDestination,
    ): CampusListDraft {
        val current = normalizedSections(draft.sections)
        if (sectionName !in current) return draft
        val targetSection: String? = when (destination) {
            RemoveSectionDestination.Unsectioned -> null
            is RemoveSectionDestination.ExistingSection -> {
                val dest = destination.sectionName.trim()
                require(dest != sectionName && dest in current) {
                    "目标章节必须为当前食单中除待删章节外的已有章节"
                }
                dest
            }
        }
        val nextSections = current.filterNot { it == sectionName }
        val nextMerchantSections = LinkedHashMap<String, String>()
        draft.merchantSections.forEach { (id, sec) ->
            when {
                sec != sectionName -> nextMerchantSections[id] = sec
                targetSection != null -> nextMerchantSections[id] = targetSection
            }
        }
        val nextRecSections = LinkedHashMap<String, String>()
        draft.recommendationSections.forEach { (id, sec) ->
            when {
                sec != sectionName -> nextRecSections[id] = sec
                targetSection != null -> nextRecSections[id] = targetSection
            }
        }
        return draft.copy(
            sections = nextSections,
            merchantSections = nextMerchantSections,
            recommendationSections = nextRecSections,
        )
    }

    fun assignSection(draft: CampusListDraft, entryKey: String, targetSection: String?): CampusListDraft =
        batchMoveToSection(draft, setOf(entryKey), targetSection)

    fun batchMoveToSection(
        draft: CampusListDraft,
        entryKeys: Set<String>,
        targetSection: String?,
    ): CampusListDraft {
        if (entryKeys.isEmpty()) return draft
        val validSections = normalizedSections(draft.sections)
        val cleanedTarget = targetSection?.trim()?.takeIf { it.isNotEmpty() }
        if (cleanedTarget != null) {
            require(cleanedTarget in validSections) { "目标章节不存在：$cleanedTarget" }
        }
        val nextMerchantSections = LinkedHashMap(draft.merchantSections)
        val nextRecSections = LinkedHashMap(draft.recommendationSections)
        for (key in entryKeys) {
            when {
                key.startsWith(MERCHANT_KEY_PREFIX) -> {
                    val id = key.removePrefix(MERCHANT_KEY_PREFIX)
                    if (id in draft.merchants) {
                        if (cleanedTarget == null) nextMerchantSections.remove(id)
                        else nextMerchantSections[id] = cleanedTarget
                    }
                }
                key.startsWith(REC_KEY_PREFIX) -> {
                    val id = key.removePrefix(REC_KEY_PREFIX)
                    if (draft.recommendations.any { it.id == id }) {
                        if (cleanedTarget == null) nextRecSections.remove(id)
                        else nextRecSections[id] = cleanedTarget
                    }
                }
            }
        }
        return draft.copy(
            merchantSections = nextMerchantSections,
            recommendationSections = nextRecSections,
        )
    }

    /**
     * 按给定的条目键顺序更新 [CampusListDraft.entryOrder]，同时同步 `merchants` 与 `recommendations` 顺序。
     */
    fun reorderEntries(draft: CampusListDraft, orderedKeys: List<String>): CampusListDraft {
        val currentOrdered = orderedEntries(draft)
        val validByKey = currentOrdered.associateBy { it.entryKey }
        val head = orderedKeys.filter { it in validByKey }.distinct()
        val fullKeys = head + currentOrdered.map { it.entryKey }.filterNot { it in head }

        val nextMerchants = LinkedHashMap<String, RulePackMerchant>()
        val nextRecs = ArrayList<ListRecommendation>()
        for (key in fullKeys) {
            when (val entry = validByKey[key]) {
                is FoodListEntry.MerchantEntry -> nextMerchants[entry.localId] = entry.merchant
                is FoodListEntry.RecommendationEntry -> nextRecs += entry.recommendation
                null -> Unit
            }
        }
        return draft.copy(
            merchants = nextMerchants,
            recommendations = nextRecs,
            entryOrder = fullKeys,
        )
    }

    /** 在条目所属分组（当前章节或未分组）内上移/下移一条推荐，不改动其他章节顺序。 */
    fun moveEntryWithinGroup(draft: CampusListDraft, entryKey: String, delta: Int): CampusListDraft {
        val allKeys = orderedEntries(draft).map { it.entryKey }.toMutableList()
        val groupSection = sectionOf(draft, entryKey)
        val groupIndices = allKeys.indices.filter { sectionOf(draft, allKeys[it]) == groupSection }
        val posInGroup = groupIndices.indexOfFirst { allKeys[it] == entryKey }
        if (posInGroup < 0) return draft
        val targetPosInGroup = (posInGroup + delta).coerceIn(0, groupIndices.lastIndex)
        if (targetPosInGroup == posInGroup) return draft

        val fromIdx = groupIndices[posInGroup]
        val toIdx = groupIndices[targetPosInGroup]
        val moved = allKeys.removeAt(fromIdx)
        allKeys.add(toIdx, moved)
        return reorderEntries(draft, allKeys)
    }

    /** 清理已删除条目的残留章节映射与排序键。 */
    fun cleanupEntryMetadata(draft: CampusListDraft): CampusListDraft {
        val validMerchantIds = draft.merchants.keys
        val validRecIds = draft.recommendations.mapTo(mutableSetOf()) { it.id }
        val validSections = normalizedSections(draft.sections).toSet()
        val cleanedMerchantSections = draft.merchantSections.filter { (id, sec) ->
            id in validMerchantIds && sec in validSections
        }
        val cleanedRecSections = draft.recommendationSections.filter { (id, sec) ->
            id in validRecIds && sec in validSections
        }
        val cleanedOrder = draft.entryOrder.filter { key ->
            when {
                key.startsWith(MERCHANT_KEY_PREFIX) -> key.removePrefix(MERCHANT_KEY_PREFIX) in validMerchantIds
                key.startsWith(REC_KEY_PREFIX) -> key.removePrefix(REC_KEY_PREFIX) in validRecIds
                else -> false
            }
        }.distinct()
        return draft.copy(
            sourceEntryIds = draft.sourceEntryIds.filterKeys { it in validMerchantIds },
            merchantSections = cleanedMerchantSections,
            recommendationSections = cleanedRecSections,
            entryOrder = cleanedOrder,
        )
    }
}

/** 章节标题行（编辑器与读者预览共用；不包含任何分章节分享入口）。 */
@Composable
fun FoodListSectionHeaderRow(
    sectionName: String?,
    itemCount: Int,
    testTag: String,
    modifier: Modifier = Modifier,
) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = modifier
            .fillMaxWidth()
            .testTag(testTag),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = sectionName ?: FoodListSections.UNSECTIONED_LABEL,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = "$itemCount 项",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** 单条编辑弹窗中的章节选择芯片行（仅在食单已建章节时展示）。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SectionPickerChipsRow(
    sections: List<String>,
    selectedSection: String?,
    onSelect: (String?) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (sections.isEmpty()) return
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            text = "所属章节",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            FilterChip(
                selected = selectedSection == null,
                onClick = { onSelect(null) },
                label = { Text(FoodListSections.UNSECTIONED_LABEL) },
                modifier = Modifier.testTag("food_list_item_section_unsectioned"),
            )
            sections.forEach { section ->
                FilterChip(
                    selected = selectedSection == section,
                    onClick = { onSelect(section) },
                    label = { Text(section) },
                    modifier = Modifier.testTag("food_list_item_section_$section"),
                )
            }
        }
    }
}

/** 章节管理弹窗：新建、重命名、上移/下移排序、删除章节（显式保留条目）。绝不提供分章节分享入口。 */
@Composable
fun SectionManagerDialog(
    draft: CampusListDraft,
    onUpdateDraft: ((CampusListDraft) -> CampusListDraft) -> Unit,
    onDismiss: () -> Unit,
) {
    val sections = FoodListSections.normalizedSections(draft.sections)
    var newSectionName by remember { mutableStateOf("") }
    var renamingSection by remember { mutableStateOf<String?>(null) }
    var removingSection by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        properties = DialogProperties(usePlatformDefaultWidth = false),
        onDismissRequest = onDismiss,
        modifier = Modifier
            .fillMaxWidth(0.92f)
            .testTag("food_list_sections_dialog"),
        title = { Text("管理食单章节") },
        text = {
            Column(
                modifier = Modifier
                    .heightIn(max = 420.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = "按自己的习惯整理推荐，短食单可以不分章。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedTextField(
                        value = newSectionName,
                        onValueChange = { newSectionName = it },
                        label = { Text("新章节名称") },
                        placeholder = { Text("例如：早饭推荐、夜宵必点") },
                        singleLine = true,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("food_list_sections_new_input"),
                    )
                    FilledTonalButton(
                        enabled = newSectionName.trim().isNotEmpty() && newSectionName.trim() != FoodListSections.UNSECTIONED_LABEL && newSectionName.trim() !in sections,
                        onClick = {
                            val name = newSectionName.trim()
                            onUpdateDraft { current -> FoodListSections.createSection(current, name) }
                            newSectionName = ""
                        },
                        modifier = Modifier.testTag("food_list_sections_create_button"),
                    ) {
                        Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("新建")
                    }
                }

                if (sections.isEmpty()) {
                    Text(
                        text = "当前未创建章节，食单以简洁列表呈现。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.testTag("food_list_sections_empty"),
                    )
                } else {
                    HorizontalDivider()
                    sections.forEachIndexed { index, section ->
                        val count = FoodListSections.countInSection(draft, section)
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("food_list_section_row_$section"),
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = section,
                                        style = MaterialTheme.typography.titleSmall,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        text = "$count 项推荐",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                IconButton(
                                    enabled = index > 0,
                                    onClick = {
                                        onUpdateDraft { current -> FoodListSections.moveSection(current, section, -1) }
                                    },
                                    modifier = Modifier.testTag("food_list_section_up_$section"),
                                ) {
                                    Icon(Icons.Default.KeyboardArrowUp, contentDescription = "上移章节")
                                }
                                IconButton(
                                    enabled = index < sections.lastIndex,
                                    onClick = {
                                        onUpdateDraft { current -> FoodListSections.moveSection(current, section, +1) }
                                    },
                                    modifier = Modifier.testTag("food_list_section_down_$section"),
                                ) {
                                    Icon(Icons.Default.KeyboardArrowDown, contentDescription = "下移章节")
                                }
                                IconButton(
                                    onClick = { renamingSection = section },
                                    modifier = Modifier.testTag("food_list_section_rename_$section"),
                                ) {
                                    Icon(Icons.Default.Edit, contentDescription = "重命名章节")
                                }
                                IconButton(
                                    onClick = { removingSection = section },
                                    modifier = Modifier.testTag("food_list_section_delete_$section"),
                                ) {
                                    Icon(
                                        Icons.Default.Delete,
                                        contentDescription = "删除章节",
                                        tint = MaterialTheme.colorScheme.error,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = onDismiss,
                modifier = Modifier.testTag("food_list_sections_done"),
            ) {
                Text("完成")
            }
        },
    )

    renamingSection?.let { oldName ->
        RenameSectionDialog(
            oldName = oldName,
            existingSections = sections,
            onDismiss = { renamingSection = null },
            onConfirm = { newName ->
                onUpdateDraft { current -> FoodListSections.renameSection(current, oldName, newName) }
                renamingSection = null
            },
        )
    }

    removingSection?.let { target ->
        RemoveSectionConfirmDialog(
            sectionName = target,
            itemCount = FoodListSections.countInSection(draft, target),
            otherSections = sections.filterNot { it == target },
            onDismiss = { removingSection = null },
            onConfirm = { dest ->
                onUpdateDraft { current -> FoodListSections.removeSection(current, target, dest) }
                removingSection = null
            },
        )
    }
}

@Composable
private fun RenameSectionDialog(
    oldName: String,
    existingSections: List<String>,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var text by remember(oldName) { mutableStateOf(oldName) }
    val trimmed = text.trim()
    val valid = trimmed.isNotEmpty() && trimmed != FoodListSections.UNSECTIONED_LABEL && trimmed != oldName && trimmed !in existingSections

    AlertDialog(
        properties = DialogProperties(usePlatformDefaultWidth = false),
        onDismissRequest = onDismiss,
        modifier = Modifier
            .fillMaxWidth(0.88f)
            .testTag("food_list_section_rename_dialog"),
        title = { Text("重命名章节") },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                label = { Text("章节名称") },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("food_list_section_rename_input"),
            )
        },
        confirmButton = {
            Button(
                enabled = valid,
                onClick = { onConfirm(trimmed) },
                modifier = Modifier.testTag("food_list_section_rename_confirm"),
            ) {
                Text("保存名称")
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.testTag("food_list_section_rename_cancel"),
            ) {
                Text("取消")
            }
        },
    )
}

/** 删除章节确认弹窗：强制由作者显式选择条目去向（移至未分组或移至其他已有章节），确保零条目丢失。 */
@Composable
fun RemoveSectionConfirmDialog(
    sectionName: String,
    itemCount: Int,
    otherSections: List<String>,
    onDismiss: () -> Unit,
    onConfirm: (RemoveSectionDestination) -> Unit,
) {
    var selectedDestination by remember(sectionName) { mutableStateOf<RemoveSectionDestination?>(null) }

    AlertDialog(
        properties = DialogProperties(usePlatformDefaultWidth = false),
        onDismissRequest = onDismiss,
        modifier = Modifier
            .fillMaxWidth(0.90f)
            .testTag("food_list_section_remove_dialog"),
        title = { Text("删除章节「$sectionName」") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "删除章节不会删除任何本机商家、推荐条目、其他食单或收藏。请选择该章节内（$itemCount 项）内容的去向：",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { selectedDestination = RemoveSectionDestination.Unsectioned }
                        .padding(vertical = 4.dp)
                        .testTag("food_list_section_remove_dest_unsectioned"),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RadioButton(
                        selected = selectedDestination is RemoveSectionDestination.Unsectioned,
                        onClick = { selectedDestination = RemoveSectionDestination.Unsectioned },
                    )
                    Text("移至未分组（保留全部条目）", style = MaterialTheme.typography.bodyMedium)
                }
                otherSections.forEach { other ->
                    val option = RemoveSectionDestination.ExistingSection(other)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { selectedDestination = option }
                            .padding(vertical = 4.dp)
                            .testTag("food_list_section_remove_dest_$other"),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(
                            selected = selectedDestination == option,
                            onClick = { selectedDestination = option },
                        )
                        Text("移至「$other」", style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        },
        confirmButton = {
            Button(
                enabled = selectedDestination != null,
                onClick = { selectedDestination?.let(onConfirm) },
                modifier = Modifier.testTag("food_list_section_remove_confirm"),
            ) {
                Text("确认删除章节")
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.testTag("food_list_section_remove_cancel"),
            ) {
                Text("取消")
            }
        },
    )
}

/**
 * 批量整理弹窗：支持跨章节批量移动、调整推荐顺序、从本食单批量移除。
 * 取消时不会修改原草稿；点击「完成整理」或「移除并保存」时才一次性提交。
 */
@Composable
fun FoodListBatchOrganizeDialog(
    draft: CampusListDraft,
    onDismiss: () -> Unit,
    onApply: ((CampusListDraft) -> CampusListDraft) -> Unit,
) {
    val sections = remember(draft.sections) { FoodListSections.normalizedSections(draft.sections) }
    var working by remember(draft.id) { mutableStateOf(draft) }
    val groups = remember(working) { FoodListSections.groupedEntries(working) }
    fun move(key: String, delta: Int) {
        working = FoodListSections.moveEntryWithinGroup(working, key, delta)
    }
    val selectedKeys = remember(draft.id) { mutableStateListOf<String>() }
    var showMovePicker by remember { mutableStateOf(false) }

    AlertDialog(
        properties = DialogProperties(usePlatformDefaultWidth = false),
        onDismissRequest = onDismiss,
        modifier = Modifier
            .fillMaxWidth(0.92f)
            .testTag("food_list_editor_batch_dialog"),
        title = { Text("批量整理") },
        text = {
            Column(
                modifier = Modifier
                    .heightIn(max = 420.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (groups.all { it.entries.isEmpty() }) {
                    Text(
                        text = "当前食单还没有推荐条目，添加后可在这里调整顺序、批量移动章节或批量移除。",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    Text(
                        text = "拖动 ≡ 或点箭头调整组内顺序。勾选后可移入章节或从本食单移除，本机商家会保留。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (sections.isNotEmpty() && selectedKeys.isNotEmpty()) {
                        FilledTonalButton(
                            onClick = { showMovePicker = true },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("food_list_editor_batch_move_section"),
                        ) {
                            Text("移动已选 ${selectedKeys.size} 项到章节")
                        }
                    }
                    groups.forEach { group ->
                        group.entries.forEachIndexed { index, entry ->
                            key(entry.entryKey) {
                                val checkboxTag = when (entry) {
                                    is FoodListEntry.MerchantEntry -> "food_list_editor_batch_check_m_${entry.localId}"
                                    is FoodListEntry.RecommendationEntry -> "food_list_editor_batch_check_r_${entry.recommendation.id}"
                                }
                                val currentSec = group.sectionName
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Checkbox(
                                        checked = entry.entryKey in selectedKeys,
                                        onCheckedChange = { checked ->
                                            if (checked) {
                                                if (entry.entryKey !in selectedKeys) selectedKeys.add(entry.entryKey)
                                            } else {
                                                selectedKeys.remove(entry.entryKey)
                                            }
                                        },
                                        modifier = Modifier.testTag(checkboxTag),
                                    )
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = entry.displayName,
                                            style = MaterialTheme.typography.bodyMedium,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        if (sections.isNotEmpty()) {
                                            Text(
                                                text = currentSec ?: FoodListSections.UNSECTIONED_LABEL,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                        }
                                    }
                                    Text(
                                        text = "≡",
                                        style = MaterialTheme.typography.headlineSmall,
                                        modifier = Modifier
                                            .testTag("food_list_editor_batch_drag_${entry.entryKey}")
                                            .semantics { contentDescription = "拖动排序" }
                                            .pointerInput(entry.entryKey) {
                                                var offset = 0f
                                                val step = 56.dp.toPx()
                                                detectVerticalDragGestures(
                                                    onDragStart = { offset = 0f },
                                                    onVerticalDrag = { change, dy ->
                                                        change.consume()
                                                        offset += dy
                                                        val delta = (offset / step).toInt()
                                                        if (delta != 0) {
                                                            move(entry.entryKey, delta)
                                                            offset -= delta * step
                                                        }
                                                    },
                                                )
                                            }
                                            .padding(horizontal = 12.dp, vertical = 8.dp),
                                    )
                                    IconButton(
                                        enabled = index > 0,
                                        onClick = { move(entry.entryKey, -1) },
                                        modifier = Modifier.testTag("food_list_editor_batch_up_${entry.entryKey}"),
                                    ) {
                                        Icon(Icons.Default.KeyboardArrowUp, contentDescription = "上移")
                                    }
                                    IconButton(
                                        enabled = index < group.entries.lastIndex,
                                        onClick = { move(entry.entryKey, 1) },
                                        modifier = Modifier.testTag("food_list_editor_batch_down_${entry.entryKey}"),
                                    ) {
                                        Icon(Icons.Default.KeyboardArrowDown, contentDescription = "下移")
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val removedKeys = selectedKeys.toSet()
                    val removedIds = working.merchants.keys.filterTo(mutableSetOf()) { FoodListSections.merchantEntryKey(it) in removedKeys }
                    onApply { current ->
                        val kept = current.copy(
                            merchants = current.merchants - removedIds,
                            entryIds = current.entryIds - removedIds,
                            recommendations = current.recommendations.filterNot { FoodListSections.recEntryKey(it.id) in removedKeys },
                            merchantSections = (current.merchantSections - draft.merchants.keys) + working.merchantSections,
                            recommendationSections = (current.recommendationSections - draft.recommendations.map { it.id }.toSet()) +
                                working.recommendationSections,
                        )
                        val ordered = if (working.entryOrder == draft.entryOrder) kept
                            else FoodListSections.reorderEntries(kept, working.entryOrder)
                        FoodListSections.cleanupEntryMetadata(ordered)
                    }
                },
                modifier = Modifier.testTag("food_list_editor_batch_apply"),
            ) {
                val removeCount = selectedKeys.size
                Text(if (removeCount > 0) "移除 $removeCount 项并保存" else "完成整理")
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.testTag("food_list_editor_batch_cancel"),
            ) {
                Text("取消")
            }
        },
    )

    if (showMovePicker) {
        AlertDialog(
            properties = DialogProperties(usePlatformDefaultWidth = false),
            onDismissRequest = { showMovePicker = false },
            modifier = Modifier
                .fillMaxWidth(0.86f)
                .testTag("food_list_editor_batch_move_dialog"),
            title = { Text("选择目标章节") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                working = FoodListSections.batchMoveToSection(working, selectedKeys.toSet(), null)
                                selectedKeys.clear()
                                showMovePicker = false
                            }
                            .testTag("food_list_editor_batch_move_target_unsectioned"),
                    ) {
                        Text(
                            text = FoodListSections.UNSECTIONED_LABEL,
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.padding(12.dp),
                        )
                    }
                    sections.forEach { target ->
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    working = FoodListSections.batchMoveToSection(working, selectedKeys.toSet(), target)
                                    selectedKeys.clear()
                                    showMovePicker = false
                                }
                                .testTag("food_list_editor_batch_move_target_$target"),
                        ) {
                            Text(
                                text = target,
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.padding(12.dp),
                            )
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(
                    onClick = { showMovePicker = false },
                    modifier = Modifier.testTag("food_list_editor_batch_move_cancel"),
                ) {
                    Text("取消")
                }
            },
        )
    }
}
