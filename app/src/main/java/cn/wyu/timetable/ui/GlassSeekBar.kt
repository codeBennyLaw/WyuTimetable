package cn.wyu.timetable.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.ColorDrawable
import android.util.AttributeSet
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.SeekBar
import androidx.core.content.ContextCompat
import cn.wyu.timetable.R
import com.qmdeve.liquidglass.widget.LiquidGlassView

/** 原生滑动输入，叠加液态玻璃液滴。 */
class GlassSeekBar @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : FrameLayout(context, attrs, defStyleAttr) {
    private val density = resources.displayMetrics.density
    private val trackView = TrackView(context)
    private val input = SeekBar(context).apply {
        background = null
        progressDrawable = ColorDrawable(Color.TRANSPARENT)
        thumb = ColorDrawable(Color.TRANSPARENT)
        splitTrack = false
        setPadding(0, 0, 0, 0)
    }
    private val droplet: android.view.ViewGroup = Glass.droplet(
        context,
        THUMB_WIDTH_DP,
        THUMB_HEIGHT_DP
    ).apply {
        isClickable = false
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }
    private var externalListener: SeekBar.OnSeekBarChangeListener? = null
    private var availabilityAnimator: android.animation.ValueAnimator? = null
    private val dropletMotion = GlassDropletMotion(
        droplet, droplet as? LiquidGlassView, THUMB_HEIGHT_DP / 2
    )

    var max: Int
        get() = input.max
        set(value) {
            input.max = value
            syncProgressVisual()
        }

    var progress: Int
        get() = input.progress
        set(value) {
            input.progress = value
            syncProgressVisual()
        }

    var showSteps: Boolean = false
        set(value) { field = value; trackView.invalidate() }

    /** 将档位的实际含义交给原生滑条朗读，而非只报告0到4的索引。 */
    fun setValueDescription(description: CharSequence) { input.contentDescription = description }

    init {
        clipChildren = false
        clipToPadding = false
        minimumHeight = dp(34)
        addView(trackView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        addView(droplet, LayoutParams(dp(THUMB_WIDTH_DP), dp(THUMB_HEIGHT_DP)))
        addView(input, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        input.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar, value: Int, fromUser: Boolean) {
                syncProgressVisual()
                externalListener?.onProgressChanged(seekBar, value, fromUser)
            }
            override fun onStartTrackingTouch(seekBar: SeekBar) {
                externalListener?.onStartTrackingTouch(seekBar)
            }
            override fun onStopTrackingTouch(seekBar: SeekBar) {
                externalListener?.onStopTrackingTouch(seekBar)
            }
        })
        input.setOnTouchListener { _, event ->
            dropletMotion.onTouch(event)
            when (event.actionMasked) {
                android.view.MotionEvent.ACTION_DOWN -> performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY)
                android.view.MotionEvent.ACTION_UP -> performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
            }
            false
        }
    }

    fun setSliderEnabled(enabled: Boolean) {
        if (input.isEnabled == enabled) return
        input.isEnabled = enabled
        val target = if (enabled) 1f else 0.42f
        availabilityAnimator?.cancel()
        availabilityAnimator = null
        if (!isShown || !isLaidOut || !android.animation.ValueAnimator.areAnimatorsEnabled()) {
            alpha = target
            return
        }
        availabilityAnimator = android.animation.ValueAnimator.ofFloat(alpha, target).apply {
            duration = cn.wyu.timetable.AppCore.prefs.animationDurationMillis.toLong()
            addUpdateListener { alpha = it.animatedValue as Float }
            start()
        }
    }

    fun setOnSeekBarChangeListener(listener: SeekBar.OnSeekBarChangeListener?) { externalListener = listener }

    fun setGlassColors(accent: Int, track: Int, nightFraction: Float = GlassMaterial.controlNightFraction(context)) {
        trackView.setColors(accent, track, 1f - nightFraction)
        (droplet as? LiquidGlassView)?.let { view ->
            GlassMaterial.applyControlDroplet(view, context, THUMB_HEIGHT_DP)
        }
        GlassMaterial.updateControlContrast(droplet, nightFraction)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        dropletMotion.attach()
        post { Glass.bind(droplet, trackView); updateDroplet() }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val measuredWidth = resolveSize(suggestedMinimumWidth, widthMeasureSpec)
        val measuredHeight = resolveSize(minimumHeight.coerceAtLeast(dp(34)), heightMeasureSpec)
        setMeasuredDimension(measuredWidth, measuredHeight)
        val childWidthSpec = MeasureSpec.makeMeasureSpec(measuredWidth, MeasureSpec.EXACTLY)
        val childHeightSpec = MeasureSpec.makeMeasureSpec(measuredHeight, MeasureSpec.EXACTLY)
        for (index in 0 until childCount) {
            val child = getChildAt(index)
            if (child === droplet) {
                child.measure(
                    MeasureSpec.makeMeasureSpec(dp(THUMB_WIDTH_DP), MeasureSpec.EXACTLY),
                    MeasureSpec.makeMeasureSpec(dp(THUMB_HEIGHT_DP), MeasureSpec.EXACTLY)
                )
            } else {
                child.measure(childWidthSpec, childHeightSpec)
            }
        }
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        updateDroplet()
    }

    private fun updateDroplet() {
        if (width <= 0) return
        val inset = dp(TRACK_INSET_DP).toFloat()
        val travel = (width - inset * 2f).coerceAtLeast(0f)
        val fraction = progressFraction()
        val centerX = inset + travel * fraction.coerceIn(0f, 1f)
        val centerY = height / 2
        val childLeft = (centerX - droplet.measuredWidth / 2f).toInt()
        val childTop = centerY - droplet.measuredHeight / 2
        droplet.layout(childLeft, childTop, childLeft + droplet.measuredWidth, childTop + droplet.measuredHeight)
    }

    private fun syncProgressVisual() {
        trackView.fraction = progressFraction()
        updateDroplet()
    }

    private fun progressFraction(): Float =
        if (input.max > 0) (input.progress.toFloat() / input.max).coerceIn(0f, 1f) else 0f

    override fun onDetachedFromWindow() {
        availabilityAnimator?.cancel()
        availabilityAnimator = null
        alpha = if (input.isEnabled) 1f else .42f
        dropletMotion.reset()
        super.onDetachedFromWindow()
    }

    private fun dp(value: Int): Int = (value * density + 0.5f).toInt()

    private inner class TrackView(context: Context) : ViewGroup(context) {
        private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val progressPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val edgePaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val bounds = RectF()
        private val filled = RectF()
        private var accentColor = ContextCompat.getColor(context, R.color.accent)
        private var trackColor = ContextCompat.getColor(context, R.color.control_track)
        private var daylight = 1f - GlassMaterial.controlNightFraction(context)
        var fraction = 0f
            set(value) { field = value; invalidate() }
        init { setWillNotDraw(false) }
        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), MeasureSpec.getSize(heightMeasureSpec))
        }
        override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) = Unit
        private var paintsDirty = true
        private var trackEdgeColor = 0

        fun setColors(accent: Int, track: Int, light: Float) {
            if (accentColor == accent && trackColor == track && daylight == light) return
            accentColor = accent; trackColor = track; daylight = light
            paintsDirty = true; invalidate()
        }

        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
            super.onSizeChanged(w, h, oldw, oldh)
            val inset = dp(TRACK_INSET_DP).toFloat()
            val halfHeight = dp(4) / 2f
            bounds.set(inset, h / 2f - halfHeight, w - inset, h / 2f + halfHeight)
            paintsDirty = true
        }

        private fun updatePaints() {
            trackPaint.shader = LinearGradient(0f, bounds.top, 0f, bounds.bottom,
                ThemePalette.blend(withAlpha(Color.WHITE, .055f), withAlpha(trackColor, .56f), daylight),
                withAlpha(trackColor, .72f + .14f * daylight), Shader.TileMode.CLAMP)
            progressPaint.shader = LinearGradient(0f, bounds.top, 0f, bounds.bottom,
                withAlpha(accentColor, .68f + .14f * daylight),
                withAlpha(accentColor, .46f + .18f * daylight), Shader.TileMode.CLAMP)
            edgePaint.style = Paint.Style.STROKE
            edgePaint.strokeWidth = density
            trackEdgeColor = ThemePalette.blend(withAlpha(Color.WHITE, .10f), withAlpha(trackColor, .70f), daylight)
            paintsDirty = false
        }

        override fun onDraw(canvas: Canvas) {
            if (paintsDirty) updatePaints()
            val radius = bounds.height() / 2f
            canvas.drawRoundRect(bounds, radius, radius, trackPaint)
            edgePaint.style = Paint.Style.STROKE
            edgePaint.color = trackEdgeColor
            canvas.drawRoundRect(bounds, radius, radius, edgePaint)
            val progressRight = bounds.left + bounds.width() * fraction.coerceIn(0f, 1f)
            if (progressRight > bounds.left) {
                filled.set(bounds.left, bounds.top, progressRight, bounds.bottom)
                canvas.drawRoundRect(filled, radius, radius, progressPaint)
                edgePaint.color = withAlpha(Color.WHITE, 0.16f)
                canvas.drawRoundRect(filled, radius, radius, edgePaint)
            }
            if (showSteps && input.max > 0) {
                edgePaint.style = Paint.Style.FILL
                for (step in 0..input.max) {
                    val position = step.toFloat() / input.max
                    edgePaint.color = withAlpha(if (position <= fraction) Color.WHITE else accentColor, .85f)
                    canvas.drawCircle(bounds.left + bounds.width() * position, bounds.centerY(), density * 1.5f, edgePaint)
                }
            }
        }
    }

    private fun withAlpha(color: Int, fraction: Float): Int = Color.argb(
        (Color.alpha(color) * fraction).toInt().coerceIn(0, 255), Color.red(color), Color.green(color), Color.blue(color))

    private companion object {
        const val THUMB_WIDTH_DP = 24
        const val THUMB_HEIGHT_DP = 18
        const val TRACK_INSET_DP = 12
    }
}
