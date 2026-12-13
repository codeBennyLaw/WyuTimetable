package cn.wyu.timetable.sync

import java.net.HttpURLConnection
import java.util.concurrent.CancellationException
import cn.wyu.timetable.concurrent.AppExecutors
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/** 一次手动刷新共用取消信号、当前连接和整体超时。 */
internal class RefreshCancellation(private val timeoutMillis: Long = 90_000L) {
    private enum class State { FETCHING, CANCELLED, TIMED_OUT, SEALED }
    class TimedOut : Exception("刷新超时")
    private val state = AtomicReference(State.FETCHING)
    private val connectionLock = Any()
    private var worker: Thread? = null
    private var connection: HttpURLConnection? = null

    val isCancelled: Boolean get() = state.get() == State.CANCELLED
    val canCancel: Boolean get() = state.get() == State.FETCHING

    fun cancel(): Boolean = stop(State.CANCELLED)

    private fun stop(reason: State): Boolean {
        if (!state.compareAndSet(State.FETCHING, reason)) return false
        val active = synchronized(connectionLock) {
            worker?.interrupt()
            connection
        }
        if (active != null) disconnectExecutor.execute { runCatching { active.disconnect() } }
        return true
    }

    fun checkActive() {
        when (state.get()) {
            State.CANCELLED -> throw CancellationException("已取消刷新")
            State.TIMED_OUT -> throw TimedOut()
            else -> Unit
        }
    }

    /** 在事务的最后一步决定取消和提交谁先发生。 */
    fun seal() {
        state.compareAndSet(State.FETCHING, State.SEALED)
        checkActive()
    }

    fun attach(value: HttpURLConnection) = synchronized(connectionLock) {
        checkActive()
        connection = value
    }

    fun release(value: HttpURLConnection?) = synchronized(connectionLock) {
        if (connection === value) connection = null
    }

    fun <T> run(work: () -> T): T {
        val previous = active.get()
        active.set(this)
        synchronized(connectionLock) { worker = Thread.currentThread() }
        val timeout = timeoutExecutor.schedule({ stop(State.TIMED_OUT) }, timeoutMillis, TimeUnit.MILLISECONDS)
        return try {
            checkActive()
            work().also { seal() }
        } catch (failure: Exception) {
            seal()
            throw failure
        } finally {
            timeout.cancel(false)
            synchronized(connectionLock) {
                worker = null
                connection = null
                if (isCancelled || state.get() == State.TIMED_OUT) Thread.interrupted()
            }
            if (previous == null) active.remove() else active.set(previous)
        }
    }

    companion object {
        private val active = ThreadLocal<RefreshCancellation>()
        private val disconnectExecutor = AppExecutors.cached("http-disconnect")
        private val timeoutExecutor = ScheduledThreadPoolExecutor(1).apply { removeOnCancelPolicy = true }
        fun current(): RefreshCancellation? = active.get()
    }
}
