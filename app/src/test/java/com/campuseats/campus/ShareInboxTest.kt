package com.campuseats.campus

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class ShareInboxTest {
    private val a = "P" + "x".repeat(22)
    private val b = "S" + "y".repeat(22)
    private val c = "A" + "z".repeat(22)

    @Test fun onlyRecognizedTokensSurviveLocalParsing() {
        assertThat(shareCodes("订单文本 $a 13800000000")).isEmpty()
        assertThat(shareCodes("https://example.com/s/$a")).isEmpty()
        assertThat(shareCodes("今吃食单【$a!】")).isEmpty()
        assertThat(shareCodes(shareMessage(a) + " " + shareMessage(b) + " " + shareMessage(a)))
            .containsExactly(a, b).inOrder()
        assertThat(shareCodes(SHARE_URL + c)).containsExactly(c)
        assertThat(shareCodes(a)).containsExactly(a)
    }

    @Test fun ownCopiesAndDismissedEntriesAreSkippedOnRefocus() {
        val inbox = ShareInbox()
        inbox.copied(a, shareMessage(a))
        inbox.offer(listOf(a, b, b, c))
        assertThat(inbox.pending.value).containsExactly(b, c).inOrder()
        inbox.dismiss(b)
        inbox.open(c)
        inbox.offer(listOf(a, b, c))
        assertThat(inbox.pending.value).isEmpty()
        assertThat(inbox.opening).isEqualTo(c)
        assertThat(shareCodes(shareMessage(b))).containsExactly(b)
    }
}
