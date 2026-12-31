package com.campuseats.ui.settings

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import com.campuseats.campus.*
import com.campuseats.core.AppContainer
import com.campuseats.foodart.FoodArtInput
import com.campuseats.storage.backup.CampusListDraft
import com.campuseats.storage.backup.ListRecommendation
import com.campuseats.storage.backup.displayTitle
import com.campuseats.ui.components.FoodArtImage
import com.campuseats.ui.theme.ToastCocoa
import com.campuseats.ui.theme.ToastGold
import com.campuseats.ui.theme.WarmSurface
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

internal fun catalogFavorite(work: CatalogWork, merchant: CatalogMerchant) = FavoriteMenuItem(
    work.id, work.name, "merchant:${merchant.id}", ListRecommendation.KIND_PLACE, merchant.name,
    merchantName = merchant.name, school = work.school, campus = work.campus, author = work.author,
)

internal fun flipFavorite(work: CatalogWork, card: FlipCandidate): FavoriteMenuItem =
    work.recommendations.firstOrNull { it.id == card.recommendationId }
        ?.let { favoriteMenuItemFrom(work, it, 0) }
        ?: catalogFavorite(work, CatalogMerchant(card.sourceEntryIds.single(), card.title))

internal fun localFavorite(
    source: String,
    id: String,
    name: String,
    merchant: String = "",
    place: String = "",
    supplyMode: String = "",
    groupBuyInfo: String = "",
) = FavoriteMenuItem(
    "local:$source", when (source) {
        "item" -> "我的单品"
        "place" -> "我的场所"
        else -> "我的商家"
    }, id, if (source == "item") ListRecommendation.KIND_ITEM else ListRecommendation.KIND_PLACE,
    name, merchantName = merchant, placeName = place,
    supplyMode = supplyMode.takeIf { source == "merchant" }.orEmpty(),
    groupBuyInfo = groupBuyInfo.trim().take(ListRecommendation.MAX_GROUP_BUY_INFO),
)

private object FavoriteNoticePosition : PopupPositionProvider {
    override fun calculatePosition(
        anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize,
    ) = IntOffset((windowSize.width - popupContentSize.width) / 2, windowSize.height - popupContentSize.height)
}

@Composable
internal fun FavoriteActions(
    container: AppContainer, item: FavoriteMenuItem, onMessage: (String) -> Unit,
    onOrganize: (() -> Unit)? = null,
) {
    val store = container.menuItemFavoriteStore
    val scope = rememberCoroutineScope()
    val author by container.authorAccount.author.collectAsState()
    val revision by store.updates.collectAsState()
    val visible by store.notice.collectAsState()
    var saved by remember(item.key) { mutableStateOf<Boolean?>(null) }
    var saving by remember(item.key) { mutableStateOf(false) }
    var adding by remember(item.key) { mutableStateOf(false) }
    val organize = onOrganize ?: { adding = true }
    LaunchedEffect(item.key, revision) { saved = store.isFavorite(item.workId, item.recommendationId) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        IconButton(
            enabled = saved != null && !saving,
            modifier = Modifier.testTag("star_${item.key}"),
            onClick = {
                saving = true
                scope.launch {
                    try {
                        val added = store.toggle(item.copy(savedAtEpochMillis = container.clock.nowEpochMillis()))
                        saved = added
                        store.notice.value = if (added) item.key else null
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        onMessage("收藏未能保存，请重试")
                    } finally {
                        saving = false
                    }
                }
            },
        ) {
            Icon(
                if (saved == true) Icons.Default.Star else Icons.Outlined.StarBorder,
                if (saved == true) "取消收藏${item.name}" else "收藏${item.name}",
                tint = if (saved == true) ToastGold else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (onOrganize == null) TextButton(onClick = organize, modifier = Modifier.testTag("organize_${item.key}")) {
            Text("加入食单")
        }
    }
    if (visible == item.key && saved == true) {
        DisposableEffect(item.key) { onDispose { store.notice.compareAndSet(item.key, null) } }
        LaunchedEffect(item.key) { delay(3000); store.notice.compareAndSet(item.key, null) }
        Popup(popupPositionProvider = FavoriteNoticePosition) {
            Surface(
                Modifier.navigationBarsPadding().imePadding().padding(16.dp).widthIn(max = 420.dp),
                shape = MaterialTheme.shapes.large, color = ToastCocoa, contentColor = WarmSurface,
            ) {
                Row(Modifier.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Star, null, tint = ToastGold)
                    Text("已收藏 · ${item.name}", Modifier.weight(1f).padding(start = 8.dp), maxLines = 2, overflow = TextOverflow.Ellipsis)
                    TextButton(onClick = { store.notice.value = null; organize() }) { Text("加入食单", color = ToastGold) }
                }
            }
        }
    }
    if (adding) FavoriteTargets(container, item, author?.id, onMessage, onDismiss = { adding = false })
}

@Composable
internal fun SavedItemsSection(container: AppContainer, owner: String?, onMessage: (String) -> Unit, embedded: Boolean = false) {
    val revision by container.menuItemFavoriteStore.updates.collectAsState()
    var items by remember { mutableStateOf(emptyList<FavoriteMenuItem>()) }
    var expanded by remember(embedded) { mutableStateOf(embedded) }
    LaunchedEffect(container, revision) { items = container.menuItemFavoriteStore.list() }
    if (items.isEmpty()) return
    if (!embedded) {
        TextButton({ expanded = !expanded }, Modifier.testTag("saved_items")) {
            Text("收藏的推荐（${items.size}）" + if (expanded) " 收起" else " 展开")
        }
    }
    if (expanded) SavedItemsRows(container, owner, items, onMessage)
}

@Composable
internal fun SavedItemsRows(
    container: AppContainer, owner: String?, items: List<FavoriteMenuItem>,
    onMessage: (String) -> Unit, onLibraryChanged: () -> Unit = {},
) {
    val scope = rememberCoroutineScope()
    var picking by remember(owner) { mutableStateOf<FavoriteMenuItem?>(null) }
    items.forEach { item ->
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(item.name)
                Text(item.workName, style = MaterialTheme.typography.bodySmall)
            }
            TextButton({ picking = item }, Modifier.testTag("add_favorite_${item.key}")) { Text("加入食单") }
            TextButton(
                onClick = {
                    scope.launch {
                        val removed = container.menuItemFavoriteStore.remove(item.workId, item.recommendationId)
                        val localKey = when {
                            item.workId == "local:merchant" -> localMerchantKey(item.recommendationId)
                            item.workId == "local:place" -> SavedEntryKey(SavedEntryKind.PLACE, "local", item.recommendationId)
                            item.workId == "local:item" -> SavedEntryKey(SavedEntryKind.ITEM, "local", item.recommendationId)
                            else -> null
                        }
                        if (localKey != null) container.savedEntryFavoriteStore.remove(localKey)
                        if (!removed && localKey == null) onMessage("移出失败，请重试")
                    }
                },
                modifier = Modifier.testTag("remove_favorite_${item.key}"),
            ) { Text("移出") }
        }
    }
    picking?.let { item ->
        FavoriteTargets(container, item, owner, onMessage, { picking = null }, onLibraryChanged)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FavoriteTargets(
    container: AppContainer, item: FavoriteMenuItem, owner: String?, onMessage: (String) -> Unit,
    onDismiss: () -> Unit, onLibraryChanged: () -> Unit = {},
    selection: List<FavoriteMenuItem> = listOf(item),
    initialReason: String? = null,
) {
    var drafts by remember(container, owner) { mutableStateOf<List<CampusListDraft>?>(null) }
    var creating by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var reason by remember(initialReason) { mutableStateOf(initialReason.orEmpty()) }
    val scope = rememberCoroutineScope()
    val store = container.campusListDraftStore
    LaunchedEffect(container, owner) {
        drafts = store.list().filter { it.owner == null || it.owner == owner }.sortedByDescending { it.updatedAtEpochMillis }
    }
    // 等目标列表就绪再展示，避免先显示空态和改变底部面板高度。
    val targets = drafts ?: return
    fun add(id: String?) {
        if (busy) return
        busy = true
        scope.launch {
            try {
                check(container.authorAccount.author.value?.id == owner)
                val now = container.clock.nowEpochMillis()
                val metadata = runCatching {
                    container.backupService.rulePackCatalog() to container.menuItemRepository.allMenuItems()
                }.getOrNull()
                val groupInfo = runCatching {
                    groupBuyInfoByMerchant(
                        container.groupBuyRepository.getAllActivities(), now, container.clock.zoneId(),
                    )
                }.getOrDefault(emptyMap())
                fun merchantFor(favorite: FavoriteMenuItem): LinkedLocalMerchant? = metadata
                    ?.let { (catalog, menuItems) -> favorite.resolveLinkedMerchant(menuItems, catalog) }
                fun snapshotFor(favorite: FavoriteMenuItem): ListRecommendation {
                    val base = favorite.privateListRecommendation()
                    val link = merchantFor(favorite)
                    val mode = base.supplyMode?.takeIf { it.isNotBlank() }
                        ?: link?.merchant?.supplyMode?.takeIf { it.isNotBlank() }
                    val info = base.groupBuyInfo.ifBlank { link?.id?.let(groupInfo::get).orEmpty() }
                        .trim().take(ListRecommendation.MAX_GROUP_BUY_INFO)
                    return base.copy(supplyMode = mode, groupBuyInfo = info)
                }
                val target = if (id == null) store.createPrivate(name, now, owner)
                    else store.list().first { it.id == id && (it.owner == null || it.owner == owner) }
                if (initialReason != null) {
                    val snapshot = snapshotFor(item)
                    val existing = target.recommendations.firstOrNull { it.id == snapshot.id }
                    val updated = (existing ?: snapshot).copy(reason = reason.trim())
                    if (existing == null) {
                        checkNotNull(store.addManualRecommendation(target.id, updated, now))
                    } else {
                        store.save(target.copy(recommendations = target.recommendations.map {
                            if (it.id == updated.id) updated else it
                        }, updatedAtEpochMillis = now))
                    }
                    merchantFor(item)?.let { link ->
                        store.addLocalMerchant(target.id, link.id, link.merchant, now)
                    }
                    onMessage("已写入食单草稿")
                } else {
                    val count = selection.count {
                        store.addFavoriteToDraft(
                            it, target.id, name, owner, now,
                            recommendation = snapshotFor(it),
                            linkedMerchant = merchantFor(it),
                        )
                    }
                    onMessage(if (count > 0) "已加入食单" else "已在食单中")
                }
                onLibraryChanged()
                onDismiss()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                onMessage("未能加入食单，请重试")
            } finally {
                busy = false
            }
        }
    }
    ModalBottomSheet(
        onDismissRequest = { if (!busy) onDismiss() },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(Modifier.fillMaxWidth().imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
            Box(Modifier.fillMaxWidth()) {
                IconButton({ if (creating) creating = false else onDismiss() }, Modifier.align(Alignment.CenterStart), enabled = !busy) {
                    Icon(Icons.Default.Close, "关闭")
                }
                Text(if (creating) "新建食单" else if (initialReason != null) "用作食单推荐语" else "加入食单", Modifier.align(Alignment.Center), style = MaterialTheme.typography.titleMedium)
                if (!creating) TextButton({ creating = true }, Modifier.align(Alignment.CenterEnd).testTag("favorite_create_new"), enabled = !busy) {
                    Text("＋ 新建")
                }
            }
            Text(
            if (selection.size > 1) "已选 ${selection.size} 家" else item.name, style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
            )
        if (initialReason != null) {
            OutlinedTextField(reason, { reason = it }, Modifier.fillMaxWidth(), enabled = !busy,
                label = { Text("推荐语（仅修改草稿）") })
        }
        val ready = !busy && (initialReason == null || reason.isNotBlank())
        if (creating) {
            OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth().testTag("favorite_new_list"),
                singleLine = true, enabled = !busy, label = { Text("食单名称") })
            Button({ add(null) }, Modifier.fillMaxWidth().testTag("favorite_add_confirm"), enabled = ready && name.isNotBlank()) {
                Text("新建并加入")
            }
        } else {
                if (targets.isEmpty()) Text("还没有食单，点右上角新建一份")
                targets.forEach { draft ->
                val included = initialReason == null && selection.all { draft.containsFavorite(it) }
                    TextButton(
                        onClick = { add(draft.id) }, enabled = ready && !included,
                        modifier = Modifier.fillMaxWidth().testTag("target_${draft.id}"),
                    ) {
                        FoodArtImage(FoodArtInput(item = draft.displayTitle()), Modifier.size(48.dp))
                        Column(Modifier.weight(1f).padding(horizontal = 8.dp)) {
                            Text(draft.displayTitle())
                            Text("${draft.merchants.size + draft.recommendations.size} 条推荐" +
                                if (draft.isRevisionDraft) " · 加入本机修订草稿" else "", style = MaterialTheme.typography.bodySmall)
                        }
                        if (included) Text("✓")
                    }
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}
