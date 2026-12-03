package cn.wyu.timetable

import cn.wyu.timetable.ui.dialog.OriginAppearance
import cn.wyu.timetable.ui.dialog.OriginMotionCurve
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.abs

class OriginAppearanceTest {
    @Test fun fadeIsVisibleAcrossSeveralFramesAtBothRefreshRates() {
        for (rate in listOf(60, 120)) for (opening in listOf(true, false)) {
            val spring = OriginMotionCurve(floatArrayOf(if (opening) 0f else 1f))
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

    @Test fun theSurfaceIsVisibleWhileStillNearItsEntry() {
        for (rate in listOf(60, 90, 120)) {
            val geometry = OriginMotionCurve(floatArrayOf(0f))
            val opacity = OriginMotionCurve(floatArrayOf(0f))
            geometry.target(floatArrayOf(1f)); opacity.target(floatArrayOf(1f))
            var visibleNearSource = 0f
            repeat(rate) {
                geometry.advance(1f / rate); opacity.advance(1f / rate)
                if (geometry.position[0] <= .45f && OriginAppearance.opacity(opacity.position[0]) >= .15f) visibleNearSource += 1f / rate
            }
            assertTrue("$rate Hz：入口附近至少有40毫秒清晰可辨的展开，而非透明地移到中央", visibleNearSource >= .039f)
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
        assertTrue("几何进度4%时表面已能辨识入口", OriginAppearance.opacity(.04f) >= .15f)
        for (alpha in listOf(0f, .1f, .5f, .9f, 1f))
            assertEquals(alpha, OriginAppearance.opacity(OriginAppearance.opacityProgress(alpha)), .00001f)
    }
}
