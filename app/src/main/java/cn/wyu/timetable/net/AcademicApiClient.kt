package cn.wyu.timetable.net

import cn.wyu.timetable.data.Exam
import cn.wyu.timetable.sync.SemesterLessonResolver
import cn.wyu.timetable.net.HttpEngine.SessionExpired
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock

/** 只读教务课表接口，认证由 SessionManager 负责。 */
class AcademicApiClient(private val engine: HttpEngine) {
    private val base = BASE_URL
    private val planMetadata = PlanMetadataSnapshot(::fetchPlanMetadataBody)

    companion object {
        private const val BASE_URL = "https://jxgl.wyu.edu.cn"

        /** 门户要求课表请求携带欢迎页来源。 */
        const val PAGE_REFERER = "$BASE_URL/new/welcome.page?ui=new"
        private val timetableContextLock = ReentrantLock()

        // 保护门户的页面上下文，同时让取消和超时都能退出排队。
        private inline fun <T> withTimetableContext(work: () -> T): T {
            if (!timetableContextLock.tryLock(HttpEngine.remainingMillis(30_000).toLong(), TimeUnit.MILLISECONDS)) {
                throw HttpEngine.RequestBudgetExpired()
            }
            try { return work() } finally { timetableContextLock.unlock() }
        }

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

    fun fetchExams(semester: String): List<Exam> = withTimetableContext {
        require(semester.matches(Regex("20\\d{4}")))
        val page = "$base/new/student/xsksrw/list.page"
        val navigation = engine.request("GET", page, referer = PAGE_REFERER)
        if (navigation.status !in 200..299) throw ApiException("考试页面未就绪，已保留本地数据")
        val all = JSONArray()
        var total = -1
        for (number in 1..20) {
            val response = engine.request("POST", "$base/new/student/xsksrw/paginateXsksrw",
                mapOf("xnxqdm" to semester, "ksaplxdm" to "", "kslbdm" to "", "page" to number.toString(),
                    "rows" to "100", "sort" to "zc,xq,jcdm2", "order" to "asc"), referer = page)
            if (response.status !in 200..299) throw ApiException("考试请求失败，已保留本地数据")
            val json = JSONObject(response.body)
            val code = json.optString("code")
            if (code in listOf("401", "-401")) throw SessionExpired("登录会话已失效")
            if (json.has("code") && code !in listOf("0", "200"))
                throw ApiException("考试接口返回错误，已保留本地数据")
            val rows = json.optJSONArray("rows") ?: throw ApiException("考试响应格式错误，已保留本地数据")
            val count = json.optInt("total", -1)
            if (count < 0 || count > 2_000 || (total >= 0 && total != count))
                throw ApiException("考试记录总数异常，已保留本地数据")
            total = count
            for (index in 0 until rows.length()) all.put(rows.get(index))
            if (all.length() == total) {
                val needsAnchor = (0 until all.length()).any { index ->
                    val row = all.optJSONObject(index) ?: throw ApiException("考试记录格式错误")
                    listOf("ksrq", "ksrqmc", "examDate", "ksr", "rq")
                        .none { row.optString(it).take(10).matches(Regex("\\d{4}-\\d{2}-\\d{2}")) }
                }
                val monday = if (needsAnchor) WeekMath.portalMonday(fetchWeekDates(semester, 1))
                    ?: throw ApiException("学期日期不可用，已保留本地考试") else null
                return@withTimetableContext ExamParser.decode(
                    JSONObject().put("rows", all).put("total", total).toString(), semester, monday)
            }
            if (rows.length() == 0 || all.length() > total) throw ApiException("考试数据未完整返回，已保留本地数据")
        }
        throw ApiException("考试分页超过限制，已保留本地数据")
    }

    fun fetchWeek(semesterCode: String, week: Int): ApiResult = withTimetableContext {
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
    fun fetchSemesterBulk(semesterCode: String): List<BulkCourse> = withTimetableContext {
        require(semesterCode.matches(Regex("20\\d{4}"))) { "学期代码格式应为 YYYYSS" }
        val page = "$base/new/student/xsgrkb/week.page?xnxqdm=$semesterCode&zc=1"
        val navigation = engine.request("GET", page, referer = PAGE_REFERER)
        if (navigation.status !in 200..299) throw ApiException("课表页面未就绪，已保留本地数据")
        val response = engine.request("POST", "$base/new/student/xsgrkb/getCalendarWeekDatas",
            mapOf("xnxqdm" to semesterCode, "zc" to ""), referer = page)
        if (response.status !in 200..299) throw ApiException("课表请求失败，已保留本地数据")
        decodeSemesterBody(response.body, semesterCode)
    }

    /** 复用已获取的学期日历，仅对教师、场地被合并的周补查实际安排。 */
    fun resolveSemesterLessons(semester: String, bulk: List<BulkCourse>, calendar: PortalWeekCalendar): List<BulkCourse> =
        SemesterLessonResolver.resolve(bulk) { week ->
            withTimetableContext {
                require(semester.matches(Regex("20\\d{4}")) && week in 1..30)
                val page = "$base/new/student/xsgrkb/week.page?xnxqdm=$semester&zc=$week"
                val navigation = engine.request("GET", page, referer = PAGE_REFERER)
                if (navigation.status !in 200..299) throw ApiException("分周课表页面未就绪，已保留本地数据")
                val dates = (1..7).map { calendar.date(week, it) }
                val response = engine.request("POST", "$base/new/student/xsgrkb/getCalendarWeekDatas", mapOf(
                    "xnxqdm" to semester, "zc" to week.toString(),
                    "d1" to "${dates.min()} 00:00:00", "d2" to "${dates.max()} 23:59:59"
                ), referer = page)
                if (response.status !in 200..299) throw ApiException("分周课表请求失败，已保留本地数据")
                decodeSemesterBody(response.body, semester)
            }
        }

    /** 信息查询 → 上课任务：选中方式（重修报名）、免听状态、课程大类及考核方式。 */
    fun fetchTaskMetadata(semesterCode: String): Map<Pair<String, String>, TaskMetadata> {
        require(semesterCode.matches(Regex("20\\d{4}"))) { "学期代码格式应为 YYYYSS" }
        val find = "$base/new/student/xskcrw/find.page"
        if (engine.request("GET", find, referer = PAGE_REFERER).status !in 200..299)
            throw ApiException("上课任务查询页面未就绪")
        val list = "$base/new/student/xskcrw/list.page"
        val page = engine.request("POST", list,
            mapOf("xnxqdm" to semesterCode, "kcdldm" to "", "kcfldm" to ""), referer = find)
        if (page.status !in 200..299 || !page.body.contains("/new/student/xskcrw/skrwDatas"))
            throw ApiException("上课任务列表页面未就绪")
        val records = mutableMapOf<Pair<String, String>, TaskMetadata>()
        val conflicted = mutableSetOf<Pair<String, String>>()
        var offset = 0
        do {
            val response = engine.request("POST", "$base/new/student/xskcrw/skrwDatas",
                mapOf("xnxqdm" to semesterCode, "page" to (offset / 100 + 1).toString(),
                    "rows" to "100", "sort" to "kcrwdm", "order" to "asc"), referer = list)
            if (response.status !in 200..299) throw ApiException("上课任务请求失败")
            val json = JSONObject(response.body)
            val batch = TaskMetadata.decode(response.body, semesterCode)
            val rows = json.optJSONArray("rows") ?: throw ApiException("上课任务格式错误")
            val total = json.optInt("total", -1)
            if (total < 0 || total > 2000 || rows.length() > 100)
                throw ApiException("上课任务分页信息无效")
            for ((key, value) in batch) {
                if (key in conflicted) continue
                if (key in records && records[key] != value) conflicted += key
                else records[key] = value
            }
            offset += rows.length()
            if (offset > total) throw ApiException("上课任务分页超出总数")
            if (rows.length() == 0 && offset < total) throw ApiException("上课任务分页不完整")
        } while (offset < total)
        conflicted.forEach(records::remove)
        return records
    }

    /** 培养方案包含已排入学期的课程大类和考核方式；不包含个人重修记录。 */
    fun fetchPlanMetadata(semesterCode: String): Map<String, PlanMetadata> {
        require(semesterCode.matches(Regex("20\\d{4}"))) { "学期代码格式应为 YYYYSS" }
        return planMetadata.forSemester(semesterCode)
    }

    private fun fetchPlanMetadataBody(): String {
        val main = "$base/new/student/xsjxjh/main.page"
        if (engine.request("GET", main, referer = PAGE_REFERER).status !in 200..299)
            throw ApiException("培养方案页面未就绪")
        val list = engine.request("POST", "$base/new/student/xsjxjh/xsjxjhDatas",
            mapOf("page" to "1", "rows" to "100", "sort" to "jxjhbh", "order" to "asc"), referer = main)
        val json = JSONObject(list.body)
        if (json.optString("code") in listOf("-401", "401")) throw SessionExpired("登录会话已失效")
        if (json.optInt("total", 0) > 100) throw ApiException("培养方案超过分页限制")
        val plans = json.optJSONArray("rows") ?: throw ApiException("培养方案格式错误")
        // 只读取培养方案：素质计划可能有大量尚未选修课程，既慢又不代表真实上课任务。
        val planId = (0 until plans.length()).mapNotNull { plans.optJSONObject(it) }
            .firstOrNull { it.optString("jhlxmc") == "培养方案" }
            ?.optString("jxjhdm")?.takeIf { it.matches(Regex("[A-Za-z0-9_-]{1,80}")) }
            ?: return "{\"rows\":[]}"
        val urlId = java.net.URLEncoder.encode(planId, "UTF-8")
        val page = "$base/new/student/xsjxjh/jxjhkc.page?jxjhdm=$urlId"
        if (engine.request("GET", page, referer = main).status !in 200..299)
            throw ApiException("培养方案课程页面未就绪")
        val response = engine.request("POST", "$base/new/student/xsjxjh/xsjxjhkcDatas?jxjhdm=$urlId",
            mapOf("primarySort" to " rwdm asc", "page" to "1", "rows" to "200",
                "sort" to "kkxqmc1", "order" to "asc"), referer = page)
        if (response.status !in 200..299) throw ApiException("培养方案课程请求失败")
        val courses = JSONObject(response.body)
        if (courses.optInt("total", 0) > 200) throw ApiException("培养方案课程超过分页限制")
        return response.body
    }

    /** 成绩接口中的课程大类等信息；选课期以外不能依赖已选课程接口。 */
    fun fetchGradeMetadata(semesterCode: String): Map<String, GradeMetadata> {
        require(semesterCode.matches(Regex("20\\d{4}"))) { "学期代码格式应为 YYYYSS" }
        val page = "$base/new/student/xskccj/main.page"
        val navigation = engine.request("GET", page, referer = PAGE_REFERER)
        if (navigation.status !in 200..299) throw ApiException("成绩页面未就绪")
        val url = "$base/new/student/xskccj/kccjDatas?xnxqdm=$semesterCode&source=kccjlist&primarySort=cjdm%20desc&page=1&rows=500"
        val response = engine.request("GET", url, referer = page)
        if (response.status !in 200..299) throw ApiException("成绩请求失败")
        val json = JSONObject(response.body)
        if (json.optInt("total", 0) > 500) throw ApiException("成绩超过分页限制，跳过元数据补全")
        return cn.wyu.timetable.net.GradeMetadata.decode(response.body, semesterCode)
    }

    /** 获取教学周日期，也用于判断学期是否有课表。 */
    fun fetchWeekDates(semesterCode: String, week: Int, pageUrl: String? = null): List<Pair<Int, String>> = withTimetableContext {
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
    fun fetchTimetablePageHtml(semesterCode: String): String = withTimetableContext {
        val page = "$base/new/student/xsgrkb/week.page?xnxqdm=$semesterCode&zc=1"
        val response = engine.request("GET", page, referer = PAGE_REFERER)
        if (response.status !in 200..299) throw ApiException("读取学期列表失败，已保留本地数据")
        response.body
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
