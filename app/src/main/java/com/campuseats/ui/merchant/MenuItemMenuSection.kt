package com.campuseats.ui.merchant

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.campuseats.core.AppContainer
import com.campuseats.core.Money
import com.campuseats.storage.MenuItem
import com.campuseats.storage.MenuItemDraft
import com.campuseats.storage.MenuItemEntry
import com.campuseats.storage.SupplyMode
import com.campuseats.storage.menuSectionTitle
import com.campuseats.storage.menuItemLabel
import kotlinx.coroutines.launch

/**
 * 商家结构化菜单分区（#560 / ADR-0031）：列出该商家单品档案，
 * 用词按供给形态在「菜品 / 商品」之间切换；无菜单时空态 + 添加入口，不阻塞其它分区。
 */
@Composable
fun MenuItemMenuHost(
    container: AppContainer,
    merchantId: String,
    supplyMode: SupplyMode,
    onOpenItem: (String) -> Unit,
    onMessage: (String) -> Unit,
) {
    val menuItems by remember(merchantId) {
        container.menuItemRepository.observeMenu(merchantId)
    }.collectAsState(initial = emptyList())
    var showEditor by remember { mutableStateOf(false) }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "${supplyMode.menuSectionTitle()}档案（${menuItems.size}）",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
            )
            FilledTonalButton(
                onClick = { showEditor = true },
                modifier = Modifier.testTag("menu_item_add_button"),
            ) {
                Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.padding(0.dp))
                Text("添加${supplyMode.menuItemLabel()}")
            }
        }

        if (menuItems.isEmpty()) {
            Card(
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = "还没有登记${supplyMode.menuItemLabel()}，可点上方添加；没有菜单也不影响浏览与记餐。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(14.dp),
                )
            }
        } else {
            menuItems.forEachIndexed { index, entry ->
                MenuItemCard(
                    entry = entry,
                    label = supplyMode.menuItemLabel(),
                    onClick = { onOpenItem(entry.item.id) },
                    testTag = "menu_item_entry_$index",
                )
            }
        }
    }

    if (showEditor) {
        MenuItemEditorDialog(
            container = container,
            merchantId = merchantId,
            onDismiss = { showEditor = false },
            onSaved = { id ->
                showEditor = false
                onOpenItem(id)
            },
            onMessage = onMessage,
        )
    }
}

@Composable
private fun MenuItemCard(
    entry: MenuItemEntry,
    label: String,
    onClick: () -> Unit,
    testTag: String,
) {
    Card(
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .testTag(testTag),
    ) {
        Row(
            modifier = Modifier.padding(14.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(entry.item.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                val meta = buildList {
                    if (entry.item.aliases.isNotEmpty()) add("别名：${entry.item.aliases.joinToString("、")}")
                    if (entry.variants.isNotEmpty()) add("${entry.variants.size} 种规格")
                }
                if (meta.isNotEmpty()) {
                    Text(meta.joinToString(" · "), style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                val price = entry.item.referencePriceCents
                Text(
                    text = if (price != null) "参考价 ${Money.formatYuan(price)}" else "参考价未填",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Icon(
                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = "查看$label",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** 新增单品表单：提交前在同商家内找相似，提示「使用已有」或「仍然新建」，不自动合并。 */
@Composable
private fun MenuItemEditorDialog(
    container: AppContainer,
    merchantId: String,
    onDismiss: () -> Unit,
    onSaved: (String) -> Unit,
    onMessage: (String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var name by remember { mutableStateOf("") }
    var aliasInput by remember { mutableStateOf("") }
    var priceText by remember { mutableStateOf("") }
    var similar by remember { mutableStateOf<List<MenuItem>>(emptyList()) }
    var pickedExistingId by remember { mutableStateOf<String?>(null) }

    fun searchSimilar(currentName: String, currentAlias: String) {
        pickedExistingId = null
        if (currentName.isBlank()) {
            similar = emptyList()
            return
        }
        scope.launch {
            similar = container.menuItemRepository.findSimilar(
                merchantId,
                currentName,
                listOf(currentAlias),
            )
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("添加单品") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = {
                        name = it
                        searchSimilar(it, aliasInput)
                    },
                    label = { Text("名称 *") },
                    singleLine = true,
                    modifier = Modifier.testTag("menu_item_name"),
                )
                OutlinedTextField(
                    value = aliasInput,
                    onValueChange = {
                        aliasInput = it
                        searchSimilar(name, it)
                    },
                    label = { Text("别名（选填，顿号分隔）") },
                    singleLine = true,
                    modifier = Modifier.testTag("menu_item_alias"),
                )
                OutlinedTextField(
                    value = priceText,
                    onValueChange = { priceText = it },
                    label = { Text("参考价（元，选填）") },
                    singleLine = true,
                    modifier = Modifier.testTag("menu_item_price"),
                )
                if (similar.isNotEmpty()) {
                    Text("同商家已有相似单品：", style = MaterialTheme.typography.bodyMedium)
                    similar.forEach { candidate ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(candidate.name, style = MaterialTheme.typography.titleSmall)
                            TextButton(
                                onClick = { pickedExistingId = candidate.id },
                                modifier = Modifier.testTag("menu_item_use_existing_${candidate.id}"),
                            ) { Text("使用已有") }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    if (name.isBlank()) return@TextButton
                    scope.launch {
                        val existing = pickedExistingId
                        if (existing != null) {
                            onSaved(existing)
                            return@launch
                        }
                        val priceCents = priceText.trim().toDoubleOrNull()?.let { (it * 100).toLong() }
                        val entry = container.menuItemRepository.upsert(
                            MenuItemDraft(
                                merchantId = merchantId,
                                name = name.trim(),
                                aliases = aliasInput.split("、", ",", "，").map { it.trim() }.filter { it.isNotEmpty() },
                                referencePriceCents = priceCents,
                            ),
                        )
                        onSaved(entry.item.id)
                    }
                },
                modifier = Modifier.testTag("menu_item_save"),
            ) { Text("仍然新建") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        },
    )
}
