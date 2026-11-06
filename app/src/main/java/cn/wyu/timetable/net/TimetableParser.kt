package cn.wyu.timetable.net

import cn.wyu.timetable.Course
import org.json.JSONArray
import org.json.JSONObject

internal fun firstJsonText(row: JSONObject, vararg keys: String): String =
    keys.asSequence().map { key ->
        if (row.isNull(key)) "" else row.optString(key).trim()
    }.firstOrNull { it.isNotBlank() }.orEmpty()

/** 同时返回排课字段与教师/场地集合时，优先本次排课的值，旧接口仍使用集合字段兜底。 */
internal fun lessonTeacher(row: JSONObject): String = firstJsonText(row, "teaxm", "teaxms")
internal fun lessonLocation(row: JSONObject): String = compactLocation(firstJsonText(row, "zdjxcdmc", "jxcdmc"))

fun ParsedCourse.toCourse(semester: String, week: Int): Course = Course(
    dayOfWeek = dayOfWeek,
    periodStart = periodStart,
    periodEnd = periodEnd,
    name = name,
    courseType = courseType,
    courseSequence = courseSequence,
    isRetake = isRetake,
    assessmentMethod = assessmentMethod,
    teacher = teacher,
    location = location,
    rawText = raw,
    periods = periods,
    semester = semester,
    week = week,
    date = date,
    startTime = startTime,
    endTime = endTime
)

/** 教务接口返回的课表行，尚未保存。 */
data class ParsedCourse(
    val dayOfWeek: Int,
    val periodStart: Int,
    val periodEnd: Int,
    val periods: Set<Int>,
    val name: String,
    val teacher: String,
    val location: String,
    val date: String,
    val startTime: String,
    val endTime: String,
    val raw: String,
    val courseType: String = "",
    val courseSequence: String = "",
    val isRetake: Boolean = false,
    val assessmentMethod: String = ""
)

/** 解析正方桌面课表数据，日期和节次字段优先。 */
object TimetableParser {
    internal val blockedNames = listOf(
        "预选阶段", "选课阶段", "选课开始", "选课结束", "选课时间", "报名阶段", "退补选阶段"
    )

    // 五邑大学作息时间：每节 45 分钟，节间休息不算上课时间。
    val sectionStartMinutes = intArrayOf(
        8 * 60 + 15, 9 * 60 + 5, 10 * 60 + 10, 11 * 60,
        14 * 60 + 30, 15 * 60 + 20, 16 * 60 + 25, 17 * 60 + 15,
        19 * 60 + 30, 20 * 60 + 20
    )
    private val sectionFinishMinutes = intArrayOf(
        9 * 60, 9 * 60 + 50, 10 * 60 + 55, 11 * 60 + 45,
        15 * 60 + 15, 16 * 60 + 5, 17 * 60 + 10, 18 * 60,
        20 * 60 + 15, 21 * 60 + 5
    )

    fun parseDates(array: JSONArray): List<Pair<Int, String>> =
        (0 until array.length()).mapNotNull { index ->
            val row = array.optJSONObject(index) ?: return@mapNotNull null
            val day = row.optString("xqmc").toIntOrNull() ?: return@mapNotNull null
            val date = row.optString("rq")
            if (day in 1..7 && date.matches(Regex("\\d{4}-\\d{2}-\\d{2}"))) day to date else null
        }

    fun resolveDay(row: JSONObject, dates: Map<Int, String>): Int? {
        fun valid(value: String): Int? = value.toIntOrNull()?.takeIf { it in 1..7 }
        val rowDate = listOf("rq", "qsrq").firstNotNullOfOrNull { key ->
            row.optString(key).takeIf { it.matches(Regex("\\d{4}-\\d{2}-\\d{2}")) }
        }
    // 周日期接口以周一为首，避免不同版本的星期编号差异。
        if (rowDate != null) dates.entries.firstOrNull { it.value == rowDate }?.key?.let { return it }
        return valid(row.optString("xq"))
    }

/** 解析课表行的教学周表达式。 */
    fun parseWeekSet(value: Any?): Set<Int> {
        val text = value?.toString().orEmpty().trim()
        if (text.isBlank()) return emptySet()
        val normalized = text.replace(Regex("[第周\\s()（）\\[\\]]"), "")
            .replace('－', '-').replace('—', '-').replace('～', '~')
            .replace('，', ',').replace('、', ',').replace('；', ',').replace(';', ',')
        val result = linkedSetOf<Int>()
        for (part in normalized.split(',')) {
            val match = Regex("(\\d+)(?:[-~至](\\d+))?([单双])?").matchEntire(part) ?: return emptySet()
            val first = match.groupValues[1].toIntOrNull() ?: return emptySet()
            val last = match.groupValues[2].toIntOrNull() ?: first
            if (first !in 1..30 || last !in first..30) return emptySet()
            val parity = match.groupValues[3]
            result += (first..last).filter { parity.isEmpty() || (it % 2 == if (parity == "单") 1 else 0) }
        }
        return result
    }

    /** 解析节次编码，兼容连续和分隔格式。 */
    fun parsePeriods(code: String, legacyCode: String, startTime: String, endTime: String): List<Int> {
        fun decode(value: String): List<Int> {
            val normalized = value.trim()
                .replace('－', '-')
                .replace('—', '-')
                .replace('，', ',')
                .replace('、', ',')
                .replace(" ", "")
            if (normalized.isBlank()) return emptyList()
            val tokens = Regex("\\d{1,2}").findAll(normalized)
                .map { it.value.toInt() }
                .filter { it in 1..10 }
                .toList()
            val hasRange = normalized.contains('-') || normalized.contains('~') || normalized.contains('至')
            val hasDelimiter = Regex("[,;:/|]").containsMatchIn(normalized)
            if (hasRange && tokens.size >= 2) {
                val low = minOf(tokens.first(), tokens.last())
                val high = maxOf(tokens.first(), tokens.last())
                return (low..high).toList()
            }
            if (hasDelimiter && tokens.isNotEmpty()) return tokens.distinct()
            val digits = normalized.filter(Char::isDigit)
            if (digits.length >= 4 && digits.length % 2 == 0) {
                val compact = digits.chunked(2).mapNotNull { it.toIntOrNull() }
                    .filter { it in 1..10 }
                if (compact.isNotEmpty()) {
    // 解析连续节次编码，避免把 0102 误判为第 12 节。
                    return if (compact.size == 2 && compact[1] >= compact[0]) {
                        (compact.first()..compact.last()).toList()
                    } else compact.distinct()
                }
            }
            return tokens.distinct()
        }
        val primary = decode(code)
        val legacy = decode(legacyCode)
    // 优先使用包含完整范围的节次字段。
        val explicit = listOf(primary, legacy).maxWithOrNull(
            compareBy<List<Int>> { it.size }.thenBy { it.maxOrNull() ?: 0 }
        ).orEmpty()
    // 课表位置只由节次编码决定，时间仅用于详情和提醒。
        if (explicit.isNotEmpty()) return explicit.filter { it in 1..10 }.distinct()
        val start = timePeriod(startTime)
        val end = timePeriod(endTime, start, endBoundary = true)
        return if (start in 1..10 && end in start..10) (start..end).toList() else emptyList()
    }

/** 获取每节课的结束时间。 */
    fun sectionEndMinutes(section: Int): Int? = sectionFinishMinutes.getOrNull(section - 1)

    /** 只纠正旧版为手动课程推算并保存的错误下课时间；保留其他自定义时间。 */
    fun correctedManualEndTime(section: Int, saved: String): String {
        val start = sectionStartMinutes.getOrNull(section - 1) ?: return saved
        val oldEnd = sectionStartMinutes.getOrNull(section)?.minus(1) ?: start + 45
        val corrected = sectionEndMinutes(section) ?: return saved
        fun clock(minutes: Int) = "%02d:%02d".format(minutes / 60, minutes % 60)
        return if (saved.isBlank() || saved == clock(oldEnd)) clock(corrected) else saved
    }

    fun timeMinutes(value: String): Int =
        Regex("(\\d{1,2})[:：](\\d{2})").find(value)?.let {
            it.groupValues[1].toInt() * 60 + it.groupValues[2].toInt()
        } ?: -1

    fun timePeriod(value: String, fallback: Int = 0, endBoundary: Boolean = false): Int {
        val minutes = timeMinutes(value)
        if (minutes < 0) return fallback
        if (!endBoundary) {
    // 按不晚于时间戳的最近节次归类。
            return sectionStartMinutes.indexOfLast { it <= minutes }
                .takeIf { it >= 0 }
                ?.plus(1)?.coerceIn(1, 10) ?: fallback
        }
        return sectionStartMinutes.indices
            .firstOrNull { minutes <= sectionEndMinutes(it + 1)!! }
            ?.plus(1) ?: fallback
    }

    private fun courseType(row: JSONObject): String =
        firstJsonText(row, "kclbmc", "kclb", "courseType", "course_type")
            .replace(Regex("\\s+"), " ").trim()

    internal fun courseSequence(row: JSONObject): String =
        firstJsonText(row, "kxh", "kcxh", "courseSequence", "course_sequence", "kxhmc")

    /** 批量接口的一行可能覆盖多周，按教学周取当前课次的序号。 */
    fun courseSequenceForWeek(value: String, weeks: Set<Int>, week: Int): String {
        val sequence = value.trim()
        val array = if (sequence.startsWith("[")) runCatching { JSONArray(sequence) }.getOrNull() else null
        val delimited = sequence.split(Regex("[,，、;；/]+"))
        val parts = if (array != null) (0 until array.length()).map { array.optString(it).trim() }
            else if (delimited.size > 1) delimited.map(String::trim)
            else sequence.split(Regex("\\s+"))
                .takeIf { it.size > 1 && it.all { part -> part.toIntOrNull() != null } }
                ?: return sequence
        val index = weeks.sorted().indexOf(week)
        if (index < 0 || parts.size != weeks.size) return ""
        // The portal can return numeric sequence numbers in lexicographic order (1, 18, 2).
        val ordered = if (parts.all { it.matches(Regex("\\d+")) }) parts.sortedBy { it.toIntOrNull() ?: Int.MAX_VALUE }
            else parts
        return ordered[index]
    }

    internal fun isRetake(row: JSONObject): Boolean {
        val flag = firstJsonText(row, "sfcx", "cxbj", "sfck", "isRetake", "retake", "cx")
        val selection = firstJsonText(row, "xzfsmc", "xkfsmc", "xzfs", "xkfs", "selectionMethod")
        return flag == "1" || flag.equals("true", true) || flag == "是" ||
            flag.contains("重修") || selection.contains("重修")
    }

    internal fun assessment(row: JSONObject): String =
        firstJsonText(row, "khfsmc", "khfs", "assessmentMethod", "assessment_method")

    fun mapCourse(row: JSONObject?, dates: Map<Int, String>): ParsedCourse? {
        if (row == null) return null
        val name = row.optString("kcmc").trim()
        if (name.isBlank() || blockedNames.any(name::contains)) return null
        val day = resolveDay(row, dates) ?: return null
        val periods = parsePeriods(
            row.optString("jcdm2"), row.optString("jcdm"),
            row.optString("qssj"), row.optString("jssj")
        )
        if (periods.isEmpty()) return null
        val start = periods.minOrNull() ?: return null
        val end = periods.maxOrNull() ?: start
        if (start !in 1..10 || end !in 1..10) return null
        return ParsedCourse(
            dayOfWeek = day,
            periodStart = start,
            periodEnd = end,
            periods = periods.toSet(),
            name = name,
            teacher = lessonTeacher(row),
            location = lessonLocation(row),
            courseType = courseType(row),
            courseSequence = courseSequence(row),
            isRetake = isRetake(row),
            assessmentMethod = assessment(row),
            date = dates[day] ?: row.optString("rq").takeIf { it.matches(Regex("\\d{4}-\\d{2}-\\d{2}")) }.orEmpty(),
            startTime = row.optString("qssj"),
            endTime = row.optString("jssj"),
            raw = row.toString()
        )
    }
}

/** 合并同一楼栋的多个地点。 */
internal fun compactLocation(raw: String): String {
    val parts = raw.split(',', '，', ';', '；', '/')
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .distinct()
    if (parts.size <= 1) return parts.firstOrNull().orEmpty()
    val prefix = parts.reduce { a, b -> a.commonPrefixWith(b) }.trimEnd()
    // 只有同楼栋时才合并地点名称。
    return if (prefix.length >= 3) prefix + parts.joinToString("/") { it.removePrefix(prefix) }
    else parts.joinToString("/")
}

/** 批量接口返回的一条学期课程。 */
data class BulkCourse(
    val dayOfWeek: Int,
    val periodStart: Int,
    val periodEnd: Int,
    val name: String,
    val teacher: String,
    val location: String,
    val startTime: String,
    val endTime: String,
    val weeks: Set<Int>,
    val raw: String,
    val courseType: String = "",
    val courseSequence: String = "",
    val isRetake: Boolean = false,
    val assessmentMethod: String = "",
    val isAttendanceExempt: Boolean? = null
) {
    val periods: Set<Int> get() = (periodStart..periodEnd).toSet()
    fun sequenceForWeek(week: Int): String = TimetableParser.courseSequenceForWeek(courseSequence, weeks, week)
}

/** 解析批量课表接口返回的全部课程。 */
fun TimetableParser.parseBulk(array: JSONArray, semester: String? = null): List<BulkCourse> =
    (0 until array.length()).mapNotNull { index ->
        fun invalid(reason: String): Nothing = throw IllegalArgumentException("课表第 ${index + 1} 条$reason，已保留本地数据")
        val row = array.optJSONObject(index) ?: invalid("格式错误")
        fun text(key: String) = if (row.isNull(key)) "" else row.optString(key).trim()
        val name = text("kcmc")
        if (blockedNames.any { name.contains(it) }) return@mapNotNull null
        if (name.isEmpty()) invalid("缺少课程名称")
        if (semester != null && text("xnxqdm") != semester) invalid("学期与请求不一致")
        if (semester != null && (text("kcrwdm").isEmpty() || text("jxbdm").isEmpty())) invalid("缺少稳定课程标识")
        val day = text("xq").toIntOrNull() ?: invalid("星期无效")
        if (day !in 1..7) invalid("星期无效")
        var start = text("ps").toIntOrNull() ?: 0
        var end = text("pe").toIntOrNull() ?: 0
        val startTime = text("qssj").take(5)
        val endTime = text("jssj").take(5)
        if (start !in 1..10 || end !in 1..10) {
            val sections = parsePeriods(text("jcdm2"), text("jcdm"), startTime, endTime)
            start = sections.minOrNull() ?: invalid("节次无法解析")
            end = sections.maxOrNull() ?: start
            if (sections.toSet() != (start..end).toSet()) invalid("节次不连续")
        }
        if (end < start) invalid("节次范围无效")
        val weeks = parseWeekSet(row.opt("zc"))
        if (weeks.isEmpty()) invalid("周次无法解析")
        BulkCourse(
            dayOfWeek = day, periodStart = start, periodEnd = end, name = name,
            teacher = lessonTeacher(row),
            location = lessonLocation(row),
            courseType = firstJsonText(row, "kclbmc", "kclb", "courseType", "course_type"),
            courseSequence = courseSequence(row),
            isRetake = isRetake(row),
            assessmentMethod = assessment(row),
            startTime = startTime, endTime = endTime, weeks = weeks, raw = row.toString()
        )
    }
