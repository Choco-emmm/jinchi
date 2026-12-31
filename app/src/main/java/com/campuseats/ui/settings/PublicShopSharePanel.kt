package com.campuseats.ui.settings

import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Alignment
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import com.campuseats.foodart.FoodArtInput
import com.campuseats.ui.components.FoodArtImage
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import com.campuseats.campus.*
import com.campuseats.core.AppContainer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

internal fun shareFailure(error: Exception): String = when {
    error is CampusServiceError && error.status == 426 -> "分享者的今吃版本较新，请先升级再打开。"
    error is CampusServiceError && error.status == 410 -> "分享已到期或撤销。"
    error is CampusServiceError && error.status == 429 -> "生成次数或有效分享数已达上限，请稍后再试或先撤销旧分享。"
    error is CampusServiceError && error.status == 404 -> "暂时找不到这条分享，可能已下架或移除。"
    error is CampusServiceError && error.status == 409 -> "食单已换版，请刷新后重新核对。"
    else -> "暂时无法完成，请检查网络后重试。"
}

@Composable
internal fun ShareShopButton(container: AppContainer, work: CatalogWork, entry: CatalogMerchant, onMessage: (String) -> Unit) {
    var open by remember(work.id, entry.id) { mutableStateOf(false) }
    IconButton(onClick = { open = true }, modifier = Modifier.testTag("share_entry_${entry.id}")) {
        Icon(Icons.Default.Share, contentDescription = "分享${entry.name}")
    }
    if (open) PublicShareDialog(container, work, entry, emptySet(), onMessage) { open = false }
}

@Composable
internal fun ShareSelectionButton(container: AppContainer, work: CatalogWork, selected: Set<String>, onMessage: (String) -> Unit) {
    var open by remember(work.id) { mutableStateOf(false) }
    IconButton(onClick = { open = true }, modifier = Modifier.testTag("share_public_selection")) {
        Icon(Icons.Default.Share, contentDescription = "分享食单或所选商家")
    }
    if (open) PublicShareDialog(container, work, null, selected, onMessage) { open = false }
}

@Composable
private fun PublicShareDialog(
    container: AppContainer, work: CatalogWork, entry: CatalogMerchant?, selected: Set<String>,
    onMessage: (String) -> Unit, close: () -> Unit,
) {
    var whole by remember(selected) { mutableStateOf(selected.isEmpty()) }
    var busy by remember { mutableStateOf(false) }
    val keys = if (whole) emptySet() else selected.toSet()
    val shareWhole = whole
    SharePostcardDialog(
        selection = listOf(work, entry, keys, whole), busy = busy, setBusy = { busy = it }, close = close,
        publicLayout = true, label = "生成并复制", tag = "copy_public_code", copy = { container.copyShare(it) },
        generate = {
            val service = container.campusListService
            if (entry != null) service.shareShop(container.privateShopStore, work, entry)
            else service.shareSelection(container.privateShopStore, work, keys, shareWhole)
        },
    ) {
        PublicPostcard(work, entry, keys)
        if (entry == null && selected.isNotEmpty()) {
            ShareCheck("分享整份食单", whole, !busy) { whole = it }
        }
    }
}

@Composable
internal fun PublicPostcard(work: CatalogWork, entry: CatalogMerchant?, keys: Set<String>) {
    val whole = entry == null && keys.isEmpty()
    val rows = remember(work, entry, keys) {
        work.readerEntries().filter { row ->
            when {
                entry != null -> row.shop?.id == entry.id
                whole -> true
                else -> row.shop?.id in keys
            }
        }
    }
    val preview = remember(work, rows, entry) {
        if (whole) work else {
            val shops = rows.mapNotNull { it.shop }
            val ids = shops.mapTo(mutableSetOf()) { it.id }
            work.copy(name = entry?.name ?: work.name, note = "", merchants = shops, items = work.items.filter { it.id in ids },
                recommendations = emptyList(), entryOrder = emptyList())
        }
    }
    val scope = when {
        entry != null -> "仅此店 · 最新公开版"
        !whole -> "仅已选商家 · 最新公开版 · ${keys.size} 家"
        work.recommendations.isNotEmpty() -> "整份食单 · ${rows.size} 项 · 含后续新增"
        else -> "整份食单 · 含后续新增 · ${work.merchants.size} 家"
    }
    PostcardPaper {
        FoodListFeatureCover(preview, scopeLabel = "${work.author} · ${rows.size} 项")
        if (preview.note.isNotBlank()) Text(preview.note, style = MaterialTheme.typography.bodyMedium,
            maxLines = 3, overflow = TextOverflow.Ellipsis)
        rows.take(3).forEachIndexed { index, row ->
            if (index > 0) HorizontalDivider()
            PostcardEntry(index, row, preview.items.firstOrNull { it.id == row.shop?.id })
        }
        if (rows.size > 3) {
            if (whole) Text("还有 ${rows.size - 3} 条推荐", style = MaterialTheme.typography.bodyMedium)
            else Text(rows.drop(3).mapNotNull { it.shop?.name }.joinToString("、"))
        }
    }
    Text(scope, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
    val validity = if (entry != null) "商家移除、食单下架或撤销后失效" else "食单下架或撤销后失效"
    Text("第 ${work.contentVersion} 版 · $validity", style = MaterialTheme.typography.bodyMedium)
}

@Composable
private fun PostcardEntry(index: Int, row: ReaderEntry, item: CatalogEntry?) {
    val rec = row.recommendation
    val name = row.shop?.name ?: requireNotNull(rec).name
    val art = item?.previewArt() ?: FoodArtInput(item = rec?.name.orEmpty(), itemChoice = rec?.coverIllustration,
        merchant = row.shop?.name ?: rec?.merchantName.orEmpty(), merchantView = row.shop != null)
    val summary = if (rec != null) {
        listOf(rec.merchantName, rec.placeName, rec.priceText, rec.groupBuyInfo)
    } else item?.previewFields(item.readingRules(SavedHomeLocation.Anywhere), includePrice = true).orEmpty()
    val caption = summary.filter(String::isNotBlank).distinct().joinToString(" · ")
    val reason = listOfNotNull(rec?.reason, item?.recommendedDish?.reason, item?.publicIntro)
        .firstOrNull { it.isNotBlank() && it != caption }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("0${index + 1}", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
        FoodArtImage(art, Modifier.size(44.dp))
        Column(Modifier.weight(1f)) {
            Text(name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            if (caption.isNotBlank()) Text(caption, style = MaterialTheme.typography.bodyMedium,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (reason != null) Text(reason, style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
internal fun OpenShopCode(
    service: CampusListService, retained: PendingShareCodes, clock: com.campuseats.core.Clock, incoming: String?, consume: (String) -> Unit,
    onActivity: (String, ActivityPreview) -> Unit, onOpinions: (String, Pair<OpinionPreview, List<CurrentOpinion>>) -> Unit,
    onFood: (String, FoodPreview) -> Unit, onPrivate: suspend (String, PrivatePreview) -> Unit, onResolved: (PublicShop) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    var text by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val codes = remember(text) { shareCodes(text) }
    fun resolve(code: String) {
        if (busy) return
        busy = true
        error = null
        consume(code)
        scope.launch {
            var saved = false
            try {
                try {
                    retained.retain(code)
                    saved = true
                } catch (_: java.io.IOException) { /* Preview is still available online. */ }
                when {
                    activityCode.matches(code) -> onActivity(code, service.activityPreview(code))
                    opinionCode.matches(code) -> onOpinions(code, service.openOpinions(code))
                    foodCode.matches(code) -> onFood(code, service.foodPreview(code))
                    privateCode.matches(code) -> onPrivate(code, service.previewPrivate(code))
                    else -> onResolved(service.resolveShop(code))
                }
                open = false
                text = ""
                if (saved) try { retained.discard(code) } catch (_: java.io.IOException) { }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                val invalid = e is CampusServiceError && e.status in listOf(404, 410)
                if (invalid && saved) try { retained.discard(code) } catch (_: java.io.IOException) { }
                error = shareFailure(e) + when {
                    invalid -> ""
                    saved -> "已保留在「已导入 → 待处理分享」，可稍后继续。"
                    else -> "未能保留，请保存原口令。"
                }
            }
            finally { busy = false }
        }
    }
    LaunchedEffect(incoming) {
        val code = incoming ?: return@LaunchedEffect
        text = code
        open = true
        resolve(code)
    }
    IconButton(onClick = { open = true }, modifier = Modifier.testTag("open_shop_code")) {
        Icon(Icons.Default.QrCodeScanner, contentDescription = "扫码或输入分享码")
    }
    if (!open) return
    fun cancel() {
        open = false
        text = ""
        error = null
    }
    Popup(
        popupPositionProvider = remember {
            object : PopupPositionProvider {
                override fun calculatePosition(
                    anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize,
                ): IntOffset {
                    val x = ((windowSize.width - popupContentSize.width) / 2).coerceAtLeast(8)
                    val y = (anchorBounds.bottom + 8)
                        .coerceAtMost((windowSize.height - popupContentSize.height - 8).coerceAtLeast(8))
                    return IntOffset(x, y)
                }
            }
        },
        onDismissRequest = { if (!busy) cancel() },
        properties = PopupProperties(focusable = true, dismissOnClickOutside = true, dismissOnBackPress = true),
    ) {
        Surface(
            shape = MaterialTheme.shapes.large,
            color = MaterialTheme.colorScheme.surface,
            shadowElevation = 6.dp,
            modifier = Modifier.width(288.dp),
        ) {
            Column(
                modifier = Modifier.padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text("打开分享", style = MaterialTheme.typography.titleMedium)
                OutlinedTextField(
                    value = text, onValueChange = { text = it.take(65536); error = null }, maxLines = 4,
                    enabled = !busy, label = { Text("粘贴今吃食单口令") },
                    modifier = Modifier.fillMaxWidth().testTag("shop_code_input"),
                )
                ShareScanner(!busy, clock, { error = it }) { code ->
                    text = code
                    resolve(code)
                }
                if (com.campuseats.storage.backup.PERSONAL_FOOD_LIST_BACKUP in text) {
                    Text(com.campuseats.storage.backup.PERSONAL_LIST_ERROR)
                } else if (text.isNotBlank() && codes.isEmpty()) Text("请粘贴完整的食单口令。")
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                if (codes.size > 1) {
                    codes.forEachIndexed { i, code ->
                        TextButton(enabled = !busy, onClick = { resolve(code) }) { Text("查看分享 ${i + 1} · …${code.takeLast(4)}") }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (codes.size <= 1) Button(enabled = codes.size == 1 && !busy,
                        modifier = Modifier.testTag("resolve_shop_code"), onClick = { resolve(codes.single()) },
                    ) { Text(if (busy) "正在打开…" else "查看分享") }
                    TextButton(enabled = !busy, onClick = ::cancel) { Text("取消") }
                }
            }
        }
    }
}

@Composable
internal fun ShareOpinionsButton(
    container: AppContainer, name: String, recommendations: List<CatalogRecommendation>, dish: Boolean,
) {
    val first = recommendations.firstOrNull() ?: return
    var open by remember(recommendations) { mutableStateOf(false) }
    IconButton(onClick = { open = true }) { Icon(Icons.Default.Share, contentDescription = "分享$name") }
    if (!open) return
    var preferred by remember { mutableStateOf<CatalogRecommendation?>(null) }
    val rec = preferred ?: first
    val focus = preferred != null
    val title = if (focus) "分享${rec.author}的推荐" else "分享$name"
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = { if (!busy) open = false },
        title = { Text(title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (recommendations.size > 1) {
                    TextButton(enabled = !busy, onClick = { preferred = null; error = null }) {
                        Text(if (focus) "全部推荐" else "✓ 全部推荐")
                    }
                    recommendations.forEach { option ->
                        TextButton(enabled = !busy, onClick = { preferred = option; error = null }) {
                            Text((if (preferred == option) "✓ " else "") + "优先展示${option.author} · ${option.workName}")
                        }
                    }
                }
                Text(if (focus) "优先展示${rec.author}在《${rec.workName}》中的观点，同时保留其他同学的推荐。"
                    else "展示同校区当前公开的推荐，作者修订后会同步更新。")
                Text("口令可转发，不含个人评价或联系方式。卸载今吃后可能无法撤销。")
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            Button(enabled = !busy, onClick = {
                busy = true
                scope.launch {
                    try {
                        val text = container.campusListService.shareOpinions(container.privateShopStore, rec, dish, focus)
                        container.copyShare(text)
                        open = false
                    } catch (e: CancellationException) { throw e }
                    catch (e: Exception) { error = shareFailure(e) }
                    finally { busy = false }
                }
            }) { Text("生成并复制") }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = { open = false }) { Text("取消") } },
    )
}
