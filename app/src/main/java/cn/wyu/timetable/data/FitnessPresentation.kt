package cn.wyu.timetable.data

import cn.wyu.timetable.net.FitnessRecord
import cn.wyu.timetable.net.FitnessGender
import cn.wyu.timetable.net.FitnessAcademicYear
import cn.wyu.timetable.net.WeekMath
import java.time.LocalDate

internal data class FitnessMetric(val name: String, val value: String, val details: String)
internal data class FitnessCardContent(val title: String, val total: String, val totalCaption: String,
    val grade: String, val indoor: List<FitnessMetric>, val outdoor: List<FitnessMetric>, val notes: String,
    val extras: List<FitnessMetric> = emptyList())

/** 重排原始项目，规范明确的分秒写法，不推测单位、分数换算或评级标准。 */
internal object FitnessPresentation {
    private val totalNames = listOf("标准总分", "总成绩", "总分", "总评成绩")
    private val genericGradeNames = setOf("等级", "总等级", "总评", "综合评价")
    private val gradeSuffix = Regex("(?:等级|评价|评定)$")
    private data class SortKey(val year: Int, val semester: Int, val date: LocalDate)

    /** 按学年、学期和同学期的测试日期排列；缺少学期的学年记录仍正常展示。 */
    fun sorted(records: List<FitnessRecord>): List<FitnessRecord> = records.map { record ->
        val (year, semester) = FitnessAcademicYear.period(record)
        val date = record.fields.firstOrNull { it.first == "测试日期" }?.second?.let(WeekMath::parseDate)
        record to SortKey(year ?: Int.MAX_VALUE, semester ?: Int.MAX_VALUE, date ?: LocalDate.MAX)
    }.sortedWith(compareBy({ it.second.year }, { it.second.semester }, { it.second.date })).map { it.first }

    fun totalField(record: FitnessRecord): Pair<String, String>? = totalNames.firstNotNullOfOrNull { name ->
        record.fields.firstOrNull { it.first == name && it.second.isNotBlank() }
    }

    private fun gradeGroup(name: String): String? {
        if (!gradeSuffix.containsMatchIn(name)) return null
        return totalNames.firstOrNull { name.startsWith(it) } ?: "总评成绩".takeIf { name.startsWith("总评") }
    }

    fun of(record: FitnessRecord): FitnessCardContent {
        val visible = personalFields(record)
        val total = totalField(record)
        val grades = visible.filter { (name, value) -> value.isNotBlank() && (name in genericGradeNames || gradeGroup(name) != null) }
        val matchingGrades = grades.filter { gradeGroup(it.first) == total?.first && it.first !in genericGradeNames }
        val oneTotal = visible.filter { it.first in totalNames && it.second.isNotBlank() }.map { it.first }.distinct().size == 1
        val fallbackGrades = when {
            total == null -> grades
            oneTotal -> grades.filter { it.first in genericGradeNames || it.first == "总评等级" }
            else -> emptyList()
        }
        val grade = matchingGrades.firstOrNull { it.second.any(Char::isLetter) } ?: matchingGrades.firstOrNull()
            ?: fallbackGrades.distinctBy { it.second }.singleOrNull()
        val notes = visible.filter { (name, _) ->
            name in totalNames || name.contains("学年") || name.contains("学期") || name.contains("日期") ||
                name.contains("标志") || name.contains("备注") || name.contains("年级")
        } + grades
        val excluded = notes.toSet()
        val suffixes = listOf("标准分", "评分", "得分", "等级", "成绩")
        val grouped = visible.filter { it !in excluded }.groupBy { (name, _) ->
            suffixes.firstOrNull { name.endsWith(it) }?.let { name.removeSuffix(it) }?.ifBlank { name } ?: name
        }.map { (name, fields) ->
            val scores = fields.filter { it.first.endsWith("评分") || it.first.endsWith("得分") || it.first.endsWith("标准分") || it.first.endsWith("等级") }
            val values = fields.filter { it !in scores }
            FitnessMetric(name, values.joinToString(" / ") { it.second }.ifBlank { "—" },
                scores.joinToString(" · ") { "${it.first.removePrefix(name)} ${it.second}" })
        }
        // 按五邑大学体育部公布的项目分类；未识别的门户字段保留在备注，不猜测测试场地。
        // https://www.wyu.edu.cn/tyb/info/1208/5784.htm
        val indoorNames = Regex("身高|体重|BMI|肺活量|立定跳远|坐位体前屈", RegexOption.IGNORE_CASE)
        val outdoorNames = Regex("跑|引体向上|仰卧起坐|(?:50|800|1000)米")
        val indoor = grouped.filter { indoorNames.containsMatchIn(it.name) }
        val outdoor = grouped.filter { outdoorNames.containsMatchIn(it.name) && it !in indoor }
        val extra = grouped.filter { it !in indoor && it !in outdoor }
        val term = Regex("(20\\d{2})-(20\\d{2})-([12])").matchEntire(record.title)
        val title = term?.let { "${it.groupValues[1]}-${it.groupValues[2]}学年第${if (it.groupValues[3] == "1") "一" else "二"}学期" } ?: record.title
        return FitnessCardContent(title, total?.second ?: "—", total?.first ?: "总成绩未提供", grade?.second.orEmpty(),
            indoor, outdoor,
            (notes.filter { it != total && it != grade && it.second != record.title &&
                (total == null || grade == null || gradeGroup(it.first) != total.first) }.map { "${it.first} ${it.second}" } +
                extra.map { listOf(it.name, it.value, it.details).filter(String::isNotBlank).joinToString(" ") }).joinToString(" · "), extras = extra)
    }

    /** 已知性别时只展示适用的项目；不从姓名、证件或体测数值推断性别。 */
    internal fun personalFields(record: FitnessRecord): List<Pair<String, String>> {
        val fields = record.fields.map { (name, value) -> name to FitnessDuration.format(name, value) }
        if (record.gender == FitnessGender.UNKNOWN) return fields
        val male = record.gender == FitnessGender.MALE
        return fields.mapNotNull { (original, value) ->
            var name = original.replace("ｍ", "米").replace(Regex("(?i)(1000|800)m"), "$1米")
                .replace(Regex("[（(](?:男|女|男生|女生)[）)]"), "")
            val longRun = name.contains("1000") && name.contains("800")
            val strength = name.contains("引体向上") && name.contains("仰卧起坐")
            when {
                longRun -> name = name.replace(Regex("(?:1000.*800|800.*1000)(?:米)?(?:跑)?"),
                    (if (male) "1000米" else "800米") + if (name.contains("跑")) "跑" else "")
                Regex("(?:${if (male) "800" else "1000"})(?:米|跑)").containsMatchIn(name) -> return@mapNotNull null
            }
            when {
                strength -> name = name.replace(Regex("(?:引体向上.*仰卧起坐|仰卧起坐.*引体向上)"), if (male) "引体向上" else "仰卧起坐")
                name.contains(if (male) "仰卧起坐" else "引体向上") -> return@mapNotNull null
            }
            Triple(name, value, !longRun && !strength)
        }.groupBy { it.first.removeSuffix("成绩") }.values.map { candidates ->
            // 分性别的专用列比合并列更明确，不能把两份值再拼成一个成绩。
            val chosen = candidates.firstOrNull { it.third } ?: candidates.first()
            chosen.first to chosen.second
        }
    }
}
