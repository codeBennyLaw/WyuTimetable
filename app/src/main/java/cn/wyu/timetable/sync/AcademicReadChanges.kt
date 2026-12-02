package cn.wyu.timetable.sync

import cn.wyu.timetable.net.AcademicContent
import cn.wyu.timetable.net.FitnessAcademicYear
import org.json.JSONObject
import java.security.MessageDigest

/** 只比较页面实际展示的字段；分页顺序和门户无关字段变化不触发提醒。 */
internal object AcademicReadChanges {
    private data class Entry(val key: String, val text: String, val signature: String)
    private fun entries(kind: String, body: String): Map<String, Entry> {
        val entries = when (kind) {
            "GRADES" -> AcademicContent.grades(body).map { grade ->
                val score = if (grade.pendingEvaluation) "未评教" else grade.score.ifBlank { "待公布" }
                val detail = listOf(grade.name, grade.semester, "总评 $score", grade.credits.takeIf(String::isNotBlank)?.let { "$it 学分" },
                    grade.points.takeIf(String::isNotBlank)?.let { "绩点 $it" }, grade.category.takeIf(String::isNotBlank),
                    grade.examTag.takeIf(String::isNotBlank), "重修".takeIf { grade.isRetake }).filterNotNull().joinToString(" · ")
                Entry("${grade.semester}|${grade.id.ifBlank { grade.name + "|" + grade.category }}", detail, detail)
            }
            "FITNESS" -> {
                val columns = JSONObject(body).optJSONObject("columns")
                val names = columns?.keys()?.asSequence()?.associateWith { columns.optString(it) }.orEmpty()
                val records = AcademicContent.fitness(body, names)
                records.map { record ->
                    val details = cn.wyu.timetable.data.FitnessPresentation.personalFields(record).sortedBy { it.first }
                        .map { "${it.first} ${it.second}" }
                    val period = FitnessAcademicYear.period(record)
                    val supplements = if (period != FitnessAcademicYear.period(record.copy(semesterCode = "")) && period.year != null) {
                        listOf("${period.year}-${period.year + 1}学年" + when (period.semester) {
                            1 -> "第一学期"
                            2 -> "第二学期"
                            else -> ""
                        })
                    } else emptyList()
                    val detail = (supplements + details).joinToString(" · ")
                    Entry(record.title, "${record.title} · $detail", detail)
                }
            }
            "CREDITS" -> AcademicContent.credits(body).map { credit ->
                val detail = listOf(credit.title, credit.type, credit.category, credit.award,
                    credit.recognized.takeIf(String::isNotBlank)?.let { "认定 $it 学分" }, credit.status,
                    credit.createdDate, credit.reviewedDate, credit.notes).filterNotNull().filter(String::isNotBlank).distinct().joinToString(" · ")
                Entry(credit.id, detail, detail)
            }
            else -> error("未知教务信息类型")
        }
        return entries.groupBy { it.key }.flatMap { (_, group) -> group.sortedBy { it.signature }.mapIndexed { index, entry ->
            "${entry.key}|$index" to entry
        } }.toMap()
    }
    fun between(kind: String, previous: String?, latest: String): List<String> {
        val old = previous?.let { entries(kind, it) }.orEmpty()
        val new = entries(kind, latest)
        return buildList {
            (new.keys - old.keys).sorted().forEach { add("新增：${new.getValue(it).text}") }
            (old.keys - new.keys).sorted().forEach { add("移除：${old.getValue(it).text}") }
            (old.keys intersect new.keys).sorted().forEach { key ->
                if (old.getValue(key).signature != new.getValue(key).signature)
                    add("变更：${old.getValue(key).text} → ${new.getValue(key).text}")
            }
        }
    }
    fun fingerprint(kind: String, body: String): String = MessageDigest.getInstance("SHA-256")
        .digest(entries(kind, body).toSortedMap().entries.joinToString("\n") { "${it.key}\u0001${it.value.signature}" }.toByteArray())
        .joinToString("") { "%02x".format(it) }
}
