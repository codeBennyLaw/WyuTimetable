package cn.wyu.timetable.data

import cn.wyu.timetable.AppCore
import cn.wyu.timetable.net.AcademicApiClient
import cn.wyu.timetable.net.AcademicContent
import cn.wyu.timetable.net.AcademicReadClient
import cn.wyu.timetable.net.CreditRecord
import cn.wyu.timetable.net.FitnessRecord
import cn.wyu.timetable.net.GradeRecord
import cn.wyu.timetable.net.HttpEngine
import cn.wyu.timetable.net.PortalIssue
import cn.wyu.timetable.net.WeekMath
import org.json.JSONObject
import java.time.LocalDate

internal data class AcademicRecordRow(
    override val title: String, val value: String = "", val details: String = "", override val semester: String = "",
    val date: LocalDate? = null, override val exam: Exam? = null, val examTag: String = "",
    val section: ExamPresentation.Phase? = null, override val grade: GradeRecord? = null, val fitness: FitnessCardContent? = null,
    val tags: List<String> = emptyList(), val credit: CreditRecord? = null, val fitnessRecord: FitnessRecord? = null,
    val timing: ExamPresentation.Timing? = null, val assessment: ExamAssessment = ExamAssessment.UNKNOWN
) : ExamResultOrdering.Item

internal class AcademicRecordLoader(private val owner: String?, private val force: Boolean,
                                    private val tryNetwork: () -> Boolean) {
    data class Snapshot(val rows: List<AcademicRecordRow>, val semesters: List<String> = emptyList(),
                        val updated: Long = 0, val error: String? = null, val fromNetwork: Boolean = false,
                        val needsLogin: Boolean = false, val retryOnResume: Boolean = false,
                        val changedExamSemesters: Set<String> = emptySet(), val changedExamDates: Set<String> = emptySet())

    private val cache = AcademicReadRepository(AppCore.db)
    private val cancellation get() = cn.wyu.timetable.sync.RefreshCancellation.current()

    fun exams(currentSemester: String): Snapshot {
        val previous = owner?.let { cache.get(it, "GRADES") }
        val previousGrades = previous?.let { runCatching { AcademicContent.grades(it.body) }.getOrNull() }
        val courseSemesters = AppCore.courses.semesters().map { it.code }
        val examRefresh = runCatching {
            if (!force || owner == null || !tryNetwork()) return@runCatching null
            val engine = authenticated(owner)
            val client = AcademicApiClient(engine)
            val codes = (courseSemesters + AppCore.exams.semesterCodes() +
                previousGrades.orEmpty().map { it.semester } + currentSemester)
                .filter { it.matches(Regex("20\\d{4}")) }.distinct().sortedDescending()
            AppCore.exams.fetchSemesters(owner, codes) { code ->
                withSessionStatus(owner, engine) { client.fetchExams(code) }
            }
        }
        cancellation?.checkActive()
        val gradeAccount = owner?.takeIf { (force || previousGrades == null) && tryNetwork() }
        var gradesUpdated = previous?.updatedAt ?: 0L
        val refreshedGrades = runCatching {
            val account = gradeAccount ?: return@runCatching null
            val engine = authenticated(account)
            val body = withSessionStatus(account, engine) { AcademicReadClient(engine).grades() }
            body to AcademicContent.grades(body)
        }
        cancellation?.checkActive()
        val staged = examRefresh.getOrNull()
        val gradeSnapshot = refreshedGrades.getOrNull()
        val refreshed = if (staged != null || gradeSnapshot != null) commitRefresh {
            val account = requireNotNull(owner)
            val result = staged?.let { AppCore.exams.applyRefresh(account, it) }
            if (gradeSnapshot != null) gradesUpdated = cache.put(account, "GRADES", gradeSnapshot.first).updatedAt
            result
        } else null
        val grades = gradeSnapshot?.second ?: previousGrades.orEmpty()
        val exams = AppCore.exams.all()
        val manuals = AppCore.agendaTasks.all().filter { "考试" in it.tags && it.validationError() == null }
        val manualExams = manuals.map {
            Exam("manual:${it.id}", WeekMath.defaultSemesterCode(LocalDate.parse(it.date)), it.title,
                it.tags.firstOrNull { tag -> tag in examTags }.orEmpty(), it.date, it.startTime, it.endTime, it.location)
        }
        val hints = AppCore.examCourseHints.read()
        val mapped = ExamRecordProjection.merge(exams + manualExams, grades, ExamClassification.tags(exams, hints.names),
            hints.hints, manuals.associate { "manual:${it.id}" to it.tags }).map { record ->
            val exam = record.exam
            AcademicRecordRow(record.name, semester = record.semester,
                date = exam?.date?.let { runCatching { LocalDate.parse(it) }.getOrNull() },
                exam = exam, grade = record.grade, examTag = record.tags.firstOrNull { it in examTags }.orEmpty(),
                tags = record.tags, timing = exam?.let(ExamPresentation::timing),
                assessment = exam?.let(ExamAssessment::of) ?: ExamAssessment.UNKNOWN)
        }
        val options = (mapped.map { it.semester } + courseSemesters).filter(String::isNotBlank).distinct().sortedDescending()
        val failures = refreshed?.failures.orEmpty()
        val causes = failures.values + listOfNotNull(examRefresh.exceptionOrNull(), refreshedGrades.exceptionOrNull())
        val partial = force && ((refreshed?.refreshed ?: 0) > 0 || gradeSnapshot != null)
        val error = if (causes.isNotEmpty()) {
            val issue = causes.map(PortalIssue::from).distinct().singleOrNull()
            when {
                partial && !refreshedGrades.isFailure -> PortalIssue.EXAMS_PENDING.label
                partial && examRefresh.isSuccess && failures.isEmpty() -> PortalIssue.GRADES_PENDING.label
                partial -> PortalIssue.PARTIAL_REFRESH.label
                issue != null -> issue.label
                refreshedGrades.isFailure && examRefresh.isSuccess && failures.isEmpty() -> "成绩读取失败"
                !refreshedGrades.isFailure -> "考试读取失败"
                else -> "考试和成绩读取失败"
            }
        } else loginMessage.takeIf { owner == null && (force || mapped.isEmpty()) }
        return Snapshot(mapped, options, gradesUpdated, error,
            fromNetwork = force && owner != null,
            needsLogin = owner == null || (failures.values + examRefresh.exceptionOrNull() + refreshedGrades.exceptionOrNull())
                .any { it is HttpEngine.SessionExpired },
            retryOnResume = owner != null && previousGrades == null && refreshedGrades.isFailure,
            changedExamSemesters = refreshed?.changed.orEmpty(), changedExamDates = refreshed?.dates.orEmpty())
    }

    fun fitness(): Snapshot = loadCached("FITNESS", AcademicReadClient::fitness) { body ->
        val columns = JSONObject(body).optJSONObject("columns")
        val names = columns?.keys()?.asSequence()?.associateWith { columns.optString(it) }.orEmpty()
        FitnessPresentation.sorted(AcademicContent.fitness(body, names)).map { record ->
            AcademicRecordRow(record.title, fitness = FitnessPresentation.of(record), fitnessRecord = record)
        }
    }

    fun credits(): Snapshot = loadCached("CREDITS", { client, _ -> client.credits() }) { body ->
        AcademicContent.credits(body).map { AcademicRecordRow(it.title, credit = it) }
    }

    private fun loadCached(kind: String, fetch: (AcademicReadClient, String?) -> String,
                           decode: (String) -> List<AcademicRecordRow>): Snapshot {
        val account = owner ?: return Snapshot(emptyList(), error = loginMessage, needsLogin = true)
        val saved = cache.get(account, kind)
        val previous = saved?.let { runCatching { decode(it.body) }.getOrNull() }
        if ((!force && previous != null) || !tryNetwork()) return Snapshot(previous.orEmpty(), updated = saved?.updatedAt ?: 0)
        var updated = saved?.updatedAt ?: 0L
        val result = runCatching {
            val engine = authenticated(account)
            val body = withSessionStatus(account, engine) { fetch(AcademicReadClient(engine), saved?.body) }
            decode(body).also { commitRefresh { updated = cache.put(account, kind, body).updatedAt } }
        }
        cancellation?.checkActive()
        val error = result.exceptionOrNull()
        return Snapshot(result.getOrElse { previous.orEmpty() }, updated = updated,
            error = error?.let { PortalIssue.message(it) ?: "读取失败" },
            fromNetwork = true, needsLogin = error is HttpEngine.SessionExpired,
            retryOnResume = previous == null && error != null)
    }

    private fun <T> commitRefresh(write: () -> T): T {
        val action = cancellation ?: return write()
        return AppCore.db.withTransaction {
            action.checkActive()
            write().also { action.seal() }
        }
    }

    private fun authenticated(account: String): HttpEngine {
        if (!AppCore.session.ensureSession(silent = true)) throw HttpEngine.SessionExpired("请到设置中重新登录教务系统")
        return AppCore.session.engineForOwner(account)
    }

    private inline fun <T> withSessionStatus(account: String, engine: HttpEngine, request: () -> T): T = try {
        request()
    } catch (error: HttpEngine.SessionExpired) {
        AppCore.loginStatus.onExpired(account, engine)
        throw error
    }

    private companion object {
        val examTags = setOf("缓考", "已缓考", "补考")
        const val loginMessage = "请先在设置中登录教务系统，点击前往"
    }
}
