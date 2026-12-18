package com.campuseats.ui.settings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.campuseats.storage.BookingRepeat
import com.campuseats.storage.BookingWindowRule
import com.campuseats.storage.SupplyMode
import com.campuseats.storage.backup.RulePack
import com.campuseats.storage.backup.RulePackCatalog
import com.campuseats.storage.backup.RulePackMerchant
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RulePackExportScreen(
    catalog: RulePackCatalog,
    onCancel: () -> Unit,
    onSave: (RulePack) -> Unit,
    onShare: (RulePack) -> Unit,
    busy: Boolean = false,
) {
    var name by remember { mutableStateOf("") }
    var author by remember { mutableStateOf("") }
    var note by remember { mutableStateOf("") }
    var selected by remember { mutableStateOf(emptySet<String>()) }
    var points by remember { mutableStateOf(emptyMap<String, Set<String>>()) }
    var preview by remember { mutableStateOf<RulePack?>(null) }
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
                title = { Text(if (pack == null) "同校规则包" else "核对公开内容", style = MaterialTheme.typography.titleMedium) },
                navigationIcon = {
                    IconButton(enabled = !busy, onClick = back) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
            )
        },
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).imePadding()
                .verticalScroll(if (pack == null) selectionScroll else rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (pack == null) {
                Text("只勾选想分享的商家。公开取餐点需单独勾选，只分享地点名。")
                OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), label = { Text("包名（选填）") })
                OutlinedTextField(author, { author = it }, Modifier.fillMaxWidth().testTag("pack_author"),
                    label = { Text("署名（选填）") })
                OutlinedTextField(note, { note = it }, Modifier.fillMaxWidth(), label = { Text("备注（选填）") })
                Text("已选 ${selected.size} 家商家", style = MaterialTheme.typography.titleSmall)
                if (catalog.choices.isEmpty()) Text("暂无可分享的商家，请先添加商家。")
                catalog.choices.forEach { choice ->
                    val id = choice.id
                    val checked = id in selected
                    PackCheckbox(choice.merchant.name, checked) {
                        selected = if (it) selected + id else selected - id
                        if (!it) points = points - id
                    }
                    if (checked && choice.availablePoints.isNotEmpty()) {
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
                }
                Button(
                    onClick = { preview = catalog.preview(selected, points, name, author, note) },
                    enabled = selected.isNotEmpty(),
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("预览规则包") }
                TextButton(onClick = onCancel, modifier = Modifier.fillMaxWidth()) { Text("取消") }
            } else {
                val date = Instant.ofEpochMilli(pack.updatedAtEpochMillis).atZone(ZoneId.systemDefault())
                Text(pack.name ?: "同校规则包", style = MaterialTheme.typography.titleLarge)
                Text("共 ${pack.merchants.size} 家商家 · 更新时间 ${date.format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"))}")
                pack.author?.let { Text("署名 $it") }
                pack.note?.let { Text("备注 $it") }
                Text("请核对群名、说明、词表和外链，确保没有私人信息。参考群名不会绑定发团来源。")
                pack.merchants.forEach { PublicMerchantCard(it) }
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
}

@Composable
private fun PackCheckbox(label: String, checked: Boolean, change: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().toggleable(checked, role = Role.Checkbox, onValueChange = change).padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Checkbox(checked, onCheckedChange = null)
        Text(label)
    }
}

@Composable
private fun PublicMerchantCard(shop: RulePackMerchant) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(shop.name, style = MaterialTheme.typography.titleMedium)
            Text(SupplyMode.fromCode(shop.supplyMode).displayName)
            PublicList("别名", shop.aliases)
            PublicList("分组", shop.groups)
            shop.channels.forEach {
                Text(listOf(it.platform.displayName, it.label, it.rawTarget).filter(String::isNotBlank).distinct().joinToString(" · "))
            }
            shop.ruleNote?.let { Text("发团规律说明 $it") }
            shop.bookingWindowRules.forEach {
                Text("${it.repeatLabel()} · ${it.describeRule()}")
            }
            PublicList("公开取餐点", shop.pickupPoints)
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
