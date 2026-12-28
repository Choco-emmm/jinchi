package com.campuseats.ui.pantry

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.campuseats.CampusEatsApplication
import com.campuseats.core.Money
import com.campuseats.storage.MerchantProfile
import com.campuseats.storage.PantryItem
import com.campuseats.storage.PantryItemDraft
import com.campuseats.storage.PantryStorageType
import com.campuseats.storage.PantryZoneHistory
import com.campuseats.storage.SupplyMode
import com.campuseats.storage.expiryFromProducedOn
import com.campuseats.storage.roundedUnitPriceCents
import com.campuseats.ui.components.FoodArtPicker
import com.campuseats.ui.components.MerchantSelectorField
import com.campuseats.ui.components.foodArtInput
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.launch

@Composable
internal fun rememberPantryHistory(
    importItems: List<PantryItem>? = null,
): PantryZoneHistory? {
    val app = LocalContext.current.applicationContext as? CampusEatsApplication
        ?: return PantryZoneHistory(importItems.orEmpty(), PantryStorageType.physicalZones.toSet())
    val importing = importItems != null
    return remember(app, importing) {
        val container = app.container
        val history = combine(
            container.pantryRepository.observeAll(),
            container.pantrySpaceInflightService.observeSnapshot(),
        ) { items, snapshot ->
            PantryZoneHistory.from(items, snapshot.zones)
        }.catch {
            emit(PantryZoneHistory(emptyList(), PantryStorageType.physicalZones.toSet()))
        }
        if (importing) history.take(1) else history
    }.collectAsState(initial = null).value
}

/**
 * 批次入库 / 再次入库表单：生产日期与到期日解耦，可只记生产日期，
 * 也可由「生产日期 + 保质期（天 / 月）」自动推算到期日。
 *
 * [existing] 是现货批次的就地编辑：保存时沿用同一批次 ID。
 * [restockSource] 是历史耗尽批次的补货：只沿用商家 / 品名 / 单位 / 温区，
 * 生产 / 到期日期、参考价、备注与跟团订单来源引用一律不复制，保存后生成独立新批次。
 */
@Composable
fun PantryEditorDialog(
    existing: PantryItem?,
    merchants: List<MerchantProfile>,
    todayEpochDay: Int,
    onDismiss: () -> Unit,
    onSave: suspend (PantryItemDraft) -> Unit,
    initialMerchantId: String? = null,
    initialItemName: String? = null,
    onQuickCreateMerchant: (suspend (String, SupplyMode) -> String?)? = null,
    restockSource: PantryItem? = null,
    onDelete: (suspend () -> Unit)? = null,
    zoneHistory: PantryZoneHistory? = null,
) {
    val preset = existing ?: restockSource
    val isRestock = restockSource != null && existing == null
    var merchantId by remember { mutableStateOf(preset?.merchantId ?: initialMerchantId) }
    var sourceLabel by remember { mutableStateOf(if (isRestock) "" else existing?.sourceLabel.orEmpty()) }
    var itemName by remember { mutableStateOf(preset?.itemName ?: initialItemName.orEmpty()) }
    var quantityText by remember { mutableStateOf(existing?.quantity?.toString() ?: "1") }
    var purchasedQuantityText by remember { mutableStateOf(existing?.purchasedQuantity?.toString().orEmpty()) }
    var unit by remember { mutableStateOf(existing?.unit ?: restockSource?.unit ?: "份") }
    var selectedZone by remember { mutableStateOf<PantryStorageType?>(null) }
    val history = if (existing == null && selectedZone == null) zoneHistory ?: rememberPantryHistory() else null
    val storageType = selectedZone ?: existing?.storageType ?: if (history == null) {
        // 温区历史首帧还没到：补货先沿用原批次温区，不要先闪成冷藏再跳回去。
        restockSource?.storageType?.takeIf { it in PantryStorageType.physicalZones }
            ?: PantryStorageType.FRIDGE
    } else {
        restockSource?.takeIf { it.merchantId == merchantId && it.itemName.trim() == itemName.trim() }
            ?.storageType?.takeIf(history::usable)
            ?: history.zone(merchantId, itemName, sourceLabel)
            ?: history.defaultZone(PantryStorageType.FRIDGE)
    }
    var producedOn by remember { mutableStateOf(existing?.producedOnEpochDay) }
    var expiresOn by remember { mutableStateOf(existing?.expiresOnEpochDay) }
    var shelfLifeText by remember { mutableStateOf("") }
    var shelfLifeUnit by remember { mutableStateOf(ShelfLifeUnit.DAY) }
    var priceText by remember {
        mutableStateOf(
            existing?.referencePriceCents?.let { Money.formatYuanPlain(it) }.orEmpty(),
        )
    }
    var priceManuallyEdited by remember { mutableStateOf(false) }
    var reminderDaysText by remember {
        mutableStateOf(
            existing?.reminderDaysBefore?.toString()
                ?: PantryItem.DEFAULT_REMINDER_DAYS_BEFORE.toString(),
        )
    }
    var note by remember { mutableStateOf(existing?.note.orEmpty()) }
    var datePickerTarget by remember { mutableStateOf<PantryDateTarget?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    val shelfLifeAmount = shelfLifeText.trim().toIntOrNull()

    fun resolveExpiry(): Int? {
        val produced = producedOn ?: return expiresOn
        if (shelfLifeAmount != null && shelfLifeAmount > 0) {
            return expiryFromProducedOn(produced, shelfLifeAmount, shelfLifeUnit == ShelfLifeUnit.MONTH)
        }
        return expiresOn
    }

    fun save(draft: PantryItemDraft) {
        if (saving || deleting) return
        saving = true
        error = null
        scope.launch {
            try {
                onSave(draft)
            } catch (e: CancellationException) {
                throw e
            } catch (e: IllegalArgumentException) {
                error = e.message ?: "保存失败，请重试"
            } catch (_: Exception) {
                error = "保存失败，请重试"
            } finally {
                saving = false
            }
        }
    }

    fun submit() {
        val cleanedName = itemName.trim()
        val qty = quantityText.trim().toIntOrNull() ?: 0
        val purchasedQty = purchasedQuantityText.trim().toIntOrNull()
        val minPurchased = existing?.let { it.initialStockQuantity ?: it.quantity }
        val price = Money.parseYuanToCents(priceText)
        val reminderDays = reminderDaysText.trim().toIntOrNull()
            ?: PantryItem.DEFAULT_REMINDER_DAYS_BEFORE
        val boundMerchantId = merchantId?.trim()?.takeIf { it.isNotEmpty() }
        when {
            cleanedName.isEmpty() -> error = "请填写品名"
            qty <= 0 -> error = "数量需大于 0"
            existing != null &&
                (existing.purchasedQuantity != null || purchasedQuantityText.isNotBlank()) &&
                (purchasedQty == null || purchasedQty <= 0) -> error = "购买总份数需大于 0"
            existing != null && purchasedQty != null && minPurchased != null && purchasedQty < minPurchased ->
                error = "购买总份数不能少于原入库量"
            priceText.isNotBlank() && (price == null || price < 0) -> error = "请填写有效的参考单价"
            reminderDays !in 1..30 -> error = "提前提醒天数需在 1 到 30 之间"
            else -> save(
                PantryItemDraft(
                    id = existing?.id,
                    merchantId = boundMerchantId,
                    itemName = cleanedName,
                    quantity = qty,
                    unit = unit.trim().ifEmpty { "份" },
                    storageType = storageType,
                    producedOnEpochDay = producedOn,
                    expiresOnEpochDay = resolveExpiry(),
                    reminderDaysBefore = reminderDays,
                    referencePriceCents = price,
                    purchasedQuantity = if (existing != null) purchasedQty else null,
                    sourceOrderId = existing?.sourceOrderId,
                    note = note.trim().ifEmpty { null },
                    sourceLabel = if (boundMerchantId == null) {
                        sourceLabel.trim().ifEmpty { null }
                    } else {
                        null
                    },
                )
            )
        }
    }

    datePickerTarget?.let { target ->
        PantryDatePickerDialog(
            target = target,
            current = when (target) {
                PantryDateTarget.PRODUCED -> producedOn
                PantryDateTarget.EXPIRES -> expiresOn
            },
            todayEpochDay = todayEpochDay,
            confirmTag = "pantry_date_picker_confirm",
            onSelect = { selectedTarget, day ->
                when (selectedTarget) {
                    PantryDateTarget.PRODUCED -> producedOn = day
                    PantryDateTarget.EXPIRES -> expiresOn = day
                }
            },
            onDismiss = { datePickerTarget = null },
        )
    }

    AlertDialog(
        properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false),
        modifier = Modifier.fillMaxWidth(0.92f),
        onDismissRequest = { if (!saving && !deleting) onDismiss() },
        title = {
            Column {
                Text(
                    text = when {
                        existing != null -> "编辑现货"
                        isRestock -> "补货入库"
                        else -> "囤货入库"
                    },
                    modifier = Modifier.testTag("pantry_editor_title"),
                )
                error?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 520.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (existing != null) {
                    if (merchantId == existing.merchantId && itemName == existing.itemName) {
                        FoodArtPicker(existing.foodArtInput())
                    }
                    Text(
                        if (existing.initialStockQuantity == null) {
                            "原入库量未知 · 升级后已消耗 ${existing.consumedQuantity}"
                        } else {
                            "原入库 ${existing.initialStockQuantity} · 已消耗 ${existing.consumedQuantity}"
                        },
                        style = MaterialTheme.typography.titleSmall,
                    )
                    Text(
                        buildString {
                            if (existing.sourceOrderId != null) append("已关联跟团订单，修改只影响本批现货。")
                            append("原入库量与已消耗历史只读，这里可校正余量与资料。")
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                MerchantSelectorField(
                    merchants = merchants,
                    selectedMerchantId = merchantId,
                    label = "归属商家（可选）",
                    onSelect = { merchantId = it },
                    quickCreate = onQuickCreateMerchant,
                    tagPrefix = "pantry_merchant",
                )
                PantryPrivateSourceSection(
                    merchantId = merchantId,
                    sourceLabel = sourceLabel,
                    onMerchantClear = { merchantId = null },
                    onSourceLabelChange = { sourceLabel = it },
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedTextField(
                        value = itemName,
                        onValueChange = { itemName = it; error = null },
                        label = { Text("品名") },
                        maxLines = 3,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("pantry_name_input"),
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = quantityText,
                        onValueChange = { quantityText = it; error = null },
                        label = { Text(if (existing == null) "数量" else "剩余数量") },
                        singleLine = true,
                        modifier = Modifier.weight(1.4f).testTag("pantry_quantity_input"),
                    )
                    OutlinedTextField(
                        value = unit,
                        onValueChange = { unit = it },
                        label = { Text("单位") },
                        singleLine = true,
                        modifier = Modifier.weight(1f).testTag("pantry_unit_input"),
                    )
                }
                if (existing != null) {
                    OutlinedTextField(
                        value = purchasedQuantityText,
                        onValueChange = { raw ->
                            val digits = raw.filter(Char::isDigit)
                            purchasedQuantityText = digits
                            if (!priceManuallyEdited) {
                                val qty = digits.toIntOrNull()
                                val paid = existing?.allocatedPaidCents
                                if (qty != null && qty > 0 && paid != null) {
                                    priceText = Money.formatYuanPlain(roundedUnitPriceCents(paid, qty))
                                }
                            }
                            error = null
                        },
                        label = {
                            Text(if (existing.purchasedQuantity == null) "购买总份数（选填）" else "购买总份数")
                        },
                        supportingText = {
                            Text("整单买入份数（用于折算单价，不改原入库量）")
                        },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("pantry_purchased_quantity_input"),
                    )
                }
                Text("存放方式", style = MaterialTheme.typography.labelMedium)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PantryStorageType.entries.forEach { option ->
                        FilterChip(
                            selected = storageType == option,
                            onClick = { selectedZone = option },
                            label = { Text(option.displayName) },
                            modifier = Modifier.testTag("pantry_storage_${option.name}"),
                        )
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PantryDateButton(
                        label = "生产日期",
                        epochDay = producedOn,
                        onClick = { datePickerTarget = PantryDateTarget.PRODUCED },
                        onClear = { producedOn = null },
                        tag = "pantry_produced_button",
                        clearTag = "pantry_produced_clear",
                        modifier = Modifier.weight(1f),
                    )
                    PantryDateButton(
                        label = "到期日",
                        epochDay = expiresOn,
                        onClick = { datePickerTarget = PantryDateTarget.EXPIRES },
                        onClear = { expiresOn = null },
                        tag = "pantry_expires_button",
                        clearTag = "pantry_expires_clear",
                        modifier = Modifier.weight(1f),
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedTextField(
                        value = shelfLifeText,
                        onValueChange = { shelfLifeText = it },
                        label = { Text("保质期（选填，按生产日期推算）") },
                        singleLine = true,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("pantry_shelf_life_input"),
                    )
                    ShelfLifeUnit.entries.forEach { unit ->
                        FilterChip(
                            selected = shelfLifeUnit == unit,
                            onClick = { shelfLifeUnit = unit },
                            label = { Text(unit.displayName) },
                            modifier = Modifier.testTag("pantry_shelf_unit_${unit.name}"),
                        )
                    }
                }
                OutlinedTextField(
                    value = reminderDaysText,
                    onValueChange = { reminderDaysText = it; error = null },
                    label = { Text("提前提醒天数（默认 7 天）") },
                    singleLine = true,
                    modifier = Modifier
                        .width(180.dp)
                        .testTag("pantry_reminder_days_input"),
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedTextField(
                        value = priceText,
                        onValueChange = { priceText = it; priceManuallyEdited = true; error = null },
                        label = { Text("参考单价（选填，元）") },
                        supportingText = existing?.allocatedPaidCents?.let { paid ->
                            {
                                Text(
                                    "按实付 ${Money.formatYuan(paid)} ÷ 购买总份数折算；改购买总份数会自动重算，也可手动改",
                                    modifier = Modifier.testTag("pantry_price_derived_hint"),
                                )
                            }
                        },
                        singleLine = true,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("pantry_price_input"),
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedTextField(
                        value = note,
                        onValueChange = { note = it },
                        label = { Text("备注（选填）") },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("pantry_note_input"),
                    )
                }
                if (existing != null && onDelete != null) {
                    if (!confirmDelete) {
                        TextButton(
                            onClick = { confirmDelete = true; error = null },
                            enabled = !saving && !deleting,
                            modifier = Modifier.testTag("pantry_delete_button"),
                        ) {
                            Text("删除这批现货", color = MaterialTheme.colorScheme.error)
                        }
                    } else {
                        Text(
                            "删除后本批现货与消耗记录无法恢复；同截图多件商品需全删后才能重扫。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TextButton(
                                onClick = {
                                    if (deleting) return@TextButton
                                    deleting = true
                                    error = null
                                    scope.launch {
                                        try {
                                            onDelete()
                                            onDismiss()
                                        } catch (e: CancellationException) {
                                            throw e
                                        } catch (e: IllegalArgumentException) {
                                            error = e.message ?: "删除失败，请重试"
                                        } catch (_: Exception) {
                                            error = "删除失败，请重试"
                                        } finally {
                                            deleting = false
                                        }
                                    }
                                },
                                enabled = !saving && !deleting,
                                modifier = Modifier.testTag("pantry_delete_confirm"),
                            ) {
                                Text(if (deleting) "删除中…" else "确认删除", color = MaterialTheme.colorScheme.error)
                            }
                            TextButton(
                                onClick = { confirmDelete = false },
                                enabled = !deleting,
                                modifier = Modifier.testTag("pantry_delete_cancel"),
                            ) { Text("取消") }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = ::submit, enabled = !saving && !deleting, modifier = Modifier.testTag("pantry_save_button")) {
                Text(if (saving) "保存中…" else "保存")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !saving && !deleting, modifier = Modifier.testTag("pantry_cancel_button")) {
                Text("取消")
            }
        },
    )
}

/**
 * 无商家私人来源选择区块：仅当条目未绑定商家时展示可选的来源说明输入项；
 * 绑定商家时隐藏来源说明，表单保存时一并置空。
 */
@Composable
internal fun PantryPrivateSourceSection(
    merchantId: String?,
    sourceLabel: String,
    onMerchantClear: () -> Unit,
    onSourceLabelChange: (String) -> Unit,
) {
    FilterChip(
        selected = merchantId == null,
        onClick = onMerchantClear,
        label = { Text("无商家 / 私人来源") },
        modifier = Modifier.testTag("pantry_private_source_chip"),
    )
    if (merchantId == null) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedTextField(
                value = sourceLabel,
                onValueChange = onSourceLabelChange,
                label = { Text("来源说明（选填，如老家寄的）") },
                singleLine = true,
                modifier = Modifier
                    .weight(1f)
                    .testTag("pantry_source_label_input"),
            )
        }
    }
}

private enum class ShelfLifeUnit(val displayName: String) { DAY("天"), MONTH("月") }
