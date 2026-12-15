package cn.wyu.timetable.ui.dialog

import android.content.Context
import android.graphics.BlendMode
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.graphics.RenderEffect
import android.graphics.RenderNode
import android.graphics.Shader
import android.os.Build
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import androidx.annotation.RequiresApi
import cn.wyu.timetable.ui.Glass
import cn.wyu.timetable.ui.GlassFieldFrame
import kotlin.math.min

/** 将实时正文绘制为清晰视口和两端的渐进模糊。 */
internal class DialogFrostedColumn(context: Context) : LinearLayout(context) {
    private var body: ScrollView? = null
    private val outline = Path()
    private val outlineBounds = RectF()
    private val renderer = if (Build.VERSION.SDK_INT >= 31) FrostedEdges(context) else null
    // 正文在两端先失焦，再透出面板底色。视口边界落在过渡中间。
    private val transitionInset = Glass.dp(context, 26)
    private val edgeOverhang = Glass.dp(context, 16)
    private val fallbackMask = Paint().apply {
        xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
    }
    private var frostedBody: View? = null
    private var bodyNeedsFrame = false
    private var bodyRevision = 0L
    private val floatingFields = linkedSetOf<GlassFieldFrame>()
    private val fieldTransform = Matrix()

    internal fun floatField(field: GlassFieldFrame) { floatingFields.add(field); bodyRevision++; invalidate() }

    internal fun releaseField(field: GlassFieldFrame) {
        if (floatingFields.remove(field)) { bodyRevision++; invalidate() }
    }
    internal var samplingRevision = 0L
        private set
    // 系统拉伸会把当前 View 的渲染节点当作纹理。节点必须覆盖整个面板，
    // 否则正文尚未进入上下遮罩，就已经在 ScrollView 边界被裁掉。
    private val liveBodyFrame = object : View(context) {
        override fun onDraw(canvas: Canvas) {
            val scroll = body ?: return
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

    fun follow(content: ScrollView) {
        body = content
        bodyRevision++
        content.setOnScrollChangeListener { _, _, _, _, _ -> bodyRevision++; invalidate() }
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
        frostedBody = drawUnderlay(canvas)
        // 标题和操作按钮最后正常绘制，交互范围、文字清晰度和跟手效果保持原样。
        try {
            super.dispatchDraw(canvas)
            floatingFields.forEach { field ->
                fieldTransform.reset()
                // 逐级组合到当前面板坐标，避免依赖 API 29 的全局坐标变换。
                var child: View = field
                while (child !== this) {
                    val parent = child.parent as View
                    fieldTransform.postConcat(child.matrix)
                    fieldTransform.postTranslate((child.left - parent.scrollX).toFloat(),
                        (child.top - parent.scrollY).toFloat())
                    child = parent
                }
                val save = canvas.save()
                try {
                    canvas.concat(fieldTransform)
                    field.drawInFront(canvas)
                } finally { canvas.restoreToCount(save) }
            }
        } finally { frostedBody = null }
    }

    /** 底部按钮复用正文的真实模糊和渐变；正文按钮自身所在分支仍由前缀绘制排除。 */
    internal fun drawSamplingUnderlay(canvas: Canvas, target: View): View? {
        val viewport = body ?: return null
        var current: View? = target
        while (current != null && current !== viewport) current = current.parent as? View
        if (current != null || Build.VERSION.SDK_INT < 31 || !canvas.isHardwareAccelerated ||
            renderer == null) return null
        // 按钮采样只引用面板画面，避免在预绘制阶段提前更新滚动或重录正文。
        renderer.sample(canvas)
        return viewport
    }

    private fun drawUnderlay(canvas: Canvas): ScrollView? {
        val viewport = body ?: return null
        val content = viewport.getChildAt(0) ?: return null
        val frost = renderer ?: return null
        if (Build.VERSION.SDK_INT < 31 || !canvas.isHardwareAccelerated ||
            viewport.height <= 0 || width <= 0 || height <= 0) return null

        // 惯性位置在录制前更新，模糊范围与正文使用同一帧的位置。
        viewport.computeScroll()
        val scrollY = viewport.scrollY
        val range = scrollRange(viewport, content)
        val inset = min(transitionInset, viewport.height / 4)
        val distance = Glass.dp(context, 8).toFloat()
        val topProgress = (scrollY / distance).coerceIn(0f, 1f)
        // 可滚动正文到底后仍保留渐隐，底部内边距使最后一个字段可完整滚进清晰区。
        val bottomProgress = if (range > 0) 1f else 0f
        val clearTop = viewport.top + (inset * topProgress).toInt()
        val clearBottom = viewport.bottom - (inset * bottomProgress).toInt()
        val edgeTop = (viewport.top - (edgeOverhang * topProgress).toInt()).coerceAtLeast(0)
        val edgeBottom = (viewport.bottom + (edgeOverhang * bottomProgress).toInt()).coerceAtMost(height)
        frost.draw(canvas, width, height, clearTop, clearBottom, edgeTop, edgeBottom, viewport.top, viewport.bottom,
            outline, scrollY, bodyRevision) { recording ->
            liveBodyFrame.invalidate()
            bodyNeedsFrame = super.drawChild(recording, liveBodyFrame, drawingTime)
        }
        return viewport
    }

    override fun drawChild(canvas: Canvas, child: View, drawingTime: Long): Boolean {
        if (child === liveBodyFrame) return false
        // 正文已连同其滚动变换一起绘制，不能再单独重画或推进一次滚动位置。
        if (child === frostedBody) return bodyNeedsFrame
        val viewport = body
        if (viewport == null || child !== viewport) return super.drawChild(canvas, child, drawingTime)
        // 软件绘制及旧系统保留正文自己的渐隐，避免在视口边缘留下截断的内容。
        val save = canvas.save()
        canvas.clipRect(viewport.left, viewport.top, viewport.right, viewport.bottom)
        try {
            val content = viewport.getChildAt(0)
            val inset = min(transitionInset, viewport.height / 4)
            val range = if (content == null) 0 else scrollRange(viewport, content)
            if (range == 0 || inset == 0) return super.drawChild(canvas, child, drawingTime)
            canvas.saveLayer(viewport.left.toFloat(), viewport.top.toFloat(),
                viewport.right.toFloat(), viewport.bottom.toFloat(), null)
            val drawn = super.drawChild(canvas, child, drawingTime)
            // 正常 drawChild 刷新系统滚动位置后，再按同一位置为两端渐隐。
            val topInset = viewport.scrollY.coerceIn(0, inset)
            val bottomInset = (range - viewport.scrollY).coerceIn(0, inset)
            fadeFallback(canvas, viewport, viewport.top, viewport.top + topInset, Color.TRANSPARENT, Color.BLACK)
            fadeFallback(canvas, viewport, viewport.bottom - bottomInset, viewport.bottom, Color.BLACK, Color.TRANSPARENT)
            return drawn
        } finally { canvas.restoreToCount(save) }
    }

    private fun scrollRange(viewport: ScrollView, content: View): Int =
        (content.height + viewport.paddingTop + viewport.paddingBottom - viewport.height).coerceAtLeast(0)

    private fun fadeFallback(canvas: Canvas, viewport: View, top: Int, bottom: Int, from: Int, to: Int) {
        if (top >= bottom) return
        fallbackMask.shader = LinearGradient(0f, top.toFloat(), 0f, bottom.toFloat(), from, to, Shader.TileMode.CLAMP)
        canvas.drawRect(viewport.left.toFloat(), top.toFloat(), viewport.right.toFloat(), bottom.toFloat(), fallbackMask)
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        liveBodyFrame.layout(0, 0, width, height)
        outline.rewind()
        val corner = Glass.dp(context, 28).toFloat()
        outlineBounds.set(0f, 0f, width.toFloat(), height.toFloat())
        outline.addRoundRect(outlineBounds, corner, corner, Path.Direction.CW)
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
        private val composed = RenderNode("DialogFrostedBody")
        private var recordedRevision = -1L
        private var recordedScrollY = 0
        private var recordedWidth = 0
        private var recordedHeight = 0
        private var composedWidth = 0
        private var composedHeight = 0
        private var composedClearTop = -1
        private var composedClearBottom = -1
        private var composedEdgeTop = -1
        private var composedEdgeBottom = -1
        private var composedViewportTop = -1
        private var composedViewportBottom = -1

        fun draw(canvas: Canvas, width: Int, height: Int,
            clearTop: Int, clearBottom: Int, edgeTop: Int, edgeBottom: Int,
            viewportTop: Int, viewportBottom: Int,
            outline: Path, scrollY: Int, revision: Long, drawBody: (Canvas) -> Unit) {
            // 仅移动、缩放整个弹窗不会改变正文的局部画面；输入和滚动失效才重录。
            if (recordedRevision != revision || recordedScrollY != scrollY || recordedWidth != width ||
                recordedHeight != height || !source.hasDisplayList()) {
                source.setPosition(0, 0, width, height)
                val recording = source.beginRecording(width, height)
                try { drawBody(recording) } finally { source.endRecording() }
                recordedRevision = revision
                recordedScrollY = scrollY
                recordedWidth = width
                recordedHeight = height
            }
            // 合成节点引用实时正文。内容更新只需重录 source，边界不变时继续使用同一合成结构。
            if (composedWidth == width && composedHeight == height && composedClearTop == clearTop &&
                composedClearBottom == clearBottom && composedEdgeTop == edgeTop && composedEdgeBottom == edgeBottom &&
                composedViewportTop == viewportTop && composedViewportBottom == viewportBottom &&
                composed.hasDisplayList()) {
                sample(canvas)
                return
            }
            composed.setPosition(0, 0, width, height)
            val recording = composed.beginRecording(width, height)
            try {
                recording.clipPath(outline)
                val save = recording.save()
                recording.clipRect(0, clearTop, width, clearBottom)
                recording.drawRenderNode(source)
                recording.restoreToCount(save)
                top.draw(recording, source, width, edgeTop, clearTop, viewportTop,
                    (edgeTop - overscan).coerceAtLeast(0), min(height, clearTop + overscan), reverse = true)
                bottom.draw(recording, source, width, clearBottom, edgeBottom, viewportBottom,
                    (clearBottom - overscan).coerceAtLeast(0), min(height, edgeBottom + overscan), reverse = false)
            } finally { composed.endRecording() }
            composedWidth = width; composedHeight = height
            composedClearTop = clearTop; composedClearBottom = clearBottom
            composedEdgeTop = edgeTop; composedEdgeBottom = edgeBottom
            composedViewportTop = viewportTop; composedViewportBottom = viewportBottom
            sample(canvas)
        }

        // 采样显示列表保存节点引用，面板本帧录制后即可得到更新后的内容。
        fun sample(canvas: Canvas) { canvas.drawRenderNode(composed) }

        fun release() { composed.discardDisplayList(); source.discardDisplayList(); top.release(); bottom.release() }

        private class Edge(name: String, private val radius: Float) {
            private val node = RenderNode(name)
            private var geometry: List<Int> = emptyList()

            fun draw(canvas: Canvas, source: RenderNode, width: Int,
                start: Int, end: Int, viewportEdge: Int, sourceTop: Int, sourceBottom: Int,
                reverse: Boolean) {
                if (end <= start || width <= 0) return
                val sourceHeight = sourceBottom - sourceTop
                val next = listOf(width, start, end, viewportEdge, sourceTop, sourceBottom)
                if (geometry != next || !node.hasDisplayList()) {
                    geometry = next
                    node.setPosition(0, sourceTop, width, sourceBottom)
                    node.setRenderEffect(effect(start - sourceTop, end - sourceTop,
                        viewportEdge - sourceTop, sourceHeight, reverse))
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

            private fun effect(start: Int, end: Int, viewportEdge: Int, height: Int, reverse: Boolean): RenderEffect {
                // 在视口边界达到完整模糊，边界外沿用同一模糊，只逐渐降低不透明度。
                val clearEdge = if (reverse) end else start
                val levels = floatArrayOf(0f, .33f, .67f, 1f)
                val positions = FloatArray(levels.size) { index ->
                    val level = levels[if (reverse) levels.lastIndex - index else index]
                    (clearEdge + (viewportEdge - clearEdge) * level) / height
                }
                var result: RenderEffect? = null
                levels.forEachIndexed { index, level ->
                    val stop = if (reverse) levels.lastIndex - index else index
                    val colors = IntArray(levels.size) { if (it == stop) Color.WHITE else Color.TRANSPARENT }
                    val mask = LinearGradient(0f, 0f, 0f, height.toFloat(), colors, positions, Shader.TileMode.CLAMP)
                    val blur = if (level == 0f) RenderEffect.createOffsetEffect(0f, 0f)
                        else RenderEffect.createBlurEffect(radius * level, radius * level, Shader.TileMode.DECAL)
                    val masked = RenderEffect.createBlendModeEffect(blur, RenderEffect.createShaderEffect(mask), BlendMode.DST_IN)
                    result = result?.let { RenderEffect.createBlendModeEffect(it, masked, BlendMode.PLUS) } ?: masked
                }
                val edgeStop = (viewportEdge - start).toFloat() / (end - start)
                val colors = if (reverse) intArrayOf(Color.TRANSPARENT, 0x99ffffff.toInt(), Color.WHITE)
                    else intArrayOf(Color.WHITE, 0x99ffffff.toInt(), Color.TRANSPARENT)
                val edgeFade = LinearGradient(0f, start.toFloat(), 0f, end.toFloat(),
                    colors, floatArrayOf(0f, edgeStop, 1f), Shader.TileMode.CLAMP)
                return RenderEffect.createBlendModeEffect(checkNotNull(result), RenderEffect.createShaderEffect(edgeFade), BlendMode.DST_IN)
            }

            fun release() { node.discardDisplayList(); geometry = emptyList() }
        }
    }
}
