package cn.wyu.timetable.net

/** 体测学年起始年份；最早的已保存学年作为毕业折算的大一。 */
internal object FitnessAcademicYear {
    fun year(value: String): Int? = Regex("(?<!\\d)((?:19|20)\\d{2})(?!\\d)").find(value)?.groupValues?.get(1)?.toIntOrNull()
        ?: Regex("((?:19|20)\\d{2})0[12]").matchEntire(value)?.groupValues?.get(1)?.toIntOrNull()

}
