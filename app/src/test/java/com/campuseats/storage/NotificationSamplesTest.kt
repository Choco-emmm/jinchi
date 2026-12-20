package com.campuseats.storage

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import java.time.Instant
import java.time.ZoneId

class NotificationSamplesTest {
    @Test
    fun repeatedMessagesCollapseAtFirstLocalTimestampWithoutMergingDifferentMenus() {
        fun message(time: String, body: String) = DurableInboxEntry(
            time, "早餐群", "A", body, Instant.parse(time).toEpochMilli(), InboxStatus.DONE,
            0, null, Long.MAX_VALUE, null, false,
        )
        val samples = listOf(
            message("2026-12-15T03:00:00Z", "午饭 12 点"),
            message("2026-12-14T16:01:00Z", "欢迎  入群"),
            message("2026-12-15T02:40:00Z", "欢迎\n入群"),
            message("2026-12-14T15:00:00Z", " 欢迎 入群 "),
            message("2026-12-14T16:00:00Z", "午饭 11 点"),
        )
        assertThat(formatNotificationSamples(samples, ZoneId.of("Asia/Shanghai"))).isEqualTo(
            "12-14 (周一) 23:00 欢迎 入群 ×3\n12-15 (周二) 00:00 午饭 11 点\n12-15 (周二) 11:00 午饭 12 点",
        )
    }

    @Test
    fun cappedSamplesKeepNewestMessagesWithinBudget() {
        fun message(seconds: Long, body: String) = DurableInboxEntry(
            "$seconds", "群", "A", body, seconds * 1000, InboxStatus.DONE,
            0, null, Long.MAX_VALUE, null, false,
        )
        val samples = (1..5).map { message(it.toLong(), "消息$it" + "内容".repeat(10)) }
        val formatted = formatNotificationSamples(
            samples,
            ZoneId.of("Asia/Shanghai"),
            maxUniqueMessages = 3,
            maxMessageChars = 8,
            maxTotalChars = 75,
        )
        assertThat(formatted).doesNotContain("消息1")
        assertThat(formatted).doesNotContain("消息2")
        assertThat(formatted).contains("消息5")
        assertThat(formatted).contains("…")
        assertThat(formatted.length).isAtMost(75)
    }
}
