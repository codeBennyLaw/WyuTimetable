package cn.wyu.timetable

import cn.wyu.timetable.ui.SpatialSpring
import org.junit.Assert.*
import org.junit.Test

class SpatialSpringTest {
    @Test fun changingFadeResponseKeepsItsPoseAndMomentum() {
        val motion = SpatialSpring(floatArrayOf(0f), stiffness = 720f)
        motion.target(floatArrayOf(1f))
        repeat(4) { motion.advance(1f / 120) }
        val position = motion.position.copyOf()
        val velocity = motion.velocity.copyOf()
        motion.setStiffness(240f)
        motion.target(floatArrayOf(0f))
        assertArrayEquals(position, motion.position, 0f)
        assertArrayEquals(velocity, motion.velocity, 0f)
        motion.advance(.001f)
        assertTrue("反向收起承接尚未耗散的展开动量", motion.position[0] > position[0])
        repeat(120) { motion.advance(1f / 120) }
        assertEquals(0f, motion.position[0], 0f)
    }

    @Test fun aReversedTargetKeepsPositionAndVelocity() {
        val motion = SpatialSpring(floatArrayOf(10f, 30f, 50f, 100f, 0f))
        motion.target(floatArrayOf(400f, 600f, 800f, 900f, 1f))
        repeat(5) { motion.advance(1f / 60) }
        val position = motion.position.copyOf()
        val velocity = motion.velocity.copyOf()
        motion.target(floatArrayOf(10f, 30f, 50f, 100f, 0f))
        assertArrayEquals(position, motion.position, 0f)
        assertArrayEquals(velocity, motion.velocity, 0f)
        motion.advance(.001f)
        assertTrue("第一瞬间仍承接入场动量", motion.position[0] > position[0])
        repeat(100) { motion.advance(1f / 60) }
        assertArrayEquals(floatArrayOf(10f, 30f, 50f, 100f, 0f), motion.position, 0f)
    }

    @Test fun theSameElapsedTimeHasTheSamePoseAcrossRefreshRates() {
        val a = SpatialSpring(floatArrayOf(0f, 0f, 50f, 80f, 0f))
        val b = SpatialSpring(a.position)
        val goal = floatArrayOf(500f, 900f, 1000f, 1500f, 1f)
        a.target(goal); b.target(goal)
        repeat(6) { a.advance(1f / 60) }
        repeat(12) { b.advance(1f / 120) }
        assertArrayEquals(a.position, b.position, .002f)
        assertArrayEquals(a.velocity, b.velocity, .02f)
        assertTrue("长时间掉帧也能收敛", a.advance(5f))
        assertArrayEquals(goal, a.position, 0f)
        assertArrayEquals(FloatArray(5), a.velocity, 0f)
    }

    @Test fun movingTheDestinationDoesNotRebaseTheCurrentWindow() {
        val motion = SpatialSpring(floatArrayOf(500f, 600f, 900f, 1200f, 1f))
        motion.target(floatArrayOf(100f, 120f, 80f, 50f, 0f))
        repeat(8) { motion.advance(1f / 120) }
        val position = motion.position.copyOf()
        val velocity = motion.velocity.copyOf()
        motion.target(floatArrayOf(200f, 160f, 100f, 70f, 0f))
        assertArrayEquals(position, motion.position, 0f)
        assertArrayEquals(velocity, motion.velocity, 0f)
        repeat(120) { motion.advance(1f / 120) }
        assertArrayEquals(floatArrayOf(200f, 160f, 100f, 70f, 0f), motion.position, 0f)
    }
}
