package com.campuseats.ui.settings

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.campuseats.CampusEatsApplication
import com.campuseats.core.PlatformPackages
import com.campuseats.notify.LegacyMuteMigrationPolicy
import com.campuseats.notify.NoOpNotificationGateway
import com.campuseats.notify.NotificationGateway
import com.campuseats.storage.GroupNotificationMuteOverride
import com.campuseats.storage.WatchSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

@Composable
internal fun GroupMealNotificationSetup(onClose: () -> Unit) {
    val app = LocalContext.current.applicationContext as? CampusEatsApplication
    val container = app?.container
    val repository = container?.watchSourceRepository
    val sources = repository?.let {
        remember(it) { it.observeAll() }.collectAsState(initial = null).value
    }
    GroupSetupContent(container?.notificationGateway ?: NoOpNotificationGateway, sources, onClose) { selected ->
        val repo = checkNotNull(repository)
        val current = LegacyMuteMigrationPolicy.eligibleGroups(repo.observeAll().first())
        check(current.containsAll(selected))
        repo.setGroupMuteOverrides(selected.map { it.id }.toSet(), GroupNotificationMuteOverride.MUTE)
    }
}

@Composable
internal fun GroupSetupContent(
    gateway: NotificationGateway,
    sources: List<WatchSource>?,
    onClose: () -> Unit,
    onConfirm: suspend (List<WatchSource>) -> Unit,
) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var listener by remember(gateway) { mutableStateOf(gateway.isPermissionGranted()) }
    var needsPost by remember(gateway) { mutableStateOf(gateway.needsReminderPermission()) }
    var error by remember { mutableStateOf<String?>(null) }
    DisposableEffect(lifecycle, gateway) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                listener = gateway.isPermissionGranted()
                needsPost = gateway.needsReminderPermission()
                error = null
            }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }

    fun openNotifications(target: String) {
        val opened = runCatching {
            context.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, target))
        }.recoverCatching {
            context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$target")))
        }
        if (opened.isFailure) error = "请在系统设置的应用管理中查看通知权限。"
    }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("团餐通知设置", style = MaterialTheme.typography.titleMedium)
        Text("今吃只能处理实际送达手机的通知，无法核实微信设置。")
        Text("微信没发来通知？先看通知栏有没有群消息。群免打扰可能拦住开团消息，可在微信群里关闭免打扰，或用「关注群成员」关注团长。")
        OutlinedButton(onClick = { openNotifications(PlatformPackages.WECHAT) }) {
            Text("检查微信系统通知")
        }
        Text(if (listener) "通知使用权已开启" else "未开启通知使用权，今吃无法读取和收起群通知。")
        if (!listener) {
            OutlinedButton(onClick = {
                if (!gateway.openPermissionSettings()) error = "请在系统设置中搜索「通知使用权」。"
            }) { Text("设置通知使用权") }
        }
        Text(if (needsPost) "今吃缺少发送通知权限，无法发出提醒。" else "无需申请发送通知权限，提醒仍受系统通知设置影响。")
        OutlinedButton(onClick = {
            if (!gateway.openAppNotificationSettings()) error = "请在系统设置的应用管理中查看通知权限。"
        }) {
            Text("设置今吃提醒通知")
        }
        Text("屏蔽微信群通知", style = MaterialTheme.typography.titleMedium)
        Text("今吃会尝试收起所选群的通知，包括普通聊天。原通知仍可能短暂显示、响铃或振动。跳过或导入食单都不会授权屏蔽。")
        val groups = LegacyMuteMigrationPolicy.eligibleGroups(sources.orEmpty()).filter { it.enabled }
        var selected by remember(groups) { mutableStateOf(emptySet<String>()) }
        var saving by remember { mutableStateOf(false) }
        val scope = rememberCoroutineScope()
        when {
            sources == null -> Text("正在读取已绑定群…")
            groups.isEmpty() -> Text("暂无已绑定并启用的微信群。可稍后在「群消息识别」绑定发团来源。")
            else -> {
                groups.forEach { group ->
                    val checked = group.id in selected
                    Row(
                        Modifier.fillMaxWidth().toggleable(checked, enabled = !saving, role = Role.Checkbox) {
                            selected = if (it) selected + group.id else selected - group.id
                        }.padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(checked, onCheckedChange = null)
                        Text(group.sourceName, Modifier.padding(start = 8.dp))
                    }
                }
                Button(
                    enabled = selected.isNotEmpty() && !saving,
                    onClick = {
                        val chosen = groups.filter { it.id in selected }
                        saving = true
                        scope.launch {
                            try {
                                onConfirm(chosen)
                                onClose()
                            } catch (e: CancellationException) {
                                throw e
                            } catch (_: Exception) {
                                error = "保存失败，请检查群绑定后重试。"
                            } finally {
                                saving = false
                            }
                        }
                    },
                    modifier = Modifier.testTag("group_setup_confirm"),
                ) { Text("确认屏蔽所选群") }
            }
        }
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    }
}
