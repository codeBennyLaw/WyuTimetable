package cn.wyu.timetable.ui

import android.content.Context
import android.graphics.BlendMode
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.RenderEffect
import android.graphics.RenderNode
import android.graphics.Shader
import android.os.Build
import android.view.View
import android.view.ViewTreeObserver
import android.widget.LinearLayout
import android.widget.FrameLayout
import android.widget.ScrollView
import androidx.annotation.RequiresApi
import cn.wyu.timetable.R
import kotlin.math.min

/** 正文在标题和操作区后面继续滚动，只有延伸部分逐渐加深模糊。 */
internal class DialogFrostedColumn(context: Context) : LinearLayout(context) {
    private var body: View? = null
    private var actions: View? = null
    private val outline = Path()
    private val tint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val chromeColor = context.getColor(R.color.dialog_chrome)
    private val renderer = if (Build.VERSION.SDK_INT >= 31) FrostedEdges(context) else null
    private var topTint: Shader? = null
    private var bottomTint: Shader? = null
    private var tintBounds = Triple(0, 0, 0)
    private val transitionInset = Glass.dp(context, 16)
    private var frostedBody: View? = null
    private var bodyNeedsFrame = false
    private var bodyRevision = 0L
    internal var samplingRevision = 0L
        private set
    private var frameSerial = 0L
    // 在后代按钮的采样监听之前注册，不增加独立的帧循环或空闲刷新。
    private val beginFrame = ViewTreeObserver.OnPreDrawListener { frameSerial++; true }
    // 系统拉伸会把当前 View 的渲染节点当作纹理。节点必须覆盖整个面板，
    // 否则正文尚未进入上下遮罩，就已经在 ScrollView 边界被裁掉。
    private val liveBodyFrame = object : View(context) {
        override fun onDraw(canvas: Canvas) {
            val scroll = body as? ScrollView ?: return
            // 只推进一次惯性位置，清晰正文和模糊延伸始终使用同一帧。
            scroll.computeScroll()
            val save = canvas.save()
            canvas.translate(scroll.left.toFloat(), scroll.top.toFloat())
            canvas.concat(scroll.matrix)
            // 滚动属于正文局部坐标，必须在控件变换之后应用。
            canvas.translate(-scroll.scrollX.toFloat(), -scroll.scrollY.toFloat())
            // draw() 不会应用 View 自身的 alpha，实时正文帧需与普通子项同步淡入。
            val fade = if (scroll.alpha < 1f) canvas.saveLayerAlpha(null, (scroll.alpha * 255).toInt()) else -1
            try { scroll.draw(canvas) } finally {
                if (fade >= 0) canvas.restoreToCount(fade)
                canvas.restoreToCount(save)
            }
        }
    }.apply {
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    init {
        // 宿主不参与布局测量；帧 View 自身保持可见，允许系统逐帧更新显示列表。
        // 直接把零尺寸帧加入 LinearLayout 会干扰正文的 MATCH_PARENT 二次测量。
        addView(FrameLayout(context).apply {
            visibility = View.GONE
            clipChildren = false
            clipToPadding = false
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            addView(liveBodyFrame, FrameLayout.LayoutParams(0, 0))
        }, LayoutParams(0, 0))
    }

    fun follow(content: View) {
        body = content
        bodyRevision++
        if (content is ScrollView) content.setOnScrollChangeListener { _, _, _, _, _ -> bodyRevision++; invalidate() }
    }

    fun setActions(view: View) {
        actions = view
    }

    override fun onDescendantInvalidated(child: View, target: View) {
        // 帧节点会在本次绘制中主动重录，不能因此额外启动下一轮刷新。
        if (target === liveBodyFrame) return
        samplingRevision++
        var ancestor: View? = target
        while (ancestor != null && ancestor !== body && ancestor !== this) ancestor = ancestor.parent as? View
        if (child === body || ancestor === body) bodyRevision++
        super.onDescendantInvalidated(child, target)
        // 输入、光标和展开内容也会更新延伸层，不依赖截屏或轮询位图。
        if (body != null) invalidate()
    }

    override fun dispatchDraw(canvas: Canvas) {
        drawUnderlay(canvas, includeBody = true)
        // 标题和操作按钮最后正常绘制，交互范围、文字清晰度和跟手效果保持原样。
        try { super.dispatchDraw(canvas) } finally { frostedBody = null }
    }

    /** 底部按钮复用正文的真实模糊和渐变；正文按钮自身所在分支仍由前缀绘制排除。 */
    internal fun drawSamplingUnderlay(canvas: Canvas, target: View): View? {
        var current: View? = target
        while (current != null && current !== body) current = current.parent as? View
        drawUnderlay(canvas, includeBody = current == null)
        return frostedBody.also { frostedBody = null }
    }

    private fun drawUnderlay(canvas: Canvas, includeBody: Boolean) {
        val viewport = body
        if (width > 0 && height > 0) {
            // 固定日历、纯文字提示和仅有按钮的弹窗也使用同一套上下遮罩。
            val canFrost = Build.VERSION.SDK_INT >= 31 && canvas.isHardwareAccelerated &&
                viewport is ScrollView && viewport.childCount > 0 && viewport.height > 0
            val liveFrost = canFrost && includeBody
            // 过渡从正文内侧开始，不把输入框在滚动视口边缘一刀切成清晰/模糊两段。
            val inset = if (canFrost) min(transitionInset, viewport!!.height / 4) else 0
            val upperSpan = (viewport?.top ?: actions?.top ?: height) + inset
            val lowerSpan = height - ((viewport?.bottom ?: upperSpan) - inset)
            // 两端使用同一高度，取原有遮罩中较短的一端，避免加大对正文的遮挡。
            val span = minOf(upperSpan, lowerSpan, height / 2).coerceAtLeast(0)
            // 只使用原生容器的实际滚动距离；首尾各 16dp 内连续收放遮罩。
            // 顶端、底端和短正文归位后相应遮罩完全退去，不把末行留在模糊区。
            val scroll = viewport as? ScrollView
            val range = scroll?.let { ((it.getChildAt(0)?.height ?: 0) + it.paddingTop + it.paddingBottom - it.height)
                .coerceAtLeast(0) } ?: 0
            val distance = transitionInset.toFloat().coerceAtLeast(1f)
            val topProgress = ((scroll?.scrollY ?: 0) / distance).coerceIn(0f, 1f)
            val bottomProgress = ((range - (scroll?.scrollY ?: 0)) / distance).coerceIn(0f, 1f)
            val top = (span * topProgress).toInt()
            val bottom = height - (span * bottomProgress).toInt()
            // 上下遮罩铺满面板并沿外轮廓裁圆；正文中段不增加左右遮罩。
            val save = canvas.save()
            outline.rewind()
            outline.addRoundRect(RectF(0f, 0f, width.toFloat(), height.toFloat()),
                Glass.dp(context, 28).toFloat(), Glass.dp(context, 28).toFloat(), Path.Direction.CW)
            canvas.clipPath(outline)
            if (liveFrost && Build.VERSION.SDK_INT >= 31) {
                // 正文与多个按钮的采样共用本次 VSYNC 的真实显示列表。
                // 正文清晰区以真实视口为准；模糊延伸只进入相邻留白，不能覆盖固定标题和按钮。
                val clearTop = viewport!!.top + (inset * topProgress).toInt()
                val clearBottom = viewport.bottom - (inset * bottomProgress).toInt()
                renderer?.draw(canvas, width, height, clearTop, clearBottom,
                    (viewport.top - Glass.dp(context, 10)).coerceAtLeast(0),
                    (viewport.bottom + Glass.dp(context, 10)).coerceAtMost(height), frameSerial, bodyRevision) { recording ->
                    liveBodyFrame.layout(0, 0, width, height)
                    liveBodyFrame.invalidate()
                    // 走正常 View 绘制入口，每帧由系统清理上一帧的拉伸状态。
                    bodyNeedsFrame = super.drawChild(recording, liveBodyFrame, drawingTime)
                }
            }
            updateTints(top, bottom)
            tint.shader = topTint
            if (top > 0) canvas.drawRect(0f, 0f, width.toFloat(), top.toFloat(), tint)
            tint.shader = bottomTint
            if (bottom < height) canvas.drawRect(0f, bottom.toFloat(), width.toFloat(), height.toFloat(), tint)
            canvas.restoreToCount(save)
            frostedBody = if (liveFrost) viewport else null
        }
    }

    override fun drawChild(canvas: Canvas, child: View, drawingTime: Long): Boolean {
        if (child === liveBodyFrame) return false
        // 正文已连同其滚动变换一起绘制，不能再单独重画或推进一次滚动位置。
        if (child === frostedBody) return bodyNeedsFrame
        if (child !== body || child !is ScrollView) return super.drawChild(canvas, child, drawingTime)
        // 软件绘制及旧系统没有实时模糊，仍将正文限制在正常的滚动视口内。
        val save = canvas.save()
        canvas.clipRect(child.left, child.top, child.right, child.bottom)
        return try { super.drawChild(canvas, child, drawingTime) }
            finally { canvas.restoreToCount(save) }
    }

    private fun updateTints(top: Int, bottom: Int) {
        val bounds = Triple(top, bottom, height)
        if (bounds == tintBounds) return
        tintBounds = bounds
        // 与正文底色分开定义，保证静止时也能辨认上下半透明层。
        val outer = chromeColor
        val clear = Color.argb(0, Color.red(chromeColor), Color.green(chromeColor), Color.blue(chromeColor))
        topTint = if (top > 0) LinearGradient(0f, 0f, 0f, top.toFloat(),
            intArrayOf(outer, outer, clear), floatArrayOf(0f, 0.28f, 1f), Shader.TileMode.CLAMP) else null
        bottomTint = if (height > bottom) LinearGradient(0f, bottom.toFloat(), 0f, height.toFloat(),
            intArrayOf(clear, outer, outer), floatArrayOf(0f, 0.72f, 1f), Shader.TileMode.CLAMP) else null
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        viewTreeObserver.addOnPreDrawListener(beginFrame)
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        bodyRevision++
        samplingRevision++
    }

    override fun invalidate() {
        samplingRevision++
        super.invalidate()
    }

    @Suppress("DEPRECATION")
    override fun invalidate(left: Int, top: Int, right: Int, bottom: Int) {
        samplingRevision++
        super.invalidate(left, top, right, bottom)
    }

    @Suppress("DEPRECATION")
    override fun invalidate(dirty: android.graphics.Rect) {
        samplingRevision++
        super.invalidate(dirty)
    }

    override fun onDetachedFromWindow() {
        viewTreeObserver.removeOnPreDrawListener(beginFrame)
        if (Build.VERSION.SDK_INT >= 31) renderer?.release()
        super.onDetachedFromWindow()
    }

    /** 只处理上下两条窄区域，复用 GPU 显示列表；四档真实模糊连续混合。 */
    @RequiresApi(31)
    private class FrostedEdges(context: Context) {
        private val radius = Glass.dp(context, 12).toFloat()
        private val overscan = (radius * 3).toInt()
        private val top = Edge("DialogTopFrost", radius)
        private val bottom = Edge("DialogBottomFrost", radius)

        private val source = RenderNode("DialogLiveScroll")
        private var recordedFrame: Long? = null
        private var recordedRevision = -1L
        private var recordedWidth = 0
        private var recordedHeight = 0

        fun draw(canvas: Canvas, width: Int, height: Int,
            clearTop: Int, clearBottom: Int, edgeTop: Int, edgeBottom: Int,
            frameTime: Long, revision: Long, drawBody: (Canvas) -> Unit) {
            // 仅移动、缩放整个弹窗不会改变正文的局部画面；输入和滚动失效才重录。
            if ((recordedFrame != frameTime && recordedRevision != revision) || recordedWidth != width ||
                recordedHeight != height || !source.hasDisplayList()) {
                source.setPosition(0, 0, width, height)
                val recording = source.beginRecording(width, height)
                try { drawBody(recording) } finally { source.endRecording() }
                recordedFrame = frameTime
                recordedRevision = revision
                recordedWidth = width
                recordedHeight = height
            }
            val save = canvas.save()
            canvas.clipRect(0, clearTop, width, clearBottom)
            canvas.drawRenderNode(source)
            canvas.restoreToCount(save)
            top.draw(canvas, source, width, edgeTop, clearTop,
                0, min(height, clearTop + overscan), reverse = true)
            bottom.draw(canvas, source, width, clearBottom, edgeBottom,
                (clearBottom - overscan).coerceAtLeast(0), height, reverse = false)
        }

        fun release() { source.discardDisplayList(); recordedFrame = null; top.release(); bottom.release() }

        private class Edge(name: String, private val radius: Float) {
            private val node = RenderNode(name)
            private var geometry: List<Int> = emptyList()

            fun draw(canvas: Canvas, source: RenderNode, width: Int,
                start: Int, end: Int, sourceTop: Int, sourceBottom: Int,
                reverse: Boolean) {
                if (end <= start || width <= 0) return
                val sourceHeight = sourceBottom - sourceTop
                val next = listOf(width, start, end, sourceTop, sourceBottom)
                if (geometry != next) {
                    geometry = next
                    node.setPosition(0, sourceTop, width, sourceBottom)
                    node.setRenderEffect(effect(start - sourceTop, end - sourceTop, sourceHeight, reverse))
                    // 节点持有实时 source 的引用，内容改变不需要重录固定的边缘结构。
                    val recording = node.beginRecording(width, sourceHeight)
                    try {
                        recording.translate(0f, -sourceTop.toFloat())
                        recording.drawRenderNode(source)
                    } finally { node.endRecording() }
                }
                val save = canvas.save()
                canvas.clipRect(0, start, width, end)
                canvas.drawRenderNode(node)
                canvas.restoreToCount(save)
            }

            private fun effect(start: Int, end: Int, height: Int, reverse: Boolean): RenderEffect {
                val span = (end - start).toFloat()
                // 从无遮罩的边界开始，按 0 → 3 → 7 → 12dp 连续加深，而不是只改遮罩透明度。
                val levels = floatArrayOf(0f, 0.25f, 7f / 12f, 1f)
                val positions = if (reverse) floatArrayOf(0f, end - span * levels[2],
                    end - span * levels[1], end.toFloat(), height.toFloat())
                else floatArrayOf(0f, start.toFloat(), start + span * levels[1],
                    start + span * levels[2], height.toFloat())
                val order = if (reverse) intArrayOf(3, 2, 1, 0, 0) else intArrayOf(0, 0, 1, 2, 3)
                var result: RenderEffect? = null
                levels.forEachIndexed { index, level ->
                    val colors = IntArray(order.size) { Color.argb(if (order[it] == index) 255 else 0, 255, 255, 255) }
                    val mask = LinearGradient(0f, 0f, 0f, height.toFloat(), colors,
                        positions.map { it / height }.toFloatArray(), Shader.TileMode.CLAMP)
                    val blur = if (level == 0f) RenderEffect.createOffsetEffect(0f, 0f)
                        else RenderEffect.createBlurEffect(radius * level, radius * level, Shader.TileMode.DECAL)
                    val masked = RenderEffect.createBlendModeEffect(blur, RenderEffect.createShaderEffect(mask), BlendMode.DST_IN)
                    result = result?.let { RenderEffect.createBlendModeEffect(it, masked, BlendMode.PLUS) } ?: masked
                }
                return result!!
            }

            fun release() { node.discardDisplayList(); geometry = emptyList() }
        }
    }
}
