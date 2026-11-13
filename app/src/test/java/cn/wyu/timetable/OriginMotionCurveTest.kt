package cn.wyu.timetable

import cn.wyu.timetable.ui.OriginMotionCurve
import org.junit.Assert.*
import org.junit.Test

class OriginMotionCurveTest {
    @Test fun everyDistanceAndDirectionFinishesAtTheSameTime() {
        for (rate in listOf(60, 90, 120)) for (distance in listOf(1f, 60f, 2000f)) for (reverse in listOf(false, true)) {
            val start = if (reverse) distance else 0f
            val end = if (reverse) 0f else distance
            val motion = OriginMotionCurve(floatArrayOf(start))
            motion.target(floatArrayOf(end))
            repeat(rate * 4 / 10 - 1) { assertFalse(motion.advance(1f / rate)) }
            assertTrue("$rate Hz / $distance：400ms完成", motion.advance(1f / rate))
            assertEquals(end, motion.position[0], 0f); assertEquals(0f, motion.velocity[0], 0f)
        }
    }

    @Test fun reversalKeepsTheCurrentPoseAndIncomingVelocity() {
        val motion = OriginMotionCurve(floatArrayOf(0f))
        motion.target(floatArrayOf(1000f)); motion.advance(.1f)
        val pose = motion.position.copyOf(); val speed = motion.velocity.copyOf()
        motion.target(floatArrayOf(0f))
        assertArrayEquals(pose, motion.position, 0f); assertArrayEquals(speed, motion.velocity, 0f)
        motion.advance(.0001f)
        assertTrue(motion.position[0] > pose[0])
        assertTrue(motion.advance(.4f)); assertEquals(0f, motion.position[0], 0f)
    }

    @Test fun movingTheDestinationKeepsTheOriginalDeadline() {
        val motion = OriginMotionCurve(floatArrayOf(0f))
        motion.target(floatArrayOf(1000f)); motion.advance(.2f)
        val pose = motion.position.copyOf(); val speed = motion.velocity.copyOf()
        motion.retarget(floatArrayOf(1200f))
        assertArrayEquals(pose, motion.position, 0f); assertArrayEquals(speed, motion.velocity, 0f)
        assertFalse(motion.advance(.19f)); assertTrue(motion.advance(.01f))
        assertEquals(1200f, motion.position[0], 0f)
    }

    @Test fun refreshRateAndLongGapsDoNotChangeTheDeadline() {
        val a = OriginMotionCurve(floatArrayOf(0f)); val b = OriginMotionCurve(floatArrayOf(0f))
        a.target(floatArrayOf(1000f)); b.target(floatArrayOf(1000f))
        repeat(6) { a.advance(1f / 60) }; repeat(12) { b.advance(1f / 120) }
        assertArrayEquals(a.position, b.position, .002f); assertArrayEquals(a.velocity, b.velocity, .03f)
        assertTrue(a.advance(1f)); assertEquals(1000f, a.position[0], 0f)
    }
}
