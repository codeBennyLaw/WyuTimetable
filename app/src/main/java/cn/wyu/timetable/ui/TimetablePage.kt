package cn.wyu.timetable.ui

import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.animation.AccelerateDecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updateLayoutParams
import cn.wyu.timetable.AppCore
import cn.wyu.timetable.BuildConfig
import cn.wyu.timetable.R
import cn.wyu.timetable.data.StoredCourse
import cn.wyu.timetable.net.WeekMath
import cn.wyu.timetable.reminder.LiveNotificationManager
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/** 编辑弹窗的双击保护，冲突按钮不受限制。 */
internal class EditorTapGate(private val intervalMillis: Long = 350L) {
    private var lastTapAt = Long.MIN_VALUE

    fun claim(now: Long, dialogOpen: Boolean): Boolean {
        if (dialogOpen || (lastTapAt != Long.MIN_VALUE && now - lastTapAt < intervalMillis)) return false
        lastTapAt = now
        return true
    }
}

/** 课表页：顶部日期、分页器、课程编辑和回到当前周按钮。 */
class TimetablePage(context: Context) : FrameLayout(context) {

    var onDataChanged: (() -> Unit)? = null
    /** 首屏课表真正绘制之后才启动组件和提醒的全量读取。 */
    var onFirstSnapshot: (() -> Unit)? = null

    /** 课表滚动时降低底栏玻璃强度。 */
    var onScrolling: ((Boolean) -> Unit)? = null

    private data class BootSnapshot(val semester: String, val week: Int, val snapshot: GridSnapshot)

    companion object {
        /** 底栏高度、边距和额外留白。 */
        private const val DOCK_BAND_DP = 74
        private const val NO_CLASS_COUNTDOWN_MILLIS = 60_000L
        private val warmExecutor = Executors.newSingleThreadExecutor()
        @Volatile private var prewarmed: java.util.concurrent.Future<BootSnapshot>? = null

        /** 页面创建期间并行读取本地课表；不等待网络同步。 */
        fun prewarm() {
            prewarmed = warmExecutor.submit<BootSnapshot> {
                val repo = AppCore.courses
                val prefs = AppCore.prefs
                val today = LocalDate.now(ZoneId.of("Asia/Shanghai"))
                val defaultSemester = WeekMath.defaultSemesterCode(today)
                val semester = prefs.selectedSemester.ifEmpty { defaultSemester }
                val savedWeek = prefs.lastWeek(semester)
                val week = if (savedWeek > 0) savedWeek else computeCurrentWeek(repo, semester) ?: 1
                BootSnapshot(semester, week, snapshotFor(repo, semester, week))
            }
        }

        private fun computeCurrentWeek(repo: cn.wyu.timetable.data.TimetableRepository, semester: String): Int? {
            val today = LocalDate.now(ZoneId.of("Asia/Shanghai"))
            return WeekMath.currentWeekFor(today, repo.datesByWeek(semester))
                ?: repo.weekForDate(semester, today.toString())
        }

        private fun snapshotFor(
            repo: cn.wyu.timetable.data.TimetableRepository, requestedSemester: String, requestedWeek: Int
        ): GridSnapshot {
            val label = repo.semesterLabel(requestedSemester)
            val projection = repo.semesterConflictProjection(requestedSemester)
            fun cards(week: Int) = projection.week(week).map { displayed ->
                displayed.course.toCourse().copy(
                    conflictGroup = displayed.groupKey,
                    conflictCount = displayed.candidateCount
                )
            }
            val dateWindow = repo.weekDateWindow(requestedSemester, requestedWeek)
            val currentDates = dateWindow.current
            val current = computeCurrentWeek(repo, requestedSemester)
            val today = LocalDate.now(ZoneId.of("Asia/Shanghai"))
            val dates = currentDates.values.mapNotNull { WeekMath.parseDate(it) }.sorted()
            return GridSnapshot(
                week = requestedWeek,
                semesterLabel = label?.ifBlank { requestedSemester } ?: requestedSemester,
                current = cards(requestedWeek), previous = cards(requestedWeek - 1), next = cards(requestedWeek + 1),
                previousDates = dateWindow.previous,
                currentDates = currentDates, nextDates = dateWindow.next,
                currentWeek = current, firstDate = if (requestedWeek == current) today else dates.firstOrNull()
            )
        }
    }

    private val repo = AppCore.courses
    private val prefs = AppCore.prefs
    private var semester = ""
    private var viewedWeek = 1
    private var openDialog: Dialog? = null
    private val editorTapGate = EditorTapGate()
    private val refreshExecutor = Executors.newSingleThreadExecutor()
    private val conflictExecutor = Executors.newSingleThreadExecutor()
    private val refreshGeneration = AtomicLong()
    private val conflictPending = AtomicBoolean(false)
    private val themePalette = ThemePalette(context)
    private var pendingSnapshot: Triple<GridSnapshot, Boolean, Boolean>? = null
    private var currentTeachingWeek: Int? = null
    private var headerDates = arrayOf<Map<Int, String>>(emptyMap(), emptyMap(), emptyMap())
    private val weekdayHost = FrameLayout(context).apply {
        clipChildren = true
        setBackgroundColor(ContextCompat.getColor(context, R.color.app_bg))
    }
    private var weekdayHeaders = arrayOf(
        cn.wyu.timetable.TimetableGridView(context).apply { headerOnly = true },
        cn.wyu.timetable.TimetableGridView(context).apply { headerOnly = true },
        cn.wyu.timetable.TimetableGridView(context).apply { headerOnly = true }
    )
    // 和底栏胶囊使用同一套液滴参数，长按松手会有明显的 DuangDuang 回弹。
    private val fabPull by lazy {
        GlassMaterial.AnchoredPull(
            fab, maxStretch = 0.44f, pressSwell = 0.24f,
            damping = 0.22f, kickVelocity = 0.90f
        )
    }

    private data class GridSnapshot(
        val week: Int,
        val semesterLabel: String,
        val current: List<cn.wyu.timetable.Course>,
        val previous: List<cn.wyu.timetable.Course>,
        val next: List<cn.wyu.timetable.Course>,
        val previousDates: Map<Int, String>,
        val currentDates: Map<Int, String>,
        val nextDates: Map<Int, String>,
        val currentWeek: Int?,
        val firstDate: LocalDate?
    )

    private enum class CountdownMode(val label: String) {
        REAL("跟随真实课表"),
        FORCE_CLASS_END("距离这次下课"),
        FORCE_NEXT_START("距离下一次上课"),
        FORCE_HOLIDAY("恭喜放假啦！")
    }

    private enum class CountdownKind {
        CLASS,
        NEXT,
        HOLIDAY
    }

    private data class CountdownDisplay(
        val kind: CountdownKind,
        val remainingMillis: Long = 0L
    )

    private data class TimedCourse(
        val startMillis: Long,
        val endMillis: Long
    )

    // 背景由 Activity 统一绘制，页面保持透明。
    private val column = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        clipChildren = false
        clipToPadding = false
    }
    private val gridScroll = AppScrollView(context).apply {
        isFillViewport = false
        clipToPadding = false
        clipChildren = false
    }
    private val gridContent = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        clipChildren = false
        clipToPadding = false
    }
    private val headerSpacer = View(context)
    private val headerOverlay = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        clipChildren = false
        clipToPadding = false
        setBackgroundColor(ContextCompat.getColor(context, R.color.app_bg))
        // 顶部保持层级，但不绘制阴影遮挡状态栏。
        elevation = 0f
    }
    private val weekLine = TextView(context).apply {
        textSize = 21f
        setTextColor(ContextCompat.getColor(context, R.color.on_surface))
        setTypeface(typeface, android.graphics.Typeface.BOLD)
    }
    private val dateLine = TextView(context).apply {
        textSize = 13f
        setTextColor(ContextCompat.getColor(context, R.color.on_surface_muted))
    }
    private val semesterChip = TextView(context).apply {
        textSize = 12f
        gravity = Gravity.CENTER
        setTextColor(ContextCompat.getColor(context, R.color.accent))
        setPadding(Glass.dp(context, 12), Glass.dp(context, 8), Glass.dp(context, 12), Glass.dp(context, 8))
        background = ContextCompat.getDrawable(context, R.drawable.glass_row)
        setOnClickListener { chooseSemester() }
    }
    private val pager = WeekPager(context)
    private val fabHolder = FrameLayout(context).apply {
        visibility = GONE
        alpha = 0f
    }
    private val fab: android.view.ViewGroup = Glass.circle(context, 60)
    private val fabLabel = TextView(context).apply {
        text = "本周"; textSize = 14f; gravity = Gravity.CENTER
        setTextColor(ContextCompat.getColor(context, R.color.accent))
    }
    private var fabShown = false
    private val scrollStop = Runnable { onScrolling?.invoke(false) }
    private val countdownLabel = TextView(context).apply {
        textSize = 12f
        gravity = Gravity.CENTER
        includeFontPadding = false
        setLineSpacing(0f, 0.94f)
        setPadding(Glass.dp(context, 8), Glass.dp(context, 6), Glass.dp(context, 8), Glass.dp(context, 6))
        minWidth = Glass.dp(context, 116)
        minHeight = Glass.dp(context, 48)
        maxLines = 2
        background = ContextCompat.getDrawable(context, R.drawable.glass_row)
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
        contentDescription = "课程倒计时"
    }
    private val countdownHandler = Handler(Looper.getMainLooper())
    private val countdownTick = object : Runnable {
        override fun run() {
            if (!countdownRunning || !isAttachedToWindow) return
            renderCountdown()
            val delay = (1_020L - (System.currentTimeMillis() % 1_000L)).coerceIn(120L, 1_020L)
            countdownHandler.postDelayed(this, delay)
        }
    }
    private var countdownRunning = false
    private var countdownCourses: List<StoredCourse> = emptyList()
    private var countdownMode = CountdownMode.REAL
    private var noClassCountdownDeadlineMillis = 0L
    private val countdownGeneration = AtomicLong()

    init {
        addView(column, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        gridScroll.addView(gridContent, android.widget.FrameLayout.LayoutParams(
            android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
            android.widget.FrameLayout.LayoutParams.WRAP_CONTENT
        ))
        val header = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(Glass.dp(context, 20), Glass.dp(context, 14), Glass.dp(context, 16), Glass.dp(context, 8))
        }
        val titles = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = ContextCompat.getDrawable(context, R.drawable.glass_row)
            setPadding(Glass.dp(context, 10), Glass.dp(context, 8), Glass.dp(context, 10), Glass.dp(context, 8))
            setOnClickListener { chooseWeek() }
        }
        titles.addView(weekLine)
        titles.addView(dateLine)
        header.addView(titles, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        header.addView(semesterChip, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        val headerShell = FrameLayout(context).apply {
            clipChildren = false
            addView(header, FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT))
            addView(countdownLabel, FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER))
        }
        if (BuildConfig.DEBUG) {
            // 调试入口只保留长按；普通点击不触发任何动作或反馈。
            countdownLabel.setOnClickListener(null)
            countdownLabel.isClickable = false
            countdownLabel.isLongClickable = true
            countdownLabel.setOnLongClickListener {
                showCountdownDebugDialog()
                true
            }
        }
        headerOverlay.addView(headerShell, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        headerOverlay.importantForAccessibility = android.view.View.IMPORTANT_FOR_ACCESSIBILITY_NO
        column.addView(headerSpacer, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        addView(headerOverlay, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
            gravity = Gravity.TOP
        })
        headerOverlay.addOnLayoutChangeListener { view, _, _, _, bottom, _, _, _, _ ->
            val spacerHeight = bottom - view.top
            val spacerParams = headerSpacer.layoutParams as? LinearLayout.LayoutParams
            if (spacerParams != null && spacerParams.height != spacerHeight) {
                spacerParams.height = spacerHeight
                headerSpacer.layoutParams = spacerParams
            }
        }
        weekdayHeaders.forEach { weekdayHost.addView(it, LayoutParams(
            LayoutParams.MATCH_PARENT, Glass.dp(context, 54))) }
        weekdayHost.elevation = Glass.dp(context, 8).toFloat()
        column.addView(weekdayHost, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, Glass.dp(context, 54)))
        weekdayHost.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            positionWeekdayHeaders(pager.currentOffset)
        }
        weekdayHost.setOnTouchListener { _, event -> pager.handleHeaderTouch(event) }
        column.addView(gridScroll, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        gridScroll.overScrollMode = View.OVER_SCROLL_ALWAYS
        gridScroll.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> ensureVerticalDragRange() }
        pager.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> ensureVerticalDragRange() }
        pager.previousGrid.showWeekHeader = false
        pager.currentGrid.showWeekHeader = false
        pager.nextGrid.showWeekHeader = false
        // 课表在独立滚动容器中使用自然高度。
        gridContent.addView(pager, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT))
        // 横向或纵向滚动时降低底栏效果。
        pager.onDragging = { moving ->
            onScrolling?.invoke(moving)
            if (!moving) flushPendingSnapshot()
        }
        pager.onOffsetChanged = ::positionWeekdayHeaders
        pager.onPagesReordered = { delta ->
            weekdayHeaders = if (delta > 0) arrayOf(weekdayHeaders[1], weekdayHeaders[2], weekdayHeaders[0])
            else arrayOf(weekdayHeaders[2], weekdayHeaders[0], weekdayHeaders[1])
            headerDates = if (delta > 0) arrayOf(headerDates[1], headerDates[2], emptyMap())
            else arrayOf(emptyMap(), headerDates[0], headerDates[1])
            weekdayHeaders.forEachIndexed { index, header ->
                header.setWeekDates(headerDates[index])
                if (index != 1) header.visibility = View.INVISIBLE
            }
        }
        pager.onSettledWithoutChange = { flushPendingSnapshot() }
        gridScroll.setOnScrollChangeListener { _, _, scrollY, _, oldScrollY ->
            if (scrollY != oldScrollY) onScrolling?.invoke(true)
            removeCallbacks(scrollStop)
            postDelayed(scrollStop, 120L)
        }
        pager.setOnGridCallbacks(
            onCourse = { course -> handleCourseTap(course) },
            onEmpty = { day, period -> handleEmptyTap(day, period) },
            onConflict = { course -> handleConflictTap(course) }
        )
        // 分页动画完成前刷新数据不能重置位置。
        pager.onWeekSettled = { delta -> setViewed(viewedWeek + delta, recenter = false) }
        pager.onJumpCancelled = { refresh(recenter = false) }
        val fabSize = Glass.dp(context, 60)
        addView(fabHolder, LayoutParams(fabSize, fabSize).apply {
            gravity = Gravity.BOTTOM or Gravity.END
            setMargins(0, 0, Glass.dp(context, 18), Glass.dp(context, 64))
        })
        // 与底栏使用相同底部偏移。
        ViewCompat.setOnApplyWindowInsetsListener(this) { _, insets ->
            alignWithDock(insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            ).bottom)
            insets
        }
        fabHolder.addView(fab, FrameLayout.LayoutParams(fabSize, fabSize))
        fab.addView(fabLabel, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        // 容器保持固定，只变形内部液滴。
        clipChildren = false
        clipToPadding = false
        fabHolder.clipChildren = false
        fabHolder.clipToPadding = false
        refreshFabMaterial()
        AnchoredTouch.install(fab, cornerDp = 30, pull = fabPull, onMotion = ::applyFabMotion)
        fab.setOnClickListener { returnToCurrentWeek() }
        // 绑定页面内容作为采样源，避免递归采样按钮。
        Glass.bind(fab, column)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        startCountdown()
    }

    override fun onDetachedFromWindow() {
        stopCountdown()
        super.onDetachedFromWindow()
    }

    /** Activity 从后台恢复时重新启动每秒倒计时。 */
    fun onHostResume() {
        startCountdown()
    }

    fun onHostPause() {
        stopCountdown()
    }

    private fun startCountdown() {
        if (countdownRunning || !isAttachedToWindow) return
        countdownRunning = true
        refreshCountdownCourses()
        countdownHandler.removeCallbacks(countdownTick)
        countdownTick.run()
    }

    private fun stopCountdown() {
        countdownRunning = false
        countdownHandler.removeCallbacks(countdownTick)
    }

    /** 课程改动后异步更新倒计时数据，避免每秒访问数据库。 */
    private fun refreshCountdownCourses() {
        val selectedSemester = semester
        val generation = countdownGeneration.incrementAndGet()
        if (selectedSemester.isBlank()) {
            countdownCourses = emptyList()
            renderCountdown()
            return
        }
        refreshExecutor.execute {
            val courses = runCatching {
                repo.displayedDatedCourses().filter { it.semester == selectedSemester }
            }.getOrDefault(emptyList())
            post {
                if (generation != countdownGeneration.get() || semester != selectedSemester) return@post
                countdownCourses = courses
                renderCountdown()
            }
        }
    }

    private fun renderCountdown() {
        val display = countdownDisplay(System.currentTimeMillis())
        val text = when (display.kind) {
            CountdownKind.CLASS -> "距离这次下课：\n${formatCountdown(display.remainingMillis)}"
            CountdownKind.NEXT -> "距离下一次上课：\n${formatCountdown(display.remainingMillis)}"
            CountdownKind.HOLIDAY -> "恭喜放假啦！"
        }
        countdownLabel.text = text
        countdownLabel.contentDescription = text.replace('\n', '，')
        countdownLabel.setTextColor(ContextCompat.getColor(context, countdownColor(display.kind)))
    }

    private fun countdownDisplay(now: Long): CountdownDisplay = when (countdownMode) {
        CountdownMode.REAL -> realCountdown(now)
        CountdownMode.FORCE_CLASS_END -> classEndCountdown(now)
        CountdownMode.FORCE_NEXT_START -> nextStartCountdown(now)
        CountdownMode.FORCE_HOLIDAY -> CountdownDisplay(CountdownKind.HOLIDAY)
    }

    private fun timedCourses(): List<TimedCourse> = countdownCourses.mapNotNull { course ->
        val start = LiveNotificationManager.startEpochMillis(course) ?: return@mapNotNull null
        val end = LiveNotificationManager.endEpochMillis(course) ?: return@mapNotNull null
        if (end <= start) null else TimedCourse(start, end)
    }

    private fun currentTimedCourse(timed: List<TimedCourse>, now: Long): TimedCourse? =
        timed.filter { it.startMillis <= now && now < it.endMillis }
            .minWithOrNull(compareBy<TimedCourse> { it.endMillis }.thenBy { it.startMillis })

    private fun nextTimedCourse(timed: List<TimedCourse>, now: Long): TimedCourse? =
        timed.filter { it.startMillis > now }
            .minWithOrNull(compareBy<TimedCourse> { it.startMillis }.thenBy { it.endMillis })

    private fun realCountdown(now: Long): CountdownDisplay {
        val timed = timedCourses()
        currentTimedCourse(timed, now)?.let {
            return CountdownDisplay(CountdownKind.CLASS, it.endMillis - now)
        }
        nextTimedCourse(timed, now)?.let {
            return CountdownDisplay(CountdownKind.NEXT, it.startMillis - now)
        }
        return CountdownDisplay(CountdownKind.HOLIDAY)
    }

    /** 强制显示距离正在上的课程下课；没在上课时取下一节课的下课时间。 */
    private fun classEndCountdown(now: Long): CountdownDisplay {
        val timed = timedCourses()
        val target = currentTimedCourse(timed, now) ?: nextTimedCourse(timed, now)
        return target?.let { CountdownDisplay(CountdownKind.CLASS, it.endMillis - now) }
            ?: CountdownDisplay(CountdownKind.HOLIDAY)
    }

    /** 强制显示距离下一节课上课；没有后续课程时使用稳定的 1 分钟占位倒计时。 */
    private fun nextStartCountdown(now: Long): CountdownDisplay {
        val next = nextTimedCourse(timedCourses(), now)
        if (next != null) {
            noClassCountdownDeadlineMillis = 0L
            return CountdownDisplay(CountdownKind.NEXT, next.startMillis - now)
        }
        if (noClassCountdownDeadlineMillis <= now) {
            noClassCountdownDeadlineMillis = now + NO_CLASS_COUNTDOWN_MILLIS
        }
        return CountdownDisplay(CountdownKind.NEXT, noClassCountdownDeadlineMillis - now)
    }

    private fun formatCountdown(remainingMillis: Long): String {
        val totalSeconds = ((remainingMillis.coerceAtLeast(0L) + 999L) / 1_000L)
        val days = totalSeconds / 86_400L
        val hours = (totalSeconds % 86_400L) / 3_600L
        val minutes = (totalSeconds % 3_600L) / 60L
        val seconds = totalSeconds % 60L
        val clock = "%02d:%02d:%02d".format(hours, minutes, seconds)
        return if (days > 0L) "${days}天$clock" else clock
    }

    private fun countdownColor(kind: CountdownKind): Int = when (kind) {
        CountdownKind.CLASS -> R.color.countdown_live
        CountdownKind.NEXT -> R.color.countdown_next
        CountdownKind.HOLIDAY -> R.color.countdown_holiday
    }

    private fun setCountdownMode(mode: CountdownMode) {
        countdownMode = mode
        if (mode != CountdownMode.FORCE_NEXT_START) noClassCountdownDeadlineMillis = 0L
        // 无论选择哪种调试显示，都使用真实课表数据；刷新只在后台读取，主线程仅更新文本。
        refreshCountdownCourses()
        renderCountdown()
    }

    /** Debug 版长按倒计时文本切换真实课表显示状态；正式版不暴露此入口。 */
    private fun showCountdownDebugDialog() {
        if (!BuildConfig.DEBUG) return
        val activity = context as? Activity ?: return
        var pending = countdownMode
        val rows = mutableListOf<TextView>()
        val content = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
        }
        fun refreshRows() {
            rows.forEachIndexed { index, row ->
                val mode = CountdownMode.values()[index]
                val selected = mode == pending
                row.setTextColor(ContextCompat.getColor(
                    context, if (selected) R.color.accent else R.color.on_surface
                ))
                row.setTypeface(null, if (selected) Typeface.BOLD else Typeface.NORMAL)
                row.background = ContextCompat.getDrawable(
                    context, if (selected) R.drawable.glass_button else R.drawable.glass_row
                )
            }
        }
        CountdownMode.values().forEach { mode ->
            val row = TextView(context).apply {
                text = mode.label
                textSize = 15f
                gravity = Gravity.CENTER_VERTICAL
                minHeight = Glass.dp(context, 48)
                setPadding(Glass.dp(context, 14), Glass.dp(context, 10), Glass.dp(context, 14), Glass.dp(context, 10))
                setOnClickListener {
                    pending = mode
                    refreshRows()
                }
            }
            rows += row
            content.addView(row, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = Glass.dp(context, 2) })
        }
        refreshRows()
        GlassDialog.show(
            activity,
            "倒计时调试",
            message = "仅 Debug 版可见，按真实课表计算并实时更新倒计时。",
            content = content,
            positive = "确认",
            onPositive = { setCountdownMode(pending) },
            negative = "取消",
            neutral = "恢复",
            onNeutral = { setCountdownMode(CountdownMode.REAL) }
        )
    }

    private fun ensureVerticalDragRange() {
        if (gridScroll.height == 0 || pager.height == 0) return
        val available = gridScroll.height
        val minimum = available + Glass.dp(context, 24)
        if (gridContent.minimumHeight != minimum) gridContent.minimumHeight = minimum
        val basePadding = Glass.dp(context, DOCK_BAND_DP) + lastBottomInset
        val extra = (available - pager.height - basePadding + Glass.dp(context, 24)).coerceAtLeast(0)
        val desired = basePadding + extra
        if (gridContent.paddingBottom != desired) {
            gridContent.setPadding(0, 0, 0, desired)
        }
    }

    private var lastBottomInset = 0

    private fun positionWeekdayHeaders(offset: Float) {
        val w = weekdayHost.width.toFloat()
        weekdayHeaders.forEachIndexed { index, header ->
            header.translationX = (index - 1) * w + offset
        }
    }

    private fun flushPendingSnapshot() {
        if (pager.isMoving) return
        val pending = pendingSnapshot ?: return
        pendingSnapshot = null
        if (pending.first.week == viewedWeek) {
            applySnapshot(pending.first, pending.second, pending.third)
        }
    }

    fun retheme(fraction: Float, startNight: Boolean, endNight: Boolean) {
        gridScroll.rethemeScrollbar(themePalette.color(R.color.scrollbar_thumb, fraction, startNight, endNight))
        val color: (Int) -> Int = { resId ->
            themePalette.color(resId, fraction, startNight, endNight)
        }
        headerOverlay.setBackgroundColor(color(R.color.app_bg))
        weekdayHost.setBackgroundColor(color(R.color.app_bg))
        pager.retheme(color)
        weekdayHeaders.forEach { it.retheme(color) }
        weekLine.setTextColor(color(R.color.on_surface))
        dateLine.setTextColor(color(R.color.on_surface_muted))
        semesterChip.setTextColor(color(R.color.accent))
        fabLabel.setTextColor(color(R.color.accent))
        countdownLabel.setTextColor(color(countdownColor(countdownDisplay(System.currentTimeMillis()).kind)))
        val night = (if (startNight) 1f - fraction else 0f) +
            (if (endNight) fraction else 0f)
        (fab as? com.qmdeve.liquidglass.widget.LiquidGlassView)?.let {
        // 浅色背景使用清透液滴。
            it.setTintColorRed(0.92f - 0.10f * night)
            it.setTintColorGreen(0.95f - 0.09f * night)
            it.setTintColorBlue(1f - 0.06f * night)
            it.setTintAlpha(0.035f + 0.055f * night)
            it.setSurfaceAlpha(0.60f + 0.08f * night)
        }
    }

    private fun refreshFabMaterial() {
        (fab as? com.qmdeve.liquidglass.widget.LiquidGlassView)?.let {
            GlassMaterial.applyInteractive(it, GlassMaterial.Tier.ACCENT, context, cornerDp = 30)
            if (!Glass.isNight(context)) {
                it.setTintColorRed(0.92f)
                it.setTintColorGreen(0.95f)
                it.setTintColorBlue(1f)
                it.setTintAlpha(0.035f)
                it.setSurfaceAlpha(0.60f)
            }
            it.foreground = Glass.edge(context, 30, specular = false)
        }
    }

    private fun applyFabMotion(speedDp: Float) {
        (fab as? com.qmdeve.liquidglass.widget.LiquidGlassView)?.let {
            GlassMaterial.applyInteractiveMotion(it, GlassMaterial.Tier.ACCENT, context, speedDp)
        }
    }

    fun enter() {
        refreshFabMaterial()
        refreshExecutor.execute {
            val warmed = runCatching { prewarmed?.get() }.getOrNull()
            prewarmed = null
            val selectedSemester = prefs.selectedSemester.ifEmpty { defaultSemesterCode() }
            val savedWeek = prefs.lastWeek(selectedSemester)
            val initialWeek = if (savedWeek > 0) savedWeek
                else warmed?.takeIf { it.semester == selectedSemester }?.week ?: currentWeek(selectedSemester) ?: 1
            val snapshot = if (warmed?.semester == selectedSemester && warmed.week == initialWeek) warmed.snapshot
                else runCatching { loadSnapshot(selectedSemester, initialWeek) }.getOrNull()
            post {
                semester = selectedSemester
                viewedWeek = initialWeek
                if (snapshot != null) applySnapshot(snapshot, recenter = true, animateConflict = false)
                else refresh()
                onFirstSnapshot?.invoke()
                onFirstSnapshot = null
            }
        }
    }

    /** 设置页指定学期后同步更新当前页面实例，避免仍显示原学期。 */
    fun selectSemester(code: String) {
        if (code.isBlank() || semester == code) return
        semester = code
        viewedWeek = prefs.lastWeek(code).takeIf { it > 0 } ?: 1
        refresh()
        onDataChanged?.invoke()
    }

    /** 刷新课表；滑动动画完成后可保持当前位置。 */
    fun refresh(recenter: Boolean = true, animateConflict: Boolean = false) {
        val requestedSemester = semester
        val requestedWeek = viewedWeek
        val generation = refreshGeneration.incrementAndGet()
        refreshExecutor.execute {
            val snapshot = runCatching { loadSnapshot(requestedSemester, requestedWeek) }.getOrNull() ?: return@execute
            post {
                if (generation != refreshGeneration.get() || semester != requestedSemester ||
                    viewedWeek != requestedWeek) return@post
                if (pager.isMoving) {
                    pendingSnapshot = Triple(snapshot, recenter, animateConflict)
                } else {
                    applySnapshot(snapshot, recenter, animateConflict)
                }
            }
        }
    }

    private fun loadSnapshot(requestedSemester: String, requestedWeek: Int): GridSnapshot =
        snapshotFor(repo, requestedSemester, requestedWeek)

    private fun applySnapshot(snapshot: GridSnapshot, recenter: Boolean, animateConflict: Boolean) {
        if (recenter) pager.reset()
        pager.reloadColors()
        semesterChip.text = snapshot.semesterLabel + " ▾"
        pager.currentGrid.setCourses(snapshot.current, animateConflict = animateConflict)
        pager.previousGrid.setCourses(snapshot.previous)
        pager.nextGrid.setCourses(snapshot.next)
        pager.setWeekDates(snapshot.previousDates, snapshot.currentDates, snapshot.nextDates)
        currentTeachingWeek = snapshot.currentWeek
        headerDates = arrayOf(snapshot.previousDates, snapshot.currentDates, snapshot.nextDates)
        weekdayHeaders.forEachIndexed { index, header -> header.setWeekDates(headerDates[index]) }
        pager.visibilityOfNeighbours(previous = viewedWeek > 1, next = viewedWeek < WeekMath.MAX_WEEK)
        weekdayHeaders[0].visibility = if (viewedWeek > 1) View.VISIBLE else View.INVISIBLE
        weekdayHeaders[2].visibility = if (viewedWeek < WeekMath.MAX_WEEK) View.VISIBLE else View.INVISIBLE
        pager.neighboursReady()
        val today = LocalDate.now(ZoneId.of("Asia/Shanghai"))
        val isCurrentWeek = viewedWeek == snapshot.currentWeek
        applyTodayHighlight(snapshot.currentWeek, today.dayOfWeek.value)
        setFabVisible(snapshot.currentWeek != null && !isCurrentWeek)
        weekLine.text = if (isCurrentWeek) "第 $viewedWeek 周 ${weekdayName(today.dayOfWeek.value)}"
        else "第 $viewedWeek 周 （非本周）"
        val shown = snapshot.firstDate
        dateLine.text = shown?.let { "%d/%d/%d".format(it.year, it.monthValue, it.dayOfMonth) } ?: ""
        refreshCountdownCourses()
    }

    private fun handleCourseTap(course: cn.wyu.timetable.Course) {
        if (!claimTap()) return
        val selectedSemester = semester
        val selectedWeek = viewedWeek
        refreshExecutor.execute {
            val stored = repo.find(course.sourceId)?.takeIf { it.semester == selectedSemester } ?: return@execute
            post {
                if (semester != selectedSemester) return@post
                showDialog(CourseEditDialog.create(context as Activity, selectedSemester, stored, defaultWeek = selectedWeek) {
                    refresh()
                    onDataChanged?.invoke()
                })
            }
        }
    }

    private fun handleConflictTap(course: cn.wyu.timetable.Course) {
        // 冲突选择立即执行，数据库写入放到后台线程。
        if (!conflictPending.compareAndSet(false, true)) return
        val selectedSemester = semester
        val week = course.week.takeIf { it > 0 } ?: viewedWeek
        conflictExecutor.execute {
            val changed = runCatching {
                repo.cycleConflict(selectedSemester, week, course.sourceId, course.conflictGroup)
            }.getOrDefault(false)
            post {
                conflictPending.set(false)
                if (changed && semester == selectedSemester) {
                    // 普通数据刷新先入队，翻转刷新最后生效。
                    onDataChanged?.invoke()
                    refresh(recenter = false, animateConflict = true)
                }
            }
        }
    }

    private fun handleEmptyTap(day: Int, period: Int) {
        if (!claimTap()) return
        showDialog(
            CourseEditDialog.create(
                context as Activity, semester, null,
                presetDay = day, presetPeriod = period, defaultWeek = viewedWeek
            ) {
                refresh()
                onDataChanged?.invoke()
            }
        )
    }

    /** 同时只显示一个弹窗。 */
    private fun claimTap(): Boolean = editorTapGate.claim(
        System.currentTimeMillis(), openDialog?.isShowing == true
    )

    private fun showDialog(dialog: Dialog) {
        openDialog = dialog
        dialog.setOnDismissListener { if (openDialog === dialog) openDialog = null }
    }

    /** 将按钮放到底栏同一行并对齐中心。 */
    fun alignWithDock(bottomInset: Int) {
        lastBottomInset = bottomInset
        fabHolder.updateLayoutParams<LayoutParams> {
            gravity = Gravity.BOTTOM or Gravity.END
            setMargins(0, 0, Glass.dp(context, 18), bottomInset + Glass.dp(context, 10))
        }
        // 在滚动内容中预留底栏区域。
        if (gridScroll.paddingBottom != 0) gridScroll.setPadding(0, 0, 0, 0)
        val bottom = bottomInset + Glass.dp(context, DOCK_BAND_DP)
        if (gridContent.paddingBottom != bottom) {
            gridContent.setPadding(0, 0, 0, bottom)
        }
        gridScroll.post { ensureVerticalDragRange() }
    }


    private fun weekdayName(day: Int): String =
        listOf("周一", "周二", "周三", "周四", "周五", "周六", "周日")[day.coerceIn(1, 7) - 1]

    private fun returnToCurrentWeek() {
        val selectedSemester = semester
        val fromWeek = viewedWeek
        refreshExecutor.execute {
            val target = currentWeek(selectedSemester) ?: return@execute
            if (target == fromWeek) {
                post { if (semester == selectedSemester) pager.reset() }
                return@execute
            }
            val projection = repo.semesterConflictProjection(selectedSemester)
            val cards = projection.week(target).map { displayed ->
                displayed.course.toCourse().copy(
                    conflictGroup = displayed.groupKey,
                    conflictCount = displayed.candidateCount
                )
            }
            val dates = repo.weekDates(selectedSemester, target)
            post {
                if (semester != selectedSemester || viewedWeek != fromWeek) return@post
                val delta = target - fromWeek
                pager.animateJump(delta) {
                    val targetGrid = if (delta < 0) pager.previousGrid else pager.nextGrid
                    targetGrid.setCourses(cards)
                    targetGrid.setWeekDates(dates)
                    val headerIndex = if (delta < 0) 0 else 2
                    headerDates[headerIndex] = dates
                    weekdayHeaders[headerIndex].setWeekDates(dates)
                    weekdayHeaders[headerIndex].visibility = View.VISIBLE
                    val today = LocalDate.now(ZoneId.of("Asia/Shanghai"))
                    pager.setNeighbourTodayHighlight(today.dayOfWeek.value, delta)
                    weekdayHeaders[headerIndex].setTodayHighlight(today.dayOfWeek.value)
                }
            }
        }
    }

    private fun setViewed(week: Int, recenter: Boolean = true) {
        if (week !in 1..WeekMath.MAX_WEEK || week == viewedWeek) return
        viewedWeek = week
        prefs.setLastWeek(semester, week)
        if (!recenter) {
            val today = LocalDate.now(ZoneId.of("Asia/Shanghai"))
            val isCurrentWeek = viewedWeek == currentTeachingWeek
            weekLine.text = if (isCurrentWeek) "第 $viewedWeek 周 ${weekdayName(today.dayOfWeek.value)}"
            else "第 $viewedWeek 周 （非本周）"
            val shown = headerDates[1][1]?.let { WeekMath.parseDate(it) }
            dateLine.text = shown?.let { "%d/%d/%d".format(it.year, it.monthValue, it.dayOfMonth) } ?: ""
            setFabVisible(currentTeachingWeek != null && !isCurrentWeek)
            applyTodayHighlight(currentTeachingWeek, today.dayOfWeek.value)
        }
        refresh(recenter)
    }

    /** 本周按钮沿用液滴的按压、回弹手感，出现和消失不再硬切。 */
    private fun setFabVisible(visible: Boolean, animate: Boolean = true) {
        if (visible) {
            if (fabShown && fabHolder.visibility == VISIBLE) return
            fabShown = true
            fabHolder.animate().cancel()
            fabHolder.visibility = VISIBLE
            if (!animate) {
                resetFabTransform()
                return
            }
            fabHolder.alpha = 0f
            fabHolder.scaleX = 0.76f
            fabHolder.scaleY = 0.76f
            fabHolder.translationY = Glass.dp(context, 12).toFloat()
            fabPull.press()
            fabPull.pull(0f, -Glass.dp(context, 14).toFloat())
            fabHolder.animate()
                .alpha(1f)
                .scaleX(1.10f)
                .scaleY(1.10f)
                .translationY(0f)
                .setDuration(250L)
                .setInterpolator(OvershootInterpolator(1.35f))
                .withEndAction {
                    fabHolder.animate()
                        .scaleX(1f)
                        .scaleY(1f)
                        .setDuration(110L)
                        .setInterpolator(AccelerateDecelerateInterpolator())
                        .withEndAction { fabPull.release() }
                        .start()
                }
                .start()
            return
        }
        if (!fabShown && fabHolder.visibility != VISIBLE) return
        fabShown = false
        fabHolder.animate().cancel()
        if (!animate) {
            fabHolder.visibility = GONE
            fabHolder.alpha = 1f
            fabHolder.scaleX = 1f
            fabHolder.scaleY = 1f
            resetFabTransform()
            return
        }
        fabPull.press()
        fabPull.pull(0f, Glass.dp(context, 10).toFloat())
        fabHolder.animate()
            .alpha(0f)
            .scaleX(0.72f)
            .scaleY(0.72f)
            .translationY(Glass.dp(context, 10).toFloat())
            .setDuration(190L)
            .setInterpolator(AccelerateDecelerateInterpolator())
            .withEndAction {
                fabHolder.visibility = GONE
                resetFabTransform()
            }
            .start()
    }

    private fun resetFabTransform() {
        fabHolder.alpha = 1f
        fabHolder.scaleX = 1f
        fabHolder.scaleY = 1f
        fabHolder.translationY = 0f
        fabPull.reset()
    }

    private fun applyTodayHighlight(currentWeek: Int?, day: Int) {
        pager.setTodayHighlight(viewedWeek, currentWeek, day)
        weekdayHeaders.forEachIndexed { index, header ->
            header.setTodayHighlight(if (viewedWeek + index - 1 == currentWeek) day else 0)
        }
    }

    /** 获取当前教学周，缺少周日期时使用课程日期推算。 */
    private fun currentWeek(requestedSemester: String = semester): Int? =
        computeCurrentWeek(repo, requestedSemester)

    private fun chooseWeek() {
        // 未同步或空周仍需允许添加课程。
        val options = (1..WeekMath.MAX_WEEK).toList()
        showDialog(
            GlassDialog.showList(context as Activity, "选择周次", options.map { "第 $it 周" }) { index ->
                setViewed(options[index])
            }
        )
    }

    private fun chooseSemester() {
        refreshExecutor.execute {
            val list = repo.semestersWithData()
            post {
                if (list.isEmpty()) {
                    showDialog(GlassDialog.show(context as Activity, "提示", message = "还没有已同步的学期，请到设置页登录后同步"))
                    return@post
                }
                showDialog(
                    GlassDialog.showList(
                        context as Activity, "选择学期",
                        list.map { it.label.ifBlank { it.code } }
                    ) { index ->
                        val info = list[index]
                        prefs.selectedSemester = info.code
                        semester = info.code
                        viewedWeek = prefs.lastWeek(semester).takeIf { it > 0 } ?: 1
                        refresh()
                        onDataChanged?.invoke()
                    }
                )
            }
        }
    }

    private fun defaultSemesterCode(): String {
        return WeekMath.defaultSemesterCode(LocalDate.now(ZoneId.of("Asia/Shanghai")))
    }
}
