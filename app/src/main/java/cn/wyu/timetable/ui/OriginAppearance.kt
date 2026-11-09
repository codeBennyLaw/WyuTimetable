package cn.wyu.timetable.ui

/** 轮廓使用几何进度，表面使用独立的透明度进度，二者都承接反向时的当前状态。 */
internal object OriginAppearance {
    fun shapeBlend(progress: Float): Float {
        val t = (progress / .85f).coerceIn(0f, 1f)
        // 起止速度、加速度都为零，入口的饱满轮廓柔和收敛到窗口圆角。
        return (t * t * t * (10f + t * (-15f + 6f * t))).coerceIn(0f, 1f)
    }

    fun opacity(progress: Float): Float {
        return progress.coerceIn(0f, 1f)
    }
}
