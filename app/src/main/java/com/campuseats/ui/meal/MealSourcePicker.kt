package com.campuseats.ui.meal

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.campuseats.core.AppContainer
import com.campuseats.core.Money
import com.campuseats.storage.*
import com.campuseats.storage.backup.ListRecommendation
import java.time.LocalDate

data class MealSources(
    val stock: List<PantryItem> = emptyList(),
    val variants: Map<String, List<MenuItemVariant>> = emptyMap(),
    val places: Map<String, String> = emptyMap(),
    val merchantPlaces: Map<String, String> = emptyMap(),
    val quick: Map<String, List<MealLine>> = emptyMap(),
)

@Composable
internal fun rememberMealSources(container: AppContainer, menu: List<MenuItem>): MealSources {
    val stock by remember { container.pantryRepository.observeAll() }.collectAsState(emptyList())
    val variants by remember { container.menuItemRepository.observeMealVariants() }.collectAsState(emptyList())
    val places by remember { container.placeRepository.observePlaces() }.collectAsState(emptyList())
    val quick by produceState<Map<String, List<MealLine>>>(emptyMap(), menu) {
        val byId = menu.associateBy { it.id }
        fun from(name: String, id: String?, source: String, merchant: String? = null): MealLine {
            val item = id?.let { byId[it] }
            return MealLine(item?.name ?: name, menuItemId = item?.id, merchantId = item?.merchantId ?: merchant,
                merchantNameSnapshot = source.takeIf { it.isNotBlank() }, placeId = item?.placeId)
        }
        val stars = container.menuItemFavoriteStore.list().filter { it.kind == ListRecommendation.KIND_ITEM }.map {
            from(it.name, if (it.workId == "local:item") it.recommendationId else null, it.merchantName)
        }
        val lists = container.campusListDraftStore.list().flatMap { list ->
            list.recommendations.filter { it.kind == ListRecommendation.KIND_ITEM }.map {
                from(it.name, it.sourceMenuItemId, it.merchantName.ifBlank { it.placeName }, it.sourceMerchantId)
            }
        }
        value = mapOf("收藏" to stars, "食单" to lists)
    }
    return remember(stock, variants, places, quick) {
        val byId = places.associateBy { it.id }
        val merchantPlaces = places.groupBy { it.merchantId }.mapNotNull { (id, matches) ->
            matches.singleOrNull()?.let { place -> id?.let { it to place.id } }
        }.toMap()
        MealSources(stock, variants.groupBy { it.itemId },
            places.associate { it.id to it.mealLabel(byId[it.parentCanteenId]) }, merchantPlaces, quick)
    }
}

private data class Choice(val line: MealLine, val note: String = "", val limit: Int = 999, val aliases: List<String> = emptyList()) {
    val key = listOf(line.placeId, line.pantryBatchId, line.merchantId, line.menuItemId, line.variantName,
        line.name.takeIf { line.menuItemId == null }, line.merchantNameSnapshot.takeIf { line.merchantId == null })
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MealSourcePicker(
    menu: List<MenuItem>, sources: MealSources, merchantNames: Map<String, String>,
    current: String?, startStock: Boolean, history: List<MealRecord>, draft: List<MealLine>,
    dismiss: () -> Unit, add: (List<MealLine>) -> Unit,
) {
    val selected = remember { mutableStateMapOf<List<String?>, Choice>() }
    val order = remember { mutableStateListOf<List<String?>>() }
    val pickedRows = order.mapNotNull { selected[it] }
    var tab by remember { mutableStateOf(if (startStock) "囤货" else if (current != null) "本店" else "全部") }
    var query by remember { mutableStateOf("") }
    val tabs = listOfNotNull("本店".takeIf { current != null }, "全部", "囤货", "最近", "常吃", "收藏", "食单", "已选")
    val catalog = remember(menu, sources, history, draft, current, merchantNames) {
        val products = menu.flatMap { item ->
            val variants = sources.variants[item.id].orEmpty()
            (listOf<MenuItemVariant?>(null) + variants).map { variant ->
                Choice(MealLine(item.name, item.id, variant?.name, merchantId = item.merchantId,
                    merchantNameSnapshot = merchantNames[item.merchantId], placeId = item.placeId),
                    (variant?.referencePriceCents ?: item.referencePriceCents)?.let { "参考 " + Money.formatYuan(it) }.orEmpty(), aliases = item.aliases)
            }
        }
        val batches = sources.stock.mapNotNull { item ->
            val left = item.quantity - draft.filter { it.consumeId == null && it.pantryBatchId == item.id }.sumOf { it.quantity }
            if (left <= 0 || item.isDepleted) return@mapNotNull null
            val product = menu.singleOrNull { it.merchantId == item.merchantId &&
                (it.name == item.itemName || item.itemName in it.aliases) }
            val reference = item.valueForPortion(item.consumedQuantity)?.let { Money.formatYuan(it) + "/" + item.unit }
            val expiry = item.expiresOnEpochDay?.let { LocalDate.ofEpochDay(it.toLong()).toString() + " 到期" }
            Choice(MealLine(item.itemName, product?.id, item.recognizedSpec, merchantId = item.merchantId,
                merchantNameSnapshot = merchantNames[item.merchantId] ?: item.sourceLabel,
                pantryBatchId = item.id, placeId = product?.placeId),
                listOfNotNull("剩 $left${item.unit}", reference, expiry, "批次 " + item.id.takeLast(5)).joinToString(" · "), left)
        }
        val recent = history.orderedTimedThenUntimed().flatMap { meal ->
            meal.displayLines.filter { it.consumeId == null }.map { line ->
                val id = meal.sourceOf(line)
                Choice(MealLine(line.name, line.menuItemId, line.variantName, merchantId = id,
                    merchantNameSnapshot = line.merchantNameSnapshot ?: merchantNames[id], placeId = meal.locationOf(line),
                    stall = line.stall, placeNameSnapshot = line.placeNameSnapshot))
            }
        }
        val counts = recent.groupingBy { it.key }.eachCount()
        mapOf("本店" to products.filter { it.line.merchantId == current }, "全部" to products,
            "囤货" to batches, "最近" to recent.distinctBy { it.key },
            "常吃" to recent.distinctBy { it.key }.sortedByDescending { counts[it.key] }) +
            sources.quick.mapValues { (_, list) -> list.map { Choice(it) }.distinctBy { it.key } }
    }
    val rows = if (tab == "已选") pickedRows else catalog[tab].orEmpty().map { choice ->
        val line = choice.line
        val placeId = line.placeId ?: sources.merchantPlaces[line.merchantId]
        choice.copy(line = line.copy(placeId = placeId,
            placeNameSnapshot = line.placeNameSnapshot ?: sources.places[placeId]))
    }
    val visible = rows.filter { choice ->
        val line = choice.line
        listOf(line.name, line.variantName, line.merchantNameSnapshot, merchantNames[line.merchantId],
            line.placeNameSnapshot ?: line.stall, choice.note).plus(choice.aliases).any { it?.contains(query.trim(), true) == true }
    }
    ModalBottomSheet(onDismissRequest = dismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().fillMaxHeight(.88f).padding(horizontal = 16.dp)) {
            OutlinedTextField(query, { query = it }, singleLine = true, placeholder = { Text("搜商品、商家或场所") },
                modifier = Modifier.fillMaxWidth().testTag("meal_source_search"))
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                tabs.forEach { label ->
                    FilterChip(tab == label, { tab = label; query = "" }, { Text(label) },
                        modifier = Modifier.testTag("meal_source_$label"))
                }
            }
            key(tab, query) {
                LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
                    if (visible.isEmpty()) item { Text("这里还没有可选的食物", Modifier.padding(vertical = 24.dp)) }
                    items(visible) { choice ->
                        val line = choice.line
                        val picked = selected[choice.key]
                        Row(Modifier.fillMaxWidth().toggleable(picked != null) {
                            if (it) {
                                selected[choice.key] = choice
                                order.add(choice.key)
                            } else {
                                selected.remove(choice.key)
                                order.remove(choice.key)
                            }
                        }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(picked != null, null, Modifier.padding(end = 10.dp))
                            Column(Modifier.weight(1f)) {
                                Text(listOfNotNull(line.name, line.variantName).joinToString(" · "), fontWeight = FontWeight.Bold)
                                Text(listOfNotNull(line.merchantNameSnapshot ?: merchantNames[line.merchantId],
                                    line.placeNameSnapshot ?: line.stall, choice.note.ifBlank { null }).joinToString(" · "),
                                    style = MaterialTheme.typography.bodySmall)
                            }
                            if (picked != null) {
                                val qty = picked.line.quantity
                                fun set(n: Int) { selected[choice.key] = picked.copy(line = picked.line.copy(quantity = n)) }
                                IconButton({ set(qty - 1) }, enabled = qty > 1) { Text("−") }
                                Text(qty.toString())
                                IconButton({ set(qty + 1) }, enabled = qty < choice.limit) { Text("＋") }
                            }
                        }
                        HorizontalDivider()
                    }
                }
            }
            Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                TextButton(dismiss) { Text("取消") }
                TextButton({ tab = "已选"; query = "" }) { Text("已选 ${selected.size} 项") }
                Button({ add(pickedRows.map { it.line }) }, Modifier.weight(1f).testTag("meal_source_add"),
                    enabled = selected.isNotEmpty()) { Text("加入这餐") }
            }
        }
    }
}
