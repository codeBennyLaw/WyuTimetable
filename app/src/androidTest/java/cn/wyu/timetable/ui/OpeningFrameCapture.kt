package cn.wyu.timetable.ui

import android.app.Instrumentation
import android.os.Build
import android.os.Handler
import android.os.Looper
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

/** 在异步结果创建窗口后、首次绘制前安装观察器，避免同步消息被绘制屏障延后。 */
internal fun <T : Any> Instrumentation.captureOpening(find: () -> T?, action: () -> Unit): T {
    val result = CompletableFuture<T>()
    val handler = if (Build.VERSION.SDK_INT >= 28) Handler.createAsync(Looper.getMainLooper())
        else Handler(Looper.getMainLooper())
    val observer = object : Runnable {
        override fun run() {
            if (result.isDone) return
            try {
                val value = find()
                if (value != null) result.complete(value) else handler.postDelayed(this, 1)
            } catch (error: Throwable) { result.completeExceptionally(error) }
        }
    }
    try {
        runOnMainSync { observer.run(); action(); observer.run() }
        return result.get(8, TimeUnit.SECONDS)
    } finally { handler.removeCallbacks(observer) }
}
