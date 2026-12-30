package com.campuseats.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.campuseats.campus.*
import com.campuseats.core.AppContainer
import com.campuseats.foodart.FoodArtInput
import com.campuseats.storage.backup.ListRecommendation
import com.campuseats.ui.components.FoodArtImage
import com.campuseats.ui.lists.ReaderFeedbackMenu
import com.campuseats.ui.theme.PosterPalette

private data class ReaderEntry(
    val key: String,
    val shop: CatalogMerchant? = null,
    val recommendation: ListRecommendation? = null,
)

// Published order encodes merchants by position, but recommendations by stable ID.
private fun CatalogWork.readerEntries(): List<ReaderEntry> {
    val rows = linkedMapOf<String, ReaderEntry>()
    recommendations.forEach { raw ->
        val rec = raw.normalized() ?: return@forEach
        rows["r:${rec.id}"] = ReaderEntry("rec:${rec.id}", recommendation = rec)
    }
    merchants.forEachIndexed { index, shop -> rows["m:$index"] = ReaderEntry("shop:${shop.id}", shop) }
    return entryOrder.mapNotNull { rows.remove(it) } + rows.values
}

@Composable
internal fun ReaderEntries(
    container: AppContainer,
    work: CatalogWork,
    location: SavedHomeLocation,
    anchors: Map<String, BringIntoViewRequester>,
    sections: Map<String, String>,
    chapter: String?,
    collapsed: MutableList<String>,
    picking: Boolean,
    selected: Set<String>,
    busy: Boolean,
    allowFeedback: Boolean,
    onMessage: (String) -> Unit,
    onReturn: () -> Unit,
    onToggle: (String) -> Unit,
    onPreview: (List<String>) -> Unit,
) {
    val entries = remember(work) { work.readerEntries() }
    val orderedSections = remember(entries, sections) {
        entries.mapNotNull { e -> sections[e.key]?.let { e.key to it } }.toMap()
    }
    val details = remember(work) { work.items.associateBy { it.id } }
    var expanded by remember(work.id, picking) { mutableStateOf<String?>(null) }
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    entries.forEachIndexed { index, row ->
        val rec = row.recommendation
        val shop = row.shop
        val item = shop?.let { details[it.id] }
        val name = shop?.name ?: requireNotNull(rec).name
        val dish = item?.recommendedDish
        val rules = remember(item, location) { item?.readingRules(location).orEmpty().distinct() }
        val subtitle = if (rec != null) {
            listOf(if (rec.kind == ListRecommendation.KIND_PLACE) "场所" else "单品", rec.merchantName, rec.placeName, rec.priceText)
        } else {
            val places = listOfNotNull(item?.canteen, item?.floor, item?.stall, dish?.location)
                .map(String::trim).filter(String::isNotBlank).distinct()
            val cutoff = rules.firstOrNull { "截单" in it }?.substringBefore("截单")?.let { rule ->
                if ("→" in rule) rule.substringBefore(' ') + " " + rule.substringAfterLast("→").trim()
                else rule.trim()
            }
            listOfNotNull(dish?.name, dish?.price, cutoff?.let { "$it 截单" }) +
                places.filterNot { part -> places.any { it != part && it.contains(part) } } +
                rules.filter { it.startsWith("取餐 · ") }.map { it.removePrefix("取餐 · ") }
        }.filter(String::isNotBlank).distinct().joinToString(" · ")
        val notes = listOfNotNull(rec?.reason, dish?.reason, item?.publicIntro, item?.ruleNote)
            .map(String::trim).filter(String::isNotBlank).distinct()
        val open = expanded == row.key
        val toggle = { expanded = if (open) null else row.key }
        val section = orderedSections[row.key]
        if (section != null && orderedSections.entries.first { it.value == section }.key == row.key) {
            val folded = section in collapsed
            Row(verticalAlignment = Alignment.CenterVertically) {
                Row(
                    Modifier.weight(1f).testTag("reader_fold_$section").clickable {
                        if (folded) collapsed.remove(section) else collapsed.add(section)
                    }.heightIn(min = 48.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(if (folded) Icons.Default.KeyboardArrowRight else Icons.Default.KeyboardArrowDown,
                        if (folded) "展开" else "收起", Modifier.size(18.dp))
                    Text(section, fontWeight = FontWeight.Bold)
                    Text(" · ${orderedSections.values.count { it == section }}", fontWeight = FontWeight.Bold)
                }
                if (chapter == section) TextButton(onClick = onReturn, modifier = Modifier.testTag("reader_chapter_return")) {
                    Text("返回目录")
                }
            }
        }
        if (section != null && section in collapsed) return@forEachIndexed
        Column(Modifier.fillMaxWidth().bringIntoViewRequester(anchors.getValue(row.key))) {
            Row(
                Modifier.fillMaxWidth().then(
                    if (picking && shop != null) Modifier.toggleable(shop.id in selected, !busy, Role.Checkbox) { onToggle(shop.id) }
                    else Modifier.clickable(onClick = toggle),
                ).then(if (rec != null) Modifier.testTag("campus_rec_${rec.id}") else Modifier).padding(vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("%02d".format(index + 1), color = PosterPalette.listAction, fontWeight = FontWeight.ExtraBold,
                    fontSize = 12.sp, modifier = Modifier.padding(end = 6.dp))
                Box(Modifier.size(38.dp).background(PosterPalette.artBackground, CircleShape), contentAlignment = Alignment.Center) {
                    FoodArtImage(
                        FoodArtInput(item = rec?.name ?: dish?.name.orEmpty(), dish = dish?.name.orEmpty(),
                            merchant = shop?.name ?: rec?.merchantName.orEmpty(), aliases = item?.aliases.orEmpty(),
                            merchantId = shop?.id, merchantView = shop != null && dish == null),
                        Modifier.size(36.dp),
                    )
                }
                Column(Modifier.weight(1f).padding(start = 10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(name, fontSize = 16.sp, lineHeight = 20.sp, fontWeight = FontWeight.Bold)
                    if (subtitle.isNotBlank()) Text(subtitle, color = muted, fontSize = 12.sp, lineHeight = 16.sp,
                        maxLines = if (open) Int.MAX_VALUE else 1, overflow = TextOverflow.Ellipsis)
                    if (open) {
                        notes.forEach { Text(it, fontSize = 13.sp, lineHeight = 19.sp) }
                    } else if (notes.isNotEmpty()) {
                        Text(notes.first(), color = muted, fontSize = 13.sp, lineHeight = 17.sp,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                if (picking && shop != null) {
                    Checkbox(shop.id in selected, null, modifier = Modifier.size(48.dp))
                } else {
                    IconButton(onClick = toggle, modifier = Modifier.testTag("reader_actions_${row.key}")) {
                        Icon(Icons.Default.MoreHoriz, if (open) "收起$name" else "$name 的更多操作")
                    }
                }
            }
            if (open) {
                if (item?.supplyMode == "CAMPUS_GROUP_MEAL") Text("今日开团情况未知", style = MaterialTheme.typography.bodySmall)
                rules.filterNot { it in notes }.forEach { Text(it, color = muted, style = MaterialTheme.typography.bodySmall) }
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
                    if (shop != null) {
                        FavoriteActions(container, catalogFavorite(work, shop), onMessage)
                        ShareShopButton(container, work, shop, onMessage)
                        TextButton(enabled = !busy, onClick = { onPreview(listOf(shop.id)) }) { Text("仅导入这家") }
                        if (allowFeedback) ReaderFeedbackMenu(container.campusListService, work.id, work.name, shop.id, shop.name, onMessage)
                    } else if (rec != null) {
                        FavoriteActions(container, favoriteMenuItemFrom(work, rec, container.clock.nowEpochMillis()), onMessage)
                        val ids = sourceEntryIdsFor(work, rec)
                        if (ids.isNotEmpty()) TextButton(
                            enabled = !busy, onClick = { onPreview(ids) },
                            modifier = Modifier.testTag("campus_rec_import_source_${rec.id}"),
                        ) { Text("仅导入该来源") }
                    }
                }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        }
    }
}
