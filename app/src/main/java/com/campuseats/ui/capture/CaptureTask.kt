package com.campuseats.ui.capture

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.campuseats.capture.ContextHint
import com.campuseats.capture.PendingCaptureInput
import com.campuseats.capture.SmartCaptureResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

internal data class CaptureRequest(
    val input: PendingCaptureInput,
    val hint: ContextHint,
    val explicit: Boolean,
)

/** 作用域与应用导航宿主一致。收起时只保存内存中的草稿，不抢占当前页面。 */
internal class CaptureTask(
    private val scope: CoroutineScope,
    private val execute: suspend (CaptureRequest, (String) -> Unit) -> SmartCaptureResult,
    private val deliver: (SmartCaptureResult, PendingCaptureInput) -> Unit,
) {
    private var job: Job? = null
    private var request: CaptureRequest? = null
    private var output: SmartCaptureResult? = null
    private var generation = 0L
    var status by mutableStateOf<String?>(null)
        private set
    var minimized by mutableStateOf(false)
        private set
    var failed by mutableStateOf(false)
        private set
    val canEnterMeal get() = request?.hint == ContextHint.MEAL
    val ready get() = output != null

    fun start(input: CaptureRequest) {
        if (request != null) return
        request = input
        status = "正在读取内容"
        val token = ++generation
        job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                val result = execute(input) { stage -> if (token == generation) status = stage }
                ensureActive()
                if (token != generation) return@launch
                if (result is SmartCaptureResult.Routed && result.payload == null) {
                    failed = true
                    status = "识别失败，可重试或改选用途"
                } else {
                    output = result
                    status = if (result is SmartCaptureResult.NeedsKindSelection) "等待选择用途" else "识别完成"
                }
            } catch (e: CancellationException) {
                if (token == generation) clear()
                throw e
            } catch (_: Exception) {
                if (token == generation) {
                    failed = true
                    status = "识别失败，可重试或改选用途"
                }
            }
            if (token == generation && !minimized && !failed) resume()
        }
        job?.start()
    }

    fun minimize() { minimized = true }

    fun resume() {
        minimized = false
        val result = output ?: return
        val input = request?.input ?: return
        clear()
        deliver(result, input)
    }

    fun retry() {
        if (!failed) return
        val previous = request ?: return
        clear()
        start(previous)
    }

    fun changePurpose() {
        val previous = request ?: return
        cancel()
        deliver(SmartCaptureResult.NeedsKindSelection(previous.hint, null), previous.input)
    }

    fun cancel() {
        val running = job
        clear()
        running?.cancel()
    }

    private fun clear() {
        generation++
        job = null
        request = null
        output = null
        status = null
        failed = false
        minimized = false
    }
}
