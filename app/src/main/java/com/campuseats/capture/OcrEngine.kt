package com.campuseats.capture

/** Offline OCR port (ADR-0002). */
interface OcrEngine {
    suspend fun recognizeBill(imageUri: String): Result<String> = recognizeText(imageUri)
    suspend fun recognizeText(imageUri: String): Result<String>
}

/** 未接入 OCR 时的保底实现：明确告知调用方，而不是静默返回空文本。 */
object NoOpOcrEngine : OcrEngine {
    override suspend fun recognizeText(imageUri: String): Result<String> =
        Result.failure(IllegalStateException("当前环境未配置离线 OCR 引擎"))
}

internal fun Throwable.localFallbackReason(): String? = when (this) {
    is com.campuseats.parser.L2HttpException -> when (httpStatus) {
        429 -> "AI 限流，已改用本地识别"
        401, 403 -> "AI 授权失败，请检查配置，已改用本地识别"
        else -> null
    }
    is com.campuseats.parser.L2NotConfiguredException -> "AI 未配置，已改用本地识别"
    is java.io.IOException -> "网络异常，已改用本地识别"
    else -> null
}
