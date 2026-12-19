package cn.wyu.timetable.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.drawable.ColorDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewConfiguration
import android.widget.FrameLayout
import android.widget.Switch
import android.widget.TextView
import androidx.core.content.ContextCompat
import cn.wyu.timetable.R
import com.qmdeve.liquidglass.widget.LiquidGlassView

/** 原生开关输入，叠加液态玻璃液滴。 */
class GlassSwitch(context: Context, label: String) : FrameLayout(context) {
    private val density = resources.displayMetrics.density
    private val labelView = TextView(context).apply {
        text = label
        setAppTextSize(15f)
        gravity = Gravity.CENTER_VERTICAL
        setPadding(0, dp(8), 0, dp(8))
        setTextColor(ContextCompat.getColor(context, R.color.on_surface))
    }
    private val track = SwitchTrack(context)
    private val droplet: ViewGroup = Glass.droplet(context, THUMB_WIDTH_DP, THUMB_HEIGHT_DP).apply {
        isClickable = false
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }
    @Suppress("DEPRECATION")
    private val input = Switch(context).apply {
        text = ""
        showText = false
        thumbDrawable = ColorDrawable(Color.TRANSPARENT)
        trackDrawable = ColorDrawable(Color.TRANSPARENT)
        contentDescription = label
    }
    private var externalListener: ((GlassSwitch, Boolean) -> Unit)? = null
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private var downX = 0f
    private var downY = 0f
    private var verticalGesture = false
    private var dragFraction = 0f
    private var dragging = false
    private var dragOrigin = 0f
    private var positionAnimator: android.animation.ValueAnimator? = null
    private val dropletMotion = GlassDropletMotion(
        droplet, droplet as? LiquidGlassView, THUMB_HEIGHT_DP / 2
    )

    var isChecked: Boolean
        get() = input.isChecked
        set(value) { input.isChecked = value }

    init {
        clipChildren = false
        clipToPadding = false
        minimumHeight = dp(44)
        addView(labelView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, Gravity.CENTER_VERTICAL).apply {
            marginEnd = dp(TRACK_WIDTH_DP + 12)
        })
        addView(track, LayoutParams(dp(TRACK_WIDTH_DP), dp(TRACK_HEIGHT_DP), Gravity.END or Gravity.CENTER_VERTICAL))
        addView(droplet, LayoutParams(
            dp(THUMB_WIDTH_DP),
            dp(THUMB_HEIGHT_DP),
            Gravity.END or Gravity.CENTER_VERTICAL
        ))
        // 只在开关区域接收点击；左侧文字和页面竖向滚动不再被透明 Switch 抢占。
        addView(input, LayoutParams(dp(TRACK_WIDTH_DP + 8), LayoutParams.MATCH_PARENT, Gravity.END or Gravity.CENTER_VERTICAL))
        input.setOnCheckedChangeListener { _, checked ->
            render(checked, true)
            externalListener?.invoke(this, checked)
        }
        input.setOnTouchListener { _, event -> handleTouch(event) }
    }

    fun setOnCheckedChangeListener(listener: ((GlassSwitch, Boolean) -> Unit)?) { externalListener = listener }

    fun setGlassColors(accent: Int, trackColor: Int, textColor: Int,
        nightFraction: Float = GlassMaterial.controlNightFraction(context)) {
        labelView.setTextColor(textColor)
        track.accentColor = accent
        track.trackColor = trackColor
        track.daylight = 1f - nightFraction
        track.invalidate()
        (droplet as? LiquidGlassView)?.let { view ->
            GlassMaterial.applyControlDroplet(view, context, THUMB_HEIGHT_DP)
        }
        GlassMaterial.updateControlContrast(droplet, nightFraction)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        dropletMotion.attach()
        post { Glass.bind(droplet, track); render(isChecked, false) }
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        if (droplet.measuredWidth > 0 && !dragging && positionAnimator?.isRunning != true) positionDroplet(isChecked)
    }

    private fun render(checked: Boolean, animate: Boolean) {
        val startFraction = track.fraction
        val endFraction = if (checked) 1f else 0f
        val travel = thumbTravel().toFloat()
        positionAnimator?.cancel()
        positionAnimator = null
        if (animate && isLaidOut && isShown && android.animation.ValueAnimator.areAnimatorsEnabled()) {
            val start = droplet.left.toFloat()
            val end = track.left + dp(2) + if (checked) travel else 0f
            positionAnimator = android.animation.ValueAnimator.ofFloat(start, end).apply {
                duration = cn.wyu.timetable.AppCore.prefs.animationDurationMillis.toLong()
                interpolator = android.view.animation.DecelerateInterpolator(1.4f)
                addUpdateListener { value ->
                    val left = value.animatedValue as Float
                    droplet.layout(left.toInt(), droplet.top, left.toInt() + droplet.measuredWidth, droplet.bottom)
                    track.fraction = startFraction + (endFraction - startFraction) * value.animatedFraction
                }
            }.also { it.start() }
        } else {
            track.fraction = endFraction
            positionDroplet(checked)
        }
    }

    private fun handleTouch(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x
                downY = event.y
                verticalGesture = false
                dragFraction = if (isChecked) 1f else 0f
                dragging = false
                positionAnimator?.cancel()
                dragOrigin = ((droplet.left - track.left - dp(2)).toFloat() /
                    thumbTravel().coerceAtLeast(1)).coerceIn(0f, 1f)
                dropletMotion.onTouch(event)
            }
            MotionEvent.ACTION_MOVE -> {
                val delta = event.x - downX
                val dy = event.y - downY
                if (!dragging && kotlin.math.abs(dy) > touchSlop &&
                    kotlin.math.abs(dy) >= kotlin.math.abs(delta)) verticalGesture = true
                if (verticalGesture) return true
                if (!dragging && kotlin.math.abs(delta) > touchSlop &&
                    kotlin.math.abs(delta) > kotlin.math.abs(dy)) {
                    dragging = true
                    parent?.requestDisallowInterceptTouchEvent(true)
                }
                if (dragging) {
                    val travel = thumbTravel().toFloat().coerceAtLeast(1f)
                    dragFraction = (dragOrigin + delta / travel).coerceIn(0f, 1f)
                    positionDroplet(dragFraction)
                    track.fraction = dragFraction
                }
                dropletMotion.onTouch(event)
            }
            MotionEvent.ACTION_UP -> {
                performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY)
                parent?.requestDisallowInterceptTouchEvent(false)
                dropletMotion.onTouch(event)
                if (verticalGesture || (!dragging && kotlin.math.abs(event.y - downY) > touchSlop)) {
                    render(isChecked, true)
                    return true
                }
                val next = if (dragging) dragFraction >= 0.5f else !isChecked
                if (input.isChecked == next) render(next, true) else input.isChecked = next
                performClick()
            }
            MotionEvent.ACTION_CANCEL -> {
                parent?.requestDisallowInterceptTouchEvent(false)
                dropletMotion.onTouch(event)
                render(isChecked, true)
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                verticalGesture = true
                dragging = false
                parent?.requestDisallowInterceptTouchEvent(false)
                dropletMotion.onTouch(event)
                render(isChecked, true)
            }
        }
        return true
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    private fun positionDroplet(checked: Boolean) {
        positionDroplet(if (checked) 1f else 0f)
    }

    private fun positionDroplet(fraction: Float) {
        val travel = thumbTravel()
        val left = track.left + dp(2) + (travel * fraction.coerceIn(0f, 1f)).toInt()
        val top = track.top + (track.height - droplet.measuredHeight) / 2
        droplet.layout(left, top, left + droplet.measuredWidth, top + droplet.measuredHeight)
    }

    private fun dp(value: Int): Int = (value * density + 0.5f).toInt()

    private fun thumbTravel(): Int = dp(TRACK_WIDTH_DP - THUMB_WIDTH_DP - 4)

    override fun onDetachedFromWindow() {
        positionAnimator?.cancel()
        positionAnimator = null
        dropletMotion.reset()
        super.onDetachedFromWindow()
    }

    private inner class SwitchTrack(context: Context) : ViewGroup(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = density }
        private val bounds = RectF()
        var accentColor = ContextCompat.getColor(context, R.color.accent)
        var trackColor = ContextCompat.getColor(context, R.color.control_track)
        var daylight = 1f - GlassMaterial.controlNightFraction(context)
        var fraction = 0f
            set(value) { field = value; invalidate() }
        init { setWillNotDraw(false) }
        override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) = Unit
        override fun onDraw(canvas: Canvas) {
            bounds.set(0f, 0f, width.toFloat(), height.toFloat())
            val radius = height / 2f
            val fill = blend(trackColor, accentColor, fraction * 0.72f)
            paint.color = withAlpha(fill, 0.56f + 0.19f * daylight)
            canvas.drawRoundRect(bounds, radius, radius, paint)
            edge.color = blend(withAlpha(Color.WHITE, 0.09f + 0.07f * fraction),
                withAlpha(fill, .92f), daylight)
            val inset = edge.strokeWidth * .5f * daylight
            bounds.inset(inset, inset)
            canvas.drawRoundRect(bounds, radius - inset, radius - inset, edge)
        }
    }

    private fun withAlpha(color: Int, fraction: Float): Int = Color.argb(
        (Color.alpha(color) * fraction).toInt().coerceIn(0, 255), Color.red(color), Color.green(color), Color.blue(color))

    private fun blend(start: Int, end: Int, fraction: Float): Int {
        val value = fraction.coerceIn(0f, 1f)
        return Color.argb(
            (Color.alpha(start) + (Color.alpha(end) - Color.alpha(start)) * value).toInt(),
            (Color.red(start) + (Color.red(end) - Color.red(start)) * value).toInt(),
            (Color.green(start) + (Color.green(end) - Color.green(start)) * value).toInt(),
            (Color.blue(start) + (Color.blue(end) - Color.blue(start)) * value).toInt()
        )
    }

    private companion object {
        const val TRACK_WIDTH_DP = 52
        const val TRACK_HEIGHT_DP = 28
        const val THUMB_WIDTH_DP = 28
        const val THUMB_HEIGHT_DP = 22
    }
}
