package com.campuseats.ui.lists

import com.campuseats.storage.backup.CampusListDraft
import com.campuseats.storage.backup.CampusListDraftStore
import com.campuseats.storage.backup.ListRecommendation
import com.campuseats.storage.backup.RulePackMerchant
import com.google.common.truth.Truth.assertThat
import java.io.IOException
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@OptIn(ExperimentalCoroutinesApi::class)
class FoodListAutosaveControllerTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun sampleDraft(
        id: String = UUID.randomUUID().toString(),
        name: String = "初始食单",
        note: String = "",
    ) = CampusListDraft(
        id = id,
        name = name,
        author = "",
        note = note,
        merchants = emptyMap(),
        createdAtEpochMillis = 1_000L,
        updatedAtEpochMillis = 1_000L,
    )

    @Test
    fun outOfOrderSlowWriteNeverOverwritesNewerEdit() = runTest {
        val firstWriteStarted = CompletableDeferred<Unit>()
        val releaseFirstWrite = CompletableDeferred<Unit>()
        val persistedLog = CopyOnWriteArrayList<CampusListDraft>()
        var now = 2_000L

        val controller = FoodListAutosaveController(
            initialDraft = sampleDraft(name = "初始"),
            scope = this,
            saveFn = { draft ->
                if (draft.name == "较旧版本") {
                    firstWriteStarted.complete(Unit)
                    releaseFirstWrite.await()
                }
                persistedLog += draft
            },
            clock = { now.also { now += 100L } },
            debounceMillis = 100L,
        )

        // 第一次编辑触发慢写入。
        controller.update { it.copy(name = "较旧版本") }
        advanceTimeBy(100L)
        firstWriteStarted.await()
        assertThat(controller.saveState.value).isEqualTo(FoodListSaveState.SAVING)

        // 慢写入尚未完成时，用户继续产生更新的编辑。
        controller.update { it.copy(name = "最新版本", note = "新简介") }
        assertThat(controller.currentDraft.value.name).isEqualTo("最新版本")
        assertThat(controller.hasUnsavedChanges.value).isTrue()

        // 放行第一次慢写入：它绝不能把内存态回退成“较旧版本”，且随后应串行写出“最新版本”。
        releaseFirstWrite.complete(Unit)
        advanceUntilIdle()

        assertThat(controller.currentDraft.value.name).isEqualTo("最新版本")
        assertThat(controller.currentDraft.value.note).isEqualTo("新简介")
        assertThat(controller.saveState.value).isEqualTo(FoodListSaveState.SAVED)
        assertThat(controller.hasUnsavedChanges.value).isFalse()
        assertThat(persistedLog.map { it.name }).containsExactly("较旧版本", "最新版本").inOrder()
        assertThat(persistedLog.last().note).isEqualTo("新简介")
        assertThat(persistedLog.last().updatedAtEpochMillis).isEqualTo(2_100L)
    }

    @Test
    fun writeFailureRetainsInMemoryDraftAndRetryRecovers() = runTest {
        var shouldFail = true
        val persisted = mutableListOf<CampusListDraft>()
        var now = 5_000L

        val controller = FoodListAutosaveController(
            initialDraft = sampleDraft(name = "初始食单"),
            scope = this,
            saveFn = { draft ->
                if (shouldFail) throw IOException("磁盘空间不足")
                persisted += draft
            },
            clock = { now.also { now += 50L } },
            debounceMillis = 200L,
        )

        controller.update { it.copy(name = "不能丢失的草稿", note = "写了一半的推荐理由") }
        advanceTimeBy(200L)
        advanceUntilIdle()

        // 写入失败：最新内存草稿必须完整保留，不得回滚。
        assertThat(controller.saveState.value).isEqualTo(FoodListSaveState.FAILED)
        assertThat(controller.lastErrorMessage.value).contains("磁盘空间不足")
        assertThat(controller.hasUnsavedChanges.value).isTrue()
        assertThat(controller.currentDraft.value.name).isEqualTo("不能丢失的草稿")
        assertThat(controller.currentDraft.value.note).isEqualTo("写了一半的推荐理由")
        assertThat(persisted).isEmpty()

        // 恢复磁盘后点击重试，成功落盘。
        shouldFail = false
        controller.retry()
        advanceUntilIdle()

        assertThat(controller.saveState.value).isEqualTo(FoodListSaveState.SAVED)
        assertThat(controller.lastErrorMessage.value).isNull()
        assertThat(controller.hasUnsavedChanges.value).isFalse()
        assertThat(persisted).hasSize(1)
        assertThat(persisted.single().name).isEqualTo("不能丢失的草稿")
        assertThat(persisted.single().updatedAtEpochMillis).isEqualTo(5_050L)
    }

    @Test
    fun flushNowPersistsImmediatelyAndUpdatesClockTimestamp() = runTest {
        val persisted = mutableListOf<CampusListDraft>()
        var now = 9_000L

        val controller = FoodListAutosaveController(
            initialDraft = sampleDraft(name = "草稿A"),
            scope = this,
            saveFn = { persisted += it },
            clock = { now },
            debounceMillis = 10_000L,
        )

        // 无未保存改动时 flushNow 直接成功且不触发多余写入。
        assertThat(controller.flushNow()).isTrue()
        assertThat(persisted).isEmpty()

        // 编辑后不等待 10 秒防抖，调用 flushNow 立即落盘。
        controller.update { it.copy(name = "草稿B") }
        assertThat(controller.hasUnsavedChanges.value).isTrue()

        now = 9_500L
        assertThat(controller.flushNow()).isTrue()
        assertThat(persisted).hasSize(1)
        assertThat(persisted.single().name).isEqualTo("草稿B")
        assertThat(persisted.single().updatedAtEpochMillis).isEqualTo(9_500L)
        assertThat(controller.currentDraft.value.updatedAtEpochMillis).isEqualTo(9_500L)
        assertThat(controller.saveState.value).isEqualTo(FoodListSaveState.SAVED)
        assertThat(controller.hasUnsavedChanges.value).isFalse()
    }

    @Test
    fun offlineEditsPersistToLocalDraftStoreCleanly() = runTest {
        val store = CampusListDraftStore(tempFolder.newFolder("offline-drafts"))
        val initial = sampleDraft(name = "离线夜宵单")
        var now = 12_000L

        val controller = FoodListAutosaveController(
            initialDraft = initial,
            scope = this,
            saveFn = { store.save(it) },
            clock = { now.also { now += 1_000L } },
            debounceMillis = 50L,
        )

        controller.update {
            it.copy(
                merchants = mapOf("m1" to RulePackMerchant("北门烧烤", "ON_SITE", publicIntro = "炭火现烤")),
                recommendations = listOf(ListRecommendation(id = "r1", name = "烤茄子", priceText = "12元")),
            )
        }
        assertThat(controller.flushNow()).isTrue()

        val loaded = store.list()
        assertThat(loaded).hasSize(1)
        assertThat(loaded.single().id).isEqualTo(initial.id)
        assertThat(loaded.single().merchants["m1"]?.name).isEqualTo("北门烧烤")
        assertThat(loaded.single().recommendations.single().name).isEqualTo("烤茄子")
        assertThat(loaded.single().updatedAtEpochMillis).isEqualTo(12_000L)
    }

    @Test
    fun resetCancelsPendingDebounceAndIsolatesNewDraft() = runTest {
        val firstWriteStarted = CompletableDeferred<Unit>()
        val releaseFirstWrite = CompletableDeferred<Unit>()
        val persisted = CopyOnWriteArrayList<CampusListDraft>()
        val draftA = sampleDraft(name = "草稿A")
        val draftB = sampleDraft(name = "草稿B")

        val controller = FoodListAutosaveController(
            initialDraft = draftA,
            scope = this,
            saveFn = { draft ->
                if (draft.id == draftA.id) {
                    firstWriteStarted.complete(Unit)
                    releaseFirstWrite.await()
                }
                persisted += draft
            },
            clock = { 20_000L },
            debounceMillis = 50L,
        )

        controller.update { it.copy(name = "草稿A已改") }
        advanceTimeBy(50L)
        firstWriteStarted.await()

        // 在草稿 A 写入尚未完成时切换到草稿 B。
        controller.reset(draftB)
        assertThat(controller.currentDraft.value.id).isEqualTo(draftB.id)
        assertThat(controller.saveState.value).isEqualTo(FoodListSaveState.IDLE)
        assertThat(controller.hasUnsavedChanges.value).isFalse()

        releaseFirstWrite.complete(Unit)
        advanceUntilIdle()

        // 草稿 A 的旧写入结束不会覆盖草稿 B 的状态。
        assertThat(controller.currentDraft.value.id).isEqualTo(draftB.id)
        assertThat(controller.currentDraft.value.name).isEqualTo("草稿B")
        assertThat(controller.saveState.value).isEqualTo(FoodListSaveState.IDLE)
    }
}
