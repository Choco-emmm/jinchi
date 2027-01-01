package com.campuseats.ui.settings

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.campuseats.campus.*
import com.campuseats.core.AppContainer
import com.campuseats.core.Money
import com.campuseats.foodart.FoodArtInput
import com.campuseats.foodart.foodPictures
import com.campuseats.storage.MealSlot
import com.campuseats.ui.components.FoodArtImage
import com.campuseats.ui.dish.DishAlternativeTargetDialog
import com.campuseats.ui.home.HomeMeal
import java.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun FoodShareButton(container: AppContainer, choices: List<SharedFood>, onMessage: (String) -> Unit, renew: Boolean = false) {
    var created by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf<String?>(null) }
    var copyFailed by remember { mutableStateOf(false) }
    created?.let { code ->
        ShareSuccessDialog(container, code, copyFailed = copyFailed) { created = null }
    }
    if (choices.isEmpty()) return
    var open by remember { mutableStateOf(false) }
    if (renew) TextButton(onClick = { open = true }) { Text("重新生成") }
    else IconButton(onClick = { open = true }, modifier = Modifier.testTag("share_food")) {
        Icon(Icons.Default.Share, contentDescription = if (choices.size == 1) "分享" + choices.first().name else "挑选商品分享")
    }
    if (!open) return
    val scope = rememberCoroutineScope()
    val store = container.privateShopStore
    var selected by remember(choices) { mutableStateOf<Set<Int>>(if (choices.size == 1) setOf(0) else emptySet()) }
    var drafts by remember(choices) { mutableStateOf(choices) }
    var days by remember { mutableIntStateOf(7) }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(true) }
    var previous by remember { mutableStateOf(emptyList<PrivateShareRow>()) }
    suspend fun refresh() {
        previous = store.list().filter { row -> row.code.startsWith("I") &&
            row.expires > container.clock.nowEpochMillis() / 1000 && choices.any { it.name == row.name } }
    }
    fun act(block: suspend () -> Unit) {
        if (busy) return
        busy = true
        error = null
        scope.launch {
            try { block() }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { error = shareFailure(e) }
            finally { busy = false }
        }
    }
    androidx.compose.ui.window.Dialog(
        onDismissRequest = { if (!busy) open = false },
        properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.safeDrawingPadding().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                // 放在弹窗内容里加载：与读取 loading 的首次组合同域，写回 loading=false 后必然触发重组，
                // 不会出现首帧读到旧值后没人再订阅、按钮一直禁用。
                LaunchedEffect(Unit) {
                    try { days = store.days(); refresh() }
                    catch (e: CancellationException) { throw e }
                    catch (e: Exception) { error = "读取分享记录失败，请重试。" }
                    finally { loading = false }
                }
                Text(if (choices.size > 1) "挑选分享的商品" else "分享美食",
                    style = MaterialTheme.typography.titleLarge)
                Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    val pickedItems = drafts.filterIndexed { i, _ -> i in selected }
                    val first = pickedItems.firstOrNull()
                    SharePostcardPreviewCard(
                        target = when {
                            first == null -> "选几样发给朋友"
                            choices.size == 1 -> first.name
                            else -> "已选 ${pickedItems.size} 项 · ${first.name}"
                        },
                        scope = "仅所选内容 · 不带联系方式", days = days,
                        artwork = first?.name ?: choices.first().name, picture = first?.art,
                        credit = pickedItems.singleOrNull()?.location,
                    )
                    ShareDuration(days, !busy && !loading) { days = it }
                    if (busy) Text("请稍候…")
                    choices.forEachIndexed { index, item ->
                        val picked = index in selected
                        if (choices.size > 1) {
                            Row(Modifier.fillMaxWidth().toggleable(picked, enabled = !busy) {
                                selected = if (picked) selected - index else selected + index
                            }, verticalAlignment = Alignment.CenterVertically) {
                                Checkbox(picked, null)
                                Text(item.name)
                            }
                        }
                        if (picked) {
                            val draft = drafts[index]
                            fun edit(value: SharedFood) { drafts = drafts.toMutableList().also { it[index] = value } }
                            if (pickedItems.size > 1 && item.location.isNotBlank()) Text(item.location)
                            if (draft.groupBuyInfo.isNotBlank()) {
                                Text(
                                    draft.groupBuyInfo,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.testTag("share_food_group_info"),
                                )
                            }
                            var price by remember { mutableStateOf(Money.formatYuanPlain(draft.priceCents)) }
                            if (item.kind != FoodShareKind.STALL) {
                                OutlinedTextField(price, { raw ->
                                    if (raw.matches(Regex("[0-9]{0,6}([.][0-9]{0,2})?"))) {
                                        price = raw
                                        edit(draft.copy(priceCents = Money.parseYuanToCents(raw)))
                                    }
                                }, enabled = !busy, label = { Text("参考价（元，可选）") }, singleLine = true)
                            }
                            OutlinedTextField(draft.reason, { edit(draft.copy(reason = it.take(500))) },
                                enabled = !busy, label = { Text("本次推荐语（可选）") })
                            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                FilterChip(draft.art == null, { edit(draft.copy(art = null)) }, label = { Text("自动配图") }, enabled = !busy)
                                foodPictures.values.distinctBy { it.type }.take(18).forEach { picture ->
                                    FilterChip(draft.art == picture.key, { edit(draft.copy(art = picture.key)) },
                                        leadingIcon = { FoodArtImage(FoodArtInput(itemChoice = picture.key), Modifier.size(26.dp)) },
                                        label = { Text(picture.type ?: picture.name) }, enabled = !busy)
                                }
                            }
                        }
                    }
                    previous.forEach { row ->
                        TextButton(enabled = !busy, onClick = { act { store.revoke(container.campusListService, row); refresh() } }) {
                            Text("撤销 ${row.name} · " + java.text.DateFormat.getDateTimeInstance().format(java.util.Date(row.created * 1000)))
                        }
                    }
                    if (selected.size > 30) Text("一次最多分享 30 件。")
                    error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    TextButton(enabled = !busy, onClick = { open = false }) { Text("取消") }
                    Button(enabled = !busy && !loading && selected.size in 1..30, onClick = {
                        act {
                            val text = store.shareFood(container.campusListService, drafts.filterIndexed { i, _ -> i in selected }, days)
                            created = requireNotNull(parseShopCode(text))
                            copyFailed = try {
                                container.copyShare(text, showPanel = false)
                                false
                            } catch (_: RuntimeException) { true }
                            open = false
                        }
                    }) { Text("生成并复制") }
                }
            }
        }
    }
}

@Composable
internal fun FoodPreviewPanel(
    container: AppContainer, code: String, preview: FoodPreview, close: () -> Unit, onMessage: (String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val today = Instant.ofEpochMilli(container.clock.nowEpochMillis()).atZone(container.clock.zoneId()).toLocalDate().toEpochDay()
    fun save(message: String, action: suspend () -> Unit) {
        if (busy) return
        busy = true
        error = null
        scope.launch {
            try {
                check(container.campusListService.foodPreview(code, true) == preview)
                action()
                onMessage(message)
            } catch (e: CancellationException) { throw e }
            catch (e: IllegalArgumentException) { error = e.message ?: "请核对内容。" }
            catch (e: Exception) { error = shareFailure(e) }
            finally { busy = false }
        }
    }
    androidx.activity.compose.BackHandler { if (!busy) close() }
    LibrarySurface {
        ShareCover("朋友分享", preview.items.singleOrNull()?.name ?: "${preview.items.size} 项美食",
            "有效至 " + java.text.DateFormat.getDateTimeInstance().format(java.util.Date(preview.expires * 1000)),
            FoodArtInput(item = preview.items.firstOrNull()?.name.orEmpty()))
    }
    preview.items.forEach { item ->
        HorizontalDivider()
        Row(verticalAlignment = Alignment.CenterVertically) {
            FoodArtImage(FoodArtInput(item = item.name, itemChoice = item.art), Modifier.size(52.dp))
            Column(Modifier.weight(1f)) {
                Text(item.name, style = MaterialTheme.typography.titleMedium)
                if (item.location.isNotBlank()) Text(item.location)
                if (item.groupBuyInfo.isNotBlank()) {
                    Text(
                        item.groupBuyInfo,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                item.priceCents?.let { Text("参考价 " + Money.formatYuan(it)) }
            }
        }
        if (item.reason.isNotBlank()) Text("朋友推荐 · " + item.reason)
        when (item.kind) {
            FoodShareKind.DISH -> {
                var picking by remember { mutableStateOf(false) }
                Button(enabled = !busy, onClick = { picking = true }) { Text("加入备选") }
                if (picking) DishAlternativeTargetDialog(item.name, today, HomeMeal(today, MealSlot.LUNCH), { picking = false }) { day, slot ->
                    picking = false
                    save("已加入" + HomeMeal(day, slot).label(today) + "备选") {
                        container.preferencesRepository.addDishAlternative(item.alternative(day, slot, container.clock.nowEpochMillis()))
                    }
                }
            }
            FoodShareKind.STALL -> {
                Text("保存档口时会一并保存所属食堂，不会创建商家。")
                Button(enabled = !busy, onClick = { save("已保存档口") { container.saveSharedStall(item) } }) { Text("保存档口") }
            }
            else -> {
                val merchants by remember { container.merchantRepository.observeAllMerchants() }.collectAsState(initial = null)
                val matches = merchants.orEmpty().filter { it.merchant.name == item.merchant }
                var id by remember { mutableStateOf<String?>(null) }
                var target by remember { mutableStateOf("") }
                if (merchants != null && matches.isEmpty()) Text("确认时会新建商家「${item.merchant}」。")
                if (matches.size > 1) matches.forEach { profile ->
                    FilterChip(id == profile.merchant.id, { id = profile.merchant.id },
                        label = { Text(listOfNotNull(profile.merchant.name, profile.merchant.canteen,
                            profile.merchant.floor, profile.merchant.stall, profile.merchant.supplyMode.displayName).joinToString(" · ")) })
                }
                OutlinedTextField(target, { target = it.take(60) }, label = { Text("我的目标好价（可选）") }, enabled = !busy)
                val label = if (item.kind == FoodShareKind.BAKERY) "加入采购清单" else "标记想买"
                Button(enabled = !busy && merchants != null && (matches.size <= 1 || matches.any { it.merchant.id == id }), onClick = {
                    val chosen = matches.singleOrNull()?.merchant?.id ?: id
                    save("已保存「${item.name}」") { container.wantSharedFood(item, chosen, target) }
                }) { Text(if (matches.isEmpty()) "新建商家并$label" else label) }
            }
        }
    }
    error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    TextButton(enabled = !busy, onClick = close) { Text("返回目录") }
}
