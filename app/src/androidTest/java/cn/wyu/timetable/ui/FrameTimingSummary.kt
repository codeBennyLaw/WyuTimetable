package cn.wyu.timetable.ui

import android.os.Build
import android.view.FrameMetrics
import org.json.JSONObject
import kotlin.math.ceil

internal data class FrameTiming(val total: Long, val budget: Long, val missedVsync: Boolean) {
    companion object {
        fun from(frame: FrameMetrics, displayBudget: Long): FrameTiming {
            val duration = frame.getMetric(FrameMetrics.TOTAL_DURATION)
            val deadline = if (Build.VERSION.SDK_INT >= 31) frame.getMetric(FrameMetrics.DEADLINE) else 0L
            return FrameTiming(duration, deadline.takeIf { it > 0 } ?: displayBudget,
                frame.getMetric(FrameMetrics.INTENDED_VSYNC_TIMESTAMP) != frame.getMetric(FrameMetrics.VSYNC_TIMESTAMP))
        }
    }
}

internal fun frameTimingSummary(frames: List<FrameTiming>): JSONObject {
    val measured = frames.filter { it.total > 0 }
    val totals = measured.map { it.total }.sorted()
    fun percentile(fraction: Double): Any =
        totals.getOrNull(ceil(totals.size * fraction).toInt() - 1)?.div(1_000_000.0) ?: JSONObject.NULL
    return JSONObject().put("frames", measured.size).put("p50Millis", percentile(.50))
        .put("p95Millis", percentile(.95)).put("overBudget", measured.count { it.total > it.budget })
        .put("missedVsync", measured.count { it.missedVsync })
}
