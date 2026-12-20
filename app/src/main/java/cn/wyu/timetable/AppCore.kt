package cn.wyu.timetable

import cn.wyu.timetable.net.AcademicApiClient

import android.content.Context
import cn.wyu.timetable.data.ManualAgendaRepository
import cn.wyu.timetable.data.AccountRepository
import cn.wyu.timetable.data.BackgroundEvents
import cn.wyu.timetable.data.AgendaEventReader
import cn.wyu.timetable.data.DaySwapEditor
import cn.wyu.timetable.data.DaySwapStore
import cn.wyu.timetable.data.ExamRepository
import cn.wyu.timetable.data.ExamCourseHints
import cn.wyu.timetable.data.LegacyMigrator
import cn.wyu.timetable.data.PrefsRepository
import cn.wyu.timetable.data.TimetableDb
import cn.wyu.timetable.data.TimetableRepository
import cn.wyu.timetable.data.TimetableWeekReader
import cn.wyu.timetable.net.HttpEngine

/** 进程级服务，首次启动时初始化。 */
object AppCore {
    private lateinit var appContext: Context
    internal val context: Context get() = appContext

    val db: TimetableDb by lazy { TimetableDb(appContext) }
    val prefs: PrefsRepository by lazy { PrefsRepository(db) }
    val daySwaps: DaySwapStore by lazy { DaySwapStore(appContext) }
    val courses: TimetableRepository by lazy { TimetableRepository(db, daySwaps) }
    internal val daySwapEditor by lazy { DaySwapEditor(courses, daySwaps) }
    internal val examCourseHints by lazy { ExamCourseHints(db, courses) }
    val exams: ExamRepository by lazy { ExamRepository(db) }
    val agendaTasks: ManualAgendaRepository by lazy { ManualAgendaRepository(db) }
    internal val timetableWeeks by lazy { TimetableWeekReader(courses, exams, agendaTasks) }
    internal val backgroundEvents by lazy { BackgroundEvents(db, courses, exams, agendaTasks, daySwaps) }
    internal val agendaEvents by lazy { AgendaEventReader(courses, exams, agendaTasks) }
    val account: AccountRepository by lazy { AccountRepository(db) }
    val session: cn.wyu.timetable.auth.SessionManager by lazy {
        cn.wyu.timetable.auth.SessionManager(account,
            onSessionVerified = { username, engine -> loginStatus.onVerified(username, engine) },
            onSessionExpired = { username, engine -> loginStatus.onRecoveryFailed(username, engine) },
            onSessionRenewing = { username, engine -> loginStatus.onRenewing(username, engine) },
            onRenewalUnavailable = { username, engine, error -> loginStatus.onUnavailable(username, engine, error) })
    }
    internal val loginStatus by lazy { cn.wyu.timetable.auth.LoginStatusMonitor() }
    val engine: HttpEngine get() = session.engine
    val syncEngine: cn.wyu.timetable.sync.SyncEngine by lazy { cn.wyu.timetable.sync.SyncEngine() }

    @Volatile
    var initialized = false
        private set

    @Synchronized
    fun init(context: Context) {
        if (initialized) return
        appContext = context.applicationContext
        LegacyMigrator.migrateIfNeeded(appContext, prefs, courses)
        initialized = true
    }

    fun apiClient(): AcademicApiClient = AcademicApiClient(engine)

}
