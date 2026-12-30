package com.campuseats.notify

import android.content.Context
import android.os.PowerManager
import java.io.Closeable
import java.util.concurrent.atomic.AtomicBoolean

/** 每次调用返回本次通知独占的释放句柄。获取失败时返回 null，仍继续处理通知。 */
interface WakeLockPort {
    fun acquire(timeoutMillis: Long): Closeable?
}

object NoOpWakeLockPort : WakeLockPort {
    override fun acquire(timeoutMillis: Long): Closeable? = null
}

class AndroidWakeLockPort(context: Context) : WakeLockPort {
    private val powerManager = context.getSystemService(Context.POWER_SERVICE) as? PowerManager

    override fun acquire(timeoutMillis: Long): Closeable? {
        val manager = powerManager ?: return null
        // 每个任务都有完整的超时时间。旧任务结束或超时不会释放新任务的锁。
        val lock = try {
            manager.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, TAG).apply {
                setReferenceCounted(false)
                acquire(timeoutMillis)
            }
        } catch (_: RuntimeException) {
            return null
        }
        val closed = AtomicBoolean()
        return Closeable {
            if (closed.compareAndSet(false, true)) {
                try {
                    if (lock.isHeld) lock.release()
                } catch (_: RuntimeException) {
                    // 系统超时可能发生在检查与释放之间，不能覆盖通知处理结果或协程取消。
                }
            }
        }
    }

    private companion object {
        const val TAG = "campus-eats:notify-wake-lock"
    }
}
