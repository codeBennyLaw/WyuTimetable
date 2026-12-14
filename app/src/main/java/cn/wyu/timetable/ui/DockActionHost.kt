package cn.wyu.timetable.ui

import android.content.Context
import android.widget.FrameLayout
import cn.wyu.timetable.ui.feedback.FeedbackOverlayLayout

/** 记录实际存在的悬浮操作入口，提示只避让当前可见的按钮。 */
internal open class DockActionHost(context: Context, private val floating: Boolean = true) : FrameLayout(context) {
    private var feedbackLayout: FeedbackOverlayLayout? = null

    init {
        clipChildren = false
        clipToPadding = false
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (floating) feedbackLayout = FeedbackOverlayLayout.of(this).also { it.addControl(this) }
    }

    override fun onDetachedFromWindow() {
        feedbackLayout?.removeControl(this); feedbackLayout = null
        super.onDetachedFromWindow()
    }
}
