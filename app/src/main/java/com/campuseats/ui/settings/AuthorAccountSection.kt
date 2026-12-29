package com.campuseats.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.campuseats.campus.CampusServiceError
import com.campuseats.campus.PublicAuthorInfo
import com.campuseats.campus.publicAuthorInfo
import kotlinx.serialization.json.buildJsonObject
import com.campuseats.core.AppContainer
import com.campuseats.ui.home.ProfileEntryCard
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
fun AuthorAccountSection(
    container: AppContainer,
    requestLogin: Boolean = false,
    onLoginClosed: () -> Unit = {},
) {
    val account = container.authorAccount
    val author by account.author.collectAsState()
    val scope = rememberCoroutineScope()
    var open by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    var restoreFailed by remember { mutableStateOf(false) }

    suspend fun runAction(success: String, task: suspend () -> Unit) {
        if (busy) return
        busy = true
        message = ""
        try {
            task()
            message = success
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            message = when ((failure as? CampusServiceError)?.reason) {
                "unconfigured" -> "尚未配置食单服务，可继续以访客身份使用。"
                "invalid_email" -> "请检查邮箱地址。"
                "invalid_code" -> "验证码错误或已过期，请重试或重新发送。"
                "invalid_profile" -> "请缩短简介或地点，去掉联系方式和特殊符号。"
                "invalid_nickname" -> "请用 1 到 24 个字，避免邮箱、连续长数字或特殊符号。"
                "wait" -> "请在上次发送 1 分钟后重试。"
                "login_required" -> "登录已失效，请重新登录。"
                else -> "暂时无法连接食单服务，请稍后重试。"
            }
        } finally {
            busy = false
        }
    }

    suspend fun restore() {
        runAction("") {
            restoreFailed = true
            account.restore()
            restoreFailed = false
        }
    }

    LaunchedEffect(account) {
        // 已恢复的会话在本次进程内保持有效，避免每次进入创作中心都把作者状态清空再拉回，
        // 造成内容区反复卸载重载和并发请求。令牌失效时服务端 401 会走 forget 退回访客。
        if (account.author.value == null) restore()
    }
    ProfileEntryCard(
        title = "食单作者账号",
        description = author?.nickname ?: if (restoreFailed) "点击重试登录" else "邮箱登录投稿 · 访客可制作和私发",
        tag = "author_account",
        onClick = { open = true },
    )
    if (!open && !requestLogin) return
    val active = author
    fun close() {
        onLoginClosed()
        open = false
        if (!restoreFailed) message = ""
    }
    AlertDialog(
        onDismissRequest = { close() },
        title = { Text(if (active == null) "食单作者登录" else "食单作者资料") },
        confirmButton = { TextButton(onClick = { close() }) { Text("关闭") } },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (active == null) {
                    var email by remember { mutableStateOf("") }
                    var code by remember { mutableStateOf("") }
                    Text("首次验证后自动注册。邮箱仅供登录与通知，公开署名使用昵称。登录不会上传商家库、消费记录或食单草稿。")
                    if (restoreFailed) {
                        TextButton(onClick = { scope.launch { restore() } }, enabled = !busy) {
                            Text("重试恢复登录")
                        }
                    }
                    OutlinedTextField(
                        value = email,
                        onValueChange = {
                            email = it
                            code = ""
                        },
                        label = { Text("邮箱") },
                        modifier = Modifier.fillMaxWidth().testTag("author_email"),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                        singleLine = true,
                        enabled = !busy,
                    )
                    TextButton(
                        onClick = { scope.launch { runAction("验证码已发送，10 分钟内有效。") { account.sendCode(email) } } },
                        enabled = email.isNotBlank() && !busy,
                    ) { Text("发送验证码") }
                    OutlinedTextField(
                        value = code,
                        onValueChange = { code = it.filter(Char::isDigit).take(6) },
                        label = { Text("6 位验证码") },
                        modifier = Modifier.fillMaxWidth().testTag("author_code"),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        enabled = !busy,
                    )
                    Button(
                        onClick = {
                            scope.launch {
                                runAction("") {
                                    restoreFailed = false
                                    account.login(email, code)
                                    if (requestLogin) close()
                                }
                            }
                        },
                        enabled = !busy && code.length == 6 && email.isNotBlank(),
                    ) { Text("注册或登录") }
                } else {
                    var nickname by remember(active) { mutableStateOf(active.nickname) }
                    OutlinedTextField(
                        value = nickname,
                        onValueChange = { nickname = it },
                        label = { Text("公开昵称") },
                        modifier = Modifier.fillMaxWidth().testTag("author_nickname"),
                        singleLine = true,
                        enabled = !busy,
                    )
                    Button(
                        onClick = { scope.launch { runAction("昵称已保存") { account.rename(active.id, nickname) } } },
                        enabled = !busy && nickname.isNotBlank() && nickname.trim() != active.nickname,
                    ) { Text("保存昵称") }
                    var info by remember(active.id) { mutableStateOf<PublicAuthorInfo?>(null) }
                    if (info == null) {
                        TextButton(enabled = !busy, onClick = {
                            scope.launch { runAction("") {
                                info = account.post(active.id, "auth/profile", buildJsonObject {}).publicAuthorInfo()
                            } }
                        }) { Text("编辑公开简介与地点") }
                    }
                    info?.let { profile ->
                        Text("以下内容将在作者主页公开，均可留空。", style = MaterialTheme.typography.bodySmall)
                        OutlinedTextField(profile.bio, { info = profile.copy(bio = it.take(100)) },
                            label = { Text("简介") }, enabled = !busy, singleLine = true)
                        OutlinedTextField(profile.school, { info = profile.copy(school = it.take(40)) },
                            label = { Text("学校") }, enabled = !busy, singleLine = true)
                        OutlinedTextField(profile.campus, { info = profile.copy(campus = it.take(40)) },
                            label = { Text("校区") }, enabled = !busy, singleLine = true)
                        Button(enabled = !busy, onClick = {
                            scope.launch { runAction("公开资料已保存") {
                                account.post(active.id, "auth/profile", profile.fields())
                                info = null
                            } }
                        }) { Text("保存公开资料") }
                    }
                    TextButton(
                        onClick = { scope.launch { runAction("已退出登录") { account.logout() } } },
                        enabled = !busy,
                    ) { Text("退出登录") }
                }
                if (busy || message.isNotEmpty()) {
                    Text(if (busy) "请稍候…" else message, style = MaterialTheme.typography.bodySmall)
                }
            }
        },
    )
}
