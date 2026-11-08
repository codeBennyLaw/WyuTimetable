package cn.wyu.timetable

import cn.wyu.timetable.ui.OriginAppearance
import cn.wyu.timetable.ui.SpatialSpring
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.abs

class OriginAppearanceTest {
    @Test fun fadeIsVisibleAcrossSeveralFramesAtBothRefreshRates() {
        for (rate in listOf(60, 120)) for (opening in listOf(true, false)) {
            val spring = SpatialSpring(floatArrayOf(if (opening) 0f else 1f), stiffness = 240f)
            spring.target(floatArrayOf(if (opening) 1f else 0f))
            val alphas = mutableListOf(OriginAppearance.opacity(spring.position[0]))
            repeat(rate) {
                spring.advance(1f / rate)
                alphas += OriginAppearance.opacity(spring.position[0])
            }
            assertTrue("$rate Hz 渐变应跨过多个可见帧", alphas.count { it in .03f.. .97f } >= if (rate == 60) 3 else 6)
            assertTrue("不能在一帧内突然变亮或变暗", alphas.zipWithNext().all { (a, b) -> abs(a - b) < if (rate == 60) .35f else .2f })
            assertTrue("透明度与运动方向一致", alphas.zipWithNext().all { (a, b) -> if (opening) b >= a else b <= a })
            assertEquals(if (opening) 1f else 0f, alphas.last(), 0f)
            assertTrue("100毫秒时仍有明显的透明度过渡", alphas[rate / 10] in .15f.. .85f)
        }
    }

    @Test fun outlineKeepsItsSourceShapeThenSettlesGently() {
        assertEquals(0f, OriginAppearance.shapeBlend(0f), 0f)
        assertTrue("入口附近不急着变方", OriginAppearance.shapeBlend(.02f) < .001f)
        assertTrue(OriginAppearance.shapeBlend(.15f) < .06f)
        assertTrue("过渡中段仍有轮廓舒展", OriginAppearance.shapeBlend(.5f) in .5f.. .8f)
        assertEquals(1f, OriginAppearance.shapeBlend(.85f), 0f)
        assertEquals(1f, OriginAppearance.shapeBlend(1f), 0f)
        assertTrue("落到窗口圆角前变化应已经很小", 1f - OriginAppearance.shapeBlend(.849f) < .00001f)
    }

    @Test fun overshootCannotCreateInvalidOpacityOrOutline() {
        for (progress in listOf(-1f, 0f, .01f, .2f, .5f, .9f, 1f, 2f)) {
            assertTrue(OriginAppearance.opacity(progress) in 0f..1f)
            assertTrue(OriginAppearance.shapeBlend(progress) in 0f..1f)
        }
    }
}
