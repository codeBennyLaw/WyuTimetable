package cn.wyu.timetable.ui

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.util.DisplayMetrics
import android.util.TypedValue
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.widget.TextView
import androidx.core.util.TypedValueCompat
import cn.wyu.timetable.ui.timetable.TimetableGridView
import java.util.WeakHashMap
import kotlin.math.roundToInt

/** 原位调整字号；SP 基准独立保存，快速改回或反向调节时不会累积缩放误差。 */
class AppFontTransition(private val root: View, private val exclude: (TextView) -> Boolean) {
    private data class TextSpec(val sp: Float, val autoSizes: List<Float>)
    private val sizes = WeakHashMap<TextView, TextSpec>()
    private var metrics = DisplayMetrics().apply { setTo(root.context.resources.displayMetrics) }
    private var animator: ValueAnimator? = null

    fun apply(onFinished: () -> Unit) {
        cancel()
        val targetMetrics = DisplayMetrics().apply { setTo(root.context.resources.displayMetrics) }
        val frames = mutableListOf<(Float) -> Unit>()
        val finish = mutableListOf<() -> Unit>()
        fun visit(view: View) {
            if (view is TextView && !exclude(view)) {
                val spec = sizes.getOrPut(view) {
                    TextSpec(TypedValueCompat.pxToSp(view.textSize, metrics),
                        if (view.autoSizeTextType == TextView.AUTO_SIZE_TEXT_TYPE_NONE) emptyList()
                        else view.autoSizeTextAvailableSizes.map { TypedValueCompat.pxToSp(it.toFloat(), metrics) })
                }
                if (spec.autoSizes.isNotEmpty()) view.setAutoSizeTextTypeWithDefaults(TextView.AUTO_SIZE_TEXT_TYPE_NONE)
                val from = view.textSize
                val to = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, spec.sp, targetMetrics)
                val frame: (Float) -> Unit = { fraction ->
                    view.setTextSize(TypedValue.COMPLEX_UNIT_PX, from + (to - from) * fraction)
                }
                if (view.isShown) frames += frame else frame(1f)
                if (spec.autoSizes.isNotEmpty()) finish += {
                    view.setAutoSizeTextTypeUniformWithPresetSizes(spec.autoSizes.map {
                        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, it, targetMetrics).roundToInt().coerceAtLeast(1)
                    }.distinct().toIntArray(), TypedValue.COMPLEX_UNIT_PX)
                }
            }
            if (view is TimetableGridView) {
                val frame = view.fontSizeFrame()
                // 相邻周即使暂时不可见，也与当前页同步尺寸，避免撑高共用表头。
                if ((view.parent as? View)?.isShown == true) frames += frame else frame(1f)
            }
            if (view is ViewGroup) for (index in 0 until view.childCount) visit(view.getChildAt(index))
        }
        visit(root)
        metrics = targetMetrics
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
