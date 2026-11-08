package cn.wyu.timetable.ui

/** 轮廓与表面只读取现有运动进度，反向和返回取消时不另起一段动画。 */
internal object OriginAppearance {
    fun shapeBlend(progress: Float): Float {
        val t = (progress / .85f).coerceIn(0f, 1f)
        // 起止速度、加速度都为零，入口的饱满轮廓柔和收敛到窗口圆角。
        return (t * t * t * (10f + t * (-15f + 6f * t))).coerceIn(0f, 1f)
    }
}
