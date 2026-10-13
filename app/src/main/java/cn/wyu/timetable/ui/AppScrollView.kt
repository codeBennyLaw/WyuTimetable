package cn.wyu.timetable.ui

import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.os.Build
import android.widget.ScrollView
import androidx.core.content.ContextCompat
import cn.wyu.timetable.R

/** 细窄的悬浮滚动指示条；继续使用系统滚动、惯性和自动淡出。 */
open class AppScrollView(context: Context, reserveScrollbarSpace: Boolean = false) :
    ScrollView(context, null, 0, R.style.AppScrollView) {
    private var thumb: GradientDrawable? = null

    init {
        // 页面保留滑动但隐藏滚动条；弹窗继续显示并为滚动条留出空间。
        isVerticalScrollBarEnabled = reserveScrollbarSpace
        isHorizontalScrollBarEnabled = false
        scrollBarStyle = if (reserveScrollbarSpace) SCROLLBARS_INSIDE_INSET else SCROLLBARS_INSIDE_OVERLAY
        setScrollBarSize(Glass.dp(context, 8))
        isScrollbarFadingEnabled = true
        rethemeScrollbar(ContextCompat.getColor(context, R.color.scrollbar_thumb))
    }

    fun rethemeScrollbar(color: Int) {
        // 旧系统通过 AppScrollView 的 XML drawable 提供相同的样式。
        if (Build.VERSION.SDK_INT >= 29) {
            val drawable = thumb ?: GradientDrawable().apply {
                cornerRadius = Glass.dp(context, 4).toFloat()
                thumb = this
                setVerticalScrollbarThumbDrawable(InsetDrawable(
                    this, Glass.dp(context, 2), Glass.dp(context, 4),
                    Glass.dp(context, 3), Glass.dp(context, 4)
                ))
            }
            drawable.setColor(color)
        }
    }
}
