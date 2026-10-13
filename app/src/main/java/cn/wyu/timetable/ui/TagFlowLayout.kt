package cn.wyu.timetable.ui

import android.content.Context
import android.view.View
import android.view.ViewGroup

/** 按内容宽度排列标签，字号或宽度变化时自动换行。 */
internal class TagFlowLayout(context: Context) : ViewGroup(context) {
    private val gap = Glass.dp(context, 4)

    override fun generateDefaultLayoutParams() = LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT)

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val available = (MeasureSpec.getSize(widthMeasureSpec) - paddingLeft - paddingRight).coerceAtLeast(0)
        var x = 0
        var y = 0
        var lineHeight = 0
        var usedWidth = 0
        for (index in 0 until childCount) {
            val child = getChildAt(index)
            if (child.visibility == GONE) continue
            child.measure(MeasureSpec.makeMeasureSpec(available, MeasureSpec.AT_MOST),
                MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
            if (x > 0 && x + child.measuredWidth > available) {
                y += lineHeight + gap
                x = 0
                lineHeight = 0
            }
            usedWidth = maxOf(usedWidth, x + child.measuredWidth)
            x += child.measuredWidth + gap
            lineHeight = maxOf(lineHeight, child.measuredHeight)
        }
        // 测量和布局使用同一宽度，避免弹窗按内容缩窄后标签换行但高度仍是单行。
        val measuredWidth = if (MeasureSpec.getMode(widthMeasureSpec) == MeasureSpec.UNSPECIFIED)
            usedWidth + paddingLeft + paddingRight else MeasureSpec.getSize(widthMeasureSpec)
        setMeasuredDimension(measuredWidth,
            resolveSize(y + lineHeight + paddingTop + paddingBottom, heightMeasureSpec))
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        val available = width - paddingLeft - paddingRight
        var x = 0
        var y = paddingTop
        var lineHeight = 0
        for (index in 0 until childCount) {
            val child = getChildAt(index)
            if (child.visibility == GONE) continue
            if (x > 0 && x + child.measuredWidth > available) {
                y += lineHeight + gap
                x = 0
                lineHeight = 0
            }
            val start = if (layoutDirection == View.LAYOUT_DIRECTION_RTL)
                width - paddingRight - x - child.measuredWidth else paddingLeft + x
            child.layout(start, y, start + child.measuredWidth, y + child.measuredHeight)
            x += child.measuredWidth + gap
            lineHeight = maxOf(lineHeight, child.measuredHeight)
        }
    }
}
