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
import cn.wyu.timetable.ui.agenda.AgendaPage
import androidx.appcompat.app.AppCompatActivity
import androidx.activity.BackEventCompat
import androidx.activity.OnBackPressedCallback
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.view.updateLayoutParams
import cn.wyu.timetable.ui.AppFontTransition
import cn.wyu.timetable.reminder.LiveNotificationManager
import cn.wyu.timetable.sync.StartupChangeScanner
import cn.wyu.timetable.sync.AcademicDataChange
import cn.wyu.timetable.sync.StartupChanges
import cn.wyu.timetable.net.PortalIssue
import cn.wyu.timetable.sync.DailyScanResult
import cn.wyu.timetable.ui.StartupChangesDialog
import cn.wyu.timetable.ui.BottomPillBar
import cn.wyu.timetable.ui.MoreTab
import cn.wyu.timetable.ui.DockLayout
import cn.wyu.timetable.ui.DockPlacement
import cn.wyu.timetable.ui.PageTransitions
import cn.wyu.timetable.ui.PageTransitionHost
import cn.wyu.timetable.ui.feedback.RefreshFeedback
import cn.wyu.timetable.ui.feedback.FeedbackQueue
import cn.wyu.timetable.ui.feedback.FeedbackMessage
import cn.wyu.timetable.ui.Glass
import cn.wyu.timetable.ui.GlassSceneLayout
import cn.wyu.timetable.ui.dialog.GlassDialog
import cn.wyu.timetable.ui.SettingsPage
import cn.wyu.timetable.ui.ThemePalette
import cn.wyu.timetable.ui.timetable.TimetablePage
import cn.wyu.timetable.ui.updates.UpdateProgressOverlay
import cn.wyu.timetable.data.PrefsRepository
import cn.wyu.timetable.update.UpdateDownloads
import cn.wyu.timetable.widget.WidgetUpdater
import cn.wyu.timetable.ui.setAppTextSize
import java.util.PriorityQueue
import cn.wyu.timetable.concurrent.AppExecutors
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
        val night = if (resolveNight(AppCore.prefs.themeMode)) Configuration.UI_MODE_NIGHT_YES
            else Configuration.UI_MODE_NIGHT_NO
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
    private var settingsState: Bundle? = null
    private var settingsPage: SettingsPage? = null
    private var accountViewOwner: String? = null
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
    private var timetableWindowLostFocus = false
    private var calendarDate = java.time.LocalDate.now(java.time.ZoneId.of("Asia/Shanghai"))
    private var notificationPermissionGranted: (() -> Unit)? = null
    private val notificationPermission = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestPermission()
    ) { granted ->
        val resume = notificationPermissionGranted
        notificationPermissionGranted = null
        if (granted) resume?.invoke()
        else android.widget.Toast.makeText(this, "通知权限未开", android.widget.Toast.LENGTH_SHORT).show()
        settingsPage?.refreshLiveCapability()
    }

    private val reminderRefresh = CoalescedRefresh("reminder-sync") {
        ReminderScheduler.rebuildFromLocalData(this)
        WidgetUpdater.scheduleMidnight(this)
    }
    // 实时通知有独立线程，不必等待普通提醒或桌面组件。
    private val liveRefresh = CoalescedRefresh("live-notification") {
        LiveNotificationManager.refresh(this)
        runOnUiThread {
            // 发布后再读取系统中的通知状态。
            settingsPage?.postDelayed({
                if (!isDestroyed) settingsPage?.refreshLiveCapability()
            }, 250L)
        }
    }
    private val widgetRefresh = CoalescedRefresh("widget-sync") {
        WidgetUpdater.updateAll(this)
    }
    private data class StartupPrompt(val priority: Int, val order: Long, val owner: String?,
        val dailyQuery: Boolean, val show: () -> android.app.Dialog)
    private var academicFeedback: RefreshFeedback? = null
    private var dailyScanFeedback: RefreshFeedback? = null
    private val globalRefreshFeedbacks = linkedSetOf<RefreshFeedback>()
    private val feedbackQueue = FeedbackQueue()
    private val downloadingFeedback by lazy { RefreshFeedback(this, scene) }
    private var updatingStartupInformation = false
    internal val hasOwnedSyncFeedback: Boolean get() = updatingStartupInformation || timetablePage?.hasManualRefreshFeedback == true
    private val startupSyncObserver = object : cn.wyu.timetable.sync.SyncEngine.Listener {
        override fun onDone(semester: String, message: String) {
            if (updatingStartupInformation) { updatingStartupInformation = false; showAcademicFeedback("教务信息已更新", false) }
        }
        override fun onFailed(message: String) {
            if (updatingStartupInformation) { updatingStartupInformation = false; showAcademicFeedback(message, false, false) }
        }
        override fun onReLoginNeeded(username: String) = onFailed("登录已失效，请到设置重新登录")
        override fun onRunningChanged(running: Boolean) {
            if (!running && lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)) {
                startRequestedDailyScan()
            }
        }
    }

    private fun showAcademicFeedback(message: String, busy: Boolean, success: Boolean = true) {
        if (!::rootView.isInitialized || isFinishing || isDestroyed) return
        val feedback = academicFeedback ?: RefreshFeedback(this, scene).also {
            academicFeedback = it
        }
        feedback.show(message, busy, success, shortMessage = if (!busy && !success)
            cn.wyu.timetable.ui.feedback.shortFailureMessage(message, "更新失败") else null,
            warning = !busy && !success && cn.wyu.timetable.ui.feedback.isRefreshWarning(message))
    }

    /** 刷新任务继续由来源页管理，提示始终挂在窗口根层，不参与任何标签页转场。 */
    internal fun showDownloadingFeedback() {
        if (!::rootView.isInitialized || isFinishing || isDestroyed) return
        downloadingFeedback.show("正在下载", busy = true, autoDismissMillis = 1800L)
    }

    internal fun showRefreshFeedback(feedback: RefreshFeedback, message: FeedbackMessage) {
        if (!::rootView.isInitialized || isFinishing || isDestroyed) return
        hostRefreshFeedback(feedback)
        feedbackQueue.show(feedback, message)
    }

    internal fun dismissRefreshProgress(feedback: RefreshFeedback, after: () -> Unit) =
        feedbackQueue.dismissProgress(feedback, after)

    internal fun hostRefreshFeedback(feedback: RefreshFeedback) {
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
    private var dailyScanRequested = false
    private val onLoginStatusChanged: () -> Unit = {
        val owner = AppCore.account.get()?.username
        if (owner != null && AppCore.loginStatus.stateFor(owner).status == cn.wyu.timetable.auth.LoginStatusMonitor.Status.EXPIRED) {
            dailyScanFeedback?.let(feedbackQueue::discard)
        }
        // 让手动登录的同步先进入队列，避免状态回调抢占刷新入口。
        window.decorView.post {
            if (lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)) startRequestedDailyScan()
        }
    }

    private var reLoginCallback: ((String) -> Unit)? = null
    private var dataChangeCallback: ((AcademicDataChange) -> Unit)? = null
    private var syncCallback: ((String) -> Unit)? = null
    private var batchCallback: ((List<String>) -> Unit)? = null

    internal fun refreshAccountViews(owner: String?) {
        // 同账号续登只更换会话，退出或换号才清理旧账号页面及其窗口。
        if (accountViewOwner == owner) return
        accountViewOwner = owner
        AgendaPage.discardPrewarm()
        TimetablePage.discardPrewarm()
        startupPrompts.clear()
        dailyScanFeedback?.let(feedbackQueue::discard)
        GlassDialog.dismissAll(this)
        timetablePage?.let { pageTransition?.remove(it); it.dispose() }
        morePage?.let { pageTransition?.remove(it); it.dispose() }
        timetablePage = null
        morePage = null
        agendaPage = null
        moreState = null
        if (tab != BottomPillBar.Tab.SETTINGS) show(tab)
    }

    private fun refreshSystemSurfaces() {
        widgetRefresh.request()
        liveRefresh.request()
        reminderRefresh.request()
    }

    private fun refreshAgendaData(dates: Set<String>? = null) {
        AgendaPage.discardPrewarm()
        if (dates == null) agendaPage?.refresh() else if (dates.isNotEmpty()) agendaPage?.refresh(dates, manualOnly = false)
    }

    private fun applyAcademicDataChange(change: AcademicDataChange) = runOnUiThread {
        if (isFinishing || isDestroyed) return@runOnUiThread
        if (change.semesterMetadataChanged) settingsPage?.rebuildSemesters()
        val semesters = change.timetableSemesters + change.examSemesters
        if (semesters.isNotEmpty()) {
            val dates = change.affectedDates
            if (dates == null) timetablePage?.refreshSemesters(semesters) else timetablePage?.refreshAgendaMarkers(dates)
            refreshAgendaData(dates)
            val today = java.time.LocalDate.now(java.time.ZoneId.of("Asia/Shanghai")).toString()
            if (dates == null || dates.any { it >= today }) refreshSystemSurfaces()
        }
        if (change.examSemesters.isNotEmpty() || change.examCourseHintsChanged || "GRADES" in change.recordKinds)
            morePage?.refreshRecord(MoreTab.EXAMS)
        if ("FITNESS" in change.recordKinds) morePage?.refreshRecord(MoreTab.FITNESS)
        if ("CREDITS" in change.recordKinds) morePage?.refreshRecord(MoreTab.CREDITS)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AppCore.syncEngine.addObserver(startupSyncObserver)
        AppCore.loginStatus.listeners.add(onLoginStatusChanged)
        moreState = savedInstanceState?.getBundle("moreState")
        settingsState = savedInstanceState?.getBundle("settingsState")
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            private var gestureInProgress = false
            private var dialogAtStart: GlassDialog.BackTarget? = null

            override fun handleOnBackStarted(backEvent: BackEventCompat) {
                gestureInProgress = true
                dialogAtStart = GlassDialog.backTarget(this@MainActivity)
                dialogAtStart?.startBack(when (backEvent.swipeEdge) {
                    BackEventCompat.EDGE_LEFT -> 1
                    BackEventCompat.EDGE_RIGHT -> -1
                    else -> 0
                })
            }

            override fun handleOnBackProgressed(backEvent: BackEventCompat) {
                dialogAtStart?.progressBack(backEvent.progress)
            }

            override fun handleOnBackCancelled() {
                dialogAtStart?.cancelBack()
                dialogAtStart = null
                gestureInProgress = false
            }

            override fun handleOnBackPressed() {
                // 系统可能把返回发给宿主。一次手势锁定起始层，期间出现的子层不接管提交。
                val activeDialog = GlassDialog.backTarget(this@MainActivity)
                val target = if (gestureInProgress) dialogAtStart else activeDialog
                dialogAtStart = null
                gestureInProgress = false
                if (target != null) {
                    target.commitBack()
                    return
                }
                if (activeDialog != null) return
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
        handleLaunchIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleLaunchIntent(intent)
    }

    private var handledShortcutRequest: String? = null

    private fun handleLaunchIntent(intent: Intent?) {
        if (intent?.action == MainActivityLaunch.ACTION_INSTALL_UPDATE) {
            intent.action = Intent.ACTION_MAIN
            UpdateDownloads.requestInstallation()
            return
        }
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
        intent?.removeExtra(WidgetUpdater.EXTRA_AGENDA_DATE)
        intent?.data = null
        show(BottomPillBar.Tab.AGENDA, agendaDate = date)
    }

    private fun enqueueStartupPrompt(priority: Int, dailyQuery: Boolean = false, show: () -> android.app.Dialog) {
        runOnUiThread {
            startupPrompts += StartupPrompt(priority, startupPromptOrder++, AppCore.account.get()?.username, dailyQuery, show)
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

    private fun requestDailyScan() {
        if (!AppCore.prefs.dailyQueryEnabled) {
            dailyScanRequested = false
            startupPrompts.removeIf { it.dailyQuery }
            dailyScanFeedback?.let(feedbackQueue::discard)
            return
        }
        val today = java.time.LocalDate.now(java.time.ZoneId.of("Asia/Shanghai")).toString()
        val owner = AppCore.account.get()?.username
        dailyScanRequested = owner != null && !AppCore.syncEngine.hasCompletedDailyScan(today, owner)
        if (!dailyScanRequested) return
        AppCore.loginStatus.refresh()
        startRequestedDailyScan()
    }

    private fun startRequestedDailyScan() {
        if (!dailyScanRequested || !AppCore.prefs.dailyQueryEnabled || isFinishing || isDestroyed) return
        val owner = AppCore.account.get()?.username ?: return
        val engine = AppCore.loginStatus.verifiedSession(owner) ?: return
        val today = java.time.LocalDate.now(java.time.ZoneId.of("Asia/Shanghai")).toString()
        dailyScanRequested = !AppCore.syncEngine.scanDailyChanges(today, owner, engine,
            isVerified = { AppCore.loginStatus.isVerified(engine) }, onProgress = { phase ->
            if (!isFinishing && !isDestroyed && AppCore.account.get()?.username == owner) {
                dailyFeedback().show(phase.progressText, busy = true, updateInPlace = true)
            }
        }, onResult = { result -> finishStartupChanges(result, today, owner) })
    }

    private fun dailyFeedback() = dailyScanFeedback ?: RefreshFeedback(this, scene)
        .also { dailyScanFeedback = it }

    private fun finishStartupChanges(result: DailyScanResult?, checkedDate: String, owner: String) {
        if (isFinishing || isDestroyed) return
        val today = java.time.LocalDate.now(java.time.ZoneId.of("Asia/Shanghai")).toString()
        val active = AppCore.account.get()?.username
        if (result == null || !AppCore.prefs.dailyQueryEnabled || active != owner || checkedDate != today) {
            dailyScanFeedback?.let(feedbackQueue::discard)
            return
        }
        if (result.error == PortalIssue.EXPIRED) {
            AppCore.loginStatus.record(owner, valid = false)
        }
        val warning = result.warning
        val changes = result.changes
        val message = warning ?: if (changes.hasChanges) "发现更新" else "检测完成"
        dailyFeedback().show(message, busy = false, success = warning == null, updateInPlace = true,
            warning = result.isWarning,
            afterHidden = if (changes.hasChanges) {
                { if (AppCore.account.get()?.username == owner) presentStartupChanges(changes, checkedDate) }
            } else null)
    }

    private fun presentStartupChanges(changes: StartupChanges, today: String) {
        if (!changes.hasChanges) return
        runOnUiThread {
            if (isFinishing || isDestroyed || !AppCore.prefs.dailyQueryEnabled) return@runOnUiThread
            enqueueStartupPrompt(100, dailyQuery = true) {
                StartupChangesDialog.show(this, changes, onUpdate = {
                    val accepted = AppCore.syncEngine.syncStartupChanges(changes, today)
                    if (accepted) {
                        updatingStartupInformation = true
                        showAcademicFeedback("正在更新教务信息", true)
                    }
                    accepted
                }, onIgnore = {
                    StartupChangeScanner.ignore(changes, today)
                })
            }
        }
    }

    override fun onResume() {
        super.onResume()
        lockPortrait()
        if (tab == BottomPillBar.Tab.TIMETABLE) timetablePage?.onHostResume()
        if (tab == BottomPillBar.Tab.AGENDA) morePage?.onHostResume()
        if (::rootView.isInitialized) rootView.post {
            if (!isFinishing && !isDestroyed) {
                pageTransition?.resetForHostResume()
                updateDockLayout()
            }
        }
        settingsPage?.refreshLiveCapability()
        if (tab == BottomPillBar.Tab.SETTINGS) settingsPage?.refreshLoginStatus()
        else if (!resumedOnce) AppCore.loginStatus.refresh(initialOnly = true)
        if (::updateProgress.isInitialized) updateProgress.resume()
        // 每次进入前台独立检查当前窗口，不依赖课表页面的首屏回调。
        val dateChanged = refreshCalendarIfNeeded()
        if (!dateChanged) {
            requestDailyScan()
            liveRefresh.request()
            if (resumedOnce) widgetRefresh.request()
        }
        resumedOnce = true
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus) {
            if (tab == BottomPillBar.Tab.TIMETABLE) timetableWindowLostFocus = true
        } else if (timetableWindowLostFocus) {
            timetableWindowLostFocus = false
            if (!isFinishing && !isDestroyed && tab == BottomPillBar.Tab.TIMETABLE) {
                updateDockLayout()
                timetablePage?.onHostWindowFocusReturned()
            }
        }
    }

    /** 页面可在后台留存数日；日期更新不改变用户正在浏览的学期和周次。 */
    private fun refreshCalendarIfNeeded(force: Boolean = false): Boolean {
        val today = java.time.LocalDate.now(java.time.ZoneId.of("Asia/Shanghai"))
        if (!force && today == calendarDate) return false
        calendarDate = today
        requestDailyScan()
        timetablePage?.refresh(recenter = false)
        refreshAgendaData()
        morePage?.refreshExamClock()
        refreshSystemSurfaces()
        return true
    }

    override fun onPause() {
        if (::updateProgress.isInitialized) updateProgress.pause()
        pageTransition?.resetForHostPause()
        timetablePage?.onHostPause()
        morePage?.onHostPause(preserveSearch = true)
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
        (settingsPage?.saveState() ?: settingsState)?.let { outState.putBundle("settingsState", it) }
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
        accountViewOwner = AppCore.account.get()?.username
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
                AppCore.loginStatus.record(name, valid = false)
                show(BottomPillBar.Tab.SETTINGS)
                settingsPage?.prefill(name)
            }
        }
        AppCore.syncEngine.afterDataChange = ::applyAcademicDataChange
        AppCore.syncEngine.afterSync = { semester ->
            val origin = settingsPage?.takeSyncDialogOrigin()
        // 冲突计算在同步线程执行，弹窗回到主线程显示。
            val hasConflicts = AppCore.courses.hasSemesterConflicts(semester)
            if (hasConflicts) runOnUiThread {
                if (!isFinishing && !isDestroyed) enqueueStartupPrompt(60) {
                    GlassDialog.show(this, "该学期有课程冲突", origin = origin,
                        message = "点击课程卡片右下角可切换。", positive = "知道了", negative = null)
                }
            }
        }
        AppCore.syncEngine.afterBatchSync = { semesters ->
            val origin = settingsPage?.takeSyncDialogOrigin()
            val conflicts = semesters.filter(AppCore.courses::hasSemesterConflicts)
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
        reLoginCallback = AppCore.session.onReLoginNeeded
        dataChangeCallback = AppCore.syncEngine.afterDataChange
        syncCallback = AppCore.syncEngine.afterSync
        batchCallback = AppCore.syncEngine.afterBatchSync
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
                    it.onDataChanged = { courseDetailsChanged ->
                        refreshAgendaData()
                        if (courseDetailsChanged) morePage?.refreshRecord(MoreTab.EXAMS)
                        refreshSystemSurfaces()
                    }
                    it.onSemesterSelected = { widgetRefresh.request() }
                    it.onOpenAgenda = { date -> show(BottomPillBar.Tab.AGENDA, agendaDate = date) }
                    it.onFirstSnapshot = {
                        if (agendaPage == null) AgendaPage.prewarm()
                        refreshSystemSurfaces()
                    }
                    it.onScrolling = { scrolling -> pill.setScrolling(scrolling) }
                    it.alignWithDock(dockPlacement())
                    timetablePage = it
                    it.enter()
                }
            } else if (target == BottomPillBar.Tab.AGENDA) {
                morePage ?: MorePage(this).also {
                    it.onAgendaChanged = { dates ->
                        AgendaPage.discardPrewarm()
                        timetablePage?.refreshAgendaMarkers(dates)
                        refreshSystemSurfaces()
                    }
                    it.onExamsChanged = { semesters, dates ->
                        applyAcademicDataChange(AcademicDataChange(examSemesters = semesters, affectedDates = dates))
                    }
                    it.onOpenSettings = { show(BottomPillBar.Tab.SETTINGS) }
                    it.alignWithDock(dockPlacement())
                    morePage = it
                    agendaPage = it.agenda
                    moreState?.let(it::restoreState)
                    moreState = null
                }
            } else {
                val wasCreated = settingsPage == null
                val page = settingsPage ?: SettingsPage(this, restoredState = settingsState).also {
                    settingsState = null
                    it.onSwitchToTimetable = {
                        show(BottomPillBar.Tab.TIMETABLE)
                        timetablePage?.selectSemester(AppCore.prefs.selectedSemester)
                    }
                    it.onDataChanged = ::refreshSystemSurfaces
                    it.onThemeChanged = { mode -> requestTheme(mode) }
                    it.onAccountChanged = { refreshAccountViews(AppCore.account.get()?.username) }
                    it.onFontSizeChanged = { applyFontSizeWithTransition() }
                    it.onDailyQueryChanged = ::requestDailyScan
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
                if (wasCreated || from != target) page.refreshLoginStatus()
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
        themeAnimator?.apply {
            removeAllUpdateListeners(); removeAllListeners(); cancel()
        }
        themeAnimator = null
        feedbackQueue.clear()
        AppCore.loginStatus.listeners.remove(onLoginStatusChanged)
        AppCore.syncEngine.removeObserver(startupSyncObserver)
        AppCore.syncEngine.detachUi(dataChangeCallback, syncCallback, batchCallback)
        if (reLoginCallback != null && AppCore.session.onReLoginNeeded === reLoginCallback) AppCore.session.onReLoginNeeded = null
        timetablePage?.dispose()
        morePage?.dispose()
        settingsPage?.dispose()
        reminderRefresh.close()
        liveRefresh.close()
        widgetRefresh.close()
        pageTransition?.cancel()
        GlassDialog.dismissAll(this)
        if (::fontTransition.isInitialized) fontTransition.cancel()
        super.onDestroy()
    }

    private fun isNight(configuration: Configuration): Boolean =
        (configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES

    private fun resolveNight(mode: String): Boolean = when (mode) {
        PrefsRepository.THEME_DARK -> true
        PrefsRepository.THEME_LIGHT -> false
        else -> isNight(Resources.getSystem().configuration)
    }

    private fun requestTheme(mode: String) {
        val target = resolveNight(mode)
        // 资源更新后直接重绘已有页面。
        TimetableApplication.applyTheme(mode)
        configureSystemBars(target)
        applyThemeInPlace(target)
        widgetRefresh.request()
    }

    /** 保留页面实例并原位过渡颜色。 */
    fun applyThemeInPlace(targetNight: Boolean = isNight(resources.configuration)) {
        if (!::scene.isInitialized) return
        if (themeAnimator?.isRunning == true) {
            deferredThemeTarget = targetNight.takeIf { it != animatingToNight }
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
        applyThemeInPlace(resolveNight(AppCore.prefs.themeMode))
        widgetRefresh.request()
    }

    private fun showStartupError(error: Throwable) {
        Log.e("WyuTimetable", "startup failed", error)
        setContentView(errorView(error))
    }

    private fun errorView(error: Throwable): AppScrollView = AppScrollView(this).apply {
        setBackgroundColor(Color.WHITE)
        addView(TextView(this@MainActivity).apply {
            setPadding(48, 120, 48, 48)
            setAppTextSize(14f)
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
        }
    }

    private val calendarReceiver = object : android.content.BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val dateChanged = refreshCalendarIfNeeded(force = intent?.action != Intent.ACTION_TIME_TICK)
            if (tab == BottomPillBar.Tab.TIMETABLE) timetablePage?.updateClassHighlight(animate = !dateChanged)
            // 同一天的分钟更新也要补查：边界闹钟漏触发后，停留当前页即可恢复。
            if (!dateChanged) liveRefresh.request()
        }
    }

    override fun onStart() {
        super.onStart()
        androidx.core.content.ContextCompat.registerReceiver(this, budgetReceiver,
            android.content.IntentFilter().apply {
                addAction(android.os.PowerManager.ACTION_POWER_SAVE_MODE_CHANGED)
                addAction(android.content.Intent.ACTION_CONFIGURATION_CHANGED)
            }, androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED)
        androidx.core.content.ContextCompat.registerReceiver(this, calendarReceiver,
            android.content.IntentFilter().apply {
                addAction(Intent.ACTION_TIME_TICK)
                addAction(Intent.ACTION_DATE_CHANGED)
                addAction(Intent.ACTION_TIME_CHANGED)
                addAction(Intent.ACTION_TIMEZONE_CHANGED)
            }, androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED)
    }

    override fun onStop() {
        unregisterReceiver(budgetReceiver)
        unregisterReceiver(calendarReceiver)
        super.onStop()
    }

    private fun sendNotificationTest(live: Boolean) {
        val failure = LiveNotificationManager.postTestFailure(this, live)
        android.widget.Toast.makeText(this, failure ?: "已发送测试通知",
            android.widget.Toast.LENGTH_SHORT).show()
        settingsPage?.postDelayed({ settingsPage?.refreshLiveCapability() }, 500L)
    }

    private companion object {
        const val KEY_TAB = "selected_tab"
        const val KEY_SHORTCUT_REQUEST = "handled_shortcut_request"
        const val TAB_SETTINGS = "settings"
        const val TAB_AGENDA = "agenda"
        const val TAB_TIMETABLE = "timetable"
    }
}

/** 每类工作独立串行执行，合并等待中的重复请求。 */
private class CoalescedRefresh(name: String, private val refresh: () -> Unit) {
    private val executor = AppExecutors.single("$name")
    private val running = AtomicBoolean(false)
    private val pending = AtomicBoolean(false)

    fun request() {
        pending.set(true)
        startIfIdle()
    }

    @Synchronized private fun startIfIdle() {
        if (executor.isShutdown) return
        if (!running.compareAndSet(false, true)) return
        executor.execute {
            try {
                while (pending.getAndSet(false)) refresh()
            } finally {
                running.set(false)
                // 处理在最后一次读取 pending 后到达的请求。
                if (pending.get()) startIfIdle()
            }
        }
    }

    @Synchronized fun close() { executor.shutdown() }
}
