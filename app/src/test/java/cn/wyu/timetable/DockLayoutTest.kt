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
                        assertTrue(p.dockLeft + p.dockWidth + p.gap <= px(width) - p.actionEndMargin - p.actionSize)
                        assertTrue(p.actionEndMargin >= px(4f))
                    }
                }
            }
        }
    }

    @Test fun narrowPhonesMoveTheDockOnlyAsFarAsNeededAndWidePhonesStayCentered() {
        val narrow = DockLayout.calculate(320, 711, 1f, 24, 216, 52, 60)
        assertTrue(narrow.dockLeft < (320 - 216) / 2)
        assertEquals(320 - narrow.actionEndMargin - 60 - narrow.gap, narrow.dockLeft + 216)
        val wide = DockLayout.calculate(411, 891, 1f, 24, 216, 52, 60)
        assertEquals((411 - 216) / 2, wide.dockLeft)
    }

    @Test fun shortWindowsUseTheirOwnProportionsRatherThanThePhysicalDisplay() {
        val short = DockLayout.calculate(360, 240, 1f, 0, 216, 52, 60)
        val tall = DockLayout.calculate(360, 800, 1f, 0, 216, 52, 60)
        assertTrue(short.sharesRow)
        assertTrue(short.actionEndMargin < tall.actionEndMargin)
        assertEquals(8, short.actionEndMargin)
    }

    @Test fun compactSpacingStillKeepsAFixedSizeDockAndButtonSideBySide() {
        val p = DockLayout.calculate(288, 640, 1f, 48, 216, 52, 60)
        assertTrue(p.sharesRow)
        assertEquals(4, p.dockLeft)
        assertEquals(4, p.actionEndMargin)
        assertEquals(4, p.gap)
    }

    @Test fun fractionalDensitiesDoNotMoveTheActionUpWhenRoundingExceedsTheCompactWidth() {
        for (density in listOf(1f, 1.3f, 1.5f, 2f, 2.625f, 2.675f, 3f)) {
            fun px(value: Int) = (value * density).roundToInt()
            val placement = DockLayout.calculate(px(288), px(640), density, px(24), px(72) * 3, px(52), px(60))
            assertTrue("288dp @ $density 的临界取整不应触发分行", placement.sharesRow)
            assertEquals(px(72) * 3, placement.dockWidth)
            assertEquals(px(60), placement.actionSize)
            assertEquals(placement.dockBottomMargin + placement.dockHeight / 2f,
                placement.actionBottomMargin + placement.actionSize / 2f, 1f)
            assertTrue(placement.dockLeft >= 0)
            assertTrue(placement.dockLeft + placement.dockWidth + placement.gap <= px(288) - placement.actionEndMargin - placement.actionSize)
        }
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

    @Test fun mirroredLayoutsReserveTheActionColumnOnTheLogicalEndSide() {
        for (width in listOf(288, 320, 360, 411)) {
            val leftToRight = DockLayout.calculate(width, 800, 1f, 24, 216, 52, 60)
            val rightToLeft = DockLayout.calculate(width, 800, 1f, 24, 216, 52, 60, rtl = true)
            assertEquals(width - leftToRight.dockLeft - 216, rightToLeft.dockLeft)
            assertEquals(leftToRight.actionBottomMargin, rightToLeft.actionBottomMargin)
            assertTrue(rightToLeft.actionEndMargin + 60 + rightToLeft.gap <= rightToLeft.dockLeft)
        }
    }
}
