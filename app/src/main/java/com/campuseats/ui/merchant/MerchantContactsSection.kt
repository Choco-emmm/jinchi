package com.campuseats.ui.merchant

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.unit.dp
import com.campuseats.core.ExternalLaunchPort
import com.campuseats.core.LaunchAttemptResult
import com.campuseats.core.PlatformPackages
import com.campuseats.storage.MerchantContact
import com.campuseats.storage.MerchantContactRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun MerchantContactsSection(
    merchantId: String,
    repository: MerchantContactRepository,
    launcher: ExternalLaunchPort,
    showMessage: (String) -> Unit,
    onContactsChanged: () -> Unit = {},
    onOpenContactReport: () -> Unit = {},
) {
    val contacts by remember(repository, merchantId) {
        repository.observeForMerchant(merchantId)
    }.collectAsState(initial = emptyList())
    val scope = rememberCoroutineScope()
    var expanded by remember(merchantId) { mutableStateOf(false) }
    var editing by remember(merchantId) { mutableStateOf<MerchantContact?>(null) }
    var removing by remember(merchantId) { mutableStateOf<MerchantContact?>(null) }

    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("商家联系方式", style = MaterialTheme.typography.titleMedium)
            if (contacts.isEmpty()) Text("暂无联系人", style = MaterialTheme.typography.bodyMedium)
            FlowRow {
                if (contacts.isNotEmpty() && !expanded) {
                    TextButton(onClick = { expanded = true }) { Text("查看联系人（${contacts.size}）") }
                }
                TextButton(onClick = { editing = MerchantContact(merchantId) }) { Text("添加联系人") }
            }
            if (expanded && contacts.isNotEmpty()) {
                Text("本机填写的微信号、电话和说明会随你发布的关联食单公开。")
                contacts.forEachIndexed { index, contact ->
                    key(contact.id) {
                        HorizontalDivider()
                        Text("联系人 ${index + 1}", style = MaterialTheme.typography.titleSmall)
                        Text(
                            contact.provenanceLabel(),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (contact.wechatId.isNotBlank()) Text("微信号  ${contact.wechatId}")
                        if (contact.phone.isNotBlank()) Text("电话  ${contact.phone}")
                        if (contact.joinInstructions.isNotBlank()) {
                            Text("文字说明", style = MaterialTheme.typography.labelLarge)
                            Text(contact.joinInstructions)
                        }
                        FlowRow {
                            if (contact.wechatId.isNotBlank()) {
                                TextButton(onClick = {
                                    launcher.copyToClipboard("微信号", contact.wechatId)
                                    showMessage("已复制微信号")
                                }) { Text("复制微信号") }
                            }
                            if (contact.phone.isNotBlank()) {
                                TextButton(onClick = {
                                    launcher.copyToClipboard("电话", contact.phone)
                                    showMessage("已复制电话")
                                }) { Text("复制电话") }
                            }
                            TextButton(onClick = { editing = contact }) { Text("编辑联系人") }
                            TextButton(onClick = { removing = contact }) { Text("移除联系人") }
                            TextButton(
                                onClick = onOpenContactReport,
                                modifier = Modifier.testTag("contact_report_${contact.id}"),
                            ) { Text("举报联系方式") }
                        }
                    }
                }
                HorizontalDivider()
                FlowRow {
                    TextButton(onClick = {
                        if (launcher.launchApp(PlatformPackages.WECHAT) != LaunchAttemptResult.LAUNCHED) {
                            showMessage("无法打开微信，请安装后手动打开")
                        }
                    }) { Text("打开微信") }
                    TextButton(onClick = { expanded = false }) { Text("先跳过") }
                }
            }
        }
    }
    editing?.let { original ->
        ContactEditor(original, onDismiss = { editing = null }) { contact ->
            repository.save(contact)
            expanded = true
            editing = null
            onContactsChanged()
        }
    }
    removing?.let { contact ->
        AlertDialog(
            onDismissRequest = { removing = null },
            title = { Text("移除这位联系人？") },
            text = { Text("同步成功后，你已发布的关联食单也会移除这条联系方式。") },
            confirmButton = {
                TextButton(onClick = {
                    removing = null
                    scope.launch {
                        try {
                            repository.remove(merchantId, contact.id)
                            onContactsChanged()
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            showMessage("移除失败，请重试")
                        }
                    }
                }) { Text("确认移除") }
            },
            dismissButton = { TextButton(onClick = { removing = null }) { Text("取消") } },
        )
    }
}

@Composable
private fun ContactEditor(original: MerchantContact, onDismiss: () -> Unit, onSave: suspend (MerchantContact) -> Unit) {
    var draft by remember { mutableStateOf(original.copy(qrBase64 = "")) }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        // Give the dialog an explicit bounded width so OutlinedTextField does not oscillate in dialog measurement.
        modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp),
        properties = DialogProperties(usePlatformDefaultWidth = false),
        title = { Text(if (original.isEmpty()) "新增联系人" else "修改联系人") },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    if (original.sourceLabel.isNullOrBlank()) "至少填写一项。保存后会同步到你已公开的关联食单。"
                    else "这条联系方式来自导入，修改后仅保存在本机。",
                )
                OutlinedTextField(
                    draft.wechatId, { draft = draft.copy(wechatId = it.take(128)) },
                    Modifier.testTag("contact_wechat"), label = { Text("微信号") }, singleLine = true,
                )
                OutlinedTextField(
                    draft.phone, { draft = draft.copy(phone = it.take(64)) },
                    Modifier.testTag("contact_phone"), label = { Text("电话") }, singleLine = true,
                )
                OutlinedTextField(
                    draft.joinInstructions, { draft = draft.copy(joinInstructions = it.take(4096)) },
                    Modifier.testTag("contact_join"), label = { Text("文字说明") },
                )
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            TextButton(
                enabled = !busy && !draft.isEmpty(),
                onClick = {
                    busy = true
                    scope.launch {
                        try {
                            onSave(draft.copy(
                                wechatId = draft.wechatId.trim(),
                                phone = draft.phone.trim(),
                                joinInstructions = draft.joinInstructions.trim(),
                                qrBase64 = "",
                            ))
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            error = "保存失败，请重试"
                            busy = false
                        }
                    }
                },
            ) { Text("保存联系人") }
        },
        dismissButton = { TextButton(onClick = onDismiss, enabled = !busy) { Text("取消") } },
    )
}