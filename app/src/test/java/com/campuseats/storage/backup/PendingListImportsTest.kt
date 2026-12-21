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
}
