package com.campuseats.ui.settings

import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import com.campuseats.campus.shareCodes
import com.campuseats.core.AppContainer

private const val PREF = "share_clipboard_opt_in"
private fun Context.settings() = getSharedPreferences("jinchi_local_privacy", Context.MODE_PRIVATE)

@Composable
internal fun ShareClipboardSetting() {
    val prefs = LocalContext.current.settings()
    var enabled by remember { mutableStateOf(prefs.getBoolean(PREF, false)) }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("识别今吃分享码", style = MaterialTheme.typography.titleSmall)
            Text("仅在今吃前台有焦点时查看剪贴板，只用匹配的分享码联网预览。关闭后仍可手动粘贴。",
                style = MaterialTheme.typography.bodySmall)
        }
        Switch(enabled, { enabled = it; prefs.edit().putBoolean(PREF, it).apply() },
            modifier = Modifier.testTag("share_clipboard_opt_in"))
    }
}

@Composable
internal fun ShareInboxHost(
    container: AppContainer, safe: Boolean, snackbar: SnackbarHostState, navigate: () -> Unit,
) {
    val context = LocalContext.current
    val inbox = container.shareInbox
    val focused = LocalWindowInfo.current.isWindowFocused
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    val ready = safe && focused && lifecycle == Lifecycle.State.RESUMED
    val pending by inbox.pending.collectAsState()
    var sharing by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(inbox) {
        inbox.copied.collect { message ->
            val result = snackbar.showSnackbar("已复制分享口令", actionLabel = "转发与海报", duration = SnackbarDuration.Long)
            if (result == SnackbarResult.ActionPerformed) sharing = message
        }
    }
    sharing?.let { SharePosterDialog(container, it) { sharing = null } }
    val prefs = context.settings()
    var clipboardEnabled by remember(prefs) { mutableStateOf(prefs.getBoolean(PREF, false)) }
    DisposableEffect(prefs) {
        val listener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { current, key ->
            if (key == PREF || key == null) clipboardEnabled = current.getBoolean(PREF, false)
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    LaunchedEffect(ready, clipboardEnabled) {
        if (!ready || !clipboardEnabled || !prefs.getBoolean(PREF, false)) return@LaunchedEffect
        val clip = try { context.getSystemService(ClipboardManager::class.java)?.primaryClip }
            catch (_: SecurityException) { null } ?: return@LaunchedEffect
        val codes = (0 until minOf(clip.itemCount, 20)).flatMap { i ->
            val text = clip.getItemAt(i).text ?: return@flatMap emptyList()
            if (text.length > 65536) emptyList() else shareCodes(text.toString())
        }
        inbox.offer(codes)
    }
    if (!ready || pending.isEmpty()) return
    var expanded by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("收到 ${pending.size} 条今吃分享", Modifier.weight(1f))
            TextButton(onClick = { pending.forEach(inbox::dismiss) }) { Text("忽略") }
            Button(onClick = {
                if (pending.size == 1) {
                    inbox.open(pending.single())
                    navigate()
                } else expanded = !expanded
            }) { Text(if (pending.size == 1) "查看" else if (expanded) "收起" else "选择") }
        }
        if (expanded) {
            androidx.compose.foundation.lazy.LazyColumn(Modifier.heightIn(max = 220.dp)) {
                items(pending.size) { i ->
                    val code = pending[i]
                    TextButton(onClick = { inbox.open(code); navigate() }) {
                        Text("查看分享 ${i + 1} · …${code.takeLast(4)}")
                    }
                }
            }
        }
    }
}
