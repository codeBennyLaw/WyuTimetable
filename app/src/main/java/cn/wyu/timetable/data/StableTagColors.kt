package cn.wyu.timetable.data

import kotlin.math.abs
import kotlin.math.floor

/** 已分配的颜色永久保留，删除或重新排列标签不会改变其他标签的颜色。 */
object StableTagColors {
    fun assign(saved: Map<String, Int>, labels: List<String>, reserved: Set<Int>): Map<String, Int> {
        val result = saved.toMutableMap()
        val used = (reserved + saved.values).toMutableSet()
        var slot = 0
        labels.filter { it.isNotBlank() && it !in result }.distinct().sorted().forEach { label ->
            var color: Int
            do { color = candidate(slot++) } while (color in used)
            result[label] = color
            used += color
        }
        return result
    }

    private fun candidate(index: Int): Int {
        val initial = listOf(0xffac7037.toInt(), 0xff5066a0.toInt(), 0xff935375.toInt())
        if (index < initial.size) return initial[index]
        val step = index - initial.size
        val hue = ((step + 1) * 0.618033988749895 % 1.0) * 6.0
        val saturation = 0.56 + (step / 24 % 4) * 0.07
        val lightness = listOf(0.46, 0.54, 0.40, 0.60)[step / 6 % 4]
        val chroma = (1 - abs(2 * lightness - 1)) * saturation
        val x = chroma * (1 - abs(hue % 2 - 1))
        val components = when (floor(hue).toInt()) {
            0 -> listOf(chroma, x, 0.0); 1 -> listOf(x, chroma, 0.0)
            2 -> listOf(0.0, chroma, x); 3 -> listOf(0.0, x, chroma)
            4 -> listOf(x, 0.0, chroma); else -> listOf(chroma, 0.0, x)
        }.map { ((it + lightness - chroma / 2) * 255).toInt().coerceIn(0, 255) }
        return (0xff shl 24) or (components[0] shl 16) or (components[1] shl 8) or components[2]
    }
}
