package cn.wyu.timetable.ui.academic

import android.content.Context
import android.text.Layout
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import cn.wyu.timetable.ui.Glass

/** 宽屏并列标题和结果；窄屏、大字号或长标题时上下排列，不压缩完整名称。 */
internal class AcademicCardHeader(context: Context, private val primary: View,
    private val title: TextView, private val result: LinearLayout) : LinearLayout(context) {
    private var stacked: Boolean? = null
    init {
        gravity = Gravity.TOP
        addView(primary, LayoutParams(0, -2, 1f))
        addView(result, LayoutParams(-2, -2))
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val available = MeasureSpec.getSize(widthMeasureSpec) - paddingLeft - paddingRight
        val showResult = result.visibility != GONE
        val limitedSpace = available < dp(250) || resources.configuration.fontScale > 1.2f
        if (showResult && !limitedSpace) result.measure(MeasureSpec.makeMeasureSpec(available / 2, MeasureSpec.AT_MOST),
            MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
        val useStack = showResult && (limitedSpace ||
            Layout.getDesiredWidth(title.text, title.paint) > (available - result.measuredWidth - dp(10)).coerceAtLeast(1) * 2.5f)
        if (stacked != useStack) {
            stacked = useStack
            orientation = if (useStack) VERTICAL else HORIZONTAL
            primary.layoutParams = LayoutParams(if (useStack) -1 else 0, -2, if (useStack) 0f else 1f)
            result.layoutParams = LayoutParams(if (useStack) -1 else -2, -2).apply {
                if (useStack) topMargin = dp(5) else marginStart = dp(10)
            }
            result.gravity = if (useStack) Gravity.START else Gravity.END
            for (index in 0 until result.childCount) (result.getChildAt(index) as? TextView)?.gravity =
                if (useStack) Gravity.START else Gravity.END
        }
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }
    private fun dp(value: Int) = Glass.dp(context, value)
}
