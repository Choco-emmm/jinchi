package com.campuseats.storage.backup

import com.campuseats.update.AppVersion
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PendingListImportsTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun restartPreservesEachRevisionAndRejectsChangedBytesUntilAbandoned() = runBlocking {
        val sender = AppVersion(42, "2.2")
        val old = PendingListImports(temp.root, AppVersion(41, "2.1"))
        val file = PendingListImport("rules.json", sender)
        val catalog = file.copy(catalog = CatalogRevision("lunch", 7))
        old.retain(file, byteArrayOf(1))
        old.retain(file, byteArrayOf(1))
        old.retain(catalog)
        assertThat(old.readyFile()).isNull()
        val upgraded = PendingListImports(temp.root, sender)
        assertThat(upgraded.entries().map { it.info }).containsExactly(file, catalog)
        val ready = checkNotNull(upgraded.readyFile())
        assertThat(upgraded.read(ready)).isEqualTo(byteArrayOf(1))
        temp.root.listFiles()!!.filter { it.extension == "pending" }.forEach { it.appendBytes(byteArrayOf(2)) }
        assertThat(runCatching { upgraded.read(ready) }.isFailure).isTrue()
        assertThat(upgraded.discard(ready)).isTrue()
        assertThat(upgraded.readyFile()).isNull()
        assertThat(upgraded.entries().single().info).isEqualTo(catalog)
    }

    @Test fun repeatedCallbacksDoNotDuplicateRevisionOrRetainedFile() = runBlocking {
        val sender = AppVersion(42, "2.2")
        val store = PendingListImports(temp.root, AppVersion(41, "2.1"))
        val revision = PendingListImport("食堂", sender, CatalogRevision("lunch", 7, listOf("e1", "e9")))
        repeat(3) { store.retain(revision) }
        val file = PendingListImport("rules.json", sender, reason = PENDING_REASON_UPGRADE)
        repeat(3) { store.retain(file, byteArrayOf(7, 7)) }

        val entries = store.entries()
        assertThat(entries).hasSize(2)
        assertThat(entries.filter { it.info?.isOnlineRevision == true }).hasSize(1)
        assertThat(entries.filter { it.info?.isOnlineRevision == false }).hasSize(1)
        assertThat(store.read(entries.first { it.info?.isOnlineRevision == false })).isEqualTo(byteArrayOf(7, 7))
    }

    @Test fun oldEntriesWithoutReasonDecodeWithUpgradeDefault() = runBlocking {
        val sender = AppVersion(42, "2.2")
        val store = PendingListImports(temp.root, AppVersion(41, "2.1"))
        store.retain(PendingListImport("legacy.json", sender), byteArrayOf(3))
        val entry = store.entries().single()
        assertThat(entry.info!!.reason).isEqualTo(PENDING_REASON_UPGRADE)
        assertThat(entry.info!!.isOnlineRevision).isFalse()
    }

    @Test fun offlineRevisionStaysPendingUntilNetworkResumeAndIsResumeAbleOnlyAfterUpgrade() = runBlocking {
        val newer = AppVersion(42, "2.2")
        val store = PendingListImports(temp.root, AppVersion(41, "2.1"))
        val offline = PendingListImport("食堂", newer, CatalogRevision("lunch", 7, listOf("e1")), reason = PENDING_REASON_OFFLINE)
        store.retain(offline)
        val entry = store.entries().single()
        assertThat(entry.isInvalid).isFalse()
        assertThat(store.canResume(entry.info!!)).isFalse()

        val upgraded = PendingListImports(temp.root, newer)
        val resumed = upgraded.entries().single()
        // 在线版次续接必须重新联网校验，本地版本已不再是续接前置条件。
        assertThat(upgraded.canResume(resumed.info!!)).isFalse()
        assertThat(resumed.info!!.reason).isEqualTo(PENDING_REASON_OFFLINE)
    }

    @Test fun invalidHeadersAreKeptForCleanupAndDiscardRemovesThem() = runBlocking {
        val store = PendingListImports(temp.root, AppVersion(1, "1.0"))
        store.retain(PendingListImport("ok", AppVersion(1, "1.0")), byteArrayOf(9))
        val corrupt = temp.root.resolve("deadbeef.pending")
        corrupt.outputStream().buffered().let { java.io.DataOutputStream(it) }.use { it.writeUTF("not-json") }
        val entries = store.entries()
        assertThat(entries).hasSize(2)
        val invalid = entries.first { it.isInvalid }
        assertThat(invalid.name).isEqualTo("失效的清单")
        assertThat(store.discard(invalid)).isTrue()
        assertThat(store.entries()).hasSize(1)
    }
}
