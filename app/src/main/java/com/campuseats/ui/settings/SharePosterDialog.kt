package com.campuseats.ui.settings

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.core.content.FileProvider
import com.campuseats.campus.*
import com.campuseats.core.AppContainer
import java.io.File
import java.util.UUID
import kotlinx.coroutines.*

private fun Context.shareFile(extension: String, clock: com.campuseats.core.Clock): File {
    val dir = cacheDir.resolve("share-posters").apply { mkdirs() }
    val cutoff = clock.nowEpochMillis() - com.campuseats.core.DAY_MILLIS
    dir.listFiles()?.filter { it.isFile && it.lastModified() < cutoff }?.forEach { it.delete() }
    return dir.resolve("${UUID.randomUUID()}.$extension")
}

private fun Context.shareUri(file: File) =
    FileProvider.getUriForFile(this, "$packageName.posters", file)

internal fun posterIntent(context: Context, image: Bitmap, clock: com.campuseats.core.Clock): Intent {
    val file = context.shareFile("png", clock)
    file.outputStream().use { check(image.compress(Bitmap.CompressFormat.PNG, 100, it)) }
    val uri = context.shareUri(file)
    return Intent(Intent.ACTION_SEND).setType("image/png").apply {
        putExtra(Intent.EXTRA_STREAM, uri)
        clipData = ClipData.newRawUri("今吃海报", uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
}

@Composable
internal fun SharePosterDialog(container: AppContainer, message: String, dismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val code = remember(message) { shareCodes(message).single() }
    var qr by remember(code) { mutableStateOf<Bitmap?>(null) }
    var poster by remember(code) { mutableStateOf<Bitmap?>(null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(code) { qr = withContext(Dispatchers.Default) { shareQr(code) } }
    fun runAction(action: suspend () -> Unit) {
        busy = true
        error = null
        scope.launch {
            try { action() }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { error = "操作失败，请检查分享是否有效或稍后重试。" }
            finally { busy = false }
        }
    }
    Dialog(onDismissRequest = dismiss) {
        Surface(shape = MaterialTheme.shapes.extraLarge) {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(20.dp),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(if (poster == null) "扫码查看" else "分享海报", style = MaterialTheme.typography.titleLarge)
                (poster ?: qr)?.let {
                    Image(it.asImageBitmap(), "今吃分享二维码", Modifier.fillMaxWidth()
                        .aspectRatio(it.width.toFloat() / it.height))
                }
                Text("撤销后无法再打开分享，已发出的图片和文字无法收回。", style = MaterialTheme.typography.bodySmall)
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                if (busy) LinearProgressIndicator()
                Button(enabled = !busy && qr != null, onClick = {
                    runAction {
                        val page = poster
                        if (page == null) {
                            val data = container.campusListService.posterContent(code)
                            poster = withContext(Dispatchers.Default) { renderPoster(context, data, requireNotNull(qr)) }
                        } else {
                            val send = withContext(Dispatchers.IO) { posterIntent(context, page, container.clock) }
                            context.startActivity(Intent.createChooser(send, "分享今吃海报"))
                        }
                    }
                }) { Text(if (poster == null) "生成海报" else "转发这张海报") }
                Row {
                    TextButton(enabled = !busy, onClick = {
                        runAction {
                            val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, message)
                            context.startActivity(Intent.createChooser(send, "分享今吃口令"))
                        }
                    }) { Text("转发口令") }
                    TextButton(onClick = dismiss) { Text("关闭") }
                }
            }
        }
    }
}

@Composable
internal fun ShareScanner(enabled: Boolean, clock: com.campuseats.core.Clock, error: (String) -> Unit, preview: (String) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var path by rememberSaveable { mutableStateOf<String?>(null) }
    var reading by remember { mutableStateOf(false) }
    fun read(uri: Uri, temporary: File? = null) {
        reading = true
        scope.launch {
            try {
                val code = withContext(Dispatchers.IO) { scanShareImage(context, uri) }
                if (code != null) preview(code) else error("没有找到今吃分享码，请选一张清晰完整的图片。")
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { error("无法读取图片，请重新选择。") }
            finally { temporary?.delete(); reading = false }
        }
    }
    val album = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) read(uri)
    }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val file = path?.let { File(it) }
        path = null
        if (file != null) {
            if (ok) read(context.shareUri(file), file) else file.delete()
        }
    }
    Row {
        TextButton(enabled = enabled && !reading, onClick = {
            try {
                val file = context.shareFile("jpg", clock)
                path = file.path
                camera.launch(context.shareUri(file))
            } catch (e: Exception) { path = null; error("无法打开相机，请从相册选择。") }
        }) { Text("拍照扫码") }
        TextButton(enabled = enabled && !reading, onClick = {
            try { album.launch("image/*") }
            catch (e: Exception) { error("无法打开相册，请粘贴口令。") }
        }) { Text("从相册识别") }
    }
    if (reading) LinearProgressIndicator()
}
