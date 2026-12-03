package cn.wyu.timetable.ui

import cn.wyu.timetable.data.PrefsRepository

/** 轮廓使用几何进度，表面使用独立的透明度进度，二者都承接反向时的当前状态。 */
internal object OriginAppearance {
    // 个性化未设置时使用300毫秒，系统动画倍率由共用转场调度器处理。
    const val DEFAULT_DURATION_MILLIS = PrefsRepository.DEFAULT_ANIMATION_DURATION_MILLIS * 1L
    const val SPATIAL_STIFFNESS = 420f

    fun shapeBlend(progress: Float): Float {
        val t = (progress / .85f).coerceIn(0f, 1f)
        // 起止速度、加速度都为零，入口的饱满轮廓柔和收敛到窗口圆角。
        return (t * t * t * (10f + t * (-15f + 6f * t))).coerceIn(0f, 1f)
    }

    fun dialogWave(progress: Float): Float = if (progress < .63f) {
        -.215f * pulse(progress, start = .045f, peak = .30f, end = .63f)
    } else {
        .175f * pulse(progress, start = .63f, peak = .82f, end = 1f)
    }

    fun dropletBackdrop(progress: Float): Float {
        val phase = ((progress - .39f) / .48f).coerceIn(0f, 1f)
        val fade = phase * phase * (3f - 2f * phase)
        return progress * (.13f + .87f * fade)
    }

    private fun pulse(progress: Float, start: Float, peak: Float, end: Float): Float {
        val t = (if (progress < peak) (progress - start) / (peak - start)
            else (end - progress) / (end - peak)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    fun opacity(progress: Float): Float {
        // 两端对称：入口附近较早可辨，收回时也持续淡出，而非迟迟保持不透明。
        val p = progress.coerceIn(0f, 1f)
        val visible = kotlin.math.sqrt(p)
        return visible / (visible + kotlin.math.sqrt(1f - p))
    }

    fun opacityProgress(alpha: Float): Float {
        val a = alpha.coerceIn(0f, 1f)
        val visible = a * a
        return visible / (visible + (1f - a) * (1f - a))
    }
}
