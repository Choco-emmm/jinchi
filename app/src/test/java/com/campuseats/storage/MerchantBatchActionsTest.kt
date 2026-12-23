package com.campuseats.storage

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.campuseats.storage.db.CampusEatsDatabase
import com.campuseats.testutil.FakeClock
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class MerchantBatchActionsTest {

    private lateinit var database: CampusEatsDatabase
    private lateinit var clock: FakeClock
    private lateinit var repository: MerchantRepository

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        database = Room.inMemoryDatabaseBuilder(context, CampusEatsDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        clock = FakeClock(1_760_000_000_000L)
        repository = MerchantRepository(database, clock)
    }

    @After
    fun tearDown() {
        database.close()
    }

    private suspend fun makeMerchant(name: String): String = repository.createMerchant(
        MerchantDraft(name = name, supplyMode = SupplyMode.DELIVERY, channels = emptyList())
    ).merchant.id

    @Test
    fun batchSetStanceUpdatesExistingAndSkipsUnknown() = runTest {
        val aId = makeMerchant("南园")
        val bId = makeMerchant("花溪王")

        val affected = repository.batchSetStance(listOf(aId, bId, "missing-id"), MerchantStance.FAVORITE)

        assertThat(affected).containsExactly(aId, bId)
        val after = repository.observeAllMerchants().first().associateBy { it.merchant.id }
        assertThat(after.getValue(aId).merchant.stance).isEqualTo(MerchantStance.FAVORITE)
        assertThat(after.getValue(bId).merchant.stance).isEqualTo(MerchantStance.FAVORITE)
    }

    @Test
    fun batchSetArchivedArchivesAndRestores() = runTest {
        val aId = makeMerchant("南园")
        val bId = makeMerchant("花溪王")

        repository.batchSetArchived(listOf(aId, bId), archived = true)
        assertThat(repository.observeAllMerchants().first().all { it.merchant.isArchived }).isTrue()

        repository.batchSetArchived(listOf(aId), archived = false)
        val after = repository.observeAllMerchants().first().associateBy { it.merchant.id }
        assertThat(after.getValue(aId).merchant.isArchived).isFalse()
        assertThat(after.getValue(bId).merchant.isArchived).isTrue()
    }

    @Test
    fun batchAssignGroupAttachesAndDetaches() = runTest {
        val aId = makeMerchant("南园")
        val bId = makeMerchant("花溪王")
        val group = repository.createGroup("聚餐")

        val attached = repository.batchAssignGroup(
            listOf(aId, bId), group.id, GroupAssignMode.ATTACH
        )
        assertThat(attached).containsExactly(aId, bId)
        var after = repository.observeAllMerchants().first().associateBy { it.merchant.id }
        assertThat(after.getValue(aId).groups.map { it.id }).contains(group.id)
        assertThat(after.getValue(bId).groups.map { it.id }).contains(group.id)

        repository.batchAssignGroup(listOf(aId), group.id, GroupAssignMode.DETACH)
        after = repository.observeAllMerchants().first().associateBy { it.merchant.id }
        assertThat(after.getValue(aId).groups.map { it.id }).doesNotContain(group.id)
        assertThat(after.getValue(bId).groups.map { it.id }).contains(group.id)
    }

    @Test
    fun batchAssignGroupRejectsUnknownGroup() = runTest {
        val aId = makeMerchant("南园")

        val result = runCatching {
            repository.batchAssignGroup(listOf(aId), "missing-group", GroupAssignMode.ATTACH)
        }

        assertThat(result.isFailure).isTrue()
        val after = repository.observeAllMerchants().first().first()
        assertThat(after.groups).isEmpty()
    }
}
