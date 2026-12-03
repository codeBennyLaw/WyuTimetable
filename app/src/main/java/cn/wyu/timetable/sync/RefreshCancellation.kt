package cn.wyu.timetable.sync

import java.net.HttpURLConnection
import java.util.concurrent.CancellationException
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicReference

/** 一次手动刷新拥有独立的取消信号与网络连接。 */
internal class RefreshCancellation {
    private enum class State { FETCHING, CANCELLED, SEALED }
    private val state = AtomicReference(State.FETCHING)
    private val connectionLock = Any()
    private var worker: Thread? = null
    private var connection: HttpURLConnection? = null

    val isCancelled: Boolean get() = state.get() == State.CANCELLED
    val canCancel: Boolean get() = state.get() == State.FETCHING

    fun cancel(): Boolean {
        if (!state.compareAndSet(State.FETCHING, State.CANCELLED)) return false
        val active = synchronized(connectionLock) {
            worker?.interrupt()
            connection
        }
        if (active != null) disconnectExecutor.execute { runCatching { active.disconnect() } }
        return true
    }

    fun checkActive() {
        if (isCancelled) throw CancellationException("已取消刷新")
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
        return try {
            checkActive()
            work().also { seal() }
        } catch (failure: Exception) {
            seal()
            throw failure
        } finally {
            synchronized(connectionLock) {
                worker = null
                connection = null
                if (isCancelled) Thread.interrupted()
            }
            if (previous == null) active.remove() else active.set(previous)
        }
    }

    companion object {
        private val active = ThreadLocal<RefreshCancellation>()
        private val disconnectExecutor = Executors.newCachedThreadPool()
        fun current(): RefreshCancellation? = active.get()
    }
}
