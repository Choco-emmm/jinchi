package com.campuseats.ui.merchant

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.compose.foundation.Image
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
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.unit.dp
import com.campuseats.core.ExternalLaunchPort
import com.campuseats.core.LaunchAttemptResult
import com.campuseats.core.PlatformPackages
import com.campuseats.storage.ContactQrImage
import com.campuseats.storage.MerchantContact
import com.campuseats.storage.MerchantContactRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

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
    var viewing by remember(merchantId) { mutableStateOf<String?>(null) }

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
                Text("在微信添加好友，按入群说明请求邀请。今吃不会自动绑定发团来源。")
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
                            Text("入群说明", style = MaterialTheme.typography.labelLarge)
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
                            if (contact.qrBase64.isNotBlank()) {
                                TextButton(onClick = { viewing = contact.qrBase64 }) { Text("查看二维码") }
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
            text = { Text("保留商家、其他联系人和已绑定的发团来源。") },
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
    viewing?.let { qr ->
        AlertDialog(
            onDismissRequest = { viewing = null },
            title = { Text("联系人二维码") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    ContactQrPreview(qr)
                    Text("可截屏后在微信「扫一扫」中选择相册图片。")
                }
            },
            confirmButton = { TextButton(onClick = { viewing = null }) { Text("关闭") } },
        )
    }
}

@Composable
private fun ContactEditor(original: MerchantContact, onDismiss: () -> Unit, onSave: suspend (MerchantContact) -> Unit) {
    var draft by remember { mutableStateOf(original) }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val resolver = LocalContext.current.contentResolver
    val picker = rememberLauncherForActivityResult(PickVisualMedia()) { uri ->
        if (uri != null) scope.launch {
            busy = true
            error = null
            try {
                val qr = withContext(Dispatchers.IO) { ContactQrImage.read(resolver, uri) }
                draft = draft.copy(qrBase64 = qr)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                error = "图片无法读取或过大，请裁剪后重试"
            } finally {
                busy = false
            }
        }
    }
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
                Text("至少填写一项。联系方式不会用于 AI 推荐。")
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
                    Modifier.testTag("contact_join"), label = { Text("入群说明") },
                )
                Text("请仅选择联系人二维码，先裁掉私聊等无关内容。", style = MaterialTheme.typography.bodySmall)
                if (draft.qrBase64.isNotEmpty()) {
                    ContactQrPreview(draft.qrBase64)
                    TextButton(onClick = { draft = draft.copy(qrBase64 = "") }, enabled = !busy) { Text("移除二维码") }
                }
                TextButton(
                    onClick = { picker.launch(PickVisualMediaRequest(PickVisualMedia.ImageOnly)) },
                    enabled = !busy,
                ) { Text(if (draft.qrBase64.isEmpty()) "选择二维码" else "更换二维码") }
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

@Composable
internal fun ContactQrPreview(encoded: String) {
    val image by produceState<android.graphics.Bitmap?>(null, encoded) {
        value = withContext(Dispatchers.Default) { ContactQrImage.decode(encoded) }
    }
    image?.let {
        Image(it.asImageBitmap(), contentDescription = "联系人二维码", modifier = Modifier.fillMaxWidth())
    } ?: Text("若二维码未显示，请重新选择图片")
}
