package cn.wyu.timetable.net

/** 体测学年起始年份；最早的已保存学年作为毕业折算的大一。 */
internal object FitnessAcademicYear {
    private val yearNumber = Regex("(?<!\\d)((?:19|20)\\d{2})(?!\\d)")
    private val semesterCode = Regex("((?:19|20)\\d{2})0([12])")
    private val semesterName = Regex("第?\\s*([一二12])\\s*学期")
    private val yearRangeWithSemester = Regex("(?:19|20)\\d{2}\\s*[-–—/]\\s*(?:19|20)\\d{2}\\s*[-–—/]\\s*([12])")

    fun year(value: String): Int? = yearNumber.find(value)?.groupValues?.get(1)?.toIntOrNull()
        ?: semesterCode.matchEntire(value.trim())?.groupValues?.get(1)?.toIntOrNull()

    fun semester(value: String): Int? {
        val text = value.trim()
        val part = semesterName.find(text)?.groupValues?.get(1)
            ?: yearRangeWithSemester.matchEntire(text)?.groupValues?.get(1)
            ?: semesterCode.matchEntire(text)?.groupValues?.get(2)
        return when (part) {
            "一", "1" -> 1
            "二", "2" -> 2
            else -> null
        }
    }

}
