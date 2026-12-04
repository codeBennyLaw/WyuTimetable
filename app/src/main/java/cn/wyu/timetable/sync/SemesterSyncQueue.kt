package cn.wyu.timetable.sync

import java.util.concurrent.atomic.AtomicBoolean

/** 单学期和批量刷新共用的队列闸门。 */
internal class SyncAdmission {
    private val running = AtomicBoolean(false)
    val isRunning: Boolean get() = running.get()
    fun acquire(): Boolean = running.compareAndSet(false, true)
    fun release() { running.set(false) }
}

data class SemesterSyncTarget(val code: String, val label: String) {
    val displayLabel: String get() = label.ifBlank { code }
}

data class SemesterSyncFailure(val semester: SemesterSyncTarget, val message: String)

data class SemesterSyncSummary(
    val total: Int,
    val succeeded: List<String>,
    val failures: List<SemesterSyncFailure>,
    val sessionExpired: Boolean
) {
    val skipped: Int get() = total - succeeded.size - failures.size
    fun message(): String = buildString {
        append("刷新完成：成功 ${succeeded.size}/$total 个学期")
        if (failures.isNotEmpty()) {
            append("，失败 ${failures.size} 个")
            failures.forEach { append("\n${it.semester.displayLabel}：${it.message}") }
        }
        if (sessionExpired) append("\n登录已失效，剩余 $skipped 个学期未刷新，请重新登录")
    }
}

/** 同步工作器，调用方负责线程和回调。 */
internal object SemesterSyncQueue {
    fun run(
        targets: List<SemesterSyncTarget>,
        onProgress: (Int, Int, SemesterSyncTarget) -> Unit,
        isSessionExpired: (Exception) -> Boolean,
        canContinue: () -> Boolean = { true },
        sync: (SemesterSyncTarget) -> Unit
    ): SemesterSyncSummary {
        val queue = targets.distinctBy { it.code }
        val succeeded = mutableListOf<String>()
        val failures = mutableListOf<SemesterSyncFailure>()
        var expired = false
        for ((index, target) in queue.withIndex()) {
            if (!canContinue()) break
            onProgress(index + 1, queue.size, target)
            try {
                sync(target)
                succeeded += target.code
            } catch (error: Exception) {
                if (isSessionExpired(error)) {
                    expired = true
                    break
                }
                failures += SemesterSyncFailure(target, error.message ?: "同步失败，已保留本地数据")
            }
        }
        return SemesterSyncSummary(queue.size, succeeded, failures, expired)
    }
}
