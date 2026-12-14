package cn.wyu.timetable.ui

import android.content.Context
import android.view.Gravity
import android.view.View
import android.view.ViewGroup

/** 按控件的自然宽度分行，每行对齐后再布局，避免后一个控件被剩余空间挤窄。 */
internal class WrappingRow(
    context: Context,
    gapDp: Int = 4,
    private val alignment: Int = Gravity.START,
    private val fillWidth: Boolean = true
) : ViewGroup(context) {
    private data class Line(val start: Int, val end: Int, val width: Int, val height: Int)
    private val lines = mutableListOf<Line>()
    private val gap = Glass.dp(context, gapDp)

    init {
        clipChildren = false
        clipToPadding = false
    }

    override fun generateDefaultLayoutParams() = LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT)

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val horizontalPadding = paddingLeft + paddingRight
        val bounded = MeasureSpec.getMode(widthMeasureSpec) != MeasureSpec.UNSPECIFIED
        val available = (MeasureSpec.getSize(widthMeasureSpec) - horizontalPadding).coerceAtLeast(0)
        val childWidth = if (bounded) MeasureSpec.makeMeasureSpec(available, MeasureSpec.AT_MOST)
            else MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
        val childHeight = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
        lines.clear()
        var start = 0
        var lineWidth = 0
        var lineHeight = 0
        for (index in 0 until childCount) {
            val child = getChildAt(index)
            if (child.visibility == GONE) continue
            child.measure(childWidth, childHeight)
            if (bounded && lineWidth > 0 && lineWidth + gap + child.measuredWidth > available) {
                lines += Line(start, index, lineWidth, lineHeight)
                start = index
                lineWidth = 0
                lineHeight = 0
            }
            lineWidth += (if (lineWidth > 0) gap else 0) + child.measuredWidth
            lineHeight = maxOf(lineHeight, child.measuredHeight)
        }
        if (lineHeight > 0) lines += Line(start, childCount, lineWidth, lineHeight)
        val width = if (bounded && fillWidth) available else lines.maxOfOrNull { it.width } ?: 0
        val height = lines.sumOf { it.height } + gap * (lines.size - 1).coerceAtLeast(0)
        setMeasuredDimension(resolveSize(width + horizontalPadding, widthMeasureSpec),
            resolveSize(height + paddingTop + paddingBottom, heightMeasureSpec))
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        val available = width - paddingLeft - paddingRight
        var y = paddingTop
        val rtl = layoutDirection == View.LAYOUT_DIRECTION_RTL
        for (line in lines) {
            val freeSpace = (available - line.width).coerceAtLeast(0)
            var x = when (alignment) {
                Gravity.END -> freeSpace
                Gravity.CENTER_HORIZONTAL -> freeSpace / 2
                else -> 0
            }
            for (index in line.start until line.end) {
                val child = getChildAt(index)
                if (child.visibility == GONE) continue
                val start = if (rtl) width - paddingRight - x - child.measuredWidth else paddingLeft + x
                val top = y + if (alignment == Gravity.START) 0 else (line.height - child.measuredHeight) / 2
                child.layout(start, top, start + child.measuredWidth, top + child.measuredHeight)
                x += child.measuredWidth + gap
            }
            y += line.height + gap
        }
    }
}
