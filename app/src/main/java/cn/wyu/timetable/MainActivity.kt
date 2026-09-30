package cn.wyu.timetable

import android.animation.ValueAnimator
import android.content.res.Configuration
import android.content.res.Resources
import android.graphics.Color
import android.os.Bundle
import android.util.Log
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.view.updateLayoutParams
import cn.wyu.timetable.reminder.LiveNotificationManager
import cn.wyu.timetable.update.ReleaseUpdates
import androidx.appcompat.app.AlertDialog
import cn.wyu.timetable.ui.BottomPillBar
import cn.wyu.timetable.ui.Glass
import cn.wyu.timetable.ui.SettingsPage
import cn.wyu.timetable.ui.ThemePalette
import cn.wyu.timetable.ui.TimetablePage
import cn.wyu.timetable.data.PrefsRepository
import cn.wyu.timetable.widget.WidgetUpdater
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/** 双页外壳：课表页和设置页。 */
class MainActivity : AppCompatActivity() {

    private lateinit var scene: FrameLayout
    private lateinit var content: FrameLayout
    private lateinit var pill: BottomPillBar
    private lateinit var rootView: FrameLayout
    private lateinit var statusBarScrim: android.view.View
    private var timetablePage: TimetablePage? = null
    private var settingsPage: SettingsPage? = null
    private var tab = BottomPillBar.Tab.TIMETABLE
    private var pageTransition: android.animation.AnimatorSet? = null
    private var displayedNight = false
    private var themeAnimator: ValueAnimator? = null
    private var animatingToNight: Boolean? = null
    private var deferredThemeTarget: Boolean? = null
    private var bottomInset = 0
    private var resumedOnce = false
    private var notificationPermissionGranted: (() -> Unit)? = null
    private val notificationPermission = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestPermission()
    ) { granted ->
        val resume = notificationPermissionGranted
        notificationPermissionGranted = null
        if (granted) resume?.invoke()
        else android.widget.Toast.makeText(this, "未开启通知权限", android.widget.Toast.LENGTH_SHORT).show()
    }

    private val updateExecutor = Executors.newSingleThreadExecutor()
    private val refreshExecutor = Executors.newSingleThreadExecutor()
    private val liveExecutor = Executors.newSingleThreadExecutor()
    private val liveQueued = AtomicBoolean(false)
    private val liveRequested = AtomicBoolean(false)
    private val widgetExecutor = Executors.newSingleThreadExecutor()
    private val widgetQueued = AtomicBoolean(false)
    private val widgetRequested = AtomicBoolean(false)
    private val refreshQueued = AtomicBoolean(false)
    private val refreshRequested = AtomicBoolean(false)

/** 合并数据通知，后台执行仓库和提醒任务。 */
    private val dataChanged: () -> Unit = { scheduleDataRefresh() }

    private fun scheduleDataRefresh(refreshTimetable: Boolean = true) {
        refreshRequested.set(true)
        scheduleWidgetRefresh()
        scheduleLiveRefresh()
        if (refreshTimetable) runOnUiThread { timetablePage?.refresh() }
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
        // 启动失败时显示原因，避免应用出现空白页。
        runCatching { buildUi() }.onFailure { showStartupError(it) }
        if (savedInstanceState?.getString(KEY_TAB) == TAB_SETTINGS) show(BottomPillBar.Tab.SETTINGS)
        if (!BuildConfig.DEBUG && ::rootView.isInitialized) {
            // 首屏先显示课表，联网检查延后到后台，避免拖慢启动。
            rootView.postDelayed({ checkReleaseInBackground() }, 1500L)
        }
    }

    private fun checkReleaseInBackground() {
        updateExecutor.execute {
            val prefs = getSharedPreferences("release_updates", MODE_PRIVATE)
            val now = System.currentTimeMillis()
            if (now - prefs.getLong("last_check", 0L) in 0 until 6 * 60 * 60 * 1000L) return@execute
            when (val result = ReleaseUpdates.check()) {
                ReleaseUpdates.Check.Failed -> Unit
                ReleaseUpdates.Check.Current -> prefs.edit().putLong("last_check", now).apply()
                is ReleaseUpdates.Check.Available -> {
                    val update = result.update
                    if (prefs.getString("prompted", "") == update.version) return@execute
                    runOnUiThread {
                        if (isFinishing || isDestroyed || !hasWindowFocus()) return@runOnUiThread
                        prefs.edit().putLong("last_check", now).putString("prompted", update.version).apply()
                        AlertDialog.Builder(this)
                            .setTitle("发现新版本 ${update.version}")
                            .setMessage(update.notes.trim().take(600).ifBlank { "可以下载新版本了。" })
                            .setNegativeButton("稍后", null)
                            .setPositiveButton("下载更新") { _, _ ->
                                show(BottomPillBar.Tab.SETTINGS)
                                settingsPage?.downloadUpdate(update)
                            }.show()
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        settingsPage?.refreshLiveCapability()
        // 首次打开等首屏完成后再读提醒；从后台返回则立即补发。
        if (resumedOnce) scheduleLiveRefresh() else resumedOnce = true
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(KEY_TAB, if (tab == BottomPillBar.Tab.SETTINGS) TAB_SETTINGS else TAB_TIMETABLE)
    }

    private fun configureSystemBars(night: Boolean = isNight(resources.configuration)) {
        val statusBarColor = if (::palette.isInitialized) {
            palette.color(R.color.app_bg, 1f, night, night)
        } else {
            if (night) 0xFF101418.toInt() else 0xFFF5F7FA.toInt()
        }
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT
        if (::statusBarScrim.isInitialized) statusBarScrim.setBackgroundColor(statusBarColor)
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
            window.isNavigationBarContrastEnforced = false
            window.isStatusBarContrastEnforced = false
        }
        val controller = WindowInsetsControllerCompat(window, window.decorView)
        controller.isAppearanceLightStatusBars = !night
        controller.isAppearanceLightNavigationBars = !night
        window.decorView.post {
            window.statusBarColor = Color.TRANSPARENT
            if (::statusBarScrim.isInitialized) statusBarScrim.setBackgroundColor(statusBarColor)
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
        }
        rootView = root
        // 玻璃采样源放在底栏下方，避免递归采样。
        scene = FrameLayout(this).apply {
            setBackgroundColor(androidx.core.content.ContextCompat.getColor(this@MainActivity, R.color.app_bg))
        }
        scene.addView(android.view.View(this).apply {
            setBackgroundResource(R.drawable.app_background)
        }, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        content = FrameLayout(this).apply {
            setBackgroundColor(androidx.core.content.ContextCompat.getColor(this@MainActivity, R.color.app_bg))
        }
        scene.addView(content, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        root.addView(scene, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        // Android 15 状态栏由内容层绘制不透明背景。
        statusBarScrim = android.view.View(this).apply {
            setBackgroundColor(androidx.core.content.ContextCompat.getColor(this@MainActivity, R.color.app_bg))
            importantForAccessibility = android.view.View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        root.addView(statusBarScrim, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, 0).apply { gravity = Gravity.TOP })
        // 透明容器隔离底栏渲染器和页面采样源。
        val dockScene = FrameLayout(this)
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
        ViewCompat.setOnApplyWindowInsetsListener(root) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            content.setPadding(0, bars.top, 0, 0)
            statusBarScrim.updateLayoutParams<FrameLayout.LayoutParams> { height = bars.top }
            bottomInset = bars.bottom
            val dockMargin = bottomInset + Glass.dp(this@MainActivity, 14)
            pill.updateLayoutParams<FrameLayout.LayoutParams> {
                bottomMargin = dockMargin
            }
            pill.alignOverlays(dockMargin)
        // 按钮与底栏使用相同底部偏移。
            timetablePage?.alignWithDock(bottomInset)
            settingsPage?.alignWithDock(bottomInset)
            insets
        }
        setContentView(root)
        Glass.setScene(scene)
        // 底栏采样页面，液滴采样已绘制底栏，避免循环依赖。
        pill.bindContent(scene, dockScene)
        pill.onTab = { show(it) }
        AppCore.session.onReLoginNeeded = { name ->
            runOnUiThread {
                runCatching {
                    show(BottomPillBar.Tab.SETTINGS)
                    settingsPage?.prefill(name)
                }
            }
        }
        AppCore.syncEngine.afterSnapshot = { dataChanged() }
        AppCore.syncEngine.afterSync = { semester ->
        // 冲突计算在同步线程执行，弹窗回到主线程显示。
            dataChanged()
            val hasConflicts = runCatching { AppCore.courses.hasSemesterConflicts(semester) }.getOrDefault(false)
            if (hasConflicts) runOnUiThread {
                if (!isFinishing && !isDestroyed) cn.wyu.timetable.ui.GlassDialog.show(
                    this, "该学期有课程冲突",
                    message = "点击课程卡片右下角可切换。",
                    positive = "知道了", negative = null
                )
            }
        }
        AppCore.syncEngine.afterBatchSync = { semesters ->
            dataChanged()
            val conflicts = semesters.filter { runCatching { AppCore.courses.hasSemesterConflicts(it) }.getOrDefault(false) }
            if (conflicts.isNotEmpty()) {
                val labels = AppCore.courses.semesters().associate { it.code to it.label.ifBlank { it.code } }
                runOnUiThread {
                    if (!isFinishing && !isDestroyed) cn.wyu.timetable.ui.GlassDialog.show(
                        this, "有 ${conflicts.size} 个学期存在课程冲突",
                        message = conflicts.joinToString("\n") { labels[it] ?: it },
                        positive = "知道了", negative = null
                    )
                }
            }
        }
        show(BottomPillBar.Tab.TIMETABLE)
    }

    private fun show(target: BottomPillBar.Tab) {
        val from = tab
        tab = target
        pill.select(target)
        val previous = when (from) {
            BottomPillBar.Tab.TIMETABLE -> timetablePage
            BottomPillBar.Tab.SETTINGS -> settingsPage
        }?.takeIf { it.parent === content } ?: if (content.childCount > 0) content.getChildAt(content.childCount - 1) else null
        val page: android.view.View = runCatching {
            if (target == BottomPillBar.Tab.TIMETABLE) {
                timetablePage ?: TimetablePage(this).also {
                    it.onDataChanged = dataChanged
                    it.onFirstSnapshot = { scheduleDataRefresh(refreshTimetable = false) }
                    it.onScrolling = { scrolling -> pill.setScrolling(scrolling) }
                    it.alignWithDock(bottomInset)
                    timetablePage = it
                    it.enter()
                }
            } else {
                val page = settingsPage ?: SettingsPage(this).also {
                    it.onSwitchToTimetable = { show(BottomPillBar.Tab.TIMETABLE) }
                    it.onDataChanged = dataChanged
                    it.onThemeChanged = { mode -> requestTheme(mode) }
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
                                if (!LiveNotificationManager.postDebugTest(this, live)) {
                                    android.widget.Toast.makeText(this, "通知未能发送", android.widget.Toast.LENGTH_SHORT).show()
                                }
                            }
                            notificationPermission.launch(android.Manifest.permission.POST_NOTIFICATIONS)
                        } else if (!LiveNotificationManager.postDebugTest(this, live)) {
                            android.widget.Toast.makeText(this, "通知未能发送", android.widget.Toast.LENGTH_SHORT).show()
                        }
                    }
                    settingsPage = it
                }
                page.alignWithDock(bottomInset)
                page.rebuildSemesters()
                page
            }
        }.getOrElse { error ->
            Log.e("WyuTimetable", "page failed", error)
            errorView(error)
        }
        // 取消动画可能会把刚要返回的缓存页面移除，因此先取消再挂载目标页。
        pageTransition?.cancel()
        pageTransition = null
        if (page.parent !== content) {
            content.addView(page, FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        }
        // 快速连点时统一恢复缓存页面，避免留下半透明页面。
        for (index in 0 until content.childCount) {
            content.getChildAt(index).apply {
                animate().cancel()
                alpha = 1f; scaleX = 1f; scaleY = 1f
                translationX = 0f; translationZ = 0f; isEnabled = true
            }
        }
        // 旧页立刻离开视图树；透明页面淡入会把旧页透出来，掉帧时尤其明显。
        for (index in content.childCount - 1 downTo 0) {
            val child = content.getChildAt(index)
            if (child !== page) content.removeView(child)
        }
        content.bringChildToFront(page)
        if (previous != null && previous !== page && ValueAnimator.areAnimatorsEnabled()) {
            val direction = if (target.ordinal >= from.ordinal) 1 else -1
            val travel = Glass.dp(this, 12).toFloat()
            page.scaleX = 1.025f; page.scaleY = 1.025f
            page.translationX = direction * travel
            page.translationZ = Glass.dp(this, 8).toFloat()
            val transition = android.animation.AnimatorSet().apply {
                playTogether(
                    android.animation.ObjectAnimator.ofFloat(page, View.SCALE_X, 1.025f, 1f),
                    android.animation.ObjectAnimator.ofFloat(page, View.SCALE_Y, 1.025f, 1f),
                    android.animation.ObjectAnimator.ofFloat(page, View.TRANSLATION_X, direction * travel, 0f)
                )
                duration = 220L
                interpolator = android.view.animation.DecelerateInterpolator(1.4f)
            }
            pageTransition = transition
            transition.addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: android.animation.Animator) {
                    if (pageTransition !== transition) return
                    pageTransition = null
                    page.translationZ = 0f
                }
            })
            transition.start()
        }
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
            statusBarScrim.setBackgroundColor(background)
            configureSystemBars(targetNight)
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
                    statusBarScrim.setBackgroundColor(background)
                    scene.getChildAt(0)?.let { ThemePalette.backdrop(it, fraction, startNight, targetNight) }
                    timetablePage?.retheme(fraction, startNight, targetNight)
                    settingsPage?.retheme(fraction, startNight, targetNight)
                    pill.retheme(fraction, startNight, targetNight)
                }.onFailure { Log.e("WyuTimetable", "retheme failed", it) }
            }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: android.animation.Animator) {
                    val background = themeColor(R.color.app_bg, targetNight)
                    rootView.setBackgroundColor(background)
                    scene.setBackgroundColor(background)
                    content.setBackgroundColor(background)
                    statusBarScrim.setBackgroundColor(background)
                    displayedNight = targetNight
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
        super.onConfigurationChanged(newConfig)
        applyThemeInPlace(isNight(newConfig))
    }

    private fun showStartupError(error: Throwable) {
        Log.e("WyuTimetable", "startup failed", error)
        setContentView(errorView(error))
    }

    private fun errorView(error: Throwable): ScrollView = ScrollView(this).apply {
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
    }

    override fun onStop() {
        runCatching { unregisterReceiver(budgetReceiver) }
        super.onStop()
    }

    private fun rescheduleReminders() {
        val prefs = AppCore.prefs
        val courses = AppCore.courses.displayedDatedCourses().map { it.toCourse() }
        if (prefs.reminderEnabled) ReminderScheduler.scheduleAll(this, courses, prefs.reminderMinutes)
        else ReminderScheduler.cancelAll(this, AppCore.courses.allDatedCourses().map { it.toCourse() })
    }

    @Deprecated("Kept for API 26 back navigation")
    override fun onBackPressed() {
        if (tab == BottomPillBar.Tab.SETTINGS) show(BottomPillBar.Tab.TIMETABLE)
        else super.onBackPressed()
    }

    private companion object {
        const val KEY_TAB = "selected_tab"
        const val TAB_SETTINGS = "settings"
        const val TAB_TIMETABLE = "timetable"
    }
}
