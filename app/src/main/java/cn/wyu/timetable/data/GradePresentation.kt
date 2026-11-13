package cn.wyu.timetable.data

import cn.wyu.timetable.net.GradeRecord
import java.text.Collator
import java.util.Locale

enum class GradeSort(val label: String, val shortLabel: String) {
    TIME_ASC("时间从早到晚", "时间 ↑"), TIME_DESC("时间从晚到早", "时间 ↓"),
    SCORE_DESC("成绩从高到低", "成绩 ↓"), SCORE_ASC("成绩从低到高", "成绩 ↑"),
    NAME_ASC("名称正序", "名称 A→Z"), NAME_DESC("名称倒序", "名称 Z→A")
}

object GradePresentation {
    fun isPublished(grade: GradeRecord): Boolean = !grade.pendingEvaluation && grade.score.isNotBlank() &&
        grade.score.trim() !in setOf("缓考", "已缓考", "补考")

    /** 等级仅使用排序权重，界面始终显示教务原文；未评教和未公布不当作零分。 */
    fun score(grade: GradeRecord): Double? {
        if (grade.pendingEvaluation) return null
        val value = grade.score.trim()
        return value.removeSuffix("分").toDoubleOrNull()?.takeIf { it.isFinite() } ?: when (value) {
            "优秀" -> 95.0; "良好" -> 85.0; "中等" -> 75.0; "及格" -> 65.0
            "合格", "通过" -> 60.0; "不及格", "不合格", "不通过" -> 0.0
            else -> null
        }
    }

    fun sorted(grades: List<GradeRecord>, mode: GradeSort): List<GradeRecord> {
        val names = Collator.getInstance(Locale.SIMPLIFIED_CHINESE)
        return grades.sortedWith { a, b ->
            val order = if (mode == GradeSort.TIME_ASC || mode == GradeSort.TIME_DESC) {
                a.semester.compareTo(b.semester).let { if (mode == GradeSort.TIME_DESC) -it else it }
            } else if (mode == GradeSort.NAME_ASC || mode == GradeSort.NAME_DESC) {
                val comparison = names.compare(a.name, b.name)
                if (mode == GradeSort.NAME_DESC) -comparison else comparison
            } else {
                val left = score(a); val right = score(b)
                when { left == null && right != null -> 1; left != null && right == null -> -1
                    left == null -> 0
                    else -> left.compareTo(right!!).let { if (mode == GradeSort.SCORE_DESC) -it else it } }
            }
            if (order != 0) order else names.compare(a.name, b.name).takeIf { it != 0 }
                ?: b.semester.compareTo(a.semester).takeIf { it != 0 } ?: a.id.compareTo(b.id)
        }
    }
}
