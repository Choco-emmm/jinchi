package com.campuseats.ui.merchant

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.runBlocking
import org.junit.Test

class MerchantQuickCreateRetractionTest {

    @Test
    fun archiveFailureIsReported_andDoesNotRunSuccessHandler() = runBlocking {
        val failure = IllegalStateException("存储暂不可用")
        var successCalled = false
        val reportedFailures = mutableListOf<Throwable>()

        performQuickCreateRetraction(
            archiveMerchant = { throw failure },
            onSuccess = { successCalled = true },
            onFailure = { reportedFailures += it },
        )

        assertThat(successCalled).isFalse()
        assertThat(reportedFailures).containsExactly(failure)
        Unit
    }
}
