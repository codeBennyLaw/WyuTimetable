package cn.wyu.timetable.ui.feedback

import android.animation.ValueAnimator
import android.view.View
import androidx.dynamicanimation.animation.FloatValueHolder
import androidx.dynamicanimation.animation.SpringAnimation
import androidx.dynamicanimation.animation.SpringForce
import cn.wyu.timetable.ui.Glass

/** 在提示自身位置轻轻浮起舒展；与条体的触摸弹性分层，反向时接续当前速度。 */
internal class FeedbackAppearance(private val envelope: View, private val host: View, private val onHidden: () -> Unit) {
    private var value = 0f
    private var target = 0f
    private var spring: SpringAnimation? = null
    private val travel = Glass.dp(host.context, 10).toFloat()
    val isHiding: Boolean get() = target == 0f
    init { render() }

    fun show() = moveTo(1f)
    fun hide() = moveTo(0f)
    fun reset() {
        spring?.cancel()
        value = 0f; target = 0f
        render()
    }

    private fun moveTo(next: Float) {
        if (!ValueAnimator.areAnimatorsEnabled()) {
            spring?.cancel()
            value = next; target = next
            render()
            if (next == 0f) onHidden()
            return
        }
        if (target == next && (spring?.isRunning == true || value == next)) return
        target = next
        val motion = spring ?: SpringAnimation(FloatValueHolder(value)).apply {
            spring = SpringForce(value)
            setMinimumVisibleChange(.001f)
            addUpdateListener { _, position, _ -> value = position; render() }
            addEndListener { _, canceled, _, _ -> if (!canceled && target == 0f) onHidden() }
        }.also { spring = it }
        motion.spring!!.apply {
            stiffness = if (next == 1f) 760f else 1000f
            dampingRatio = if (next == 1f) .8f else 1f
        }
        if (!motion.isRunning) motion.setStartValue(value).setStartVelocity(0f)
        motion.animateToFinalPosition(next)
    }

    private fun render() {
        val pose = value.coerceIn(0f, 1.04f)
        envelope.translationY = travel * (1f - pose)
        envelope.scaleX = .94f + .06f * pose
        envelope.scaleY = .86f + .14f * pose
        // 先交付清晰内容，再用位移和形变完成落稳，避免仅靠透明度出现消失。
        host.alpha = (value * 2f).coerceIn(0f, 1f)
    }
}
