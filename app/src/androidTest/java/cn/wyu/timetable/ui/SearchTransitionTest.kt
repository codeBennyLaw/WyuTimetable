package cn.wyu.timetable.ui

import android.content.Intent
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.test.platform.app.InstrumentationRegistry
import cn.wyu.timetable.AppCore
import cn.wyu.timetable.MainActivity
import cn.wyu.timetable.ui.academic.AcademicSearchBar
import org.junit.Assert.*
import org.junit.Test

class SearchTransitionTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private fun main(action: () -> Unit) = instrumentation.runOnMainSync(action)

    @Test fun resultExpansionAndInterruptedClearsKeepNativeEditingAndFinalGeometry() {
        val previous = AppCore.prefs.animationDurationMillis
        val activity = instrumentation.startActivitySync(Intent(instrumentation.targetContext, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)) as MainActivity
        lateinit var source: LinearLayout
        lateinit var search: AcademicSearchBar
        lateinit var input: EditText
        lateinit var result: TextView
        lateinit var below: View
        val heights = mutableListOf<Int>()
        val positions = mutableListOf<Int>()
        val observer = ViewTreeObserver.OnPreDrawListener { heights += result.height; positions += below.top; true }
        try {
            main {
                AppCore.prefs.animationDurationMillis = 500
                val sample = GlassSceneLayout(activity).apply { setBackgroundColor(activity.getColor(cn.wyu.timetable.R.color.app_bg)) }
                activity.addContentView(sample, ViewGroup.LayoutParams(-1, -1))
                source = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
                search = AcademicSearchBar(activity, sample, "考试名/考场", { query ->
                    search.showResult(if (query.isEmpty()) "" else "匹配 3 条", true)
                })
                input = field(search, "field") as EditText
                result = field(search, "result") as TextView
                source.addView(search, LinearLayout.LayoutParams(-1, -2))
                below = TextView(activity).apply { text = "已结束" }
                source.addView(below)
                activity.addContentView(source, ViewGroup.LayoutParams(-1, -2))
            }
            await { search.width > 0 }
            main {
                source.viewTreeObserver.addOnPreDrawListener(observer)
                input.requestFocus(); input.setText("数据库设计")
                input.setSelection(1, 3)
            }
            await { !search.isResultTransitioning && result.height > 0 }
            main {
                assertTrue(input.hasFocus())
                assertEquals(1, input.selectionStart); assertEquals(3, input.selectionEnd)
                if (android.animation.ValueAnimator.areAnimatorsEnabled()) {
                    assertTrue("提示高度应经过中间值", heights.any { it > 0 && it < result.height })
                    assertTrue("下方内容应连续让位", positions.distinct().size > 2)
                }
                search.clearQuery(); input.setText("操作系统"); search.clearQuery(); input.setText("最终检索")
            }
            await { !search.isResultTransitioning && input.text.toString() == "最终检索" }
            main {
                assertTrue(input.hasFocus())
                assertEquals(View.VISIBLE, result.visibility)
                AppCore.prefs.animationDurationMillis = 100
                search.clearQuery()
            }
            await { !search.isResultTransitioning && result.visibility == View.GONE }
            main {
                assertTrue(input.hasFocus())
                input.setText("移出窗口时结束动画")
                source.removeView(search)
                assertFalse(search.isResultTransitioning)
                assertEquals(ViewGroup.LayoutParams.WRAP_CONTENT, result.layoutParams.height)
            }
        } finally {
            main {
                if (source.viewTreeObserver.isAlive) source.viewTreeObserver.removeOnPreDrawListener(observer)
                AppCore.prefs.animationDurationMillis = previous
                activity.finish()
            }
        }
    }

    private fun field(value: Any, name: String): Any = value.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(value)!!
    private fun await(test: () -> Boolean) {
        val end = SystemClock.uptimeMillis() + 8_000
        while (SystemClock.uptimeMillis() < end) {
            var done = false
            main { done = test() }
            if (done) return
            Thread.sleep(16)
        }
        fail("等待检索区过渡超时")
    }
}
