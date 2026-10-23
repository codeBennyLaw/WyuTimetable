package cn.wyu.timetable.ui

import android.content.Context
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ScrollView

/** 在正常测量阶段一次确定面板边界，不在挂载后的回调中反复改写正文尺寸。 */
internal class DialogPanelLayout(
    context: Context,
    private val panel: ViewGroup,
    private val column: ViewGroup,
    private val body: View?,
    private val scroll: ScrollView?,
    private val heightRatio: Float,
    private val fixedHeight: Boolean,
    private val scrollFromStart: Boolean,
    private val acceptsInput: () -> Boolean
) : FrameLayout(context) {
    private var panelWidth = 0
    private var widthLimit = 0
    private var initialBodyHeight: Int? = null
    private var chromeHeight = 0
    private var contentHeight = 0
    private var hasNaturalSize = false

    init {
        addView(panel, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.CENTER))
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean =
        if (acceptsInput()) super.dispatchTouchEvent(event) else true

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val windowWidth = MeasureSpec.getSize(widthMeasureSpec).takeIf { it > 0 }
            ?: resources.displayMetrics.widthPixels
        val windowHeight = MeasureSpec.getSize(heightMeasureSpec).takeIf { it > 0 }
            ?: resources.displayMetrics.heightPixels
        val maxWidth = (windowWidth * .92f).toInt()
        val maxHeight = (windowHeight * heightRatio).toInt()
        val natural = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
        if (panelWidth == 0 || widthLimit != maxWidth) {
            widthLimit = maxWidth
            initialBodyHeight = null
            hasNaturalSize = false
            column.measure(MeasureSpec.makeMeasureSpec(maxWidth, MeasureSpec.AT_MOST), natural)
            panelWidth = column.measuredWidth.coerceIn(Glass.dp(context, 248).coerceAtMost(maxWidth), maxWidth)
        }
        val exactWidth = MeasureSpec.makeMeasureSpec(panelWidth, MeasureSpec.EXACTLY)
        if (scroll != null) {
            if (!hasNaturalSize || column.isLayoutRequested || body?.isLayoutRequested == true) {
                column.measure(exactWidth, natural)
                chromeHeight = column.measuredHeight - scroll.measuredHeight
                contentHeight = (body?.measuredHeight ?: 0) + scroll.paddingTop + scroll.paddingBottom
                hasNaturalSize = true
            }
            val available = (maxHeight - chromeHeight).coerceAtLeast(0)
            val desired = when {
                scrollFromStart -> minOf(available, initialBodyHeight ?: minOf(available,
                    (contentHeight - Glass.dp(context, 48)).coerceAtLeast(Glass.dp(context, 96)))
                    .also { initialBodyHeight = it })
                fixedHeight -> available
                else -> minOf(contentHeight, available)
            }
            // 当前正在测量，不再通过 setLayoutParams 额外请求下一轮布局。
            scroll.layoutParams.height = desired
        }
        panel.measure(exactWidth, MeasureSpec.makeMeasureSpec(maxHeight, MeasureSpec.AT_MOST))
        setMeasuredDimension(resolveSize(windowWidth, widthMeasureSpec), resolveSize(windowHeight, heightMeasureSpec))
    }
}
