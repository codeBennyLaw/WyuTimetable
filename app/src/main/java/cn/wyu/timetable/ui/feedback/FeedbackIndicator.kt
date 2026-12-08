package cn.wyu.timetable.ui.feedback

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.os.SystemClock
import android.view.View
import android.view.animation.DecelerateInterpolator
import androidx.core.animation.doOnEnd
import androidx.core.graphics.ColorUtils
import cn.wyu.timetable.R
import cn.wyu.timetable.ui.Glass
import cn.wyu.timetable.ui.ThemePalette
import kotlin.math.cos
import kotlin.math.sin

internal enum class FeedbackMark(val color: Int) {
    PROGRESS(R.color.accent),
    SUCCESS(R.color.countdown_live),
    WARNING(R.color.countdown_next),
    FAILURE(R.color.countdown_next)
}

/** 把圆弧分成两段，沿各段描边连续变形为结果图形。 */
internal class FeedbackIndicator(context: Context) : View(context) {
    private val palette = ThemePalette(context)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val path = Path()
    private val source = FloatArray(SHAPE_SIZE)
    private val target = FloatArray(SHAPE_SIZE)
    private val points = FloatArray(SHAPE_SIZE)
    private val alternate = FloatArray(SHAPE_SIZE)
    private var motion: ValueAnimator? = null
    private var fraction = 1f
    private var spinningSince = 0L
    private var sourceColor = 0
    private val night = Glass.isNight(context)
    private var theme = Triple(1f, night, night)

    var mark: FeedbackMark? = null
        private set
    val isSpinning get() = mark == FeedbackMark.PROGRESS
    val isMorphing get() = motion != null
    var statusColor = 0
        private set

    init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }

    fun show(value: FeedbackMark, animate: Boolean = true) {
        if (mark == value) {
            if (!animate && isMorphing) finishMotion()
            return
        }
        val now = SystemClock.uptimeMillis()
        val morph = mark != null && animate && isAttachedToWindow && ValueAnimator.areAnimatorsEnabled()
        if (morph) {
            readShape(now, source)
            sourceColor = paintColor()
        }
        stopMotion()
        mark = value
        statusColor = palette.color(value.color, theme.first, theme.second, theme.third)
        writeShape(value, target)
        if (!morph) {
            spinningSince = now
            invalidate()
            return
        }
        alignStrokes()
        fraction = 0f
        val animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 200L
            interpolator = DecelerateInterpolator()
            addUpdateListener { fraction = it.animatedValue as Float; invalidate() }
            doOnEnd {
                motion = null
                spinningSince = SystemClock.uptimeMillis()
                invalidate()
            }
        }
        motion = animator
        animator.start()
    }

    fun retheme(fraction: Float, from: Boolean, to: Boolean) {
        theme = Triple(fraction, from, to)
        mark?.let { statusColor = palette.color(it.color, fraction, from, to) }
        invalidate()
    }

    fun finishMotion() {
        if (!isMorphing) return
        stopMotion()
        spinningSince = SystemClock.uptimeMillis()
        invalidate()
    }

    fun clear() {
        stopMotion()
        mark = null
        invalidate()
    }

    private fun stopMotion() {
        motion?.removeAllListeners()
        motion?.cancel()
        motion = null
    }

    override fun onDraw(canvas: Canvas) {
        if (mark == null) return
        val size = minOf(width, height).toFloat()
        val left = (width - size) / 2f
        val top = (height - size) / 2f
        val now = SystemClock.uptimeMillis()
        paint.color = paintColor()
        paint.strokeWidth = size * .092f
        if (isSpinning && !isMorphing) {
            val inset = size * .16f
            canvas.drawArc(left + inset, top + inset, left + size - inset, top + size - inset,
                spinAngle(now), SWEEP_ANGLE, false, paint)
            if (isShown && ValueAnimator.areAnimatorsEnabled()) postInvalidateOnAnimation()
            return
        }
        readShape(now, points)
        path.rewind()
        for (start in 0 until SHAPE_SIZE step STROKE_SIZE) {
            path.moveTo(left + points[start] * size, top + points[start + 1] * size)
            for (i in start + 2 until start + STROKE_SIZE step 2) {
                path.lineTo(left + points[i] * size, top + points[i + 1] * size)
            }
        }
        canvas.drawPath(path, paint)
    }

    private fun paintColor(): Int =
        if (isMorphing) ColorUtils.blendARGB(sourceColor, statusColor, fraction) else statusColor

    private fun readShape(now: Long, output: FloatArray) {
        when {
            isMorphing -> for (i in output.indices) output[i] = source[i] + (target[i] - source[i]) * fraction
            isSpinning -> writeArc(output, spinAngle(now))
            else -> target.copyInto(output)
        }
    }

    private fun spinAngle(now: Long) = if (ValueAnimator.areAnimatorsEnabled())
        START_ANGLE + (now - spinningSince) % SPIN_MILLIS * 360f / SPIN_MILLIS else START_ANGLE

    private fun writeShape(value: FeedbackMark, output: FloatArray) {
        when (value) {
            FeedbackMark.PROGRESS -> writeArc(output, START_ANGLE)
            FeedbackMark.SUCCESS -> {
                writeLine(output, 0, .22f, .52f, .42f, .72f)
                writeLine(output, STROKE_SIZE, .42f, .72f, .78f, .32f)
            }
            FeedbackMark.WARNING -> {
                writeLine(output, 0, .5f, .23f, .5f, .59f)
                writeLine(output, STROKE_SIZE, .5f, .763f, .5f, .777f)
            }
            FeedbackMark.FAILURE -> {
                writeLine(output, 0, .29f, .29f, .71f, .71f)
                writeLine(output, STROKE_SIZE, .71f, .29f, .29f, .71f)
            }
        }
    }

    private fun writeLine(output: FloatArray, start: Int, x1: Float, y1: Float, x2: Float, y2: Float) {
        for (i in 0..SAMPLES_PER_STROKE) {
            val weight = i.toFloat() / SAMPLES_PER_STROKE
            output[start + i * 2] = x1 + (x2 - x1) * weight
            output[start + i * 2 + 1] = y1 + (y2 - y1) * weight
        }
    }

    private fun writeArc(output: FloatArray, angle: Float) {
        for (i in 0..SAMPLES_PER_STROKE * 2) {
            val radians = Math.toRadians((angle + SWEEP_ANGLE * i / (SAMPLES_PER_STROKE * 2)).toDouble())
            val index = if (i <= SAMPLES_PER_STROKE) i * 2 else STROKE_SIZE + (i - SAMPLES_PER_STROKE) * 2
            output[index] = .5f + .34f * cos(radians).toFloat()
            output[index + 1] = .5f + .34f * sin(radians).toFloat()
        }
        output[STROKE_SIZE] = output[STROKE_SIZE - 2]
        output[STROKE_SIZE + 1] = output[STROKE_SIZE - 1]
    }

    // 选位移更短的画法，圆弧停在哪个角度都能自然接到笔画。
    private fun alignStrokes() {
        fun distance(a: Int, b: Int): Float {
            val x = source[a] - target[b]
            val y = source[a + 1] - target[b + 1]
            return x * x + y * y
        }
        fun score(from: Int, to: Int, reverse: Boolean): Float {
            val end = STROKE_SIZE - 2
            return if (reverse) distance(from, to + end) + distance(from + end, to)
            else distance(from, to) + distance(from + end, to + end)
        }
        fun reverse(from: Int, to: Int) = score(from, to, true) < score(from, to, false)
        fun best(from: Int, to: Int) = score(from, to, reverse(from, to))
        val swap = best(0, STROKE_SIZE) + best(STROKE_SIZE, 0) < best(0, 0) + best(STROKE_SIZE, STROKE_SIZE)
        for (from in 0 until SHAPE_SIZE step STROKE_SIZE) {
            val to = if (swap) STROKE_SIZE - from else from
            val reversed = reverse(from, to)
            for (i in 0 until STROKE_SIZE step 2) {
                val j = to + if (reversed) STROKE_SIZE - 2 - i else i
                alternate[from + i] = target[j]
                alternate[from + i + 1] = target[j + 1]
            }
        }
        alternate.copyInto(target)
    }

    override fun onDetachedFromWindow() {
        finishMotion()
        super.onDetachedFromWindow()
    }

    private companion object {
        const val SAMPLES_PER_STROKE = 8
        const val STROKE_SIZE = (SAMPLES_PER_STROKE + 1) * 2
        const val SHAPE_SIZE = 2 * STROKE_SIZE
        const val START_ANGLE = -90f
        const val SWEEP_ANGLE = 246f
        const val SPIN_MILLIS = 925L
    }
}
