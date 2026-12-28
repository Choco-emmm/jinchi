package com.campuseats.ui.lists

import com.campuseats.storage.backup.CampusListDraft
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * 显式持久/状态常量，禁止使用 `::class.simpleName`。
 */
object FoodListSaveState {
    const val IDLE = "IDLE"
    const val SAVING = "SAVING"
    const val SAVED = "SAVED"
    const val FAILED = "FAILED"
}

/**
 * 所见即所得食单编辑器的纯自动保存控制器。
 *
 * 关键保证：
 * - 单写者串行队列（[Mutex]）+ 单调递增 [versionSeq] 循环：较旧的慢写入绝不会覆盖较新的内存编辑。
 * - 写入失败时绝不回滚或丢弃最新内存草稿，转为 [FoodListSaveState.FAILED] 并支持 [retry]。
 * - 每次真正落盘时使用可注入的 [clock] 更新 `updatedAtEpochMillis`。
 */
class FoodListAutosaveController(
    initialDraft: CampusListDraft,
    private val scope: CoroutineScope,
    private val saveFn: suspend (CampusListDraft) -> Unit,
    private val clock: () -> Long = com.campuseats.core.SystemClock()::nowEpochMillis,
    private val debounceMillis: Long = DEFAULT_DEBOUNCE_MILLIS,
) {
    private val stateLock = Any()
    private val writeMutex = Mutex()

    private val _currentDraft = MutableStateFlow(initialDraft)
    val currentDraft: StateFlow<CampusListDraft> = _currentDraft.asStateFlow()

    private val _saveState = MutableStateFlow(FoodListSaveState.IDLE)
    val saveState: StateFlow<String> = _saveState.asStateFlow()

    private val _lastErrorMessage = MutableStateFlow<String?>(null)
    val lastErrorMessage: StateFlow<String?> = _lastErrorMessage.asStateFlow()

    private val _hasUnsavedChanges = MutableStateFlow(false)
    val hasUnsavedChanges: StateFlow<Boolean> = _hasUnsavedChanges.asStateFlow()

    private var versionSeq: Long = 0L
    private var persistedVersion: Long = 0L
    private var resetEpoch: Long = 0L
    private var debounceJob: Job? = null
    private var writerJob: Job? = null

    /**
     * 更新当前内存草稿并调度防抖自动保存。
     */
    fun update(draft: CampusListDraft) {
        synchronized(stateLock) {
            versionSeq += 1L
            _currentDraft.value = draft
            _hasUnsavedChanges.value = true
            _lastErrorMessage.value = null
            scheduleDebounceLocked()
        }
    }

    /**
     * 基于最新内存草稿执行原子变换并调度防抖自动保存。
     */
    fun update(transform: (CampusListDraft) -> CampusListDraft) {
        synchronized(stateLock) {
            val next = transform(_currentDraft.value)
            versionSeq += 1L
            _currentDraft.value = next
            _hasUnsavedChanges.value = true
            _lastErrorMessage.value = null
            scheduleDebounceLocked()
        }
    }

    /**
     * 取消防抖等待并立即串行落盘；若有待保存改动，挂起直到最新版本号落盘完成或失败。
     * 返回 `true` 表示当前最新状态已安全落盘（或无未保存改动），`false` 表示写入失败。
     */
    suspend fun flushNow(): Boolean {
        synchronized(stateLock) {
            debounceJob?.cancel()
            debounceJob = null
        }
        return persistLoop(forceRetryIfFailed = false)
    }

    /**
     * 在失败后手动重试保存（立即执行，不等待防抖）。
     */
    fun retry() {
        synchronized(stateLock) {
            debounceJob?.cancel()
            debounceJob = null
            _lastErrorMessage.value = null
        }
        launchWriter(forceRetryIfFailed = true)
    }

    /**
     * 挂起版本的重试，便于测试或退出前显式等待恢复结果。
     */
    suspend fun retryNow(): Boolean {
        synchronized(stateLock) {
            debounceJob?.cancel()
            debounceJob = null
            _lastErrorMessage.value = null
        }
        return persistLoop(forceRetryIfFailed = true)
    }

    /**
     * 切换到另一份草稿或重置控制器状态，取消挂起的防抖任务，使在途旧写入不再回写状态。
     */
    fun reset(draft: CampusListDraft) {
        synchronized(stateLock) {
            debounceJob?.cancel()
            debounceJob = null
            resetEpoch += 1L
            versionSeq += 1L
            persistedVersion = versionSeq
            _currentDraft.value = draft
            _hasUnsavedChanges.value = false
            _saveState.value = FoodListSaveState.IDLE
            _lastErrorMessage.value = null
        }
    }

    private fun scheduleDebounceLocked() {
        debounceJob?.cancel()
        val scheduledEpoch = resetEpoch
        debounceJob = scope.launch {
            if (debounceMillis > 0L) {
                delay(debounceMillis)
            }
            val stillSameEpoch = synchronized(stateLock) { resetEpoch == scheduledEpoch }
            if (stillSameEpoch) {
                launchWriter(forceRetryIfFailed = false)
            }
        }
    }

    private fun launchWriter(forceRetryIfFailed: Boolean) {
        writerJob = scope.launch {
            persistLoop(forceRetryIfFailed = forceRetryIfFailed)
        }
    }

    private suspend fun persistLoop(forceRetryIfFailed: Boolean): Boolean = writeMutex.withLock {
        var allowFailedRetry = forceRetryIfFailed
        while (true) {
            val snapshot: CampusListDraft
            val targetVersion: Long
            val targetEpoch: Long
            synchronized(stateLock) {
                val dirty = versionSeq > persistedVersion
                val shouldWrite = dirty || (allowFailedRetry && _saveState.value == FoodListSaveState.FAILED)
                if (!shouldWrite) {
                    return@withLock _saveState.value != FoodListSaveState.FAILED
                }
                snapshot = _currentDraft.value
                targetVersion = versionSeq
                targetEpoch = resetEpoch
                _saveState.value = FoodListSaveState.SAVING
                _lastErrorMessage.value = null
            }
            allowFailedRetry = false

            val stamped = snapshot.copy(updatedAtEpochMillis = clock())
            try {
                saveFn(stamped)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Throwable) {
                synchronized(stateLock) {
                    if (resetEpoch != targetEpoch) return@withLock false
                    // 写入失败时绝不回滚或丢弃最新内存草稿。
                    _hasUnsavedChanges.value = true
                    _saveState.value = FoodListSaveState.FAILED
                    _lastErrorMessage.value = failure.message
                        ?.trim()
                        ?.takeIf { it.isNotEmpty() }
                        ?: DEFAULT_ERROR_MESSAGE
                }
                return@withLock false
            }

            val finished = synchronized(stateLock) {
                if (resetEpoch != targetEpoch) {
                    return@withLock true
                }
                persistedVersion = maxOf(persistedVersion, targetVersion)
                if (versionSeq == targetVersion) {
                    // 仅当写入期间没有更新的编辑到达时，才把落盘时间戳同步到内存草稿。
                    _currentDraft.value = stamped
                    _hasUnsavedChanges.value = false
                    _saveState.value = FoodListSaveState.SAVED
                    _lastErrorMessage.value = null
                    true
                } else {
                    // 写入期间又有更新的编辑到达，保持最新内存草稿不变，立即进入下一轮串行写入。
                    false
                }
            }
            if (finished) return@withLock true
        }
        @Suppress("UNREACHABLE_CODE")
        true
    }

    companion object {
        const val DEFAULT_DEBOUNCE_MILLIS = 500L
        const val DEFAULT_ERROR_MESSAGE = "保存失败，请检查存储空间后重试"
    }
}
