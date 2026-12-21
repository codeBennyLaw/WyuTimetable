package cn.wyu.timetable.ui

import android.animation.ValueAnimator
import android.content.Intent
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.test.platform.app.InstrumentationRegistry
import cn.wyu.timetable.MainActivity
import cn.wyu.timetable.R
import cn.wyu.timetable.data.FitnessHistory
import cn.wyu.timetable.net.FitnessRecord
import cn.wyu.timetable.ui.academic.AcademicCardContent
import cn.wyu.timetable.ui.academic.AcademicCardView
import cn.wyu.timetable.ui.academic.AcademicRevealFrame
import cn.wyu.timetable.ui.academic.SemesterMarker
import cn.wyu.timetable.ui.academic.SemesterMarkerView
import cn.wyu.timetable.ui.academic.FitnessHistoryCardView
import org.junit.Assert.*
import org.junit.Test

class AcademicRevealTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private fun main(block: () -> Unit) = instrumentation.runOnMainSync(block)

    @Test fun semesterMarkerEntersAndLeavesWithTheCardsHeightAndReversesInPlace() {
        val activity = instrumentation.startActivitySync(Intent(instrumentation.targetContext, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)) as MainActivity
        val plain = AcademicCardContent("课程", "已出成绩", "80", "总评成绩", R.color.accent, emptyList(), "")
        val tagged = plain.copy(semester = SemesterMarker("202401", "2024-2025学年第一学期"))
        lateinit var card: AcademicCardView
        lateinit var marker: SemesterMarkerView
        var collapsed = 0
        try {
            main {
                val host = FrameLayout(activity)
                card = AcademicCardView(activity, host) {}
                host.addView(card, FrameLayout.LayoutParams(Glass.dp(activity, 280), -2))
                activity.addContentView(host, ViewGroup.LayoutParams(-1, -1))
                card.bind(plain, 1f, false, false)
                marker = card.javaClass.getDeclaredField("semesterMarker").apply { isAccessible = true }.get(card) as SemesterMarkerView
            }
            await { card.height > 0 }
            main { collapsed = card.height; card.bind(tagged, 1f, false, false, plain); pauseAt(marker, .2f) }
            await { card.height > collapsed }
            val opening = card.height
            main {
                assertEquals("空间展开时不绘制残缺字形", 0f, marker.alpha, .001f)
                motion(marker)!!.setCurrentFraction(.7f)
            }
            await { card.height > opening }
            val expanded = card.height
            main {
                assertTrue(marker.alpha > 0f && marker.alpha < 1f)
                assertEquals("淡入时已经留出完整标签高度", marker.getChildAt(0).measuredHeight, marker.height)
                resume(marker)
            }
            await { !marker.isTransitioning && card.height == expanded }
            main {
                card.bind(plain, 1f, false, false, tagged); pauseAt(marker, .2f)
                assertEquals("退出先淡出，卡片暂不挤压标签", 1f, marker.occupiedFraction, .001f)
                assertTrue(marker.alpha > 0f && marker.alpha < 1f)
                motion(marker)!!.setCurrentFraction(.8f)
            }
            await { card.height in (collapsed + 1) until expanded }
            main {
                assertEquals(View.VISIBLE, marker.visibility)
                assertEquals("收回空间时文字已完全淡出", 0f, marker.alpha, .001f)
                val progress = marker.revealFraction
                card.bind(tagged, 1f, false, false, plain)
                assertEquals("反向展开接续当前进度", progress, marker.revealFraction, .001f)
            }
            await { !marker.isTransitioning && card.height == expanded }
            main { card.bind(plain, 1f, false, false, tagged) }
            await { !marker.isTransitioning && marker.visibility == View.GONE && card.height == collapsed }
        } finally { main { activity.finish() } }
    }

    @Test fun fitnessHistoryInsertsAndRemovesPeriodsWithoutReplacingExistingValues() {
        val activity = instrumentation.startActivitySync(Intent(instrumentation.targetContext, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)) as MainActivity
        val records = listOf(FitnessRecord("202401", listOf("肺活量" to "4200")),
            FitnessRecord("202501", listOf("肺活量" to "4300")))
        val before = FitnessHistory.create(records).single()
        val after = FitnessHistory.create(records + FitnessRecord("202601", listOf("肺活量" to "4500"))).single()
        lateinit var card: FitnessHistoryCardView
        lateinit var inserted: AcademicRevealFrame
        var initialHeight = 0
        try {
            main {
                val host = FrameLayout(activity)
                card = FitnessHistoryCardView(activity)
                host.addView(card, FrameLayout.LayoutParams(Glass.dp(activity, 280), -2))
                card.bind(before, true, 1f, false, false)
                activity.addContentView(host, ViewGroup.LayoutParams(-1, -1))
            }
            await { card.height > 0 }
            main {
                val body = card.javaClass.getDeclaredField("body").apply { isAccessible = true }.get(card) as AcademicRevealFrame
                val arrow = card.javaClass.getDeclaredField("arrow").apply { isAccessible = true }.get(card) as View
                card.setExpanded(false, true)
                pauseHalfway(body)
                val fraction = body.revealFraction
                assertEquals("箭头与历史展开同步", 180f * fraction, arrow.rotation, .01f)
                card.setExpanded(true, true)
                assertEquals("反向操作接续当前角度", 180f * fraction, arrow.rotation, .01f)
                motion(body)!!.end()
                assertEquals(180f, arrow.rotation, .01f)
                initialHeight = card.height
                val cells = card.javaClass.getDeclaredField("entries").apply { isAccessible = true }.get(card) as Map<*, *>
                val retained = cells[before.entries.first().period]
                card.bind(after, true, 1f, false, false)
                assertSame("原有记录继续复用", retained, cells[before.entries.first().period])
                val added = cells[after.entries.last().period]!!
                inserted = added.javaClass.getDeclaredField("reveal").apply { isAccessible = true }.get(added) as AcademicRevealFrame
                pauseHalfway(inserted)
            }
            await { card.height > initialHeight }
            val midpoint = card.height
            main { resume(inserted) }
            await { !inserted.isTransitioning && card.height > midpoint }
            val fullHeight = card.height
            main { card.bind(before, true, 1f, false, false); pauseHalfway(inserted) }
            await { card.height in (initialHeight + 1) until fullHeight }
            main {
                assertEquals(View.VISIBLE, inserted.visibility)
                resume(inserted)
            }
            await { !inserted.isTransitioning && card.height == initialHeight }
            main {
                val cells = card.javaClass.getDeclaredField("entries").apply { isAccessible = true }.get(card) as Map<*, *>
                assertEquals(2, cells.size)
                card.bind(before, true, 1f, false, false)
                cells.values.filterNotNull().forEach { cell ->
                    val reveal = cell.javaClass.getDeclaredField("reveal").apply { isAccessible = true }.get(cell) as AcademicRevealFrame
                    assertFalse("相同数据不重播动画", reveal.isTransitioning)
                }
            }
        } finally { main { activity.finish() } }
    }

    private fun pauseHalfway(view: AcademicRevealFrame) = pauseAt(view, .5f)
    private fun pauseAt(view: AcademicRevealFrame, fraction: Float) {
        val motion = motion(view)
        assertNotNull("可见卡片的标签必须有进退场动画", motion)
        motion!!.pause(); motion.setCurrentFraction(fraction)
    }
    private fun resume(view: AcademicRevealFrame) { motion(view)!!.resume() }
    private fun motion(view: AcademicRevealFrame) = AcademicRevealFrame::class.java.getDeclaredField("motion")
        .apply { isAccessible = true }.get(view) as ValueAnimator?
    private fun await(predicate: () -> Boolean) {
        val until = SystemClock.uptimeMillis() + 6_000
        while (SystemClock.uptimeMillis() < until) {
            var ready = false; main { ready = predicate() }
            if (ready) return
            SystemClock.sleep(16)
        }
        fail("等待动画布局完成超时")
    }
}
