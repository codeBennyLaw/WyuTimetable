package cn.wyu.timetable

import cn.wyu.timetable.net.AcademicApiClient

import android.content.Context
import cn.wyu.timetable.data.ManualAgendaRepository
import cn.wyu.timetable.data.AccountRepository
import cn.wyu.timetable.data.AgendaEventReader
import cn.wyu.timetable.data.DaySwapEditor
import cn.wyu.timetable.data.DaySwapStore
import cn.wyu.timetable.data.ExamRepository
import cn.wyu.timetable.data.LegacyMigrator
import cn.wyu.timetable.data.PrefsRepository
import cn.wyu.timetable.data.TimetableDb
import cn.wyu.timetable.data.TimetableRepository
import cn.wyu.timetable.data.TimetableWeekReader
import cn.wyu.timetable.net.CookieJar
import cn.wyu.timetable.net.HttpEngine

/** 进程级服务，首次启动时初始化。 */
object AppCore {
    private lateinit var appContext: Context

    val db: TimetableDb by lazy { TimetableDb(appContext) }
    val prefs: PrefsRepository by lazy { PrefsRepository(db) }
    val daySwaps: DaySwapStore by lazy { DaySwapStore(appContext) }
    val courses: TimetableRepository by lazy { TimetableRepository(db, daySwaps) }
    internal val daySwapEditor by lazy { DaySwapEditor(courses, daySwaps) }
    val exams: ExamRepository by lazy { ExamRepository(db) }
    val agendaTasks: ManualAgendaRepository by lazy { ManualAgendaRepository(db) }
    internal val timetableWeeks by lazy { TimetableWeekReader(courses, daySwaps, exams, agendaTasks) }
    internal val agendaEvents by lazy { AgendaEventReader(courses, exams, agendaTasks) }
    val account: AccountRepository by lazy { AccountRepository(db) }
    val cookieJar: CookieJar by lazy {
        CookieJar().apply { replaceAll(account.loadCookies()) }
    }
    val engine: HttpEngine by lazy { HttpEngine(cookieJar) }
    val session: cn.wyu.timetable.auth.SessionManager by lazy { cn.wyu.timetable.auth.SessionManager() }
    val syncEngine: cn.wyu.timetable.sync.SyncEngine by lazy { cn.wyu.timetable.sync.SyncEngine() }

    @Volatile
    var initialized = false
        private set

    fun init(context: Context) {
        if (initialized) return
        appContext = context.applicationContext
        initialized = true
        LegacyMigrator.migrateIfNeeded(appContext, prefs, courses)
    }

    fun apiClient(): AcademicApiClient = AcademicApiClient(engine)

/** 保存当前 Cookie，重启后继续使用。 */
    fun persistCookies() = account.saveCookies(cookieJar.snapshot())

    /** 兼容旧登录页导入 WebView Cookie。 */
    fun importWebViewCookies() {
        val manager = android.webkit.CookieManager.getInstance()
        listOf("jxgl.wyu.edu.cn", "authserver.wyu.edu.cn").forEach { host ->
            val header = runCatching { manager.getCookie("https://$host/") }.getOrNull()
            header?.split("; ")?.filter { it.contains('=') }?.forEach { pair ->
                val (name, value) = pair.split('=', limit = 2)
                cookieJar.absorb(
                    java.net.URL("https://$host/"),
                    listOf("$name=$value; Domain=$host; Path=/")
                )
            }
        }
        persistCookies()
    }
}
