package com.campuseats.ui.merchant

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import com.campuseats.campus.CampusListService
import com.campuseats.campus.CampusServiceError
import com.campuseats.campus.submitFeedback
import com.campuseats.storage.db.CatalogImport
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** 商家详情里的清单反馈入口：只面向具体清单/商家的作者，不进入公开评论或管理员举报。 */
@Composable
internal fun MerchantFeedbackSection(
    imports: List<CatalogImport>,
    service: CampusListService,
    showMessage: (String) -> Unit,
) {
    if (imports.isEmpty()) return
    val targets = remember(imports) { imports.distinctBy { it.workId to it.entryId } }
    var open by remember(imports) { mutableStateOf(false) }
    var selected by remember(imports) { mutableStateOf(if (targets.size == 1) targets.single() else null) }
    var kind by remember { mutableStateOf("correction") }
    var message by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    val active = selected ?: targets.singleOrNull()

    OutlinedButton(
        onClick = {
            if (targets.size > 1) selected = null
            error = ""
            open = true
        },
        modifier = Modifier.fillMaxWidth().testTag("merchant_feedback_open"),
    ) { Text("向清单作者反馈") }
    Text(
        if (targets.size > 1) "这家商家来自 ${targets.size} 份清单，反馈前可选择清单作者。"
        else "纠错或补充会私信发给《${targets.first().name}》的作者，不公开展示。",
        style = MaterialTheme.typography.bodySmall,
    )

    if (open) {
        AlertDialog(
            onDismissRequest = { if (!busy) open = false },
            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp),
            properties = DialogProperties(usePlatformDefaultWidth = false),
            title = { Text("向清单作者反馈") },
            text = {
                Column(
                    Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (targets.size == 1) {
                        Text("反馈给《${targets.single().name}》· ${targets.single().author.ifBlank { "匿名作者" }}")
                    } else {
                        Text("这家商家来自多份清单，请选择要反馈的清单与作者：")
                        targets.forEach { target ->
                            val checked = selected?.let { it.workId == target.workId && it.entryId == target.entryId } == true
                            Row(
                                modifier = Modifier.fillMaxWidth()
                                    .selectable(
                                        selected = checked,
                                        role = Role.RadioButton,
                                        onClick = { if (!busy) selected = target },
                                    )
                                    .testTag("feedback_target_${target.workId}"),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                RadioButton(selected = checked, onClick = null)
                                Column {
                                    Text("《${target.name}》")
                                    Text(
                                        "作者：${target.author.ifBlank { "匿名作者" }} · 第 ${target.contentVersion} 版",
                                        style = MaterialTheme.typography.bodySmall,
                                    )
                                }
                            }
                        }
                        active?.let {
                            Text(
                                "将反馈给《${it.name}》· ${it.author.ifBlank { "匿名作者" }}",
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = kind == "correction",
                            onClick = { if (!busy) kind = "correction" },
                            label = { Text("资料有误") },
                            modifier = Modifier.testTag("feedback_kind_correction"),
                        )
                        FilterChip(
                            selected = kind == "supplement",
                            onClick = { if (!busy) kind = "supplement" },
                            label = { Text("补充资料") },
                            modifier = Modifier.testTag("feedback_kind_supplement"),
                        )
                    }
                    OutlinedTextField(
                        value = message,
                        onValueChange = { message = it.take(500) },
                        label = { Text("纠错或补充内容") },
                        enabled = !busy,
                        minLines = 3,
                        modifier = Modifier.fillMaxWidth().testTag("feedback_message"),
                    )
                    Text(
                        "反馈只发给所选清单的作者，不会公开展示，也不会进入管理员举报流程。你不需要填写个人信息，也看不到作者的登录邮箱。",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    if (error.isNotBlank()) Text(error, color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { open = false }, enabled = !busy) { Text("取消") }
            },
            confirmButton = {
                Button(
                    enabled = !busy && active != null && message.isNotBlank(),
                    modifier = Modifier.testTag("feedback_submit"),
                    onClick = {
                        val target = active ?: return@Button
                        if (busy) return@Button
                        busy = true
                        error = ""
                        scope.launch {
                            try {
                                service.submitFeedback(
                                    target.workId, target.entryId, message.trim(), kind,
                                )
                                open = false
                                message = ""
                                error = ""
                                showMessage("已发送给《${target.name}》作者")
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                error = when ((e as? CampusServiceError)?.status) {
                                    404 -> "该清单或商家已更新，请刷新后重试。"
                                    400 -> "请填写 1–500 字的反馈内容。"
                                    else -> "发送失败，请检查网络后重试。"
                                }
                            } finally {
                                busy = false
                            }
                        }
                    },
                ) { Text(if (busy) "发送中…" else "发送反馈") }
            },
        )
    }
}