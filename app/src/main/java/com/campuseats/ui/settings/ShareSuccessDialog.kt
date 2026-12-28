package com.campuseats.ui.settings

import android.content.Intent
import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.campuseats.campus.*
import com.campuseats.core.AppContainer
import kotlinx.coroutines.*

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
    var poster by remember { mutableStateOf<Bitmap?>(null) }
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
    Dialog(onDismissRequest = ::back) {
        Surface(shape = MaterialTheme.shapes.large) {
            key(preview) {
                Column(
                    Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(when {
                        unavailable != null -> "分享不可用"
                        preview -> "海报预览"
                        expires != null -> "海报与二维码"
                        else -> "分享成功"
                    }, style = MaterialTheme.typography.titleLarge)
                    val failure = unavailable
                    if (failure != null) {
                        Text(failure, color = MaterialTheme.colorScheme.error)
                    } else if (preview) {
                        LaunchedEffect(Unit) {
                            if (poster != null) return@LaunchedEffect
                            try {
                                val data = container.campusListService.posterContent(code)
                                poster = withContext(Dispatchers.Default) {
                                    renderPoster(context, data, requireNotNull(qr))
                                }
                            } catch (e: CancellationException) { throw e }
                            catch (e: Exception) {
                                if (e is CampusServiceError && e.status in listOf(404, 410)) {
                                    unavailable = shareFailure(e)
                                } else feedback = "海报生成失败，请返回后重试。"
                            }
                        }
                        val page = poster
                        if (page != null) {
                            val scope = rememberCoroutineScope()
                            var sending by remember { mutableStateOf(false) }
                            Image(page.asImageBitmap(), "含分享二维码的海报", Modifier.fillMaxWidth().aspectRatio(0.75f))
                            Button(enabled = ready && !sending, onClick = {
                                sending = true
                                scope.launch {
                                    try {
                                        val send = withContext(Dispatchers.IO) { posterIntent(context, page, container.clock) }
                                        if (preview && !expired() && unavailable == null) {
                                            context.startActivity(Intent.createChooser(send, "分享今吃海报"))
                                        }
                                    } catch (e: CancellationException) { throw e }
                                    catch (_: Exception) { feedback = "无法分享海报，请重试。" }
                                    finally { sending = false }
                                }
                            }) { Text("分享海报") }
                        } else if (feedback == null) LinearProgressIndicator()
                    } else {
                        qr?.let { Image(it.asImageBitmap(), "今吃分享二维码", Modifier.size(160.dp)) }
                        Text(code, style = MaterialTheme.typography.bodyMedium)
                        TextButton(enabled = ready, onClick = {
                            if (expired()) return@TextButton
                            feedback = try {
                                container.copyShare(code)
                                "已复制口令"
                            } catch (_: RuntimeException) { "复制失败，请重试。" }
                        }) { Text("复制口令") }
                        TextButton(enabled = ready, onClick = {
                            if (expired()) return@TextButton
                            try {
                                val send = Intent(Intent.ACTION_SEND).setType("text/plain")
                                    .putExtra(Intent.EXTRA_TEXT, shareMessage(code))
                                context.startActivity(Intent.createChooser(send, "分享今吃口令"))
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
                        Text(if (preview && failure == null) "返回" else "关闭")
                    }
                }
            }
        }
    }
}
