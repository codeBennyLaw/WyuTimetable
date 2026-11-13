package cn.wyu.timetable.ui

import kotlin.math.exp
import kotlin.math.sqrt

/** 临界阻尼轨迹乘以平滑收敛包络，保留初始速度并在统一时长准确到达目标。 */
internal class OriginMotionCurve(initial: FloatArray, stiffness: Float = OriginAppearance.SPATIAL_STIFFNESS) {
    val position = initial.copyOf()
    val velocity = FloatArray(initial.size)
    val target = initial.copyOf()
    private val start = initial.copyOf()
    private val incoming = FloatArray(initial.size)
    private val omega = sqrt(stiffness)
    private var elapsed = 0f
    private var duration = OriginAppearance.DURATION_MILLIS / 1000f

    fun target(values: FloatArray) = begin(values, OriginAppearance.DURATION_MILLIS / 1000f)

    /** 布局更新目标时继续使用剩余时间，不能不断推迟同一次开合的截止时间。 */
    fun retarget(values: FloatArray) {
        if (!target.contentEquals(values)) begin(values, (duration - elapsed).coerceAtLeast(0f))
    }

    private fun begin(values: FloatArray, seconds: Float) {
        position.copyInto(start); velocity.copyInto(incoming); values.copyInto(target)
        elapsed = 0f; duration = seconds
    }

    fun snap(values: FloatArray) {
        values.copyInto(position); values.copyInto(target); values.copyInto(start)
        velocity.fill(0f); incoming.fill(0f); elapsed = duration
    }

    fun advance(seconds: Float): Boolean {
        elapsed = (elapsed + seconds.coerceAtLeast(0f)).coerceAtMost(duration)
        if (duration <= 0f || elapsed >= duration - .000001f) { snap(target); return true }
        val t = elapsed / duration
        val smooth = t * t * t * (10f + t * (-15f + 6f * t))
        val envelope = 1f - smooth
        val derivative = -30f * t * t * (1f - t) * (1f - t) / duration
        val decay = exp(-omega * elapsed)
        for (i in position.indices) {
            val distance = start[i] - target[i]
            val tension = incoming[i] + omega * distance
            val displacement = (distance + tension * elapsed) * decay
            val speed = (incoming[i] - omega * tension * elapsed) * decay
            position[i] = target[i] + displacement * envelope
            velocity[i] = speed * envelope + displacement * derivative
        }
        return false
    }
}
