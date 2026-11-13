package cn.wyu.timetable.ui

/** 轮廓使用几何进度，表面使用独立的透明度进度，二者都承接反向时的当前状态。 */
internal object OriginAppearance {
    // 正常开合统一400毫秒，系统动画倍率由共用转场调度器处理。
    const val DURATION_MILLIS = 400L
    const val SPATIAL_STIFFNESS = 420f

    fun shapeBlend(progress: Float): Float {
        val t = (progress / .85f).coerceIn(0f, 1f)
        // 起止速度、加速度都为零，入口的饱满轮廓柔和收敛到窗口圆角。
        return (t * t * t * (10f + t * (-15f + 6f * t))).coerceIn(0f, 1f)
    }

    fun opacity(progress: Float): Float {
        // 阻尼位移起步接近二次曲线，开方后透明度更早可辨，首帧仍从0连续渐入。
        return kotlin.math.sqrt(progress.coerceIn(0f, 1f))
    }

    fun opacityProgress(alpha: Float): Float = alpha.coerceIn(0f, 1f).let { it * it }
}
