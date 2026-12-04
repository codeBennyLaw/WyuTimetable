package cn.wyu.timetable.ui

import android.content.res.Configuration
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cn.wyu.timetable.R
import cn.wyu.timetable.data.FitnessCardContent
import cn.wyu.timetable.data.FitnessMetric
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDate
import cn.wyu.timetable.ui.academic.AcademicCardContent
import cn.wyu.timetable.ui.academic.AcademicCardView
import cn.wyu.timetable.ui.academic.AcademicFilterChip
import cn.wyu.timetable.ui.academic.FitnessCardView

@RunWith(AndroidJUnit4::class)
class AcademicCardDensityTest {
    private val instrument = InstrumentationRegistry.getInstrumentation()

    @Test fun normalCardsKeepUsefulEntriesInACompactHeight() = instrument.runOnMainSync {
        val context = instrument.targetContext
        val host = FrameLayout(context)
        val exam = AcademicCardView(context, host) {}
        exam.bind(examContent(), 1f, false, false)
        val credit = AcademicCardView(context, host) {}
        credit.bind(creditContent(), 1f, false, false)
        val fitness = FitnessCardView(context)
        fitness.bind(fitnessContent(), 1f, false, false)
        fun height(view: View): Float {
            measure(view, 336)
            return view.measuredHeight / context.resources.displayMetrics.density
        }
        assertTrue("两张考试卡片应能在约 420dp 的正文区同时显示", height(exam) <= 210)
        assertTrue("学分卡片高度", height(credit) <= 168)
        assertTrue("双列体测卡片高度", height(fitness) <= 440)
    }

    @Test fun narrowLargeTextKeepsExamActionAndMetricContentInsideCards() = instrument.runOnMainSync {
        val base = instrument.targetContext
        for (scale in listOf(.8f, 1f, 1.25f, 1.5f, 1.6f)) for (width in listOf(264, 304, 380)) for (night in listOf(false, true)) {
            val context = base.createConfigurationContext(Configuration(base.resources.configuration).apply { fontScale = scale })
            val host = FrameLayout(context)
            var opened: LocalDate? = null
            val exam = AcademicCardView(context, host) { opened = it }
            val fitness = FitnessCardView(context)
            val credit = AcademicCardView(context, host) {}
            exam.bind(examContent(), 1f, night, night)
            fitness.bind(fitnessContent(), 1f, night, night)
            credit.bind(creditContent(), 1f, night, night)
            for (card in listOf(exam, fitness, credit)) {
                measure(card, width)
                visibleChildren(card).filterIsInstance<TextView>().filter { it.text.isNotBlank() }.forEach {
                    assertTrue(it.text.toString(), it.layout != null && it.layout.getLineEnd(it.lineCount - 1) == it.text.length)
                    assertTrue(it.text.toString(), it.width > 0 && it.height > 0)
                }
            }
            val action = visibleChildren(exam).filterIsInstance<AcademicFilterChip>().single()
            assertTrue(action.isClickable && action.width > 0)
            assertTrue(action.performClick())
            assertEquals(examContent().agendaDate, opened)
        }
    }

    @Test fun themeFramesReuseRenderedTextAndBadgeShapes() = instrument.runOnMainSync {
        val context = instrument.targetContext
        val exam = AcademicCardView(context, FrameLayout(context)) {}
        val fitness = FitnessCardView(context)
        exam.bind(examContent(), 1f, false, false)
        fitness.bind(fitnessContent(), 1f, false, false)
        val badge = visibleChildren(exam).filterIsInstance<TextView>().first { it.text == "待考" }
        val duration = visibleChildren(fitness).filterIsInstance<TextView>().single { it.text.toString() == "03'42″" }
        val shape = badge.background
        val runText = duration.text
        val initial = badge.currentTextColor
        for (step in 1..10) {
            exam.retheme(step / 10f, false, true)
            fitness.retheme(step / 10f, false, true)
        }
        assertNotEquals(initial, badge.currentTextColor)
        assertSame(shape, badge.background)
        assertSame(runText, duration.text)
    }

    private fun measure(view: View, width: Int) {
        view.measure(View.MeasureSpec.makeMeasureSpec(Glass.dp(view.context, width), View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
        view.layout(0, 0, view.measuredWidth, view.measuredHeight)
    }

    private fun visibleChildren(view: View): List<View> {
        if (view.visibility != View.VISIBLE) return emptyList()
        return listOf(view) + if (view is ViewGroup) (0 until view.childCount)
            .flatMap { visibleChildren(view.getChildAt(it)) } else emptyList()
    }

    private fun examContent() = AcademicCardContent("毛泽东思想和中国特色社会主义理论体系概论", "待考", "15 天", "距离考试",
        R.color.accent, listOf("时间" to "1月4日 周一 · 08:15–09:50", "考场" to "综合实验大楼 402 · 38 号座"),
        "2026–2027 学年第一学期 · 期末", agendaDate = LocalDate.parse("2027-01-04"), tags = listOf("重修", "补考"))
    private fun creditContent() = AcademicCardContent("开源软件协作与创新实践", "", "1.5", "学分",
        R.color.countdown_live, listOf("项目类型" to "创新实践", "项目分类" to "科技竞赛"), "审核日期 2026-11-15")
    private fun fitnessContent() = FitnessCardContent("2025–2026 学年第一学期", "88.5", "总成绩", "良好",
        listOf("肺活量", "立定跳远", "引体向上", "坐位体前屈").map { FitnessMetric(it, "80", "评分 85 · 等级 良好") },
        listOf(FitnessMetric("1000 米跑", "03'42″", "评分 80"), FitnessMetric("50 米跑", "7.5 秒", "评分 88")), "")
}
