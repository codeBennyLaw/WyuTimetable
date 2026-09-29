package cn.wyu.timetable

import cn.wyu.timetable.net.BulkCourse
import cn.wyu.timetable.net.HttpEngine
import cn.wyu.timetable.net.ParsedCourse
import cn.wyu.timetable.net.HttpEngine.SessionExpired
import cn.wyu.timetable.net.TimetableParser
import cn.wyu.timetable.net.parseBulk
import org.json.JSONArray
import org.json.JSONObject

/** 只读教务课表接口，认证由 SessionManager 负责。 */
class AcademicApiClient(private val engine: HttpEngine) {
    private val base = "https://jxgl.wyu.edu.cn"

    companion object {
        private const val BASE_URL = "https://jxgl.wyu.edu.cn"

        /** 门户要求课表请求携带欢迎页来源。 */
        const val PAGE_REFERER = "$BASE_URL/new/welcome.page?ui=new"
        private val timetableContextLock = Any()

/** 数据包格式错误不能当作空课表。 */
        internal fun decodeSemesterBody(body: String, semester: String): List<BulkCourse> {
            val json = JSONObject(body)
            if (!json.has("code") || json.isNull("code")) throw ApiException("课表响应缺少状态，已保留本地数据")
            val code = json.optString("code").toIntOrNull()
                ?: throw ApiException("课表响应状态无效，已保留本地数据")
            if (code == -401 || code == 401) throw SessionExpired("登录会话已失效，请重新登录")
            if (code != 0 && code != 200) throw ApiException("课表接口返回错误（$code），已保留本地数据")
            val rows = json.optJSONArray("data") ?: throw ApiException("课表响应格式错误，已保留本地数据")
            return TimetableParser.parseBulk(rows, semester)
        }
    }

    class ApiException(message: String) : Exception(message)

    fun fetchWeek(semesterCode: String, week: Int): ApiResult = synchronized(timetableContextLock) {
        require(semesterCode.matches(Regex("20\\d{4}"))) { "学期代码格式应为 YYYYSS" }
        require(week in 1..30) { "周次应为 1-30" }
        val page = "$base/new/student/xsgrkb/week.page?xnxqdm=$semesterCode&zc=$week"
    // 先访问页面建立服务端菜单上下文。
        engine.request("GET", page, referer = PAGE_REFERER)
        val dates = fetchWeekDates(semesterCode, week, page)
        if (dates.isEmpty()) return ApiResult.failure("教务系统未返回该周日期")
        val dateByDay = dates.associate { it.first to it.second }
        val d1 = dates.minOf { it.second } + " 00:00:00"
        val d2 = dates.maxOf { it.second } + " 23:59:59"
        val body = engine.request("POST", "$base/new/student/xsgrkb/getCalendarWeekDatas", mapOf(
            "xnxqdm" to semesterCode, "zc" to week.toString(), "d1" to d1, "d2" to d2
        ), referer = page).body
        val json = JSONObject(body)
        val code = json.optInt("code", 0)
        if (code == -401 || code == 401) return ApiResult.failure("登录会话已失效，请重新登录")
        if (code < 0) return ApiResult.failure(json.optString("message", "课表接口返回错误"))
        val rows = json.optJSONArray("data") ?: JSONArray()
        val courses = (0 until rows.length()).mapNotNull { index ->
            val row = rows.optJSONObject(index) ?: return@mapNotNull null
        // 以返回行自身的周次表达式为准。
            val rowWeeks = TimetableParser.parseWeekSet(row.opt("zc"))
            if (rowWeeks.isNotEmpty() && week !in rowWeeks) return@mapNotNull null
            TimetableParser.mapCourse(row, dateByDay)
        }.distinctBy { listOf(it.dayOfWeek, it.periodStart, it.periodEnd, it.name, it.teacher, it.location, it.startTime) }
        return ApiResult(courses, semesterCode, week, dates = dates)
    }

    /** 分周请求，保持服务端周次过滤有效。 */
    fun fetchSemester(semesterCode: String, maxWeek: Int = 20): List<ApiResult> {
        require(maxWeek in 1..30)
        return (1..maxWeek).map { fetchWeek(semesterCode, it) }
    }

    /** 一次请求获取整个学期课程。 */
    fun fetchSemesterBulk(semesterCode: String): List<BulkCourse> = synchronized(timetableContextLock) {
        require(semesterCode.matches(Regex("20\\d{4}"))) { "学期代码格式应为 YYYYSS" }
        val page = "$base/new/student/xsgrkb/week.page?xnxqdm=$semesterCode&zc=1"
        val navigation = engine.request("GET", page, referer = PAGE_REFERER)
        if (navigation.status !in 200..299) throw ApiException("课表页面未就绪，已保留本地数据")
        val response = engine.request("POST", "$base/new/student/xsgrkb/getCalendarWeekDatas",
            mapOf("xnxqdm" to semesterCode, "zc" to ""), referer = page)
        if (response.status !in 200..299) throw ApiException("课表请求失败，已保留本地数据")
        decodeSemesterBody(response.body, semesterCode)
    }

    /** 获取教学周日期，也用于判断学期是否有课表。 */
    fun fetchWeekDates(semesterCode: String, week: Int, pageUrl: String? = null): List<Pair<Int, String>> = synchronized(timetableContextLock) {
        val page = pageUrl ?: "$base/new/student/xsgrkb/week.page?xnxqdm=$semesterCode&zc=$week"
        if (pageUrl == null && engine.request("GET", page, referer = PAGE_REFERER).status !in 200..299) {
            throw ApiException("课表日期页面未就绪")
        }
        val response = engine.request("POST", "$base/new/xlxx/getDatesOfWeek",
            mapOf("xnxqdm" to semesterCode, "zc" to week.toString()), referer = page)
        if (response.status !in 200..299) throw ApiException("学期日期请求失败")
        TimetableParser.parseDates(parseEnvelopeOrArray(response.body))
    }

    /** 获取包含学期选择器的课表页面源码。 */
    fun fetchTimetablePageHtml(semesterCode: String): String = synchronized(timetableContextLock) {
        val page = "$base/new/student/xsgrkb/week.page?xnxqdm=$semesterCode&zc=1"
        return engine.request("GET", page, referer = PAGE_REFERER).body
    }

    private fun parseEnvelopeOrArray(body: String): JSONArray {
        val value = body.trim()
        if (value.startsWith("[")) return JSONArray(value)
        val json = JSONObject(value)
        val code = json.optInt("code", 0)
        if (code == -401 || code == 401) throw ApiException("登录会话已失效，请重新登录")
        if (code < 0) throw ApiException(json.optString("message", "日期接口返回错误"))
        return json.optJSONArray("data") ?: throw ApiException("日期接口返回格式错误")
    }
}

data class ApiResult(
    val courses: List<ParsedCourse>,
    val semester: String = "",
    val week: Int = 0,
    val error: String? = null,
    val dates: List<Pair<Int, String>> = emptyList()
) {
    companion object { fun failure(message: String) = ApiResult(emptyList(), error = message) }
}
