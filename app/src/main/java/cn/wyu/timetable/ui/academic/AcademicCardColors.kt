package cn.wyu.timetable.ui.academic

import cn.wyu.timetable.R
import cn.wyu.timetable.data.ExamPresentation

/** 色彩只加强文字状态，不代替状态标签。 */
internal object AcademicCardColors {
    fun phase(phase: ExamPresentation.Phase): Int = when (phase) {
        ExamPresentation.Phase.ACTIVE -> R.color.countdown_live
        ExamPresentation.Phase.UPCOMING -> R.color.accent
        else -> R.color.on_surface_muted
    }

    fun badge(text: String, fallback: Int): Int = when (text) {
        "已结束", "待定" -> R.color.on_surface_muted
        "审核中", "待审核", "待公布", "未评教" -> R.color.countdown_holiday
        "未通过", "不及格", "审核未通过" -> R.color.countdown_next
        "已出成绩", "正在考试" -> R.color.countdown_live
        "待考" -> R.color.accent
        else -> fallback
    }

    fun fitness(score: String, grade: String): Int = when {
        grade.contains("不及格") || grade.contains("不合格") -> R.color.countdown_next
        grade.contains("优秀") -> R.color.accent
        grade.contains("良好") || grade.contains("合格") -> R.color.countdown_live
        grade.contains("及格") -> R.color.countdown_holiday
        score.trim().toDoubleOrNull()?.let { it.isFinite() && it < 60 } == true -> R.color.countdown_next
        score.trim().toDoubleOrNull() != null -> R.color.countdown_live
        else -> R.color.on_surface_muted
    }
}
