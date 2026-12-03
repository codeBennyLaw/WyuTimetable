package cn.wyu.timetable

import cn.wyu.timetable.ui.OriginAppearance
import cn.wyu.timetable.ui.OriginMotionCurve
import org.junit.Assert.*
import org.junit.Test

class OriginMotionCurveTest {
    @Test fun dialogContourBendsThenRecoilsAndRestsAtBothEnds() {
        val wave = OriginAppearance::dialogWave
        assertEquals(0f, wave(0f), 0f)
        assertEquals(0f, wave(1f), 0f)
        assertTrue(wave(.30f) < -.21f)
        assertTrue(wave(.82f) > .17f)
        for (step in 0..1000) {
            val progress = step / 1000f
            assertTrue(wave(progress) in -.215f.. .175f)
            assertEquals(wave(progress), wave(progress + .0001f), .0002f)
        }
        for (join in listOf(.045f, .30f, .63f, .82f, 1f)) {
            assertEquals(wave(join), wave(join - .001f), .0001f)
            assertEquals(wave(join), wave(join + .001f), .0001f)
        }
    }

    @Test fun theDropletBackdropKeepsTheButtonVisibleUntilSeparation() {
        val backdrop = OriginAppearance::dropletBackdrop
        assertEquals(0f, backdrop(0f), 0f)
        assertEquals(1f, backdrop(1f), .00001f)
        assertTrue(backdrop(.42f) < .07f)
        assertEquals(.9f, backdrop(.9f), .00001f)
        for (i in 0..99) assertTrue(backdrop(i / 100f) <= backdrop((i + 1) / 100f))
    }

    @Test fun visibleTravelUsesTheWholeDurationInsteadOfRushingThenWaiting() {
        for (reverse in listOf(false, true)) {
            val motion = OriginMotionCurve(floatArrayOf(if (reverse) 1000f else 0f))
            motion.target(floatArrayOf(if (reverse) 0f else 1000f))
            fun progress() = if (reverse) 1f - motion.position[0] / 1000f else motion.position[0] / 1000f
            motion.advance(.075f)
            assertTrue("前四分之一不能已完成大部分位移", progress() in .05f.. .2f)
            motion.advance(.075f)
            assertTrue("半程仍应有可辨位移", progress() in .4f.. .6f)
            motion.advance(.075f)
            assertTrue("后四分之一继续柔和收拢", progress() in .8f.. .95f)
        }
    }

    @Test fun aThirtyHertzFrameDoesNotConsumeMoreThanAQuarterOfTheTravel() {
        val motion = OriginMotionCurve(floatArrayOf(0f))
        motion.target(floatArrayOf(1000f))
        var previous = 0f
        repeat(9) {
            motion.advance(1f / 30f)
            assertTrue("低帧率仍单调前进", motion.position[0] >= previous)
            assertTrue("相邻帧不能突然跳过四分之一路程", motion.position[0] - previous <= 250f)
            previous = motion.position[0]
        }
    }

    @Test fun everyDistanceAndDirectionFinishesAtTheSameTime() {
        for (duration in 100L..500L step 50L)
        for (rate in listOf(60, 90, 120)) for (distance in listOf(1f, 60f, 2000f)) for (reverse in listOf(false, true)) {
            val start = if (reverse) distance else 0f
            val end = if (reverse) 0f else distance
            val motion = OriginMotionCurve(floatArrayOf(start))
            motion.target(floatArrayOf(end), duration)
            val frames = (rate * duration.toInt() + 999) / 1000
            repeat(frames - 1) { assertFalse(motion.advance(1f / rate)) }
            assertTrue("$rate Hz / $distance：${duration}ms完成", motion.advance(1f / rate))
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
        assertTrue(motion.advance(.3f)); assertEquals(0f, motion.position[0], 0f)
    }

    @Test fun movingTheDestinationKeepsTheOriginalDeadline() {
        val motion = OriginMotionCurve(floatArrayOf(0f))
        motion.target(floatArrayOf(1000f)); motion.advance(.15f)
        val pose = motion.position.copyOf(); val speed = motion.velocity.copyOf()
        motion.retarget(floatArrayOf(1200f))
        assertArrayEquals(pose, motion.position, 0f); assertArrayEquals(speed, motion.velocity, 0f)
        assertFalse(motion.advance(.14f)); assertTrue(motion.advance(.01f))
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
