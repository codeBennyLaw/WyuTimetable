package cn.wyu.timetable

import cn.wyu.timetable.ui.DockLayout
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.roundToInt

class DockLayoutTest {
    @Test fun commonPhoneWidthsAndAspectRatiosKeepTheOriginalSizesInOneRow() {
        for (density in listOf(1f, 2.625f, 3.5f)) {
            fun px(value: Float) = (value * density).roundToInt()
            for (width in listOf(320f, 360f, 376f, 384f, 411f, 600f)) {
                for (ratio in listOf(16f / 9f, 18f / 9f, 19.5f / 9f, 21f / 9f)) {
                    for (bottom in listOf(0f, 24f, 48f)) {
                        val p = DockLayout.calculate(px(width), px(width * ratio), density, px(bottom),
                            px(72f) * 3, px(52f), px(60f))
                        assertTrue("$width / $ratio @ $density", p.sharesRow)
                        assertEquals(px(72f) * 3, p.dockWidth)
                        assertEquals(px(60f), p.actionSize)
                        assertEquals(p.dockBottomMargin + p.dockHeight / 2f,
                            p.actionBottomMargin + p.actionSize / 2f, 1f)
                        assertTrue(p.dockLeft >= 0)
                        assertTrue(p.dockLeft + p.dockWidth + p.gap <= px(width) - p.actionRightMargin - p.actionSize)
                        assertTrue(p.actionRightMargin >= px(4f))
                    }
                }
            }
        }
    }

    @Test fun narrowPhonesMoveTheDockOnlyAsFarAsNeededAndWidePhonesStayCentered() {
        val narrow = DockLayout.calculate(320, 711, 1f, 24, 216, 52, 60)
        assertTrue(narrow.dockLeft < (320 - 216) / 2)
        assertEquals(320 - narrow.actionRightMargin - 60 - narrow.gap, narrow.dockLeft + 216)
        val wide = DockLayout.calculate(411, 891, 1f, 24, 216, 52, 60)
        assertEquals((411 - 216) / 2, wide.dockLeft)
    }

    @Test fun shortWindowsUseTheirOwnProportionsRatherThanThePhysicalDisplay() {
        val short = DockLayout.calculate(360, 240, 1f, 0, 216, 52, 60)
        val tall = DockLayout.calculate(360, 800, 1f, 0, 216, 52, 60)
        assertTrue(short.sharesRow)
        assertTrue(short.actionRightMargin < tall.actionRightMargin)
        assertEquals(8, short.actionRightMargin)
    }

    @Test fun compactSpacingStillKeepsAFixedSizeDockAndButtonSideBySide() {
        val p = DockLayout.calculate(288, 640, 1f, 48, 216, 52, 60)
        assertTrue(p.sharesRow)
        assertEquals(4, p.dockLeft)
        assertEquals(4, p.actionRightMargin)
        assertEquals(4, p.gap)
    }

    @Test fun onlyWindowsThatCannotContainBothControlsFallBackToSeparateRows() {
        val p = DockLayout.calculate(280, 620, 1f, 24, 216, 52, 60)
        assertFalse(p.sharesRow)
        assertEquals((280 - 216) / 2, p.dockLeft)
        assertTrue(p.actionBottomMargin >= p.dockBottomMargin + 58 + p.gap)
    }

    @Test fun scrollingClearanceTracksOneTwoOrThreeButtonsAndTheNavigationInset() {
        for (bottom in listOf(0, 24, 48)) {
            val p = DockLayout.calculate(320, 711, 1f, bottom, 216, 52, 60)
            for (count in 1..3) {
                val padding = p.contentBottomPadding(count, 72, 14)
                assertTrue(padding >= p.actionBottomMargin + 60 + (count - 1) * 72 + 14)
                assertTrue(padding > p.dockBottomMargin + 52)
            }
        }
    }
}
