package cn.wyu.timetable

import android.animation.ValueAnimator
import android.content.pm.ActivityInfo
import android.content.Intent
import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import android.graphics.Color
import android.os.Bundle
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import cn.wyu.timetable.ui.AppScrollView
import cn.wyu.timetable.ui.AppFontScale
import cn.wyu.timetable.ui.MorePage
import cn.wyu.timetable.ui.AgendaPage
import cn.wyu.timetable.sync.ExamChanges
import cn.wyu.timetable.net.WeekMath
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.view.updateLayoutParams
import cn.wyu.timetable.ui.AppFontTransition
import cn.wyu.timetable.reminder.LiveNotificationManager
import cn.wyu.timetable.sync.ColdStartScheduleCheck
import cn.wyu.timetable.sync.ExamChangeSnapshot
import cn.wyu.timetable.sync.ScheduleChangeSnapshot
import cn.wyu.timetable.sync.StartupChangeBatch
import cn.wyu.timetable.sync.StartupChanges
import cn.wyu.timetable.sync.DailyStartupCheck
import cn.wyu.timetable.ui.StartupChangesDialog
import cn.wyu.timetable.ui.BottomPillBar
import cn.wyu.timetable.ui.DockLayout
import cn.wyu.timetable.ui.DockPlacement
import cn.wyu.timetable.ui.PageTransitions
import cn.wyu.timetable.ui.PageTransitionHost
import cn.wyu.timetable.ui.Glass
import cn.wyu.timetable.ui.GlassSceneLayout
import cn.wyu.timetable.ui.GlassDialog
import cn.wyu.timetable.ui.SettingsPage
import cn.wyu.timetable.ui.ThemePalette
import cn.wyu.timetable.ui.TimetablePage
import cn.wyu.timetable.ui.UpdateProgressOverlay
import cn.wyu.timetable.data.PrefsRepository
import cn.wyu.timetable.widget.WidgetUpdater
import java.util.PriorityQueue
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/** 三页外壳：课表、更多和设置；更多拥有独立的子导航。 */
class MainActivity : AppCompatActivity() {

    private var fontResources: Resources? = null
    private var fontResourceSource: Configuration? = null
    private var fontResourcePercent = 0
    private var fontResourceNight = 0

    override fun getResources(): Resources {
        val original = super.getResources()
        val percent = AppFontScale.percent
        val night = when (AppCore.prefs.themeMode) {
            PrefsRepository.THEME_DARK -> Configuration.UI_MODE_NIGHT_YES
            PrefsRepository.THEME_LIGHT -> Configuration.UI_MODE_NIGHT_NO
            else -> if ((Resources.getSystem().configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
                Configuration.UI_MODE_NIGHT_YES) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO
        }
        fontResources?.takeIf {
            fontResourcePercent == percent && fontResourceNight == night &&
                fontResourceSource == original.configuration && it.configuration.fontScale == percent / 100f &&
                it.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == night
        }?.let { return it }
        // 换用配置上下文的资源，既有页面可原位缩放，新控件也能直接使用新字号。
        val configuration = AppFontScale.configuration(original.configuration, percent).apply {
            uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or night
        }
        fontResourceSource = Configuration(original.configuration)
        fontResourcePercent = percent
        fontResourceNight = night
        return (if (configuration == original.configuration) original
            else baseContext.createConfigurationContext(configuration).resources).also { fontResources = it }
    }

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AppFontScale.wrap(newBase))
    }

    override fun applyOverrideConfiguration(overrideConfiguration: Configuration?) {
        // AppCompat 的主题配置不能把应用字号重新替换为系统字号。
        super.applyOverrideConfiguration(overrideConfiguration?.let { AppFontScale.configuration(it) })
    }

    private lateinit var scene: FrameLayout
    private lateinit var content: FrameLayout
    private lateinit var pill: BottomPillBar
    private lateinit var rootView: FrameLayout
    private lateinit var updateProgress: UpdateProgressOverlay
    private var timetablePage: TimetablePage? = null
    private var agendaPage: AgendaPage? = null
    private var morePage: MorePage? = null
    private var moreState: Bundle? = null
    private var settingsPage: SettingsPage? = null
    private var tab = BottomPillBar.Tab.TIMETABLE
    private var pageTransition: PageTransitions? = null
    private lateinit var fontTransition: AppFontTransition
    private var displayedNight = false
    private var themeAnimator: ValueAnimator? = null
    private var animatingToNight: Boolean? = null
    private var deferredThemeTarget: Boolean? = null
    private var bottomInset = 0
    private var topInset = 0
    private var leftInset = 0
    private var rightInset = 0
    private var resumedOnce = false
    private var calendarDate = java.time.LocalDate.now(java.time.ZoneId.of("Asia/Shanghai"))
    private var notificationPermissionGranted: (() -> Unit)? = null
    private val notificationPermission = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestPermission()
    ) { granted ->
        val resume = notificationPermissionGranted
        notificationPermissionGranted = null
        if (granted) resume?.invoke()
        else android.widget.Toast.makeText(this, "未开启通知权限", android.widget.Toast.LENGTH_SHORT).show()
    }

    private val refreshExecutor = Executors.newSingleThreadExecutor()
    private val liveExecutor = Executors.newSingleThreadExecutor()
    private val liveQueued = AtomicBoolean(false)
    private val liveRequested = AtomicBoolean(false)
    private val widgetExecutor = Executors.newSingleThreadExecutor()
    private val widgetQueued = AtomicBoolean(false)
    private val widgetRequested = AtomicBoolean(false)
    private val refreshQueued = AtomicBoolean(false)
    private val refreshRequested = AtomicBoolean(false)
    private data class StartupPrompt(val priority: Int, val order: Long, val owner: String?, val show: () -> android.app.Dialog)
    private var academicFeedback: cn.wyu.timetable.ui.RefreshFeedback? = null
    private val globalRefreshFeedbacks = linkedSetOf<cn.wyu.timetable.ui.RefreshFeedback>()
    private val feedbackQueue = cn.wyu.timetable.ui.FeedbackQueue()
    private val downloadingFeedback by lazy { cn.wyu.timetable.ui.RefreshFeedback(this, scene) }
    private var updatingStartupInformation = false
    internal val hasOwnedSyncFeedback: Boolean get() = updatingStartupInformation || timetablePage?.hasManualRefreshFeedback == true
    private val startupSyncObserver = object : cn.wyu.timetable.sync.SyncEngine.Listener {
        override fun onProgress(stage: String) = Unit
        override fun onDone(semester: String, message: String) {
            if (updatingStartupInformation) { updatingStartupInformation = false; showAcademicFeedback("教务信息已更新", false) }
        }
        override fun onFailed(message: String) {
            if (updatingStartupInformation) { updatingStartupInformation = false; showAcademicFeedback(message, false, false) }
        }
        override fun onReLoginNeeded(username: String) = onFailed("登录已失效，请到设置重新登录")
    }

    private fun showAcademicFeedback(message: String, busy: Boolean, success: Boolean = true) {
        if (!::rootView.isInitialized || isFinishing || isDestroyed) return
        val feedback = academicFeedback ?: cn.wyu.timetable.ui.RefreshFeedback(this, scene).also {
            academicFeedback = it
        }
        feedback.show(message, busy, success, shortMessage = if (!busy && !success)
            cn.wyu.timetable.ui.shortFailureMessage(message, "更新失败") else null)
    }

    /** 刷新任务继续由来源页管理，提示始终挂在窗口根层，不参与任何标签页转场。 */
    internal fun showDownloadingFeedback() {
        if (!::rootView.isInitialized || isFinishing || isDestroyed) return
        downloadingFeedback.show("正在下载", busy = true, autoDismissMillis = 1800L)
    }

    internal fun showRefreshFeedback(feedback: cn.wyu.timetable.ui.RefreshFeedback, message: cn.wyu.timetable.ui.RefreshFeedback.Message) {
        if (!::rootView.isInitialized || isFinishing || isDestroyed) return
        hostRefreshFeedback(feedback)
        feedbackQueue.show(feedback, message)
    }

    internal fun hostRefreshFeedback(feedback: cn.wyu.timetable.ui.RefreshFeedback) {
        if (!::rootView.isInitialized || isFinishing || isDestroyed) return
        if (feedback.parent !== rootView) {
            (feedback.parent as? ViewGroup)?.removeView(feedback)
            rootView.addView(feedback, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL))
            feedback.bindContent(scene)
        }
        if (globalRefreshFeedbacks.add(feedback)) feedback.retheme(1f, displayedNight, displayedNight)
        feedback.alignWithDock(dockPlacement())
    }
    private val startupPrompts = PriorityQueue<StartupPrompt>(compareByDescending<StartupPrompt> { it.priority }.thenBy { it.order })
    private var startupPromptActive = false
    private var startupPromptWaiting = false
    private var startupPromptOrder = 0L
    private val dailyStartupCheck = DailyStartupCheck()

/** 合并数据通知，后台执行仓库和提醒任务。 */
    private val dataChanged: () -> Unit = { scheduleDataRefresh() }

    private fun scheduleDataRefresh(refreshTimetable: Boolean = true, animateTimetable: Boolean = false) {
        if (refreshTimetable) AgendaPage.discardPrewarm()
        refreshRequested.set(true)
        scheduleWidgetRefresh()
        scheduleLiveRefresh()
        if (refreshTimetable) runOnUiThread {
            if (::content.isInitialized && !isFinishing && !isDestroyed) {
                timetablePage?.refresh(recenter = false, animateUpdate = animateTimetable)
                morePage?.refresh()
            }
        }
        if (!refreshQueued.compareAndSet(false, true)) return
        refreshExecutor.execute {
            try {
                do {
                    refreshRequested.set(false)
                    runCatching { rescheduleReminders() }
                    runCatching { WidgetUpdater.scheduleMidnight(this) }
                } while (refreshRequested.get())
            } finally {
                refreshQueued.set(false)
                if (refreshRequested.get()) scheduleDataRefresh()
            }
        }
    }

    /** 实时通知不再排在整学期普通提醒和组件更新之后。 */
    private fun scheduleLiveRefresh() {
        liveRequested.set(true)
        if (!liveQueued.compareAndSet(false, true)) return
        liveExecutor.execute {
            try {
                do {
                    liveRequested.set(false)
                    runCatching { LiveNotificationManager.refresh(this) }
                    runOnUiThread {
                        // notify 异步交给系统；发布后再更新设置页的实际通知状态。
                        settingsPage?.postDelayed({
                            if (!isDestroyed) settingsPage?.refreshLiveCapability()
                        }, 250L)
                    }
                } while (liveRequested.get())
            } finally {
                liveQueued.set(false)
                if (liveRequested.get()) scheduleLiveRefresh()
            }
        }
    }

    private fun scheduleWidgetRefresh() {
        widgetRequested.set(true)
        if (!widgetQueued.compareAndSet(false, true)) return
        widgetExecutor.execute {
            try {
                do {
                    widgetRequested.set(false)
                    runCatching { WidgetUpdater.updateAll(this) }
                } while (widgetRequested.get())
            } finally {
                widgetQueued.set(false)
                if (widgetRequested.get()) scheduleWidgetRefresh()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AppCore.syncEngine.addObserver(startupSyncObserver)
        moreState = savedInstanceState?.getBundle("moreState")
        onBackPressedDispatcher.addCallback(this, object : androidx.activity.OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                // 通知、组件等非桌面入口的默认返回可能 finish 主窗口；统一保留任务交给系统收回。
                if (moveTaskToBack(false)) return
                isEnabled = false
                try { onBackPressedDispatcher.onBackPressed() } finally { isEnabled = true }
            }
        })
        handledShortcutRequest = savedInstanceState?.getString(KEY_SHORTCUT_REQUEST)
        lockPortrait()
        // 启动失败时显示原因，避免应用出现空白页。
        runCatching { buildUi() }.onFailure { showStartupError(it) }
        if (savedInstanceState?.getString(KEY_TAB) == TAB_SETTINGS) show(BottomPillBar.Tab.SETTINGS)
        if (savedInstanceState?.getString(KEY_TAB) == TAB_AGENDA) show(BottomPillBar.Tab.AGENDA)
        if (savedInstanceState?.containsKey(KEY_SETTINGS_ANCHOR) == true) {
            settingsPage?.restoreScrollAnchor(savedInstanceState.getInt(KEY_SETTINGS_ANCHOR),
                savedInstanceState.getInt(KEY_SETTINGS_OFFSET))
        }
        handleLaunchIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleLaunchIntent(intent)
    }

    private var handledShortcutRequest: String? = null

    private fun handleLaunchIntent(intent: Intent?) {
        val shortcutTab = LauncherShortcutActivity.tabFor(intent?.action)
        if (shortcutTab != null) {
            val request = intent?.getStringExtra(LauncherShortcutActivity.EXTRA_REQUEST)
            // 新点击需要跳转；旋转、字号变化和进程恢复不能再次重放旧快捷操作。
            if (request == null || request != handledShortcutRequest) {
                handledShortcutRequest = request
                show(shortcutTab)
                if (shortcutTab == BottomPillBar.Tab.AGENDA) morePage?.openAgenda()
            }
            return
        }
        handleWidgetIntent(intent)
    }

    private fun handleWidgetIntent(intent: Intent?) {
        val dateText = intent?.getStringExtra(WidgetUpdater.EXTRA_AGENDA_DATE)
            ?: intent?.data?.pathSegments?.lastOrNull() ?: return
        val date = runCatching { java.time.LocalDate.parse(dateText) }.getOrNull() ?: return
        show(BottomPillBar.Tab.AGENDA, agendaDate = date)
    }

    private fun enqueueStartupPrompt(priority: Int, show: () -> android.app.Dialog) {
        runOnUiThread {
            startupPrompts += StartupPrompt(priority, startupPromptOrder++, AppCore.account.get()?.username, show)
            drainStartupPrompts()
        }
    }

    private fun drainStartupPrompts() {
        while (startupPrompts.peek()?.let { it.owner != null && it.owner != AppCore.account.get()?.username } == true) startupPrompts.remove()
        if (startupPromptActive || startupPrompts.isEmpty() || isFinishing || isDestroyed) return
        if (GlassDialog.hasOpenDialogs(this)) {
            if (!startupPromptWaiting) {
                startupPromptWaiting = true
                GlassDialog.whenIdle(this) { startupPromptWaiting = false; drainStartupPrompts() }
            }
            return
        }
        startupPromptActive = true
        val dialog = startupPrompts.remove().show()
        GlassDialog.onDismissed(dialog) {
            startupPromptActive = false
            drainStartupPrompts()
        }
    }

    private fun checkStartupChangesInBackground() {
        val today = java.time.LocalDate.now(java.time.ZoneId.of("Asia/Shanghai")).toString()
        val owner = AppCore.account.get()?.username ?: return
        if (!dailyStartupCheck.begin(today)) return
        val batch = StartupChangeBatch(includeAcademic = true)
        Thread({
            val result = runCatching { checkScheduleChanges(today) }
                .onFailure { Log.w("WyuTimetable", "Cold-start schedule check failed", it) }.getOrNull()
            batch.completeSchedule(result)?.let { finishStartupChanges(it, today, owner) }
        }, "schedule-compare").start()
        Thread({
            val records = runCatching { cn.wyu.timetable.sync.AcademicDataSync.compare(today) }.getOrDefault(emptyList())
            batch.completeAcademic(records)?.let { finishStartupChanges(it, today, owner) }
            val newCodes = records.filter { it.kind == "GRADES" }.flatMap { snapshot ->
                runCatching { cn.wyu.timetable.net.AcademicContent.grades(snapshot.body).map { it.semester } }.getOrDefault(emptyList())
            }
            val exams = runCatching { checkExamChanges(today, newCodes) }
                .onFailure { Log.w("WyuTimetable", "Exam check failed", it) }.getOrDefault(emptyList())
            batch.completeExamSnapshots(exams)?.let { finishStartupChanges(it, today, owner) }
        }, "academic-compare").start()
    }

    private fun finishStartupChanges(changes: StartupChanges, checkedDate: String, owner: String) {
        runOnUiThread {
            dailyStartupCheck.complete(checkedDate)
            if (isFinishing || isDestroyed) return@runOnUiThread
            val today = java.time.LocalDate.now(java.time.ZoneId.of("Asia/Shanghai")).toString()
            if (AppCore.account.get()?.username != owner) return@runOnUiThread
            if (checkedDate == today) presentStartupChanges(changes, checkedDate)
            else if (lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)) {
                // 比对恰好跨过午夜时，不弹旧日期的结果，接着检查今天。
                checkStartupChangesInBackground()
            }
        }
    }

    private fun checkExamChanges(today: String, extraCodes: List<String> = emptyList()): List<ExamChangeSnapshot> {
        if (AppCore.prefs.getString("examCheckedDate") == today) return emptyList()
        val account = AppCore.account.get() ?: return emptyList()
        if (!account.hasPassword || !AppCore.session.ensureSession(silent = true)) return emptyList()
        val grades = cn.wyu.timetable.data.AcademicReadRepository(AppCore.db).get(account.username, "GRADES")
            ?.let { runCatching { cn.wyu.timetable.net.AcademicContent.grades(it.body).map { it.semester } }.getOrDefault(emptyList()) }.orEmpty()
        val codes = (extraCodes + grades + AppCore.exams.all().map { it.semester } + AppCore.courses.semesters().map { it.code } +
            WeekMath.defaultSemesterCode(java.time.LocalDate.parse(today))).filter { it.matches(Regex("20\\d{4}")) }.distinct().sortedDescending()
        var succeeded = true
        val result = codes.mapNotNull { semester ->
            runCatching {
                check(AppCore.account.get()?.username == account.username) { "账号已变化" }
                val saved = AppCore.exams.forSemester(semester)
                val remote = AppCore.apiClient().fetchExams(semester)
                val changes = ExamChanges.between(saved, remote)
                val fingerprint = ExamChanges.fingerprint(remote)
                if (!changes.hasChanges || AppCore.prefs.getString("ignoredExams:$semester") == fingerprint) null
                else ExamChangeSnapshot(semester, fingerprint, remote, changes, ExamChanges.fingerprint(saved), account.username)
            }.onFailure { succeeded = false }.getOrNull()
        }
        if (succeeded && result.isEmpty() && AppCore.account.get()?.username == account.username) AppCore.prefs.putString("examCheckedDate", today)
        return result
    }

    private fun checkScheduleChanges(today: String): ScheduleChangeSnapshot? {
        if (AppCore.prefs.getString("scheduleCheckedDate") == today) return null
        val snapshot = ColdStartScheduleCheck.compare() ?: return null
        if (!snapshot.hasChanges || AppCore.prefs.getString("ignoredSchedule:${snapshot.semester}") == snapshot.fingerprint) {
            AppCore.prefs.putString("scheduleCheckedDate", today)
            return null
        }
        return snapshot
    }

    private fun presentStartupChanges(changes: StartupChanges, today: String) {
        if (!changes.hasChanges) return
        runOnUiThread {
            if (isFinishing || isDestroyed) return@runOnUiThread
            enqueueStartupPrompt(100) {
                StartupChangesDialog.show(this, changes, onUpdate = {
                    val accepted = AppCore.syncEngine.syncStartupChanges(changes, today)
                    if (accepted) { updatingStartupInformation = true; showAcademicFeedback("正在更新教务信息", true) }
                    accepted
                }, onIgnore = {
                    changes.schedule?.let {
                        AppCore.prefs.putString("ignoredSchedule:${it.semester}", it.fingerprint)
                        AppCore.prefs.putString("scheduleCheckedDate", today)
                    }
                    changes.examSnapshots.forEach {
                        AppCore.prefs.putString("ignoredExams:${it.semester}", it.fingerprint)
                        AppCore.prefs.putString("examCheckedDate", today)
                    }
                    changes.academic.forEach {
                        AppCore.prefs.putString("ignoredAcademic:${it.kind}:${it.owner}", it.fingerprint)
                        AppCore.prefs.putString("academicChecked:${it.kind}:${it.owner}", today)
                    }
                })
            }
        }
    }

    override fun onResume() {
        super.onResume()
        checkStartupChangesInBackground()
        lockPortrait()
        if (tab == BottomPillBar.Tab.TIMETABLE) timetablePage?.onHostResume()
        if (tab == BottomPillBar.Tab.AGENDA) morePage?.onHostResume()
        settingsPage?.refreshLiveCapability()
        if (::updateProgress.isInitialized) updateProgress.resume()
        // 每次进入前台独立检查当前窗口，不依赖课表页面的首屏回调。
        val dateChanged = refreshCalendarIfNeeded()
        if (!dateChanged) {
            scheduleLiveRefresh()
            if (resumedOnce) scheduleWidgetRefresh()
        }
        resumedOnce = true
    }

    /** 页面可在后台留存数日；日期更新不改变用户正在浏览的学期和周次。 */
    private fun refreshCalendarIfNeeded(force: Boolean = false): Boolean {
        val today = java.time.LocalDate.now(java.time.ZoneId.of("Asia/Shanghai"))
        if (!force && today == calendarDate) return false
        calendarDate = today
        checkStartupChangesInBackground()
        AgendaPage.discardPrewarm()
        timetablePage?.refresh(recenter = false)
        morePage?.refresh()
        scheduleDataRefresh(refreshTimetable = false)
        return true
    }

    override fun onPause() {
        if (::updateProgress.isInitialized) updateProgress.pause()
        timetablePage?.onHostPause()
        morePage?.onHostPause()
        super.onPause()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(KEY_SHORTCUT_REQUEST, handledShortcutRequest)
        outState.putString(KEY_TAB, when (tab) {
            BottomPillBar.Tab.SETTINGS -> TAB_SETTINGS
            BottomPillBar.Tab.AGENDA -> TAB_AGENDA
            else -> TAB_TIMETABLE
        })
        val childState = morePage?.let { page -> Bundle().also(page::saveState) } ?: moreState
        childState?.let { outState.putBundle("moreState", it) }
        settingsPage?.scrollAnchor()?.let { (index, offset) ->
            outState.putInt(KEY_SETTINGS_ANCHOR, index)
            outState.putInt(KEY_SETTINGS_OFFSET, offset)
        }
    }

    private fun lockPortrait() {
        if (requestedOrientation != ActivityInfo.SCREEN_ORIENTATION_PORTRAIT) {
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        }
    }

    private fun configureSystemBars(night: Boolean = isNight(resources.configuration)) {
        window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_TRANSLUCENT_STATUS)
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS)
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT
        if (android.os.Build.VERSION.SDK_INT >= 28) {
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode = if (android.os.Build.VERSION.SDK_INT >= 30)
                    android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                else android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
            window.isNavigationBarContrastEnforced = false
            window.isStatusBarContrastEnforced = false
        }
        val controller = WindowInsetsControllerCompat(window, window.decorView)
        controller.isAppearanceLightStatusBars = !night
        controller.isAppearanceLightNavigationBars = !night
        window.decorView.post {
            window.statusBarColor = Color.TRANSPARENT
            controller.isAppearanceLightStatusBars = !night
            controller.isAppearanceLightNavigationBars = !night
        }
    }

    private fun buildUi() {
        AppCore.init(this)
        palette = ThemePalette(this)
        displayedNight = isNight(resources.configuration)
        configureSystemBars()
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val root = FrameLayout(this).apply {
            setBackgroundColor(androidx.core.content.ContextCompat.getColor(this@MainActivity, R.color.app_bg))
            // 浮窗的表面和内容会越过自身布局边界，外层也需允许溢出。
            clipChildren = false
            clipToPadding = false
        }
        rootView = root
        // 玻璃采样源放在底栏下方，避免递归采样。
        scene = GlassSceneLayout(this).apply {
            setBackgroundColor(androidx.core.content.ContextCompat.getColor(this@MainActivity, R.color.app_bg))
        }
        scene.addView(android.view.View(this).apply {
            setBackgroundResource(R.drawable.app_background)
        }, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        content = PageTransitionHost(this).apply {
            transitioning = { pageTransition?.isTransitioning == true }
            setBackgroundColor(androidx.core.content.ContextCompat.getColor(this@MainActivity, R.color.app_bg))
        }
        scene.addView(content, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        root.addView(scene, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        // 透明容器隔离底栏渲染器和页面采样源。
        val dockScene = GlassSceneLayout(this)
        root.addView(dockScene, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        pill = BottomPillBar(this)
        // 底部居中放置紧凑底栏，选中液滴允许上下溢出。
        dockScene.addView(pill, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.WRAP_CONTENT, Glass.dp(this, 52)).apply {
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
        })
        // 液滴和文字作为兄弟层放在底栏上方，避免溢出被裁剪。
        pill.attachOverlays(root, Glass.dp(this, 14))
        root.addOnLayoutChangeListener { _, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom ->
            if (right - left != oldRight - oldLeft || bottom - top != oldBottom - oldTop) updateDockLayout()
        }
        pageTransition = PageTransitions(content, pill)
        updateProgress = UpdateProgressOverlay(this)
        root.addView(updateProgress, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT,
            Gravity.BOTTOM).apply {
            leftMargin = Glass.dp(this@MainActivity, 24)
            rightMargin = Glass.dp(this@MainActivity, 24)
        })
        ViewCompat.setOnApplyWindowInsetsListener(root) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            topInset = bars.top
            leftInset = bars.left
            rightInset = bars.right
            applyPageInsets()
            bottomInset = bars.bottom
            updateProgress.align(bars.bottom, insets.getInsets(WindowInsetsCompat.Type.ime()).bottom)
            updateDockLayout()
            settingsPage?.alignWithDock(bottomInset)
            insets
        }
        setContentView(root)
        Glass.setScene(scene)
        // 底栏采样页面，液滴采样已绘制底栏，避免循环依赖。
        pill.bindContent(scene, dockScene)
        updateProgress.bindContent(scene)
        pill.onTab = { show(it) }
        AppCore.session.onReLoginNeeded = { name ->
            runOnUiThread {
                runCatching {
                    show(BottomPillBar.Tab.SETTINGS)
                    settingsPage?.prefill(name)
                }
            }
        }
        AppCore.syncEngine.afterSnapshot = { scheduleDataRefresh(animateTimetable = true) }
        AppCore.syncEngine.afterSync = { semester ->
            val origin = settingsPage?.takeSyncDialogOrigin()
        // 冲突计算在同步线程执行，弹窗回到主线程显示。
            scheduleDataRefresh(animateTimetable = true)
            val hasConflicts = runCatching { AppCore.courses.hasSemesterConflicts(semester) }.getOrDefault(false)
            if (hasConflicts) runOnUiThread {
                if (!isFinishing && !isDestroyed) enqueueStartupPrompt(60) {
                    GlassDialog.show(this, "该学期有课程冲突", origin = origin,
                        message = "点击课程卡片右下角可切换。", positive = "知道了", negative = null)
                }
            }
        }
        AppCore.syncEngine.afterBatchSync = { semesters ->
            val origin = settingsPage?.takeSyncDialogOrigin()
            scheduleDataRefresh(animateTimetable = true)
            val conflicts = semesters.filter { runCatching { AppCore.courses.hasSemesterConflicts(it) }.getOrDefault(false) }
            if (conflicts.isNotEmpty()) {
                val labels = AppCore.courses.semesters().associate { it.code to it.label.ifBlank { it.code } }
                runOnUiThread {
                    if (!isFinishing && !isDestroyed) enqueueStartupPrompt(60) {
                        GlassDialog.show(this, "有 ${conflicts.size} 个学期存在课程冲突", origin = origin,
                            message = conflicts.joinToString("\n") { labels[it] ?: it }, positive = "知道了", negative = null)
                    }
                }
            }
        }
        show(BottomPillBar.Tab.TIMETABLE)
        fontTransition = AppFontTransition(rootView) { settingsPage?.isFontSizePreview(it) == true }
    }

    /** 背景铺到系统栏后面；固定页避让顶部，设置页把安全距离放进可滚动正文。 */
    private fun applyPageInsets() {
        if (!::content.isInitialized) return
        for (index in 0 until content.childCount) {
            val page = content.getChildAt(index)
            val top = if (page is SettingsPage || page is MorePage) 0 else topInset
            val params = page.layoutParams as FrameLayout.LayoutParams
            if (params.topMargin != top || params.leftMargin != leftInset || params.rightMargin != rightInset) {
                page.updateLayoutParams<FrameLayout.LayoutParams> {
                    topMargin = top
                    leftMargin = leftInset
                    rightMargin = rightInset
                }
            }
            if (page is SettingsPage) page.applyTopInset(topInset)
            if (page is MorePage) page.applyTopInset(topInset)
        }
    }

    /** 同一窗口的底栏、文字、液滴与两页操作列共用安全区域和中心线。 */
    private fun dockPlacement(): DockPlacement {
        val width = (rootView.width.takeIf { it > 0 } ?: resources.displayMetrics.widthPixels) - leftInset - rightInset
        val height = (rootView.height.takeIf { it > 0 } ?: resources.displayMetrics.heightPixels) - topInset - bottomInset
        return DockLayout.calculate(width.coerceAtLeast(1), height.coerceAtLeast(1), resources.displayMetrics.density,
            bottomInset, pill.measuredWidth.takeIf { it > 0 } ?: Glass.dp(this, BottomPillBar.TAB_WIDTH_DP) * 3,
            Glass.dp(this, BottomPillBar.DOCK_HEIGHT_DP), Glass.dp(this, 60), rootView.layoutDirection == View.LAYOUT_DIRECTION_RTL)
    }

    private fun updateDockLayout() {
        if (!::pill.isInitialized) return
        val placement = dockPlacement()
        val left = leftInset + placement.dockLeft
        val params = pill.layoutParams as FrameLayout.LayoutParams
        val gravity = Gravity.BOTTOM or Gravity.LEFT
        if (params.leftMargin != left || params.bottomMargin != placement.dockBottomMargin || params.gravity != gravity) {
            pill.updateLayoutParams<FrameLayout.LayoutParams> {
                this.gravity = gravity
                leftMargin = left
                bottomMargin = placement.dockBottomMargin
            }
        }
        pill.alignOverlays(placement.dockBottomMargin, left)
        timetablePage?.alignWithDock(placement)
        morePage?.alignWithDock(placement)
        globalRefreshFeedbacks.forEach { it.alignWithDock(placement) }
    }

    private fun show(target: BottomPillBar.Tab, agendaDate: java.time.LocalDate? = null) {
        GlassDialog.clearInactiveBackdrop(this)
        val from = tab
        tab = target
        pill.select(target)
        val previous = when (from) {
            BottomPillBar.Tab.TIMETABLE -> timetablePage
            BottomPillBar.Tab.AGENDA -> morePage
            BottomPillBar.Tab.SETTINGS -> settingsPage
        }?.takeIf { it.parent === content } ?: if (content.childCount > 0) content.getChildAt(content.childCount - 1) else null
        val page: android.view.View = runCatching {
            if (target == BottomPillBar.Tab.TIMETABLE) {
                timetablePage ?: TimetablePage(this).also {
                    it.onDataChanged = dataChanged
                    it.onOpenAgenda = { date -> show(BottomPillBar.Tab.AGENDA, agendaDate = date) }
                    it.onFirstSnapshot = {
                        if (agendaPage == null) AgendaPage.prewarm()
                        scheduleDataRefresh(refreshTimetable = false)
                    }
                    it.onScrolling = { scrolling -> pill.setScrolling(scrolling) }
                    it.alignWithDock(dockPlacement())
                    timetablePage = it
                    it.enter()
                }
            } else if (target == BottomPillBar.Tab.AGENDA) {
                morePage ?: MorePage(this).also {
                    it.onDataChanged = dataChanged
                    it.onOpenSettings = { show(BottomPillBar.Tab.SETTINGS) }
                    it.alignWithDock(dockPlacement())
                    morePage = it
                    agendaPage = it.agenda
                    moreState?.let(it::restoreState)
                    moreState = null
                }
            } else {
                val wasCreated = settingsPage == null
                val page = settingsPage ?: SettingsPage(this).also {
                    it.onSwitchToTimetable = {
                        show(BottomPillBar.Tab.TIMETABLE)
                        timetablePage?.selectSemester(AppCore.prefs.selectedSemester)
                    }
                    it.onDataChanged = dataChanged
                    it.onThemeChanged = { mode -> requestTheme(mode) }
                    it.onFontSizeChanged = { applyFontSizeWithTransition() }
                    it.requestNotificationPermission = { onGranted ->
                        notificationPermissionGranted = onGranted
                        notificationPermission.launch(android.Manifest.permission.POST_NOTIFICATIONS)
                    }
                    it.onNotificationTest = { live ->
                        if (android.os.Build.VERSION.SDK_INT >= 33 &&
                            androidx.core.content.ContextCompat.checkSelfPermission(
                                this, android.Manifest.permission.POST_NOTIFICATIONS
                            ) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                            notificationPermissionGranted = {
                                sendNotificationTest(live)
                            }
                            notificationPermission.launch(android.Manifest.permission.POST_NOTIFICATIONS)
                        } else sendNotificationTest(live)
                    }
                    settingsPage = it
                }
                page.alignWithDock(bottomInset)
                if (wasCreated) page.rebuildSemesters()
                page
            }
        }.getOrElse { error ->
            Log.e("WyuTimetable", "page failed", error)
            errorView(error)
        }
        if (page is MorePage && agendaDate != null) page.openAgenda(agendaDate)
        if (page.parent !== content) {
            content.addView(page, FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        }
        applyPageInsets()
        updateDockLayout()
        if (target != BottomPillBar.Tab.AGENDA) morePage?.onHostHidden()
        if (target != BottomPillBar.Tab.TIMETABLE) timetablePage?.onHostHidden()
        pageTransition?.show(page, target, animate = from != target && previous != null && content.isLaidOut)
        // 恢复计时之前先显示页面，避免缓存页仍不可见而跳过恢复。
        if (target == BottomPillBar.Tab.AGENDA) morePage?.onHostResume()
        if (target == BottomPillBar.Tab.TIMETABLE) timetablePage?.onHostResume()
    }

    private fun applyFontSizeWithTransition() {
        if (isFinishing || isDestroyed) return
        settingsPage?.beginFontResize()
        fontTransition.apply { settingsPage?.endFontResize() }
    }

    override fun onDestroy() {
        feedbackQueue.clear()
        AppCore.syncEngine.removeObserver(startupSyncObserver)
        pageTransition?.cancel()
        GlassDialog.dismissAll(this)
        if (::fontTransition.isInitialized) fontTransition.cancel()
        super.onDestroy()
    }

    private fun isNight(configuration: Configuration): Boolean =
        (configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES

    private fun requestTheme(mode: String) {
        val target = when (mode) {
            PrefsRepository.THEME_DARK -> true
            PrefsRepository.THEME_LIGHT -> false
            else -> isNight(Resources.getSystem().configuration)
        }
        // 资源更新后直接重绘已有页面。
        TimetableApplication.applyTheme(mode)
        configureSystemBars(target)
        applyThemeInPlace(target)
        scheduleWidgetRefresh()
    }

    /** 保留页面实例并原位过渡颜色。 */
    fun applyThemeInPlace(targetNight: Boolean = isNight(resources.configuration)) {
        if (!::scene.isInitialized) return
        if (themeAnimator?.isRunning == true) {
            if (animatingToNight != targetNight) deferredThemeTarget = targetNight
            return
        }
        if (targetNight == displayedNight) {
            val background = themeColor(R.color.app_bg, targetNight)
            rootView.setBackgroundColor(background)
            scene.setBackgroundColor(background)
            content.setBackgroundColor(background)
            configureSystemBars(targetNight)
            updateProgress.retheme(1f, targetNight, targetNight)
            globalRefreshFeedbacks.forEach { it.retheme(1f, targetNight, targetNight) }
            return
        }
        val startNight = displayedNight
        animatingToNight = targetNight
        val animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 480L
            interpolator = android.view.animation.AccelerateDecelerateInterpolator()
            addUpdateListener { frame ->
                val fraction = frame.animatedValue as Float
                runCatching {
                    val background = themeColor(R.color.app_bg, fraction, startNight, targetNight)
                    rootView.setBackgroundColor(background)
                    scene.setBackgroundColor(background)
                    content.setBackgroundColor(background)
                    scene.getChildAt(0)?.let { ThemePalette.backdrop(it, fraction, startNight, targetNight) }
                    timetablePage?.takeIf { it.visibility == View.VISIBLE }?.retheme(fraction, startNight, targetNight)
                    morePage?.takeIf { it.visibility == View.VISIBLE }?.retheme(fraction, startNight, targetNight)
                    settingsPage?.takeIf { it.visibility == View.VISIBLE }?.retheme(fraction, startNight, targetNight)
                    pill.retheme(fraction, startNight, targetNight)
                    updateProgress.retheme(fraction, startNight, targetNight)
                    globalRefreshFeedbacks.forEach { it.retheme(fraction, startNight, targetNight) }
                }.onFailure { Log.e("WyuTimetable", "retheme failed", it) }
            }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: android.animation.Animator) {
                    val background = themeColor(R.color.app_bg, targetNight)
                    rootView.setBackgroundColor(background)
                    scene.setBackgroundColor(background)
                    content.setBackgroundColor(background)
                    displayedNight = targetNight
                    timetablePage?.retheme(1f, startNight, targetNight)
                    morePage?.retheme(1f, startNight, targetNight)
                    settingsPage?.retheme(1f, startNight, targetNight)
                    globalRefreshFeedbacks.forEach { it.retheme(1f, startNight, targetNight) }
                    animatingToNight = null
                    themeAnimator = null
                    configureSystemBars(targetNight)
                    deferredThemeTarget?.also {
                        deferredThemeTarget = null
                        applyThemeInPlace(it)
                    }
                }
            })
        }
        themeAnimator = animator
        animator.start()
    }

    private lateinit var palette: ThemePalette

    private fun themeColor(resId: Int, isNight: Boolean): Int =
        palette.color(resId, 1f, isNight, isNight)

    private fun themeColor(resId: Int, fraction: Float, startNight: Boolean, endNight: Boolean): Int =
        palette.color(resId, fraction, startNight, endNight)

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(AppFontScale.configuration(newConfig))
        lockPortrait()
        applyThemeInPlace(isNight(newConfig))
        scheduleWidgetRefresh()
    }

    private fun showStartupError(error: Throwable) {
        Log.e("WyuTimetable", "startup failed", error)
        setContentView(errorView(error))
    }

    private fun errorView(error: Throwable): AppScrollView = AppScrollView(this).apply {
        setBackgroundColor(Color.WHITE)
        addView(TextView(this@MainActivity).apply {
            setPadding(48, 120, 48, 48)
            textSize = 14f
            setTextColor(Color.rgb(180, 30, 30))
            text = buildString {
                appendLine("启动失败，请把以下信息发给开发者：")
                appendLine()
                appendLine(error.toString())
                error.stackTrace.take(12).forEach { appendLine("  at $it") }
            }
        })
    }

    /** 性能档位或主题变化时重新应用玻璃材质。 */
    private val budgetReceiver = object : android.content.BroadcastReceiver() {
        override fun onReceive(context: android.content.Context?, intent: android.content.Intent?) {
            pill.refreshMaterials()
            (timetablePage)?.refresh()
            morePage?.refresh()
        }
    }

    private val calendarReceiver = object : android.content.BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val dateChanged = refreshCalendarIfNeeded(force = intent?.action != Intent.ACTION_TIME_TICK)
            // 同一天的分钟更新也要补查：边界闹钟漏触发后，停留当前页即可恢复。
            if (!dateChanged) scheduleLiveRefresh()
        }
    }

    override fun onStart() {
        super.onStart()
        runCatching {
            registerReceiver(budgetReceiver, android.content.IntentFilter().apply {
                addAction(android.os.PowerManager.ACTION_POWER_SAVE_MODE_CHANGED)
                addAction(android.content.Intent.ACTION_CONFIGURATION_CHANGED)
            })
        }
        androidx.core.content.ContextCompat.registerReceiver(this, calendarReceiver,
            android.content.IntentFilter().apply {
                addAction(Intent.ACTION_TIME_TICK)
                addAction(Intent.ACTION_DATE_CHANGED)
                addAction(Intent.ACTION_TIME_CHANGED)
                addAction(Intent.ACTION_TIMEZONE_CHANGED)
            }, androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED)
    }

    override fun onStop() {
        runCatching { unregisterReceiver(budgetReceiver) }
        runCatching { unregisterReceiver(calendarReceiver) }
        super.onStop()
    }

    private fun sendNotificationTest(live: Boolean) {
        val sent = LiveNotificationManager.postTest(this, live)
        android.widget.Toast.makeText(this,
            if (sent) "已发送测试通知，30 秒后自动关闭" else "通知未能发送，请检查系统通知设置",
            android.widget.Toast.LENGTH_SHORT).show()
        settingsPage?.postDelayed({ settingsPage?.refreshLiveCapability() }, 500L)
    }

    private fun rescheduleReminders() {
        val prefs = AppCore.prefs
        val courses = AppCore.courses.displayedDatedCourses().map { it.toCourse() }
        val exams = AppCore.exams.all()
        if (prefs.reminderEnabled) ReminderScheduler.scheduleAll(this, courses, prefs.reminderMinutes)
        else ReminderScheduler.cancelAll(this, AppCore.courses.allDatedCourses().map { it.toCourse() })
        if (prefs.examReminderEnabled) ReminderScheduler.scheduleExams(this, exams, prefs.examReminderMinutes)
        else ReminderScheduler.cancelExams(this, exams)
    }

    private companion object {
        const val KEY_TAB = "selected_tab"
        const val KEY_SHORTCUT_REQUEST = "handled_shortcut_request"
        const val KEY_SETTINGS_ANCHOR = "settings_scroll_anchor"
        const val KEY_SETTINGS_OFFSET = "settings_scroll_offset"
        const val TAB_SETTINGS = "settings"
        const val TAB_AGENDA = "agenda"
        const val TAB_TIMETABLE = "timetable"
    }
}
