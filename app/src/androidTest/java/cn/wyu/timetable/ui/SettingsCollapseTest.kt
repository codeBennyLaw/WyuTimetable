package cn.wyu.timetable.ui

import android.content.Intent
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import androidx.test.platform.app.InstrumentationRegistry
import cn.wyu.timetable.AppCore
import cn.wyu.timetable.MainActivity
import cn.wyu.timetable.ui.settings.SettingsCards
import org.junit.Assert.*
import org.junit.Test

class SettingsCollapseTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private fun main(block: () -> Unit) = instrumentation.runOnMainSync(block)

    @Test fun collapseFromTheBottomBringsTheHeadingBackWithoutAnEndJump() {
        val activity = instrumentation.startActivitySync(Intent(instrumentation.targetContext, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)) as MainActivity
        val previousDuration = AppCore.prefs.animationDurationMillis
        fun dp(value: Int) = Glass.dp(activity, value)
        try {
            main { AppCore.prefs.animationDurationMillis = 500 }
            for (tail in listOf(0, 600)) {
                lateinit var scroll: ScrollView
                lateinit var column: LinearLayout
                lateinit var card: LinearLayout
                lateinit var content: LinearLayout
                lateinit var heading: View
                val samples = mutableListOf<Int>()
                val trace = ViewTreeObserver.OnPreDrawListener { samples += scroll.scrollY; true }
                main {
                    scroll = ScrollView(activity)
                    column = LinearLayout(activity).apply {
                        orientation = LinearLayout.VERTICAL
                        setPadding(0, dp(24), 0, dp(96))
                        addView(View(activity), LinearLayout.LayoutParams(-1, dp(180)))
                    }
                    scroll.addView(column)
                    card = SettingsCards.create(scroll, "长设置卡片", expanded = true) {
                        content = it
                        it.addView(View(activity), LinearLayout.LayoutParams(-1, dp(650)))
                    }
                    column.addView(card)
                    column.addView(View(activity), LinearLayout.LayoutParams(-1, dp(tail)))
                    heading = card.getChildAt(0)
                    activity.addContentView(scroll, FrameLayout.LayoutParams(dp(280), dp(360)))
                }
                await { scroll.height > 0 && content.height > 0 }
                main { scroll.fullScroll(View.FOCUS_DOWN) }
                await { scroll.scrollY == (column.height - scroll.height).coerceAtLeast(0) }
                val start = scroll.scrollY
                main {
                    assertTrue("开始时标题已经滚出屏幕", start > card.top)
                    scroll.viewTreeObserver.addOnPreDrawListener(trace)
                    heading.performClick()
                }
                await { content.visibility == View.GONE && !scroll.isLayoutRequested }
                main {
                    scroll.viewTreeObserver.removeOnPreDrawListener(trace)
                    val range = (column.height - scroll.height).coerceAtLeast(0)
                    val target = minOf(start, (card.top - column.paddingTop).coerceAtLeast(0), range)
                    assertEquals("收起后标题回到可见范围", target, scroll.scrollY)
                    assertTrue("滚动存在中间帧", samples.any { it in (target + 1) until start })
                    assertTrue("标题仍在当前视口", card.top - scroll.scrollY >= 0)
                    assertEquals(ViewGroup.LayoutParams.WRAP_CONTENT, content.layoutParams.height)
                    heading.performClick()
                }
                await { content.height > dp(80) && content.layoutParams.height > 0 }
                main { heading.performClick() }
                await { content.visibility == View.GONE && !scroll.isLayoutRequested }
                main { (scroll.parent as ViewGroup).removeView(scroll) }
            }
        } finally {
            main { AppCore.prefs.animationDurationMillis = previousDuration; activity.finish() }
        }
    }

    private fun await(check: () -> Boolean) {
        val deadline = SystemClock.uptimeMillis() + 8_000
        while (SystemClock.uptimeMillis() < deadline) {
            var ready = false
            main { ready = check() }
            if (ready) return
            SystemClock.sleep(16)
        }
        fail("等待设置卡片动画结束超时")
    }
}
