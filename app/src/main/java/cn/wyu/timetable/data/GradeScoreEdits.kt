package cn.wyu.timetable.data

import cn.wyu.timetable.net.GradeRecord
import org.json.JSONArray
import org.json.JSONObject

/** 本地分数与教务快照分开保存，按账号和考试／成绩标识读取。 */
internal class GradeScoreEdits(private val prefs: PrefsRepository) {
    private fun key(owner: String, row: AcademicRecordRow): String {
        val record = row.exam?.let { listOf("exam", it.id) }
            ?: listOf("grade", requireNotNull(row.grade).id, row.grade.taskId, row.title)
        return "gradeScore:" + JSONArray(listOf(owner, row.semester) + record)
    }

    fun apply(owner: String?, row: AcademicRecordRow): AcademicRecordRow {
        if (owner == null) return row
        val stored = prefs.getString(key(owner, row))
        if (stored.isEmpty()) return row
        val score = JSONObject(stored).getString("score")
        val grade = row.grade ?: GradeRecord("local:${row.exam!!.id}", row.semester, row.title,
            "", "", "", "", false)
        return row.copy(grade = grade.copy(score = score, pendingEvaluation = false), localScore = true)
    }

    fun save(owner: String, row: AcademicRecordRow, score: String) {
        require(validationError(score) == null)
        prefs.putString(key(owner, row), JSONObject().put("score", score.trim()).toString())
    }

    fun restore(owner: String, row: AcademicRecordRow) = prefs.putString(key(owner, row), "")

    companion object {
        fun validationError(score: String): String? {
            val value = score.trim()
            if (value.isEmpty() || value in setOf("优秀", "良好", "中等", "及格", "不及格", "合格", "不合格", "通过", "不通过")) return null
            return if (value.toBigDecimalOrNull()?.let { it >= java.math.BigDecimal.ZERO && it <= java.math.BigDecimal(100) } == true) null
                else "请输入 0–100 分或等级"
        }
    }
}
