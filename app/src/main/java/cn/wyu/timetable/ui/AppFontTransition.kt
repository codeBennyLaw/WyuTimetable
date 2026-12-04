package cn.wyu.timetable.ui

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.util.TypedValue
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.widget.TextView
import cn.wyu.timetable.ui.timetable.TimetableGridView

/** 按控件声明的字号原位缩放，连续调节也使用相同的基准。 */
class AppFontTransition(private val root: View, private val exclude: (TextView) -> Boolean) {
    private var animator: ValueAnimator? = null

    fun apply(onFinished: () -> Unit) {
        cancel()
        val pixelsPerUnit = AppFontScale.textSizePx(root.context, 1f)
        val frames = mutableListOf<(Float) -> Unit>()
        val finish = mutableListOf<() -> Unit>()
        fun visit(view: View) {
            if (view is TextView && !exclude(view)) view.appTextSize?.let { spec ->
                val start = view.textSize
                val autoSizes = spec.autoSizes
                val end = if (autoSizes == null) spec.size * pixelsPerUnit else {
                    view.applyAppAutoSizes(autoSizes, pixelsPerUnit)
                    val fittedSize = view.textSize
                    view.setAutoSizeTextTypeWithDefaults(TextView.AUTO_SIZE_TEXT_TYPE_NONE)
                    view.setTextSize(TypedValue.COMPLEX_UNIT_PX, start)
                    finish += { view.applyAppAutoSizes(autoSizes, pixelsPerUnit) }
                    fittedSize
                }
                val frame: (Float) -> Unit = { fraction ->
                    view.setTextSize(TypedValue.COMPLEX_UNIT_PX, start + (end - start) * fraction)
                }
                if (view.isShown) frames += frame else frame(1f)
            }
            if (view is TimetableGridView) {
                val frame = view.fontSizeFrame()
                // 相邻周即使暂时不可见，也与当前页同步尺寸，避免撑高共用表头。
                if ((view.parent as? View)?.isShown == true) frames += frame else frame(1f)
            }
            if (view is ViewGroup) for (index in 0 until view.childCount) visit(view.getChildAt(index))
        }
        visit(root)
        fun complete() {
            frames.forEach { it(1f) }
            finish.forEach { it() }
            onFinished()
        }
        if (!ValueAnimator.areAnimatorsEnabled()) {
            complete()
            return
        }
        val transition = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 240L
            interpolator = DecelerateInterpolator(1.4f)
            addUpdateListener { animation -> frames.forEach { it(animation.animatedValue as Float) } }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    if (animator !== animation) return
                    animator = null
                    complete()
                }
            })
        }
        animator = transition
        transition.start()
    }

    fun cancel() {
        val previous = animator
        animator = null
        previous?.cancel()
    }
}
