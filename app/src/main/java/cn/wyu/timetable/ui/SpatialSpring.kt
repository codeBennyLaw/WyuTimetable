package cn.wyu.timetable.ui

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sqrt

/** 临界阻尼的解析解；重定向只修改目标，位置和速度始终保留。无需固定帧率。 */
internal class SpatialSpring(initial: FloatArray, stiffness: Float = 720f) {
    val position = initial.copyOf()
    val velocity = FloatArray(initial.size)
    val target = initial.copyOf()
    private var omega = sqrt(stiffness)

    /** 改变响应速度时保留位置与动量，开合反向不重新起步。 */
    fun setStiffness(value: Float) { omega = sqrt(value) }

    fun target(values: FloatArray) { values.copyInto(target) }

    fun snap(values: FloatArray) {
        values.copyInto(position)
        values.copyInto(target)
        velocity.fill(0f)
    }

    fun advance(seconds: Float): Boolean {
        val decay = exp(-omega * seconds)
        var settled = true
        for (i in position.indices) {
            val distance = position[i] - target[i]
            val tension = velocity[i] + omega * distance
            position[i] = target[i] + (distance + tension * seconds) * decay
            velocity[i] = (velocity[i] - omega * tension * seconds) * decay
            val precision = if (i == position.lastIndex) .001f else .25f
            if (abs(position[i] - target[i]) > precision || abs(velocity[i]) > precision * 8f) settled = false
        }
        if (settled) snap(target)
        return settled
    }
}
