package com.campuseats.ui.settings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.campuseats.storage.BookingRepeat
import com.campuseats.storage.BookingWindowRule
import com.campuseats.storage.MerchantStance
import com.campuseats.storage.PlaceKind
import com.campuseats.storage.SupplyMode
import com.campuseats.storage.MenuItem
import com.campuseats.storage.Place
import com.campuseats.storage.backup.CampusListDraft
import com.campuseats.storage.backup.ListRecommendation
import com.campuseats.storage.backup.normalizeListRecommendations
import com.campuseats.storage.backup.ListCover
import com.campuseats.storage.backup.MAX_LIST_THEMES
import com.campuseats.storage.backup.MessageAccessAdvice
import com.campuseats.storage.backup.MessageAccessAdviceOptions
import com.campuseats.storage.backup.RecommendedDish
import com.campuseats.storage.backup.RulePack
import com.campuseats.storage.backup.RulePackCatalog
import com.campuseats.storage.backup.RulePackContact
import com.campuseats.storage.backup.RulePackFilter
import com.campuseats.storage.backup.RulePackMerchant
import com.campuseats.storage.backup.normalizeThemes
import com.campuseats.storage.backup.normalized
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.UUID

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RulePackExportScreen(
    catalog: RulePackCatalog,
    onCancel: () -> Unit,
    onSave: (RulePack) -> Unit,
    onShare: (RulePack) -> Unit,
    busy: Boolean = false,
    draft: CampusListDraft? = null,
    onSaveDraft: ((CampusListDraft) -> Unit)? = null,
    initialSelectedIds: Set<String> = emptySet(),
    menuItems: List<MenuItem> = emptyList(),
    places: List<Place> = emptyList(),
) {
    var name by remember { mutableStateOf(draft?.name.orEmpty()) }
    var author by remember { mutableStateOf(draft?.author.orEmpty()) }
    var note by remember { mutableStateOf(draft?.note.orEmpty()) }
    var themesText by remember { mutableStateOf(draft?.themes?.joinToString("、").orEmpty()) }
    var coverKind by remember { mutableStateOf(draft?.cover?.kind ?: ListCover.KIND_COLLAGE) }
    var coverIllustration by remember { mutableStateOf(draft?.cover?.illustration.orEmpty()) }
    var selected by remember {
        mutableStateOf(if (draft != null) draft.merchants.keys else initialSelectedIds)
    }
    var edits by remember { mutableStateOf(draft?.merchants.orEmpty()) }
    var contacts by remember {
        mutableStateOf(draft?.merchants.orEmpty().mapValues { it.value.contacts.toSet() })
    }
    var editing by remember { mutableStateOf<String?>(null) }
    var points by remember {
        mutableStateOf(draft?.merchants.orEmpty().mapValues { it.value.pickupPoints.toSet() })
    }
    var expandedIds by remember { mutableStateOf(emptySet<String>()) }
    var extraContacts by remember { mutableStateOf(emptyMap<String, Set<RulePackContact>>()) }
    var preview by remember { mutableStateOf<RulePack?>(null) }
    var recommendations by remember {
        mutableStateOf(draft?.recommendations.orEmpty())
    }
    var showRecommendationPicker by remember { mutableStateOf(false) }
    val themes = if (draft != null && themesText == draft.themes.joinToString("、")) draft.themes
    else normalizeThemes(themesText.split("、", ",", "，", " ", "　"))
    val cover = run {
        val illustration = coverIllustration.trim().ifBlank { null }
        val existing = draft?.cover
        if (existing != null && existing.kind == coverKind && existing.illustration.orEmpty() == coverIllustration) existing
        else if (coverKind == ListCover.KIND_COLLAGE && illustration == null) null
        else ListCover(kind = coverKind, illustration = illustration)
    }

    var query by remember { mutableStateOf("") }
    var supplyMode by remember { mutableStateOf<SupplyMode?>(null) }
    var stance by remember { mutableStateOf<MerchantStance?>(null) }
    var group by remember { mutableStateOf<String?>(null) }
    var includeArchived by remember { mutableStateOf(false) }
    var showFilterSheet by remember { mutableStateOf(false) }
    val filter = RulePackFilter(
        query = query,
        supplyMode = supplyMode,
        stance = stance,
        group = group,
        includeArchived = includeArchived,
    )
    val filterGroups = remember(catalog.choices) {
        catalog.choices.flatMap { it.groups }.distinct()
    }
    val visibleChoices = remember(catalog.choices, filter) { catalog.filterChoices(filter) }
    val visibleIds = remember(visibleChoices) { visibleChoices.map { it.id }.toSet() }
    fun select(ids: Set<String>, checked: Boolean) {
        selected = if (checked) selected + ids else selected - ids
        if (checked) {
            // 新选商家时默认把已有联系方式勾上，仍可逐项取消。
            ids.forEach { id ->
                catalog.choices.firstOrNull { it.id == id }?.let { choice ->
                    contacts = contacts + (id to choice.availableContacts.toSet())
                }
            }
        } else {
            points = points - ids
            contacts = contacts - ids
            extraContacts = extraContacts - ids
            expandedIds = expandedIds - ids
            if (editing?.let(ids::contains) == true) editing = null
        }
    }
    val activeFilterCount = listOf(
        supplyMode != null,
        stance != null,
        group != null,
        includeArchived,
    ).count { it }
    val resetFilters = {
        supplyMode = null
        stance = null
        group = null
        includeArchived = false
    }

    val pack = preview
    val selectionScroll = rememberScrollState()
    val back: () -> Unit = {
        if (!busy) {
            if (pack == null) onCancel() else preview = null
        }
    }
    BackHandler(onBack = back)
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(if (pack == null) "食单规则包" else "核对公开内容", style = MaterialTheme.typography.titleMedium) },
                navigationIcon = {
                    IconButton(enabled = !busy, onClick = back) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
            )
        },
    ) { padding ->
        if (pack == null) {
            Column(
                Modifier.fillMaxSize().padding(padding).imePadding(),
            ) {
                if (catalog.choices.isNotEmpty()) {
                    PackSearchFilterBar(
                        query = query,
                        onQueryChange = { query = it },
                        activeFilterCount = activeFilterCount,
                        onOpenFilters = { showFilterSheet = true },
                    )
                }
                Column(
                    Modifier.fillMaxWidth().weight(1f).verticalScroll(selectionScroll).padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text("只勾选想分享的商家。公开取餐点需单独勾选，只分享地点名。")
                    if (draft?.sourceWorkId != null) {
                        Text("派生自《${draft.sourceName}》· ${draft.sourceAuthor} · 第${draft.sourceVersion}版。保留条目来源关系，由你独立署名和发布。")
                    }
                    OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth().testTag("pack_name"),
                        label = { Text("包名（选填）") })
                    OutlinedTextField(author, { author = it }, Modifier.fillMaxWidth().testTag("pack_author"),
                        label = { Text("署名（选填）") })
                    OutlinedTextField(note, { note = it }, Modifier.fillMaxWidth(), label = { Text("备注（选填）") })
                    OutlinedTextField(
                        themesText, { themesText = it }, Modifier.fillMaxWidth().testTag("pack_themes"),
                        label = { Text("主题标签（选填，最多 ${MAX_LIST_THEMES} 个，用顿号分隔）") },
                    )
                    if (themes.size > 1) Text("已选主题：${themes.joinToString("、")}", style = MaterialTheme.typography.bodySmall)
                    Text("食单封面", style = MaterialTheme.typography.labelLarge)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ListCover.KINDS.forEach { kind ->
                            FilterChip(
                                selected = coverKind == kind,
                                onClick = { coverKind = kind },
                                label = { Text(coverLabel(kind)) },
                                modifier = Modifier.testTag("pack_cover_$kind"),
                            )
                        }
                    }
                    if (coverKind != ListCover.KIND_COLLAGE) {
                        OutlinedTextField(
                            coverIllustration, { coverIllustration = it }, Modifier.fillMaxWidth().testTag("pack_cover_illustration"),
                            label = { Text("代表食品插画编码（选填）") },
                        )
                    }
                    Text("食单推荐的独立单品或场所", style = MaterialTheme.typography.titleSmall)
                    Text(
                        "推荐单品只代表这道菜/商品，不用勾选整店；所属商家/档口仅说明来源。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    recommendations.forEach { rec ->
                        Column(
                            Modifier.fillMaxWidth().testTag("pack_rec_${rec.id}"),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(
                                buildString {
                                    append(if (rec.kind == ListRecommendation.KIND_PLACE) "场所 · " else "单品 · ")
                                    append(rec.name)
                                    if (rec.merchantName.isNotBlank()) append(" · 来源：${rec.merchantName}")
                                    if (rec.placeName.isNotBlank()) append(" · ${rec.placeName}")
                                    if (rec.priceText.isNotBlank()) append(" · ${rec.priceText}")
                                },
                                style = MaterialTheme.typography.labelLarge,
                            )
                            OutlinedTextField(
                                value = rec.reason,
                                onValueChange = { value ->
                                    recommendations = recommendations.map {
                                        if (it.id == rec.id) it.copy(reason = value.take(ListRecommendation.MAX_REASON)) else it
                                    }
                                },
                                modifier = Modifier.fillMaxWidth().testTag("pack_rec_reason_${rec.id}"),
                                label = { Text("推荐理由（选填）") },
                            )
                            OutlinedTextField(
                                value = rec.coverIllustration.orEmpty(),
                                onValueChange = { value ->
                                    recommendations = recommendations.map {
                                        if (it.id == rec.id) it.copy(coverIllustration = value.trim().ifBlank { null }) else it
                                    }
                                },
                                modifier = Modifier.fillMaxWidth().testTag("pack_rec_cover_${rec.id}"),
                                label = { Text("内置封面插画编码（选填）") },
                            )
                            TextButton(
                                onClick = { recommendations = recommendations.filterNot { it.id == rec.id } },
                                modifier = Modifier.testTag("pack_rec_remove_${rec.id}"),
                            ) { Text("移除这条推荐") }
                        }
                    }
                    TextButton(
                        onClick = { showRecommendationPicker = true },
                        enabled = !busy && (menuItems.isNotEmpty() || places.isNotEmpty()),
                        modifier = Modifier.testTag("pack_add_recommendation"),
                    ) { Text("添加推荐单品或场所") }
                    Text("已选 ${selected.size} 家商家", style = MaterialTheme.typography.titleSmall)
                    if (catalog.choices.isEmpty()) {
                        Text("暂无可分享的商家，请先添加商家。")
                    } else {
                        if (visibleChoices.size != catalog.choices.size) {
                            Text(
                                "筛选后可分享 ${visibleChoices.size} / ${catalog.choices.size} 家",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.testTag("pack_filter_result_count"),
                            )
                        }
                        if (visibleChoices.isEmpty()) {
                            Column(
                                modifier = Modifier.fillMaxWidth().testTag("pack_no_filtered_merchants"),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Text("没有符合条件的商家", style = MaterialTheme.typography.titleSmall)
                                TextButton(
                                    onClick = {
                                        query = ""
                                        resetFilters()
                                    },
                                    modifier = Modifier.testTag("pack_clear_all_filters"),
                                ) { Text("清除搜索和筛选") }
                            }
                        } else {
                            val allChecked = selected.containsAll(visibleIds)
                            TextButton(onClick = { select(visibleIds, !allChecked) }) {
                                Text(if (allChecked) "取消选择当前 ${visibleIds.size} 家" else "全选当前 ${visibleIds.size} 家")
                            }
                            visibleChoices.forEach { choice ->
                                val id = choice.id
                                val checked = id in selected
                                val expanded = id in expandedIds
                                PackCheckbox(choice.merchant.name, checked) {
                                    select(setOf(id), it)
                                }
                                if (checked) {
                                    val selectedContactCount = contacts[id].orEmpty().size +
                                        extraContacts[id].orEmpty().size
                                    val pointCount = points[id].orEmpty().size
                                    Row(
                                        Modifier.padding(start = 24.dp)
                                            .testTag("pack_merchant_summary_$id")
                                            .toggleable(expanded, role = Role.Button) {
                                                expandedIds = if (expanded) expandedIds - id else expandedIds + id
                                            },
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        if (choice.merchant.isPlaceEntry) {
                                            Text("场所 · 推荐菜可在对外资料中补充")
                                        } else {
                                            Text("联系方式 $selectedContactCount · 取餐点 $pointCount")
                                        }
                                        Text(
                                            if (expanded) "收起" else "详情",
                                            color = MaterialTheme.colorScheme.primary,
                                        )
                                    }
                                    if (expanded) {
                                        TextButton(
                                            onClick = { editing = if (editing == id) null else id },
                                            modifier = Modifier.padding(start = 24.dp).testTag("pack_edit_$id"),
                                        ) { Text(if (editing == id) "收起对外资料" else "编辑对外资料") }
                                        if (editing == id) {
                                            PublicFields(choice.merchant, edits[id] ?: choice.merchant) {
                                                edits = edits + (id to it)
                                            }
                                        }
                                        if (!choice.merchant.isPlaceEntry) {
                                        val available = choice.availableContacts + extraContacts[id].orEmpty()
                                        PackContactPicker(
                                            available,
                                            contacts[id].orEmpty() + extraContacts[id].orEmpty(),
                                        ) { next ->
                                            val chosenAvailable = next.filter { it in choice.availableContacts }
                                            val extras = next.filter { it !in choice.availableContacts }
                                            contacts = contacts + (id to chosenAvailable.toSet())
                                            extraContacts = extraContacts + (id to extras.toSet())
                                        }
                                        if (choice.availablePoints.isNotEmpty()) {
                                            Column(Modifier.padding(start = 24.dp)) {
                                                Text("公开取餐点（选填）", style = MaterialTheme.typography.labelLarge)
                                                val chosen = points[id].orEmpty()
                                                choice.availablePoints.forEach { point ->
                                                    PackCheckbox(point, point in chosen) {
                                                        points = points + (id to if (it) chosen + point else chosen - point)
                                                    }
                                                }
                                            }
                                        }
                                            QuickContactAdder(tagPrefix = id) { contact ->
                                                val existing = contacts[id].orEmpty() + extraContacts[id].orEmpty()
                                                if (contact !in existing) {
                                                    extraContacts = extraContacts +
                                                        (id to extraContacts[id].orEmpty() + contact)
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                    Button(
                        onClick = {
                            preview = catalog.preview(
                                selected, points, name, author, note, edits, contacts, extraContacts, themes, cover,
                                normalizeListRecommendations(recommendations),
                            )
                        },
                        enabled = !busy && (selected.isNotEmpty() || recommendations.isNotEmpty()),
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("预览规则包") }
                    if (onSaveDraft != null) {
                        OutlinedButton(
                            onClick = {
                                val merchants = catalog.selectedMerchants(selected, points, edits, contacts, extraContacts)
                                val existing = draft
                                val overrides = com.campuseats.campus.localOverrides(catalog, merchants)
                                onSaveDraft(
                                    if (existing != null) {
                                        existing.copy(
                                            name = name, author = author, note = note, merchants = merchants,
                                            localOverrides = overrides,
                                            school = existing.school, campus = existing.campus,
                                            themes = themes, cover = cover,
                                            recommendations = normalizeListRecommendations(recommendations),
                                        )
                                    } else {
                                        CampusListDraft(
                                            UUID.randomUUID().toString(), name, author, note, merchants,
                                            localOverrides = overrides,
                                            themes = themes, cover = cover,
                                            recommendations = normalizeListRecommendations(recommendations),
                                        )
                                    },
                                )
                            },
                            enabled = !busy && (draft != null || selected.isNotEmpty() || recommendations.isNotEmpty() || name.isNotBlank()),
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text("保存食单") }
                    }
                    TextButton(onClick = back, enabled = !busy, modifier = Modifier.fillMaxWidth()) { Text("取消") }
                }
            }
        } else {
            Column(
                Modifier.fillMaxSize().padding(padding).imePadding()
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                val date = Instant.ofEpochMilli(pack.updatedAtEpochMillis).atZone(ZoneId.systemDefault())
                Text(pack.name ?: "食单规则包", style = MaterialTheme.typography.titleLarge)
                Text("共 ${pack.merchants.size} 家商家、${pack.recommendations.size} 条独立推荐 · 更新时间 ${date.format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"))}")
                if (pack.recommendations.isNotEmpty()) {
                    Text("独立推荐（只推荐单品/场所，不代表推荐整店）", style = MaterialTheme.typography.titleSmall)
                    pack.recommendations.forEach { rec ->
                        Column(Modifier.fillMaxWidth().testTag("pack_preview_rec_${rec.id}")) {
                            Text(
                                buildString {
                                    append(if (rec.kind == ListRecommendation.KIND_PLACE) "场所 · " else "单品 · ")
                                    append(rec.name)
                                    if (rec.merchantName.isNotBlank()) append(" · 来源：${rec.merchantName}")
                                    if (rec.placeName.isNotBlank()) append(" · ${rec.placeName}")
                                    if (rec.priceText.isNotBlank()) append(" · ${rec.priceText}")
                                },
                                style = MaterialTheme.typography.labelLarge,
                            )
                            if (rec.reason.isNotBlank()) Text("理由：${rec.reason}")
                            rec.coverIllustration?.let { Text("封面插画：$it") }
                        }
                    }
                }
                if (pack.themes.isNotEmpty()) Text("主题：${pack.themes.joinToString("、")}")
                pack.cover?.let { Text("封面：${coverLabel(it.kind)}") }
                pack.author?.let { Text("署名 $it") }
                pack.note?.let { Text("备注 $it") }
                Text("请核对群名、说明、词表和外链，确保没有私人信息。参考群名不会绑定发团来源。")
                pack.merchants.forEach { PublicMerchantCard(it) }
                Text("请核对本次分享的联系方式。拿到文件的人可以在今吃之外直接读取和转发全部内容。离线文件发出后无法撤回。")
                Button(onClick = { onShare(pack) }, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
                    Text("分享规则包")
                }
                OutlinedButton(onClick = { onSave(pack) }, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
                    Text("保存 JSON 文件")
                }
                TextButton(onClick = back, enabled = !busy, modifier = Modifier.fillMaxWidth()) { Text("返回修改") }
            }
        }
    }

    if (showFilterSheet && pack == null) {
        RulePackFilterBottomSheet(
            filter = filter,
            groups = filterGroups,
            activeFilterCount = activeFilterCount,
            onFilterChange = {
                query = it.query
                supplyMode = it.supplyMode
                stance = it.stance
                group = it.group
                includeArchived = it.includeArchived
            },
            onDismiss = { showFilterSheet = false },
        )
    }
if (showRecommendationPicker && pack == null) {
        val merchantNames = catalog.choices.associate { it.id to it.merchant.name }
        val placeNames = places.associate { it.id to it.name }
        AlertDialog(
            onDismissRequest = { showRecommendationPicker = false },
            title = { Text("添加推荐单品或场所") },
            confirmButton = {
                TextButton(onClick = { showRecommendationPicker = false }) { Text("关闭") }
            },
            text = {
                Column(
                    Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text("推荐单品", style = MaterialTheme.typography.titleSmall)
                    if (menuItems.isEmpty()) {
                        Text("还没有录入单品/商品。", style = MaterialTheme.typography.bodySmall)
                    }
                    menuItems.forEach { item ->
                        val duplicate = recommendations.any {
                            it.kind == ListRecommendation.KIND_ITEM &&
                                it.sourceMenuItemId == item.id
                        }
                        val merchantName = merchantNames[item.merchantId].orEmpty()
                        val placeName = item.placeId?.let(placeNames::get).orEmpty()
                        TextButton(
                            onClick = {
                                recommendations = recommendations + ListRecommendation(
                                    kind = ListRecommendation.KIND_ITEM,
                                    name = item.name,
                                    merchantName = merchantName,
                                    placeName = placeName,
                                    priceText = item.referencePriceCents?.let { "参考价 ¥%.2f".format(it / 100.0) }.orEmpty(),
                                    sourceMenuItemId = item.id,
                                    sourcePlaceId = item.placeId,
                                )
                                showRecommendationPicker = false
                            },
                            enabled = !duplicate,
                            modifier = Modifier.fillMaxWidth().testTag("pack_rec_pick_item_${item.id}"),
                        ) {
                            Text(
                                text = buildString {
                                    append(item.name)
                                    if (merchantName.isNotBlank()) append(" · $merchantName")
                                    if (placeName.isNotBlank()) append(" · $placeName")
                                    if (duplicate) append(" · 已添加")
                                },
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                    Text("推荐场所", style = MaterialTheme.typography.titleSmall)
                    if (places.isEmpty()) {
                        Text("还没有录入场所。", style = MaterialTheme.typography.bodySmall)
                    }
                    places.forEach { place ->
                        val duplicate = recommendations.any {
                            it.kind == ListRecommendation.KIND_PLACE && it.sourcePlaceId == place.id
                        }
                        TextButton(
                            onClick = {
                                recommendations = recommendations + ListRecommendation(
                                    kind = ListRecommendation.KIND_PLACE,
                                    name = place.name,
                                    placeName = place.name,
                                    priceText = listOfNotNull(place.floor?.takeIf { it.isNotBlank() }).joinToString(""),
                                    sourcePlaceId = place.id,
                                )
                                showRecommendationPicker = false
                            },
                            enabled = !duplicate,
                            modifier = Modifier.fillMaxWidth().testTag("pack_rec_pick_place_${place.id}"),
                        ) {
                            Text(
                                text = buildString {
                                    append(place.name)
                                    place.floor?.takeIf { it.isNotBlank() }?.let { append(" · $it") }
                                    if (duplicate) append(" · 已添加")
                                },
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                }
            },
        )
    }
}

@Composable
private fun PackSearchFilterBar(
    query: String,
    onQueryChange: (String) -> Unit,
    activeFilterCount: Int,
    onOpenFilters: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp)
            .testTag("pack_compact_top_bar"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        OutlinedTextField(
            value = query,
            onValueChange = onQueryChange,
            placeholder = {
                Text(
                    text = "搜索商家或别名",
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            },
            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
            trailingIcon = if (query.isNotEmpty()) {
                {
                    IconButton(
                        onClick = { onQueryChange("") },
                        modifier = Modifier.testTag("pack_search_clear"),
                    ) {
                        Icon(Icons.Default.Close, contentDescription = "清空搜索")
                    }
                }
            } else {
                null
            },
            singleLine = true,
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier
                .weight(1f)
                .testTag("pack_search_input"),
        )
        IconButton(
            onClick = onOpenFilters,
            modifier = Modifier.testTag("pack_filter_sheet_button"),
        ) {
            BadgedBox(
                badge = {
                    if (activeFilterCount > 0) {
                        Badge(modifier = Modifier.testTag("pack_filter_active_badge")) {
                            Text("$activeFilterCount")
                        }
                    }
                },
            ) {
                Icon(
                    imageVector = Icons.Default.FilterList,
                    contentDescription = "筛选",
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun RulePackFilterBottomSheet(
    filter: RulePackFilter,
    groups: List<String>,
    activeFilterCount: Int,
    onFilterChange: (RulePackFilter) -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        modifier = Modifier.testTag("pack_filter_bottom_sheet"),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "筛选商家",
                    style = MaterialTheme.typography.titleMedium,
                )
                TextButton(
                    onClick = {
                        onFilterChange(
                            filter.copy(
                                supplyMode = null,
                                stance = null,
                                group = null,
                                includeArchived = false,
                            ),
                        )
                    },
                    enabled = activeFilterCount > 0,
                    modifier = Modifier.testTag("pack_filter_sheet_reset"),
                ) {
                    Text("重置")
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "供给形态",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    FilterChip(
                        selected = filter.supplyMode == null,
                        onClick = { onFilterChange(filter.copy(supplyMode = null)) },
                        label = { Text("全部形态") },
                    )
                    SupplyMode.all.forEach { mode ->
                        FilterChip(
                            selected = filter.supplyMode == mode,
                            onClick = {
                                onFilterChange(
                                    filter.copy(
                                        supplyMode = if (filter.supplyMode == mode) null else mode,
                                    ),
                                )
                            },
                            label = { Text(mode.displayName) },
                            modifier = Modifier.testTag("pack_sheet_supply_${mode.code}"),
                        )
                    }
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "商家印象",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    MerchantStance.entries.forEach { item ->
                        FilterChip(
                            selected = filter.stance == item,
                            onClick = {
                                onFilterChange(
                                    filter.copy(
                                        stance = if (filter.stance == item) null else item,
                                    ),
                                )
                            },
                            label = { Text(item.displayName) },
                            modifier = Modifier.testTag("pack_sheet_stance_${item.name}"),
                        )
                    }
                }
            }

            if (groups.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "自定义分组",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        groups.forEachIndexed { index, group ->
                            FilterChip(
                                selected = filter.group == group,
                                onClick = {
                                    onFilterChange(
                                        filter.copy(group = if (filter.group == group) null else group),
                                    )
                                },
                                label = { Text("#$group") },
                                modifier = Modifier.testTag("pack_sheet_group_$index"),
                            )
                        }
                    }
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "归档状态",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                FilterChip(
                    selected = filter.includeArchived,
                    onClick = { onFilterChange(filter.copy(includeArchived = !filter.includeArchived)) },
                    label = { Text("含已归档") },
                    modifier = Modifier.testTag("pack_sheet_include_archived"),
                )
            }

            Button(
                onClick = onDismiss,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("pack_filter_sheet_done"),
            ) {
                Text("完成")
            }
        }
    }
}

@Composable
private fun PackCheckbox(
    label: String,
    checked: Boolean,
    tag: String? = null,
    change: (Boolean) -> Unit,
) {
    Row(
        Modifier.fillMaxWidth()
            .toggleable(checked, role = Role.Checkbox, onValueChange = change)
            .then(if (tag != null) Modifier.testTag(tag) else Modifier)
            .padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Checkbox(checked, onCheckedChange = null)
        Text(label)
    }
}

@Composable
private fun PublicFields(source: RulePackMerchant, value: RulePackMerchant, change: (RulePackMerchant) -> Unit) {
    Column(Modifier.padding(start = 24.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("这里只修改食单中的资料，不影响本机商家。", style = MaterialTheme.typography.bodySmall)
        OutlinedTextField(
            value.ruleNote.orEmpty(),
            onValueChange = { change(value.copy(ruleNote = it.ifBlank { null })) },
            label = { Text("对外发团规律说明（清空则不分享）") },
            modifier = Modifier.fillMaxWidth().testTag("pack_rule_note"),
        )
        ChooseFields(source.aliases, value.aliases, { "别名 · $it" }) { change(value.copy(aliases = it)) }
        ChooseFields(source.channels, value.channels, { "渠道入口 · ${it.label} ${it.rawTarget}" }) {
            change(value.copy(channels = it))
        }
        var editingWindow by remember { mutableStateOf<Int?>(null) }
        val windows = value.bookingWindowRules
        ChooseFields(source.bookingWindowRules, windows, { "${it.repeatLabel()} · ${it.describeRule()}" }) {
            change(value.copy(bookingWindowRules = it))
        }
        windows.forEachIndexed { index, rule ->
            TextButton(onClick = { editingWindow = index }) { Text("修改预订时间 · ${rule.describeRule()}") }
        }
        TextButton(onClick = { editingWindow = windows.size }) { Text("添加预订时间") }
        editingWindow?.let { index ->
            com.campuseats.ui.merchant.BookingRuleDialog(windows.getOrNull(index), { editingWindow = null }) { rule ->
                val next = windows.toMutableList()
                if (index == next.size) next.add(rule) else next[index] = rule
                change(value.copy(bookingWindowRules = next))
                editingWindow = null
            }
        }
        ChooseFields(source.groupTemplates, value.groupTemplates, { "参考规则 · ${it.referenceName}" }) {
            change(value.copy(groupTemplates = it))
        }
        val storedAdvice = value.messageAccess?.normalized()
        val advice = storedAdvice ?: MessageAccessAdvice(MessageAccessAdviceOptions.defaultOptions(), "")
        var comboExpanded by remember { mutableStateOf(false) }
        Text("消息获取建议（选填）", style = MaterialTheme.typography.labelLarge)
        Text(
            "分享你让这个商家的群消息送达今吃的经验，随食单给接收者作参考；不会包含你的实际群名、群 ID、发团来源或微信设置，也不会自动改对方设置。",
            style = MaterialTheme.typography.bodySmall,
        )
        fun updateAdvice(options: List<String>, note: String) {
            val canonical = MessageAccessAdviceOptions.all.map { it.code }.filter { it in options }
            change(value.copy(messageAccess = if (canonical.isEmpty() && note.isEmpty()) null else MessageAccessAdvice(canonical, note)))
        }

        // 独立项：关闭免打扰，全部接收。
        PackCheckbox(
            label = MessageAccessAdviceOptions.label(MessageAccessAdviceOptions.NO_MUTE_CODE),
            checked = MessageAccessAdviceOptions.NO_MUTE_CODE in advice.options,
            tag = "pack_advice_no_mute_all",
        ) { checked ->
            updateAdvice(
                if (checked) advice.options + MessageAccessAdviceOptions.NO_MUTE_CODE
                else advice.options - MessageAccessAdviceOptions.NO_MUTE_CODE,
                advice.note,
            )
        }

        // 组合预设：保持免打扰，仅接收 @我 / @所有人 / 群公告；一键全勾全清，可展开单独调整。
        val comboState = MessageAccessAdviceOptions.comboState(advice.options)
        Row(
            Modifier.fillMaxWidth()
                .padding(vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Checkbox(
                comboState == MessageAccessAdviceOptions.ComboState.ALL,
                onCheckedChange = { _ ->
                    val next = if (comboState == MessageAccessAdviceOptions.ComboState.ALL) {
                        advice.options - MessageAccessAdviceOptions.comboCodes
                    } else {
                        advice.options + MessageAccessAdviceOptions.comboCodes
                    }
                    updateAdvice(next, advice.note)
                },
                modifier = Modifier.testTag("pack_advice_combo"),
            )
            Text("保持免打扰，仅接收 @我 / @所有人 / 群公告")
        }
        FilterChip(
            selected = comboExpanded,
            onClick = { comboExpanded = !comboExpanded },
            label = { Text(if (comboExpanded) "收起单独调整" else "展开单独调整") },
            modifier = Modifier.testTag("pack_advice_combo_expand"),
        )
        if (comboExpanded) {
            Column(Modifier.padding(start = 24.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                MessageAccessAdviceOptions.comboCodes.forEach { code ->
                    PackCheckbox(
                        label = MessageAccessAdviceOptions.label(code),
                        checked = code in advice.options,
                        tag = "pack_advice_${code.lowercase()}",
                    ) { checked ->
                        updateAdvice(
                            if (checked) advice.options + code else advice.options - code,
                            advice.note,
                        )
                    }
                }
            }
        }

        // 独立项：关注特定成员（如团长/老板）。
        PackCheckbox(
            label = MessageAccessAdviceOptions.label(MessageAccessAdviceOptions.FOLLOW_MEMBERS_CODE),
            checked = MessageAccessAdviceOptions.FOLLOW_MEMBERS_CODE in advice.options,
            tag = "pack_advice_follow",
        ) { checked ->
            updateAdvice(
                if (checked) advice.options + MessageAccessAdviceOptions.FOLLOW_MEMBERS_CODE
                else advice.options - MessageAccessAdviceOptions.FOLLOW_MEMBERS_CODE,
                advice.note,
            )
        }
        OutlinedTextField(
            value = advice.note,
            onValueChange = { updateAdvice(advice.options, it.take(MessageAccessAdviceOptions.MAX_NOTE_LENGTH)) },
            label = { Text("补充说明（选填，最多 ${MessageAccessAdviceOptions.MAX_NOTE_LENGTH} 字）") },
            modifier = Modifier.fillMaxWidth().testTag("pack_message_access_note"),
        )
        DishEditor(value) { change(value.copy(recommendedDish = it)) }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DishEditor(value: RulePackMerchant, change: (RecommendedDish?) -> Unit) {
    val dish = value.recommendedDish ?: RecommendedDish(name = "")
    var name by remember { mutableStateOf(dish.name) }
    var price by remember { mutableStateOf(dish.price) }
    var location by remember { mutableStateOf(dish.location) }
    var reason by remember { mutableStateOf(dish.reason) }
    var periods by remember { mutableStateOf(dish.mealPeriods.toSet()) }
    fun persist() {
        val next = dish.copy(name = name, price = price, location = location, reason = reason,
            mealPeriods = periods.toList()).normalized()
        change(next)
    }
    Column(Modifier.padding(start = 24.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("推荐菜（选填）", style = MaterialTheme.typography.labelLarge)
        OutlinedTextField(
            name, { name = it; persist() }, Modifier.fillMaxWidth().testTag("pack_dish_name"),
            label = { Text("菜名") },
        )
        OutlinedTextField(
            price, { price = it; persist() }, Modifier.fillMaxWidth().testTag("pack_dish_price"),
            label = { Text("价格（选填）") },
        )
        OutlinedTextField(
            location, { location = it; persist() }, Modifier.fillMaxWidth().testTag("pack_dish_location"),
            label = { Text("所在位置（选填）") },
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            RecommendedDish.PERIODS.forEach { period ->
                FilterChip(
                    selected = period in periods,
                    onClick = { periods = if (period in periods) periods - period else periods + period; persist() },
                    label = { Text(periodLabel(period)) },
                    modifier = Modifier.testTag("pack_dish_period_$period"),
                )
            }
        }
        OutlinedTextField(
            reason, { reason = it; persist() }, Modifier.fillMaxWidth().testTag("pack_dish_reason"),
            label = { Text("推荐理由（选填，最多 500 字）") }, minLines = 2,
        )
    }
}

private fun periodLabel(period: String): String = when (period) {
    "BREAKFAST" -> "早餐"
    "LUNCH" -> "午餐"
    "DINNER" -> "晚餐"
    else -> period
}

private fun coverLabel(kind: String): String = when (kind) {
    ListCover.KIND_COLLAGE -> "拼图"
    ListCover.KIND_ILLUSTRATION -> "食品插画"
    ListCover.KIND_PHOTO -> "照片"
    else -> kind
}

@Composable
private fun <T> ChooseFields(source: List<T>, selected: List<T>, label: (T) -> String, change: (List<T>) -> Unit) {
    (source + selected).distinct().forEach { item ->
        PackCheckbox(label(item), item in selected) { change(if (it) selected + item else selected - item) }
    }
}

@Composable
internal fun PackContactPicker(
    available: List<RulePackContact>,
    selected: Set<RulePackContact>,
    onChange: (Set<RulePackContact>) -> Unit,
) {
    if (available.isEmpty()) return
    Column(Modifier.padding(start = 24.dp)) {
        Text("随食单分享的联系方式（选填）", style = MaterialTheme.typography.labelLarge)
        available.forEachIndexed { index, contact ->
            val checked = contact in selected
            Row(
                Modifier.fillMaxWidth().testTag("pack_contact_$index").toggleable(checked, role = Role.Checkbox) {
                    onChange(if (it) selected + contact else selected - contact)
                }.padding(vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Checkbox(checked, onCheckedChange = null)
                PackContactReview(contact)
            }
        }
    }
}

@Composable
internal fun PackContactReview(contact: RulePackContact) {
    Column {
        if (contact.wechatId.isNotBlank()) Text("微信号 ${contact.wechatId}")
        if (contact.phone.isNotBlank()) Text("电话 ${contact.phone}")
        if (contact.joinInstructions.isNotBlank()) Text("文字说明 ${contact.joinInstructions}")
    }
}

private fun entryLabel(shop: RulePackMerchant): String = when {
    shop.isPlaceEntry -> runCatching { PlaceKind.fromCode(shop.placeKind.orEmpty()) }.getOrNull()?.displayName
        ?: "场所"
    else -> SupplyMode.fromCode(shop.supplyMode).displayName
}

@Composable
internal fun PublicMerchantCard(shop: RulePackMerchant) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(shop.name, style = MaterialTheme.typography.titleMedium)
            Text(entryLabel(shop))
            shop.recommendedDish?.normalized()?.let { dish ->
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("推荐菜 · ${dish.name}", style = MaterialTheme.typography.titleSmall)
                    listOf(dish.price, dish.location).filter(String::isNotEmpty).let {
                        if (it.isNotEmpty()) Text(it.joinToString(" · "))
                    }
                    if (dish.mealPeriods.isNotEmpty()) Text("供应 ${dish.mealPeriods.joinToString("、") { periodLabel(it) }}")
                    if (dish.reason.isNotBlank()) Text(dish.reason)
                }
            }
            PublicList("别名", shop.aliases)
            shop.channels.forEach {
                Text(listOf(it.platform.displayName, it.label, it.rawTarget).filter(String::isNotBlank).distinct().joinToString(" · "))
            }
            shop.ruleNote?.let { Text("发团规律说明 $it") }
            shop.bookingWindowRules.forEach {
                Text("${it.repeatLabel()} · ${it.describeRule()}")
            }
            PublicList("公开取餐点", shop.pickupPoints)
            shop.messageAccess?.normalized()?.let { advice ->
                Text("消息获取建议（作者经验，仅供参考）", style = MaterialTheme.typography.titleSmall)
                MessageAccessAdviceOptions.displayRows(advice.options).forEach { row -> Text("· ${row.label}") }
                if (advice.note.isNotBlank()) Text("补充：${advice.note}")
                Text(
                    "仅作参考：今吃不会自动修改你的微信或系统通知设置、发团来源绑定或 AI 托管状态。",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            shop.contacts.forEach { PackContactReview(it) }
            shop.groupTemplates.forEach { template ->
                Text("参考群名 ${template.referenceName}", style = MaterialTheme.typography.titleSmall)
                if (template.triggerAtAll) Text("触发条件 @所有人")
                PublicList("触发附件", template.triggerAttachments.map { it.displayName })
                PublicList("触发词", template.triggerKeywords)
                PublicList("开团词", template.open)
                PublicList("停接词", template.stop)
                PublicList("屏蔽词", template.block)
            }
        }
    }
}

@Composable
private fun PublicList(label: String, values: List<String>) {
    if (values.isNotEmpty()) Text("$label ${values.joinToString("、")}")
}

internal fun BookingWindowRule.repeatLabel(): String = when (repeat) {
    BookingRepeat.DAILY -> "每天"
    BookingRepeat.WEEKLY -> "每周 ${weekDays.joinToString("、")}"
    BookingRepeat.MONTHLY -> "每月 ${monthDays.joinToString("、")} 日"
}

/** 商家展开区内直接补充本次食单联系方式的入口；只携带对外字段，不带私人备注。 */
@Composable
internal fun QuickContactAdder(
    tagPrefix: String,
    onAdd: (RulePackContact) -> Unit,
) {
    var wechat by remember { mutableStateOf("") }
    var phone by remember { mutableStateOf("") }
    var join by remember { mutableStateOf("") }
    val canAdd = wechat.isNotBlank() || phone.isNotBlank() || join.isNotBlank()
    Column(Modifier.padding(start = 24.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("添加本次食单联系方式", style = MaterialTheme.typography.labelLarge)
        OutlinedTextField(
            wechat, { wechat = it },
            Modifier.fillMaxWidth().testTag("quick_contact_wechat"),
            label = { Text("微信号（选填）") }, singleLine = true,
        )
        OutlinedTextField(
            phone, { phone = it },
            Modifier.fillMaxWidth().testTag("quick_contact_phone"),
            label = { Text("电话（选填）") }, singleLine = true,
        )
        OutlinedTextField(
            join, { join = it },
            Modifier.fillMaxWidth().testTag("quick_contact_join"),
            label = { Text("入群说明（选填）") }, minLines = 2,
        )
        OutlinedButton(
            onClick = {
                val contact = RulePackContact(
                    wechatId = wechat.trim(),
                    phone = phone.trim(),
                    joinInstructions = join.trim(),
                )
                onAdd(contact)
                wechat = ""
                phone = ""
                join = ""
            },
            enabled = canAdd,
            modifier = Modifier.fillMaxWidth().testTag("quick_contact_add_$tagPrefix"),
        ) { Text("添加联系方式") }
    }
}
