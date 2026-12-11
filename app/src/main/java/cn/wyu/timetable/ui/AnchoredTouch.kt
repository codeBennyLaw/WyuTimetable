package cn.wyu.timetable.ui

import android.animation.ValueAnimator
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.graphics.drawable.RippleDrawable
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import cn.wyu.timetable.R
import java.lang.ref.WeakReference
import java.util.WeakHashMap
import kotlin.math.hypot
import kotlin.math.min

/** 固定锚点触摸效果，普通滑动交给父容器。 */
internal class AnchoredTouch private constructor(
    private val view: View,
    private val pull: GlassMaterial.AnchoredPull?,
    cornerDp: Int?,
    private val onMotion: ((Float) -> Unit)?
) : View.OnTouchListener, View.OnAttachStateChangeListener {
    private val slop = ViewConfiguration.get(view.context).scaledTouchSlop
    private val glow = TouchGlow(view, cornerDp)
    private val motion = onMotion?.let { GlassMaterial.MotionEnergy(it) }
    private var pressing = false
    private var dragged = false
    private var held = false
    private var ownsParent = false
    private var downX = 0f
    private var downY = 0f
    private var grabX = 0f
    private var lastX = 0f
    private var lastY = 0f
    private var lastAt = 0L
    private var motionAt = 0L
    private val hold = Runnable {
        if (pressing && !dragged && view.isEnabled && view.isAttachedToWindow) {
            held = true
            captureGesture()
        }
    }

    private fun captureGesture() {
        ownsParent = true
        view.parent?.requestDisallowInterceptTouchEvent(true)
    }

    init {
        view.overlay.add(glow)
        view.setOnTouchListener(this)
        view.addOnAttachStateChangeListener(this)
    }

    override fun onTouch(v: View, event: MotionEvent): Boolean {
        if (!view.isEnabled || !view.isClickable) {
            finish(reset = true)
            return false
        }
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                // 跟手光圈负责按压反馈，避免再叠加扩散到整行的系统水波纹。
                // 其他状态仍沿用原色，保留键盘聚焦反馈。
                (view.background as? RippleDrawable)?.let { ripple ->
                    ripple.setColor(ColorStateList(
                        arrayOf(intArrayOf(android.R.attr.state_pressed),
                            intArrayOf(android.R.attr.state_focused), intArrayOf()),
                        intArrayOf(Color.TRANSPARENT, view.context.getColor(R.color.row_ripple), Color.TRANSPARENT)
                    ))
                }
                pressing = true
                dragged = false
                held = false
                downX = event.rawX
                downY = event.rawY
                grabX = event.x
                lastX = downX
                lastY = downY
                lastAt = event.eventTime
                motionAt = 0L
                view.isPressed = true
                pull?.press(event.eventTime)
                glow.show(event.x, event.y)
                // 浮动圆形控件从按住时就跟踪手势，离开可见范围后仍会继续跟手。
                if (pull?.windowDrag == true) captureGesture()
                if (pull != null) view.postDelayed(hold, ViewConfiguration.getLongPressTimeout().toLong())
            }
            MotionEvent.ACTION_MOVE -> if (pressing) {
                val dx = event.rawX - downX
                val dy = event.rawY - downY
                if (hypot(dx, dy) > slop) {
                    dragged = true
                    view.removeCallbacks(hold)
                }
                pull?.pullFromAnchor(dx, dy, grabX, view.width, event.eventTime)
                glow.move(event.x, event.y)
                val dt = (event.eventTime - lastAt).coerceAtLeast(1L)
                val speed = hypot(event.rawX - lastX, event.rawY - lastY) *
                    1000f / dt / view.resources.displayMetrics.density
                if (event.eventTime - motionAt >= 48L) {
                    motionAt = event.eventTime
                    motion?.setSpeed(speed)
                }
                lastX = event.rawX
                lastY = event.rawY
                lastAt = event.eventTime
            }
            MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_CANCEL ->
                finish(eventTime = event.eventTime, cancelled = true)
            MotionEvent.ACTION_UP -> {
                val click = pressing && !dragged && !held &&
                    hypot(event.rawX - downX, event.rawY - downY) <= slop &&
                    event.x >= 0f && event.y >= 0f && event.x < view.width && event.y < view.height
                finish(eventTime = event.eventTime)
                // 保留原点击监听和无障碍事件。
                if (click) view.performClick()
            }
        }
        return true
    }

    private fun finish(reset: Boolean = false, eventTime: Long = android.os.SystemClock.uptimeMillis(),
                       cancelled: Boolean = false) {
        pressing = false
        view.removeCallbacks(hold)
        view.isPressed = false
        if (ownsParent) view.parent?.requestDisallowInterceptTouchEvent(false)
        ownsParent = false
        if (reset) {
            pull?.reset()
            glow.reset()
        } else {
            pull?.release(eventTime, cancelled)
            glow.hide()
        }
        if (reset) motion?.reset() else motion?.release()
    }

    override fun onViewAttachedToWindow(v: View) {
        view.overlay.add(glow)
    }
    override fun onViewDetachedFromWindow(v: View) = finish(reset = true)

    companion object {
            // 弱引用避免控制器反向持有 View。
        private val installed = WeakHashMap<View, WeakReference<AnchoredTouch>>()

        /** 由真实窗口接续点击反馈，入口留在原位，不在其后再播放一次按压回弹。 */
        fun handoff(view: View) { installed[view]?.get()?.finish(reset = true) }

        fun rebind(view: View, pull: GlassMaterial.AnchoredPull) {
            installed.remove(view)?.get()?.let {
                it.finish(reset = true)
                view.overlay.remove(it.glow)
                view.removeOnAttachStateChangeListener(it)
            }
            installed[view] = WeakReference(AnchoredTouch(view, pull, null, null))
        }

        /** 普通文字入口只显示跟手白光，不启动形变或位移弹簧。 */
        fun installGlow(view: View, cornerDp: Int = 16) {
            if (installed[view]?.get() != null) return
            installed[view] = WeakReference(AnchoredTouch(view, null, cornerDp, null))
        }

        fun install(
            view: View,
            cornerDp: Int = 14,
            pull: GlassMaterial.AnchoredPull? = null,
            onMotion: ((Float) -> Unit)? = null
        ) {
            if (installed[view]?.get() != null) return
            val controller = AnchoredTouch(
                view, pull ?: GlassMaterial.dockPull(view), cornerDp, onMotion
            )
            installed[view] = WeakReference(controller)
        }
    }
}

/** 触点最亮、向四周连续衰减的跟手光圈，始终限制在控件圆角内。 */
internal class TouchGlow(private val view: View, cornerDp: Int?) : Drawable() {
    private val density = view.resources.displayMetrics.density
    private val corner = cornerDp?.let { it * density }
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val clip = Path()
    private val rect = RectF()
    private val gradientMatrix = Matrix()
    private var gradient: RadialGradient? = null
    private var gradientRadius = 0f
    private var x = 0f
    private var y = 0f
    private var strength = 0f
    private var drawableAlpha = 255
    private var animator: ValueAnimator? = null

    fun show(x: Float, y: Float) {
        setBounds(0, 0, view.width, view.height)
        strength = maxOf(strength, .18f)
        move(x, y)
        animateTo(1f, 68L)
    }

    fun move(x: Float, y: Float) {
        // 手指移出控件时，光圈也继续跟随，让落在表面内的部分自然减弱。
        this.x = x
        this.y = y
        invalidateSelf()
    }

    fun hide() = animateTo(0f, 220L)

    fun reset() {
        animator?.cancel()
        animator = null
        strength = 0f
        invalidateSelf()
    }

    private fun animateTo(target: Float, durationMs: Long) {
        animator?.cancel()
        if (!ValueAnimator.areAnimatorsEnabled()) {
            strength = target
            invalidateSelf()
            return
        }
        animator = ValueAnimator.ofFloat(strength, target).apply {
            duration = durationMs
            interpolator = android.view.animation.DecelerateInterpolator()
            addUpdateListener {
                strength = it.animatedValue as Float
                invalidateSelf()
            }
            start()
        }
    }

    override fun draw(canvas: Canvas) {
        if (strength <= 0f || !view.isEnabled) return
        // 扩大可见光带，手指遮住中心后，周围仍能看见逐渐衰减的亮度。
        // 半径不随长按钮的宽度增长，避免铺成整块增亮。
        val nextRadius = (min(view.width, view.height) * 2.2f).coerceIn(96f * density, 144f * density)
        if (gradientRadius != nextRadius || gradient == null) {
            gradientRadius = nextRadius
            gradient = RadialGradient(
                0f, 0f, gradientRadius, intArrayOf(0x50FFFFFF, 0x43FFFFFF, 0x28FFFFFF, 0x0FFFFFFF, 0x00FFFFFF),
                floatArrayOf(0f, 0.16f, 0.40f, 0.72f, 1f), Shader.TileMode.CLAMP
            )
            paint.shader = gradient
        }
        gradientMatrix.setTranslate(x, y)
        gradient?.setLocalMatrix(gradientMatrix)
        paint.alpha = (strength * drawableAlpha).toInt()
        rect.set(0f, 0f, view.width.toFloat(), view.height.toFloat())
        clip.rewind()
        val cornerRadius = corner ?: min(rect.width(), rect.height()) / 2f
        clip.addRoundRect(rect, cornerRadius, cornerRadius, Path.Direction.CW)
        val save = canvas.save()
        canvas.clipPath(clip)
        canvas.drawCircle(x, y, gradientRadius, paint)
        canvas.restoreToCount(save)
    }

    override fun setAlpha(alpha: Int) { drawableAlpha = alpha; invalidateSelf() }
    override fun setColorFilter(colorFilter: ColorFilter?) { paint.colorFilter = colorFilter; invalidateSelf() }
    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}
