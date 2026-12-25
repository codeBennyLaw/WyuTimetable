package cn.wyu.timetable.data

import cn.wyu.timetable.net.CreditRecord
import cn.wyu.timetable.net.FitnessRecord
import cn.wyu.timetable.net.GradeRecord
import java.time.LocalDate

/** 考试、体测和学分页面共用的记录；不依赖网络加载器或列表控件。 */
internal data class AcademicRecordRow(
    override val title: String, val value: String = "", val details: String = "", override val semester: String = "",
    val date: LocalDate? = null, override val exam: Exam? = null, val examTag: String = "",
    val section: ExamPresentation.Phase? = null, override val grade: GradeRecord? = null, val fitness: FitnessCardContent? = null,
    val tags: List<String> = emptyList(), val credit: CreditRecord? = null, val fitnessRecord: FitnessRecord? = null,
    val localScore: Boolean = false,
    val timing: ExamPresentation.Timing? = null, val assessment: ExamAssessment = ExamAssessment.UNKNOWN
) : ExamResultOrdering.Item {
    // 教务会给原场填入占位低分，本地编辑的分数按实际成绩处理。
    val hasDeferredPlaceholder: Boolean get() = !localScore && examTag == "已缓考" &&
        grade?.let(GradePresentation::score)?.let { it < 60 } == true
}

