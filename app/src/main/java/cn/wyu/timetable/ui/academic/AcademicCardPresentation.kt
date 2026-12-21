package cn.wyu.timetable.ui.academic

import cn.wyu.timetable.R
import cn.wyu.timetable.data.AcademicRecordRow as Row
import cn.wyu.timetable.data.Exam
import cn.wyu.timetable.data.ExamPresentation
import cn.wyu.timetable.data.GradePresentation
import cn.wyu.timetable.net.CreditRecord
import cn.wyu.timetable.net.GradeRecord
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

internal data class AcademicCardContent(val title: String, val badge: String, val hero: String,
    val heroCaption: String, val color: Int, val fields: List<Pair<String, String>>, val footer: String,
    val muted: Boolean = false, val agendaDate: LocalDate? = null, val tags: List<String> = emptyList(),
    val active: Boolean = false, val editableScore: Boolean = false, val semester: SemesterMarker? = null)

/** 将教务记录和考试时段转换成卡片文案、字段与状态。 */
internal object AcademicCardPresentation {
    private val examDateFormat = DateTimeFormatter.ofPattern("M月d日 E", Locale.CHINA)

    fun create(row: Row, state: ExamPresentation, semesterLabel: (String) -> String?): AcademicCardContent {
        row.credit?.let { return creditCard(it, semesterLabel) }
        val arrangement = row.exam?.let { examCard(row, it, state, semesterLabel) }
        val grade = row.grade ?: return requireNotNull(arrangement)
        return gradeCard(row, grade, arrangement, state, semesterLabel)
    }

    private fun creditCard(credit: CreditRecord, semesterLabel: (String) -> String?): AcademicCardContent {
        val color = when {
            credit.isRejected -> R.color.countdown_next
            credit.isApproved -> R.color.countdown_live
            else -> R.color.countdown_holiday
        }
        val fields = buildList {
            if (credit.type.isNotBlank() && credit.type != credit.title) add("项目类型" to credit.type)
            if (credit.category.isNotBlank() && credit.category != credit.title && credit.category != credit.type) add("项目分类" to credit.category)
            if (credit.award.isNotBlank()) add("奖励" to credit.award)
        }
        val notes = listOfNotNull(credit.createdDate.takeIf(String::isNotBlank)?.let { "申报日期 $it" },
            credit.reviewedDate.takeIf(String::isNotBlank)?.let { "审核日期 $it" }, credit.notes.takeIf(String::isNotBlank)).joinToString("\n")
        val amount = credit.countedAmount
        val hero = amount ?: when {
            credit.isRejected -> ""
            credit.isApproved -> "学分未提供"
            else -> "待认定"
        }
        return AcademicCardContent(credit.title, if (credit.isApproved) "" else credit.status.ifBlank { "审核状态未提供" },
            hero, if (amount != null) "学分" else "", color, fields, notes, semester = marker(credit.semesterCode, semesterLabel, credit.semesterInferred))
    }

    private fun gradeCard(row: Row, grade: GradeRecord, arrangement: AcademicCardContent?,
        state: ExamPresentation, semesterLabel: (String) -> String?): AcademicCardContent {
        val score = GradePresentation.score(grade)
        // 原考试已改期时，门户的低分占位不能作为该场考试的结果。
        val postponed = !row.localScore && row.examTag == "已缓考" && score != null && score < 60
        val pending = postponed || !GradePresentation.isPublished(grade)
        val failed = !pending && score != null && score < 60
        val color = when { pending -> R.color.on_surface_muted; failed -> R.color.countdown_next
            score != null -> R.color.countdown_live; else -> R.color.accent }
        val status = when { grade.pendingEvaluation -> "未评教"; pending -> "待公布"
            failed -> "未通过"; else -> "已出成绩" }
        if (postponed && arrangement != null) return arrangement
        val phase = if (arrangement == null) null else state.phase
        val footer = grade.category
        val (hero, caption) = when {
            pending && arrangement != null && (phase == ExamPresentation.Phase.UPCOMING || phase == ExamPresentation.Phase.ACTIVE) ->
                arrangement.hero to arrangement.heroCaption
            postponed -> "" to ""
            pending -> "—" to if (grade.pendingEvaluation) "未评教" else "暂无成绩"
            else -> grade.score to "总评成绩"
        }
        val metrics = listOf("绩点" to grade.points.takeUnless { pending }.orEmpty(), "学分" to grade.credits)
        val resultFields = if (arrangement == null) metrics.map { (label, value) -> label to value.ifBlank { "—" } }
            else arrangement.fields + metrics.filter { it.second.isNotBlank() }
        val badge = arrangement?.badge ?: status.takeUnless { pending }.orEmpty()
        val published = !pending && (phase == null || phase == ExamPresentation.Phase.COMPLETED)
        val tags = (arrangement?.tags ?: row.tags) + listOfNotNull(
            "已出成绩".takeIf { published && badge != it },
            status.takeIf { arrangement != null && failed })
        return AcademicCardContent(grade.name, badge, hero, caption, color, resultFields,
            footer, agendaDate = row.date, tags = tags, active = phase == ExamPresentation.Phase.ACTIVE,
            editableScore = !pending || phase == null || phase == ExamPresentation.Phase.COMPLETED,
            semester = marker(grade.semester, semesterLabel))
    }

    private fun marker(code: String, label: (String) -> String?, inferred: Boolean = false): SemesterMarker? =
        code.takeIf(String::isNotBlank)?.let { value -> label(value)?.let { SemesterMarker(value, it, inferred) } }

    private fun examCard(row: Row, exam: Exam, state: ExamPresentation,
        semesterLabel: (String) -> String?): AcademicCardContent {
        val assessment = row.assessment
        val hero = when (state.phase) {
            ExamPresentation.Phase.UPCOMING -> if (state.remainingDays == 0L) "今天" else "${state.remainingDays} 天"
            ExamPresentation.Phase.COMPLETED -> "—"
            ExamPresentation.Phase.ACTIVE, ExamPresentation.Phase.UNSCHEDULED -> ""
        }
        val date = row.date?.format(examDateFormat) ?: "日期待定"
        val kind = if (exam.id.startsWith("manual:")) "自建考试" else exam.kind.takeIf { it.isNotBlank() && !it.all(Char::isDigit) } ?: "教务考试"
        return AcademicCardContent(exam.name, state.phase.label, hero,
            when (state.phase) {
                ExamPresentation.Phase.UPCOMING -> "距离考试"
                ExamPresentation.Phase.COMPLETED -> "暂无成绩"
                else -> ""
            }, AcademicCardColors.phase(state.phase),
            buildList {
                val time = listOf(exam.startTime, exam.endTime).filter(String::isNotBlank).joinToString("–")
                add("时间" to listOf(date, time).filter(String::isNotBlank).joinToString(" · "))
                val room = exam.location.takeIf(String::isNotBlank)
                val seat = exam.seat.takeIf(String::isNotBlank)?.let { "$it 号座" }
                if (room != null || seat != null || state.phase != ExamPresentation.Phase.COMPLETED)
                    add("考场" to (room ?: "地点待定"))
                if (seat != null) add("座位" to seat)
            },
            listOf(kind.takeUnless {
                (row.examTag.isNotBlank() && it.contains(row.examTag)) || it == "${assessment.label}考试" || it == assessment.label
            }.orEmpty())
                .filter { it.isNotBlank() }.distinct().joinToString(" · "),
            muted = state.phase == ExamPresentation.Phase.COMPLETED, agendaDate = row.date,
            tags = row.tags, active = state.phase == ExamPresentation.Phase.ACTIVE,
            editableScore = state.phase == ExamPresentation.Phase.COMPLETED, semester = marker(exam.semester, semesterLabel))
    }
}
