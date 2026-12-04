package cn.wyu.timetable.ui.timetable

import android.animation.ValueAnimator
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import cn.wyu.timetable.Course
import cn.wyu.timetable.R

/** 一条内描边从左上角向其余边缘渐暗，只在上、下课时改变透明度。 */
internal class CurrentClassHighlight(private val density: Float, private val invalidate: () -> Unit) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.5f * density
    }
    private var edgeColor = 0
    private var lightColor = 0
    private var active = emptySet<Course>()
    private var previous = emptySet<Course>()
    private var progress = 1f
    private val transition = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 220L
        addUpdateListener {
            progress = it.animatedValue as Float
            if (progress == 1f) previous = emptySet()
            invalidate()
        }
    }

    fun retheme(color: (Int) -> Int) {
        val edge = color(R.color.current_class_edge)
        val light = color(R.color.current_class_light)
        if (edge == edgeColor && light == lightColor) return
        edgeColor = edge
        lightColor = light
        paint.shader = null
    }

    fun isActive(course: Course) = course in active

    fun update(courses: Set<Course>, animate: Boolean): Boolean {
        if (courses == active) return false
        finish()
        val play = animate && ValueAnimator.areAnimatorsEnabled()
        previous = if (play) active else emptySet()
        active = courses
        if (play) {
            progress = 0f
            transition.start()
        }
        invalidate()
        return true
    }

    fun finish() {
        if (transition.isStarted) transition.end()
    }

    fun draw(canvas: Canvas, course: Course, bounds: RectF, cornerRadius: Float) {
        val wasActive = course in previous
        val opacity = if (isActive(course)) {
            if (wasActive) 1f else progress
        } else if (wasActive) 1f - progress else return
        if (opacity == 0f) return
        if (paint.shader == null) paint.shader = RadialGradient(6f * density, 5f * density,
            42f * density, lightColor, edgeColor, Shader.TileMode.CLAMP)
        paint.alpha = (255f * opacity).toInt()
        val inset = paint.strokeWidth * .5f
        val radius = cornerRadius - inset
        val save = canvas.save()
        canvas.translate(bounds.left, bounds.top)
        canvas.drawRoundRect(inset, inset, bounds.width() - inset, bounds.height() - inset, radius, radius, paint)
        canvas.restoreToCount(save)
    }
}
