package com.campuseats.ui.settings

import android.content.Intent
import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.campuseats.campus.*
import com.campuseats.core.AppContainer
import kotlinx.coroutines.*

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ShareSuccessDialog(
    container: AppContainer,
    code: String,
    expires: Long? = null,
    copyFailed: Boolean = false,
    dismiss: () -> Unit,
) = key(code) {
    val context = LocalContext.current
    var preview by remember { mutableStateOf(false) }
    var qr by remember { mutableStateOf<Bitmap?>(null) }
    var intro by remember { mutableStateOf(defaultShareIntro(code)) }
    val message = shareMessage(code, intro)
    val validMessage = remember(message) { shareCodes(message) == listOf(code) }
    var unavailable by remember { mutableStateOf<String?>(null) }
    var feedback by remember { mutableStateOf(if (copyFailed) "复制失败，请重试。" else null) }
    var deadline by remember { mutableStateOf(expires) }
    fun expired() = deadline?.let { it > 0 && it <= container.clock.nowEpochMillis() / 1000 } == true
    fun back() {
        if (preview && unavailable == null) {
            preview = false
            feedback = null
        } else dismiss()
    }

    LaunchedEffect(expires) {
        try {
            if (expires == null) {
                deadline = container.privateShopStore.list().firstOrNull { it.code == code }?.expires
                if (deadline == null) unavailable = "分享已撤销或本机记录已移除。"
            }
            while ((deadline ?: 0L) > 0) {
                val left = requireNotNull(deadline) * 1000 - container.clock.nowEpochMillis()
                if (left <= 0) {
                    unavailable = "分享已过期，请重新生成。"
                    break
                }
                delay(minOf(left, 60_000L))
            }
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { unavailable = "无法读取分享记录，请重新打开。" }
    }
    LaunchedEffect(Unit) {
        try { qr = withContext(Dispatchers.Default) { shareQr(code) } }
        catch (e: CancellationException) { throw e }
        catch (_: Exception) { feedback = "二维码生成失败，请重新打开或转发文字。" }
    }
    val ready = deadline != null && unavailable == null && !expired()
    Dialog(onDismissRequest = ::back, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        if (preview && unavailable == null) {
            Surface(Modifier.fillMaxSize()) {
                Column(
                    Modifier.safeDrawingPadding().padding(horizontal = 12.dp, vertical = 6.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                        Text("海报预览", style = MaterialTheme.typography.titleMedium)
                        TextButton(onClick = ::back, modifier = Modifier.align(Alignment.CenterStart)) { Text("返回") }
                    }
                    PosterPreview(
                        container, code, requireNotNull(qr), { !expired() && unavailable == null },
                        onUnavailable = { unavailable = it },
                    )
                }
            }
            return@Dialog
        }
        Surface(
            modifier = Modifier.widthIn(max = 480.dp).fillMaxWidth(0.94f).heightIn(max = 720.dp),
            shape = MaterialTheme.shapes.large,
        ) {
            key(preview) {
                Column(
                    Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(when {
                        unavailable != null -> "分享不可用"
                        expires != null -> "海报与二维码"
                        else -> "分享成功"
                    }, style = MaterialTheme.typography.titleLarge)
                    val failure = unavailable
                    if (failure != null) {
                        Text(failure, color = MaterialTheme.colorScheme.error)
                    } else {
                        qr?.let { Image(it.asImageBitmap(), "今吃分享二维码", Modifier.size(160.dp)) }
                        Text(code, style = MaterialTheme.typography.bodyMedium)
                        OutlinedTextField(
                            value = intro, onValueChange = { if (it.length <= 300) { intro = it; feedback = null } },
                            modifier = Modifier.fillMaxWidth().testTag("share_intro"),
                            label = { Text("转发介绍") }, minLines = 2, maxLines = 4,
                            isError = !validMessage,
                        )
                        if (!validMessage) Text("请移除其他分享口令", color = MaterialTheme.colorScheme.error)
                        Text(SHARE_URL + code, style = MaterialTheme.typography.bodySmall)
                        fun copy(label: String, value: String) {
                            if (expired()) return
                            feedback = try {
                                container.copySharePart(code, value)
                                "已复制$label"
                            } catch (_: RuntimeException) { "复制失败，请重试。" }
                        }
                        FlowRow(horizontalArrangement = Arrangement.Center) {
                            TextButton(enabled = ready, onClick = { copy("口令", code) }) { Text("复制口令") }
                            TextButton(enabled = ready, onClick = { copy("链接", SHARE_URL + code) }) { Text("复制链接") }
                            TextButton(enabled = ready && validMessage, onClick = { copy("全文", message) }) { Text("复制全文") }
                        }
                        Button(enabled = ready && validMessage, onClick = {
                            if (expired()) return@Button
                            try {
                                val send = Intent(Intent.ACTION_SEND).setType("text/plain")
                                    .putExtra(Intent.EXTRA_TEXT, message)
                                context.startActivity(Intent.createChooser(send, "分享今吃食单"))
                            } catch (_: RuntimeException) { feedback = "无法转发文字，请复制口令。" }
                        }) { Text("转发文字") }
                        OutlinedButton(enabled = ready && qr != null, onClick = {
                            feedback = null
                            preview = true
                        }) { Text("海报预览") }
                    }
                    if (failure == null) feedback?.let {
                        Text(it, Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                    }
                    TextButton(onClick = if (failure == null) ::back else dismiss) {
                        Text("关闭")
                    }
                }
            }
        }
    }
}
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ColumnScope.PosterPreview(
    container: AppContainer,
    code: String,
    qr: Bitmap,
    available: () -> Boolean,
    onUnavailable: (String) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var data by remember { mutableStateOf<PosterContent?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var style by remember { mutableStateOf(PosterStyle.COVER) }
    var index by remember { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    var retry by remember { mutableIntStateOf(0) }
    LaunchedEffect(retry) {
        try {
            data = container.campusListService.posterContent(code)
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (e: Exception) {
            if (e is CampusServiceError && e.status in listOf(404, 410)) onUnavailable(shareFailure(e))
            else error = "海报生成失败，请返回后重试。"
        }
    }
    val content = data
    if (content != null) {
        val count = remember(content, style) { posterPageCount(content, style) }
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            PosterStyle.entries.forEach { item ->
                FilterChip(selected = item == style, enabled = !busy, label = { Text(item.label) }, onClick = {
                    style = item
                    index = 0
                    error = null
                })
            }
        }
        if (count > 1) Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(enabled = !busy && index > 0, onClick = { index--; error = null }) { Text("上一张") }
            Text("${index + 1} / $count")
            TextButton(enabled = !busy && index + 1 < count, onClick = { index++; error = null }) { Text("下一张") }
        }
        key(content, style, index, retry) {
            val selectedStyle = style
            val selectedIndex = index
            var image by remember { mutableStateOf<Bitmap?>(null) }
            var status by remember { mutableStateOf<String?>(null) }
            LaunchedEffect(Unit) {
                try {
                    image = withContext(Dispatchers.Default) {
                        renderPoster(context, content, qr, selectedStyle, selectedIndex)
                    }
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (_: Exception) {
                    error = "海报生成失败，请返回后重试。"
                }
            }
            val page = image
            if (page != null) {
                var expanded by remember { mutableStateOf(false) }
                val scroll = key(expanded) { rememberScrollState() }
                Box(
                    modifier = Modifier.weight(1f).fillMaxWidth()
                        .testTag(if (expanded) "poster_full_width" else "poster_fit")
                        .then(if (expanded) Modifier.verticalScroll(scroll) else Modifier),
                    contentAlignment = Alignment.Center,
                ) {
                    val size = if (expanded) Modifier.fillMaxWidth().aspectRatio(page.width.toFloat() / page.height)
                        else Modifier.fillMaxSize()
                    Image(
                        page.asImageBitmap(), "含分享二维码的海报",
                        size.clickable(onClickLabel = if (expanded) "查看全图" else "放大查看") {
                            expanded = !expanded
                        },
                    )
                }
                fun export(save: Boolean) {
                    if (!available() || busy) return
                    busy = true
                    status = null
                    scope.launch {
                        try {
                            if (save) {
                                withContext(Dispatchers.IO) { savePosterPage(context, page) }
                                status = "已保存到相册"
                            } else {
                                val send = withContext(Dispatchers.IO) { posterIntent(context, page, container.clock) }
                                if (available()) context.startActivity(Intent.createChooser(send, "分享今吃海报"))
                            }
                        } catch (cancel: CancellationException) {
                            throw cancel
                        } catch (_: Exception) {
                            status = if (save) "保存失败，请重试。" else "无法分享海报，请重试。"
                        } finally { busy = false }
                    }
                }
                FlowRow(
                    modifier = Modifier.padding(top = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
                ) {
                    Button(enabled = available() && !busy, onClick = { export(false) }) { Text("分享海报") }
                    OutlinedButton(enabled = available() && !busy, onClick = { export(true) }) {
                        Text(if (count > 1) "保存当前页" else "保存到相册")
                    }
                }
                status?.let { Text(it) }
            } else if (error == null) LinearProgressIndicator()
        }
    } else if (error == null) LinearProgressIndicator()
    error?.let {
        Text(it, color = MaterialTheme.colorScheme.error)
        TextButton(onClick = { data = null; error = null; index = 0; retry++ }) { Text("重试") }
    }
}
