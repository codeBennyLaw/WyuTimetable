package cn.wyu.timetable.ui.dialog

import android.content.Context
import android.graphics.Canvas
import android.graphics.RenderNode
import android.os.Build
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ScrollView
import androidx.annotation.RequiresApi
import cn.wyu.timetable.ui.Glass
import com.qmdeve.liquidglass.GlassSource
import com.qmdeve.liquidglass.widget.LiquidGlassView
import cn.wyu.timetable.ui.surfaceBounds

/** 在正常测量阶段一次确定面板边界，不在挂载后的回调中反复改写正文尺寸。 */
internal class DialogPanelLayout(
    context: Context,
    private val panel: ViewGroup,
    private val column: ViewGroup,
    private val body: View?,
    private val scroll: ScrollView?,
    private val heightRatio: Float,
    private val fixedHeight: Boolean,
    private val acceptsInput: () -> Boolean
) : FrameLayout(context), GlassSource {
    private var panelWidth = 0
    private var widthLimit = 0
    private var initialBodyHeight: Int? = null
    private var chromeHeight = 0
    private var contentHeight = 0
    private var hasNaturalSize = false
    private val renderedFrame = if (Build.VERSION.SDK_INT >= 31) DialogFrame() else null
    private var outsideTouch = false
    private var downX = 0f
    private var downY = 0f
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private var retired = false

    init {
        clipChildren = false
        clipToPadding = false
        // 初次打开只聚焦容器，不让系统为屏幕下方的密码框自动滚动正文。
        // 子项仍可通过触摸、键盘或无障碍操作获取焦点。
        isFocusableInTouchMode = true
        descendantFocusability = FOCUS_BEFORE_DESCENDANTS
        addView(panel, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.CENTER))
        requestFocus()
    }

    override fun dispatchDraw(canvas: Canvas) {
        if (retired) return
        val frame = renderedFrame
        if (Build.VERSION.SDK_INT < 31 || !canvas.isHardwareAccelerated || frame == null || width <= 0 || height <= 0) {
            super.dispatchDraw(canvas)
            return
        }
        // 只在父窗口自己的绘制周期更新。子层采样不能重入父层的原生控件、
        // 滚动拉伸和上下模糊节点，否则会改变父层正在提交的显示列表。
        frame.record(width, height) { super.dispatchDraw(it) }
        frame.draw(canvas)
    }

    override fun drawGlassSource(canvas: Canvas) {
        if (retired) return
        if (Build.VERSION.SDK_INT >= 31 && canvas.isHardwareAccelerated) {
            renderedFrame?.draw(canvas)
        }
    }

    /** 关闭后即使调用方或迟到采样仍持有视图，也不能重新录入已关闭的窗口。 */
    internal fun retire() {
        if (retired) return
        retired = true
        // 子层的暗幕由 View.overlay 绘制，不经过 dispatchDraw；退场时一并撤销。
        DialogBackdrop.clear(this)
        (panel as? LiquidGlassView)?.setSamplingEnabled(false)
        panel.alpha = 0f
        panel.visibility = View.INVISIBLE
        if (Build.VERSION.SDK_INT >= 31) renderedFrame?.release()
        invalidate()
    }

    override fun onDetachedFromWindow() {
        retire()
        super.onDetachedFromWindow()
    }

    @RequiresApi(31)
    private class DialogFrame {
        private val node = RenderNode("DialogBackdropSource")
        fun record(width: Int, height: Int, draw: (Canvas) -> Unit) {
            node.setPosition(0, 0, width, height)
            val canvas = node.beginRecording(width, height)
            try { draw(canvas) } finally { node.endRecording() }
        }
        fun draw(canvas: Canvas) { if (node.hasDisplayList()) canvas.drawRenderNode(node) }
        fun release() = node.discardDisplayList()
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (!acceptsInput()) return true
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            outsideTouch = !panel.surfaceBounds().contains(event.x, event.y)
            downX = event.x; downY = event.y
        }
        // View 默认以完整布局矩形命中子项；收放中的裁切范围之外不能点击到隐藏按钮。
        if (outsideTouch) {
            if (event.actionMasked == MotionEvent.ACTION_UP &&
                kotlin.math.hypot(event.x - downX, event.y - downY) <= touchSlop) performClick()
            if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) outsideTouch = false
            return true
        }
        return super.dispatchTouchEvent(event)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val windowWidth = MeasureSpec.getSize(widthMeasureSpec).takeIf { it > 0 }
            ?: resources.displayMetrics.widthPixels
        val windowHeight = MeasureSpec.getSize(heightMeasureSpec).takeIf { it > 0 }
            ?: resources.displayMetrics.heightPixels
        val maxWidth = (windowWidth * .92f).toInt()
        var maxHeight = (windowHeight * heightRatio).toInt()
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
            // 矮窗口和多行操作区优先留出可阅读的正文，固定高度的弹窗使用同一最小视口。
            val readingHeight = Glass.dp(context, 104)
            val minimumBody = if (fixedHeight) readingHeight else minOf(contentHeight, readingHeight)
            val safeHeight = (windowHeight * .92f).toInt()
            maxHeight = maxOf(maxHeight, minOf(safeHeight, chromeHeight + minimumBody))
            val available = (maxHeight - chromeHeight).coerceAtLeast(0)
            // 初次自然测量确定视口，校验文字或展开内容交给同一个滚动容器，避免面板跳高。
            val desired = if (fixedHeight) available else minOf(available,
                initialBodyHeight ?: minOf(contentHeight, available).also { initialBodyHeight = it })
            // 当前正在测量，不再通过 setLayoutParams 额外请求下一轮布局。
            scroll.layoutParams.height = desired
        }
        panel.measure(exactWidth, MeasureSpec.makeMeasureSpec(maxHeight, MeasureSpec.AT_MOST))
        setMeasuredDimension(resolveSize(windowWidth, widthMeasureSpec), resolveSize(windowHeight, heightMeasureSpec))
    }
}
