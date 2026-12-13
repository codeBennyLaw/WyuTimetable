package cn.wyu.timetable.concurrent

import java.util.concurrent.Executors
import java.util.concurrent.ThreadFactory
import java.util.concurrent.atomic.AtomicInteger

/** 统一线程命名；执行器仍由各功能持有，沿用各自的串行、并发与释放边界。 */
internal object AppExecutors {
    private val sequence = AtomicInteger()
    private fun threads(name: String) = ThreadFactory { work -> Thread(work, "wyu-$name-${sequence.incrementAndGet()}") }

    fun single(name: String) = Executors.newSingleThreadExecutor(threads(name))
    fun fixed(name: String, workers: Int) = Executors.newFixedThreadPool(workers, threads(name))
    fun cached(name: String) = Executors.newCachedThreadPool(threads(name))
}
