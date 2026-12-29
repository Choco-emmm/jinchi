package com.campuseats.ui.meal

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.FileProvider
import com.campuseats.storage.ReviewSummary
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

@Composable
internal fun JournalLongPosterDialog(
    summary: ReviewSummary,
    hideAmounts: Boolean,
    onDismiss: () -> Unit,
    render: (List<String>) -> Bitmap = JournalLongPosterRenderer::render,
) {
    val lines = remember(summary, hideAmounts) { JournalLongPosterRenderer.lines(summary, hideAmounts) }
    key(lines, hideAmounts) {
        val context = LocalContext.current
        val scope = rememberCoroutineScope()
        var bitmap by remember { mutableStateOf<Bitmap?>(null) }
        var failed by remember { mutableStateOf(false) }
        var sharing by remember { mutableStateOf(false) }
        LaunchedEffect(Unit) {
            bitmap = posterAttempt { withContext(Dispatchers.Default) { render(lines) } }
            failed = bitmap == null
        }
        Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            Surface(Modifier.padding(12.dp), shape = MaterialTheme.shapes.large) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("手账长图预览", style = MaterialTheme.typography.titleMedium)
                    val preview = bitmap
                    if (preview != null) {
                        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                            Image(
                                bitmap = preview.asImageBitmap(),
                                contentDescription = lines.joinToString("\n"),
                                modifier = Modifier.fillMaxWidth()
                                    .aspectRatio(preview.width.toFloat() / preview.height)
                                    .testTag("journal_preview"),
                            )
                        }
                    } else if (!failed) {
                        Text("正在本地生成…")
                    }
                    if (failed) {
                        Text(
                            if (preview == null) "长图生成失败，请返回报告重试" else "分享失败，请重试",
                            Modifier.testTag("journal_error"),
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        TextButton(onClick = onDismiss) { Text("取消") }
                        if (preview != null) {
                            Button(
                                enabled = !sharing,
                                onClick = {
                                    sharing = true
                                    scope.launch {
                                        failed = posterAttempt {
                                            val intent = withContext(Dispatchers.IO) { posterIntent(context, preview) }
                                            context.startActivity(Intent.createChooser(intent, "分享饮食手账"))
                                        } == null
                                        sharing = false
                                    }
                                },
                            ) { Text("确认分享") }
                        }
                    }
                }
            }
        }
    }
}

private suspend fun <T> posterAttempt(block: suspend () -> T): T? = try {
    block()
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (_: Exception) {
    null
} catch (_: OutOfMemoryError) {
    null
}

internal fun posterIntent(
    context: Context,
    preview: Bitmap,
    uriProvider: (Context, File) -> Uri = { ctx, file ->
        FileProvider.getUriForFile(ctx, ctx.packageName + ".posters", file)
    },
): Intent {
    val directory = File(context.cacheDir, "share-posters")
    directory.mkdirs()
    val file = File.createTempFile("journal-", ".png", directory)
    file.outputStream().use { check(preview.compress(Bitmap.CompressFormat.PNG, 100, it)) }
    val uri = uriProvider(context, file)
    return Intent(Intent.ACTION_SEND).apply {
        type = "image/png"
        putExtra(Intent.EXTRA_STREAM, uri)
        clipData = ClipData.newRawUri("饮食手账", uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
}
