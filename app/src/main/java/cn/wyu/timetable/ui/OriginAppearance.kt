package cn.wyu.timetable.ui

/** 轮廓使用几何进度，表面使用独立的透明度进度，二者都承接反向时的当前状态。 */
internal object OriginAppearance {
    // 先看清表面再完成位移；退场仍缓慢淡出，接近入口才交接。
    const val SPATIAL_STIFFNESS = 420f
    const val ENTER_OPACITY_STIFFNESS = 720f
    const val EXIT_OPACITY_STIFFNESS = 240f

    fun shapeBlend(progress: Float): Float {
        val t = (progress / .85f).coerceIn(0f, 1f)
        // 起止速度、加速度都为零，入口的饱满轮廓柔和收敛到窗口圆角。
        return (t * t * t * (10f + t * (-15f + 6f * t))).coerceIn(0f, 1f)
    }

    fun opacity(progress: Float): Float {
        return progress.coerceIn(0f, 1f)
    }
}
