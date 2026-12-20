package cn.wyu.timetable.ui

import cn.wyu.timetable.AppCore
import cn.wyu.timetable.data.PrefsRepository

/** 按默认档的节奏换算短反馈与页面转场，统一响应应用的动画速度。 */
internal object MotionTiming {
    fun duration(baseMillis: Long): Long =
        baseMillis * AppCore.prefs.animationDurationMillis / PrefsRepository.DEFAULT_ANIMATION_DURATION_MILLIS
}
