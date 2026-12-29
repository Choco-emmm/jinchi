package com.campuseats.storage.backup

import com.campuseats.campus.SavedEntryTaste
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ClearRestoreRollbackTest : PersonalBackupFixture() {
    private suspend fun restore(file: BackupFile, store: BackupFileStore = snapshots) =
        service.importFull(file, FullImportMode.RESTORE, store)

    @Test
    fun malformedJsonTruncatedZipAndUnsupportedSchemaAbortBeforeSnapshot() = runTest {
        val local = fixture().personalLists!!.drafts.first()
        drafts.save(local)
        val zip = BackupArchiveCodec.encodeArchive(service.encode(fixture()), emptyMap())
        val future = fixture().copy(schemaVersion = BACKUP_SCHEMA_VERSION + 1)
        for (bytes in listOf("{".encodeToByteArray(), zip.copyOf(zip.size - 1), service.encode(future).encodeToByteArray())) {
            val result = runCatching { service.importFullArchive(bytes, FullImportMode.RESTORE, snapshots) }
            assertThat(result.isFailure).isTrue()
            assertThat(drafts.list()).containsExactly(local)
            assertThat(snapshots.listSnapshots()).isEmpty()
        }
    }

    @Test
    fun snapshotWriteFailureAndValidButAlteredReadbackAbortBeforeClear() = runTest {
        restore(fixture())
        val before = service.exportFullSnapshot()
        val broken = object : BackupFileStore by snapshots {
            override suspend fun writeSnapshot(name: String, content: String): String = error("磁盘已满")
        }
        val altered = object : BackupFileStore by snapshots {
            override suspend fun readSnapshot(name: String) = service.encode(before.copy(priceCheckPlans = emptyList()))
        }
        var reachedCommit = false
        service.onAfterClearBeforeCommit = { reachedCommit = true }
        for (store in listOf(broken, altered)) {
            assertThat(runCatching { restore(fixture(), store) }.isFailure).isTrue()
            assertThat(reachedCommit).isFalse()
            assertThat(service.exportFullSnapshot()).isEqualTo(before)
        }
    }

    @Test
    fun unreadableLocalDraftPreventsIncompleteRollbackSnapshot() = runTest {
        restore(fixture())
        val before = snapshots.listSnapshots()
        folder.root.resolve("drafts/broken.json").writeText("{")
        assertThat(runCatching { restore(fixture()) }.isFailure).isTrue()
        assertThat(snapshots.listSnapshots()).isEqualTo(before)
        assertThat(db.merchantDao().getAllMerchants()).hasSize(2)
        assertThat(drafts.list()).hasSize(3)
    }

    @Test
    fun replacementRestoresBothMembershipsFavoritesPlansFollowsAndRevision() = runTest {
        drafts.save(fixture().personalLists!!.drafts.first())
        val incoming = fixture()
        val summary = restore(service.decode(service.encode(incoming)))
        assertThat(summary.snapshotName).isNotNull()
        val actual = service.exportFull()
        assertThat(actual.catalogImports.map { it.merchantId }).containsExactly("m", "m")
        assertThat(actual.priceCheckPlans).isEqualTo(incoming.priceCheckPlans)
        assertThat(actual.followedLists).isEqualTo(incoming.followedLists)
        assertThat(actual.personalLists).isEqualTo(incoming.personalLists)
        assertThat(drafts.list().single { it.isRevisionDraft }.workId).isEqualTo("w")
        assertThat(entries.isFavorite(key)).isTrue()
        assertThat(entries.taste(key)).isEqualTo(SavedEntryTaste.LIKE)
        assertThat(works.list().single().workId).isEqualTo("w")
        assertThat(preferences.readHideAmounts()).isTrue()
    }

    @Test
    fun interruptedAfterExternalWritesRethrowsAndSurvivesDatabaseAndStoreReopen() = runTest {
        val empty = service.exportFull()
        restore(fixture())
        val before = service.exportFullSnapshot()
        val failure = IllegalStateException("关联恢复中断")
        service.onAfterClearBeforeCommit = {
            check(drafts.list().isEmpty() && follows.list().isEmpty() && works.list().isEmpty())
            check(!preferences.readHideAmounts())
            throw failure
        }
        val result = runCatching { restore(empty) }
        val thrown = result.exceptionOrNull()
        assertThat(thrown).isInstanceOf(IllegalStateException::class.java)
        assertThat(thrown?.message).isEqualTo(failure.message)
        assertThat(result.getOrNull()).isNull()
        close()
        open()
        assertThat(service.exportFullSnapshot()).isEqualTo(before)
        assertThat(entries.isFavorite(key)).isTrue()
        assertThat(preferences.readHideAmounts()).isTrue()
    }
}

