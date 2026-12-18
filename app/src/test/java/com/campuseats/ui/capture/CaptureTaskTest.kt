package com.campuseats.ui.capture

import com.campuseats.capture.ContextHint
import com.campuseats.capture.PendingCaptureInput
import com.campuseats.capture.SmartCaptureResult
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Test

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class CaptureTaskTest {
    private val request = CaptureRequest(PendingCaptureInput(imageUri = "content://test/photo"), ContextHint.MEAL, true)
    private val result = SmartCaptureResult.NeedsKindSelection(ContextHint.NONE, null)

    @Test fun cancelIgnoresLateModelResponseAndRepeatedStart() = runTest {
        var calls = 0
        val task = CaptureTask(this, { _, stage ->
            calls++
            stage("识别")
            withContext(NonCancellable) { delay(1000) }
            result
        }) { _, _ -> error("取消后不能交付") }
        task.start(request)
        task.start(request)
        runCurrent()
        assertThat(task.status).isEqualTo("识别")
        task.cancel()
        advanceUntilIdle()
        assertThat(calls).isEqualTo(1)
        assertThat(task.status).isNull()
    }

    @Test fun minimizedResultIsDeliveredOnceAfterResumeAndRetryReusesInput() = runTest {
        val requests = mutableListOf<CaptureRequest>()
        val delivered = mutableListOf<SmartCaptureResult>()
        val task = CaptureTask(this, { input, _ ->
            requests += input
            delay(100)
            if (requests.size == 1) error("模拟失败")
            result
        }) { output, _ -> delivered += output }
        task.start(request)
        advanceUntilIdle()
        assertThat(task.failed).isTrue()
        task.retry()
        task.minimize()
        advanceUntilIdle()
        assertThat(task.ready).isTrue()
        assertThat(task.status).isEqualTo("等待选择用途")
        assertThat(delivered).isEmpty()
        task.resume()
        task.resume()
        assertThat(delivered).containsExactly(result)
        assertThat(requests).containsExactly(request, request)
        assertThat(task.status).isNull()
    }
}
