package com.campuseats.capture

import android.content.Context
import android.net.Uri
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import java.io.File
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/**
 * ML Kit 内置（离线）中文 OCR 生产实现。业务侧只依赖 [OcrEngine]，单测注入 Fake。
 */
class MlKitChineseOcrEngine(
    private val context: Context,
) : OcrEngine {

    override suspend fun recognizeText(imageUri: String) = recognize(imageUri, bill = false)
    override suspend fun recognizeBill(imageUri: String) = recognize(imageUri, bill = true)

    private suspend fun recognize(uri: String, bill: Boolean): Result<String> =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            try {
                val image = InputImage.fromFilePath(context, inputImageUri(uri))
                val recognizer = TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build())
                try {
                    suspendCancellableCoroutine<Result<String>> { continuation ->
                        recognizer.process(image).addOnCompleteListener { task ->
                            if (continuation.isActive) continuation.resume(runCatching {
                                val result = task.result
                                if (!bill) result.text else {
                                    val lines = result.textBlocks.flatMap { it.lines }
                                    val boxes = lines.mapNotNull { line ->
                                        val box = line.boundingBox ?: return@mapNotNull null
                                        val corners = line.cornerPoints
                                        val turn = if (corners == null || corners.size < 2) 0 else {
                                            val dx = corners[1].x - corners[0].x
                                            val dy = corners[1].y - corners[0].y
                                            if (kotlin.math.abs(dx) >= kotlin.math.abs(dy)) {
                                                if (dx >= 0) 0 else 2
                                            } else if (dy > 0) 1 else 3
                                        }
                                        BillLine(line.text, box.centerX(), box.centerY(),
                                            if (turn % 2 == 0) box.height() else box.width(), turn)
                                    }
                                    if (boxes.size == lines.size && boxes.isNotEmpty()) readBillLines(boxes) else result.text
                                }
                            })
                        }
                    }
                } finally {
                    recognizer.close()
                }
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Result.failure(error)
            }
        }
}

/** ML Kit requires file:// or content:// even when callers hold a private absolute path. */
internal fun inputImageUri(source: String): Uri {
    val uri = Uri.parse(source)
    return if (uri.scheme.isNullOrBlank()) Uri.fromFile(File(source)) else uri
}
