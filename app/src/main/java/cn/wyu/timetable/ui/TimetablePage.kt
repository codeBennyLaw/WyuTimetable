package cn.wyu.timetable.ui

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Typeface
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.animation.AccelerateDecelerateInterpolator
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.core.view.updateLayoutParams
import cn.wyu.timetable.AppCore
import cn.wyu.timetable.CourseColorSlots
import cn.wyu.timetable.R
import cn.wyu.timetable.data.AgendaEvent
import cn.wyu.timetable.data.AgendaHeaderMarkers
import cn.wyu.timetable.net.WeekMath
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit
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
    private val surfaceOpacity = SurfaceOpacity()
    init { setWillNotDraw(false) }
    override fun onSetAlpha(alpha: Int): Boolean = surfaceOpacity.set(alpha)
    override fun draw(canvas: Canvas) = surfaceOpacity.draw(this, canvas) { super.draw(it) }

    var onDataChanged: (() -> Unit)? = null
    var onOpenAgenda: ((LocalDate) -> Unit)? = null
    /** 首屏课表真正绘制之后才启动组件和提醒的全量读取。 */
    var onFirstSnapshot: (() -> Unit)? = null

    /** 课表滚动时降低底栏玻璃强度。 */
    var onScrolling: ((Boolean) -> Unit)? = null

    private data class BootSnapshot(val semester: String, val week: Int, val snapshot: GridSnapshot, val capturedDate: LocalDate)

    companion object {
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
                BootSnapshot(semester, week, snapshotFor(repo, semester, week), today)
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
            val swaps = AppCore.daySwaps.load()
            val all = if (swaps.pairs.isNotEmpty()) projection.all() else emptyList()
            val originalDates = mutableMapOf<Pair<Int, Int>, String>()
            fun cards(week: Int, knownDates: Map<Int, String>): List<cn.wyu.timetable.Course> {
                if (week !in 1..WeekMath.MAX_WEEK) return emptyList()
                if (swaps.pairs.isEmpty()) return projection.week(week).map { displayed ->
                    displayed.course.toCourse().copy(
                        conflictGroup = displayed.groupKey,
                        conflictCount = displayed.candidateCount
                    )
                }
                val dates = knownDates.values.toSet()
                if (dates.isEmpty()) return emptyList()
                return swaps.projectWeek(
                    all + projection.week(week).filter { it.course.week == 0 && it.course.date.isBlank() },
                    week, dates
                ) { row ->
                    if (row.week == week) knownDates[row.dayOfWeek].orEmpty()
                    else originalDates.getOrPut(row.week to row.dayOfWeek) {
                        repo.dateForWeekDay(requestedSemester, row.week, row.dayOfWeek)
                    }
                }
                    .map { displayed -> displayed.course.toCourse().copy(
                        conflictGroup = displayed.groupKey, conflictCount = displayed.candidateCount)
                    }
            }
            val dateWindow = repo.weekDateWindow(requestedSemester, requestedWeek)
            fun datesFor(week: Int, saved: Map<Int, String>): Map<Int, String> {
                if (week !in 1..WeekMath.MAX_WEEK) return saved
                val monday = saved.entries.firstNotNullOfOrNull { (day, text) ->
                    WeekMath.parseDate(text)?.minusDays((day - 1).toLong())
                } ?: WeekMath.parseDate(repo.dateForWeekDay(requestedSemester, week, 1))
                    ?: return saved
                return (1..7).associateWith { saved[it] ?: monday.plusDays((it - 1).toLong()).toString() }
            }
            val previousDates = datesFor(requestedWeek - 1, dateWindow.previous)
            val currentDates = datesFor(requestedWeek, dateWindow.current)
            val nextDates = datesFor(requestedWeek + 1, dateWindow.next)
            val current = computeCurrentWeek(repo, requestedSemester)
            val today = LocalDate.now(ZoneId.of("Asia/Shanghai"))
            val dates = currentDates.values.mapNotNull { WeekMath.parseDate(it) }.sorted()
            return GridSnapshot(
                week = requestedWeek,
                semesterLabel = label?.ifBlank { requestedSemester } ?: requestedSemester,
                current = cards(requestedWeek, currentDates),
                previous = cards(requestedWeek - 1, previousDates),
                next = cards(requestedWeek + 1, nextDates),
                previousDates = previousDates,
                currentDates = currentDates, nextDates = nextDates,
                currentWeek = current, firstDate = if (requestedWeek == current) today else dates.firstOrNull(),
                agendaMarkers = AgendaHeaderMarkers.labels(
                    AppCore.exams.forSemester(requestedSemester).mapNotNull { AgendaEvent.from(it) } +
                        AppCore.agendaTasks.all().mapNotNull { AgendaEvent.from(it) }
                )
            )
        }
    }

    private val repo = AppCore.courses
    private val prefs = AppCore.prefs
    private var semester = ""
    private var displayedSemester = ""
    private var displayedWeek = 0
    private var hostActive = true
    private var animatePickedWeek = false
    private enum class ContentTransition { SEMESTER, WEEK }
    private var switchAnimator: ValueAnimator? = null
    private var switchOverlay: ImageView? = null
    private var viewedWeek = 1
    private var openDialog: Dialog? = null
    private val editorTapGate = EditorTapGate()
    private val refreshExecutor = Executors.newSingleThreadExecutor()
    private val conflictExecutor = Executors.newSingleThreadExecutor()
    private val refreshGeneration = AtomicLong()
    private val conflictPending = AtomicBoolean(false)
    private val themePalette = ThemePalette(context)
    private data class PendingSnapshot(val snapshot: GridSnapshot, val recenter: Boolean,
        val animateConflict: Boolean, val animateUpdate: Boolean)
    private var pendingSnapshot: PendingSnapshot? = null
    private var appliedSnapshot: GridSnapshot? = null
    private var currentTeachingWeek: Int? = null
    /** 同一学期的三页课表共用颜色槽位，换周和回到本周时不重新上色。 */
    private val colorSlotsBySemester = mutableMapOf<String, Map<String, Int>>()
    private var headerDates = arrayOf<Map<Int, String>>(emptyMap(), emptyMap(), emptyMap())
    private val headerSlop = ViewConfiguration.get(context).scaledTouchSlop
    private var headerDownX = 0f
    private var headerDownY = 0f
    private var headerLongPress: Runnable? = null
    private var headerLongPressed = false
    private var headerTapDate: LocalDate? = null
    private val weekdayHost = FrameLayout(context).apply {
        clipChildren = true
        setBackgroundColor(ContextCompat.getColor(context, R.color.app_bg))
    }
    private var weekdayHeaders = arrayOf(
        cn.wyu.timetable.TimetableGridView(context).apply { headerOnly = true },
        cn.wyu.timetable.TimetableGridView(context).apply { headerOnly = true },
        cn.wyu.timetable.TimetableGridView(context).apply { headerOnly = true }
    )
    // 和底栏液滴一样，整体轻微跟手并柔和回弹。
    private val fabPull by lazy {
        GlassMaterial.AnchoredPull(
            fab, maxStretch = 0.06f, pressSwell = 0.085f,
            damping = 0.58f, maxDragDp = 6f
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
        val firstDate: LocalDate?,
        val agendaMarkers: Map<String, List<String>>
    )

    // 背景由 Activity 统一绘制，页面保持透明。
    private val column = GlassSceneColumn(context).apply {
        orientation = LinearLayout.VERTICAL
        clipChildren = false
        clipToPadding = false
    }
    private val initialReveal = InitialContentReveal(column)
    private val refreshTransition = ReadingContentTransition(column)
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
    private val dateLine = object : TextView(context) {
        private val dateSamples = (0..9).map { "%04d/%02d/%02d".format(it * 1111, it * 11, it * 11) }
        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            // 四位年份、两位月日的列宽随实际字号计算，短日期也不挤动后面的统计。
            val reserved = kotlin.math.ceil(dateSamples.maxOf { paint.measureText(it) }.toDouble()).toInt() +
                compoundPaddingLeft + compoundPaddingRight
            super.onMeasure(MeasureSpec.makeMeasureSpec(resolveSize(reserved, widthMeasureSpec), MeasureSpec.EXACTLY),
                heightMeasureSpec)
        }
    }.apply {
        textSize = 13f
        setSingleLine(true)
        setTextColor(ContextCompat.getColor(context, R.color.on_surface_muted))
    }
    private fun lessonCountLabel() = TextView(context).apply {
        textSize = 12f
        setSingleLine(true)
        setTextColor(ContextCompat.getColor(context, R.color.on_surface_muted))
        // 为两位节次数预留宽度，避免新旧层收尾时挤动日期行。
        minWidth = kotlin.math.ceil((paint.measureText("· 共  节") +
            (0..9).maxOf { paint.measureText(it.toString()) } * 2).toDouble()).toInt()
        visibility = GONE
    }
    private val lessonCount = lessonCountLabel()
    private val previousLessonCount = lessonCountLabel().apply {
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }
    private val countBlend = Paint().apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.ADD) }
    private val lessonCountHost = object : FrameLayout(context) {
        // 普通 SRC_OVER 叠加在中点只有 75% 覆盖率。仅在这块文字区域内相加，
        // 让不变的字形保持原亮度；静止时直接绘制，不保留额外合成层。
        override fun dispatchDraw(canvas: Canvas) {
            if (previousLessonCount.visibility != VISIBLE) { super.dispatchDraw(canvas); return }
            val layer = canvas.saveLayer(0f, 0f, width.toFloat(), height.toFloat(), null)
            try { super.dispatchDraw(canvas) } finally { canvas.restoreToCount(layer) }
        }
        override fun drawChild(canvas: Canvas, child: View, drawingTime: Long): Boolean {
            if (child !== lessonCount || previousLessonCount.visibility != VISIBLE)
                return super.drawChild(canvas, child, drawingTime)
            val layer = canvas.saveLayer(0f, 0f, width.toFloat(), height.toFloat(), countBlend)
            return try { super.drawChild(canvas, child, drawingTime) } finally { canvas.restoreToCount(layer) }
        }
    }.apply {
        visibility = GONE
        addView(previousLessonCount, LayoutParams(-2, -2))
        addView(lessonCount, LayoutParams(-2, -2))
    }
    private var lessonCountValue: Int? = null
    private var lessonCountAnimator: ValueAnimator? = null
    private val semesterChip = TextView(context).apply {
        textSize = 12f
        gravity = Gravity.CENTER_VERTICAL or Gravity.END
        setTextColor(ContextCompat.getColor(context, R.color.accent))
        setPaddingRelative(Glass.dp(context, 12), Glass.dp(context, 8), Glass.dp(context, 10), Glass.dp(context, 8))
        background = ContextCompat.getDrawable(context, R.drawable.glow_row)
        setOnDialogClickListener { performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY); chooseSemester() }
        AnchoredTouch.installGlow(this)
    }
    private val pager = WeekPager(context)
    private val fabHolder = DockActionHost(context).apply {
        visibility = GONE
        clipChildren = false
        clipToPadding = false
        alpha = 0f
    }
    private val fab: android.view.ViewGroup = Glass.dockButton(context)
    private val fabLabel = TextView(context).apply {
        text = "本周"; textSize = 14f; gravity = Gravity.CENTER
        setTextColor(GlassMaterial.floatingLabelColor(context))
        setTypeface(typeface, Typeface.BOLD)
    }
    private var fabShown = false
    private val refreshAction = DockRefreshButton(context, "刷新课表", refreshControl = true) { refreshFromPortal() }
    private var refreshOffsetAnimator: ValueAnimator? = null
    private var refreshOffsetTarget = 0f
    private val refreshFeedback by lazy { RefreshFeedback(context, column) }
    private var manualRefreshSemester: String? = null
    internal val hasManualRefreshFeedback: Boolean get() = manualRefreshSemester != null
    private val syncObserver = object : cn.wyu.timetable.sync.SyncEngine.Listener {
        override fun onRunningChanged(running: Boolean) { refreshAction.setBusy(AppCore.syncEngine.isRunning) }
        override fun onProgress(stage: String) { if (manualRefreshSemester != null) refreshFeedback.contentDescription = stage }
        override fun onDone(semester: String, message: String) {
            if (manualRefreshSemester == semester) {
                manualRefreshSemester = null
                refreshFeedback.show("课表已更新", false)
            }
        }
        override fun onFailed(message: String) {
            if (manualRefreshSemester != null) {
                manualRefreshSemester = null
                refreshFeedback.show(message, false, false)
            }
        }
        override fun onReLoginNeeded(username: String) = onFailed("登录已失效，请到设置重新登录")
    }

    private fun refreshFromPortal() {
        if (AppCore.syncEngine.isRunning) return
        if (AppCore.account.get() == null) { refreshFeedback.show("请先到设置登录教务系统", false, false); return }
        val code = semester.ifBlank { prefs.selectedSemester.ifBlank { defaultSemesterCode() } }
        manualRefreshSemester = code
        if (AppCore.syncEngine.syncSemester(code, repo.semesterLabel(code) ?: code, replaceLocal = true, refreshExams = true)) {
            refreshAction.setBusy(true); refreshFeedback.show("正在更新课表", true)
        } else {
            manualRefreshSemester = null
        }
    }
    private val scrollStop = Runnable { onScrolling?.invoke(false) }
    init {
        addView(column, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        gridScroll.addView(gridContent, android.widget.FrameLayout.LayoutParams(
            android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
            android.widget.FrameLayout.LayoutParams.WRAP_CONTENT
        ))
        val header = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(Glass.dp(context, 20), Glass.dp(context, 14), Glass.dp(context, 20), Glass.dp(context, 8))
        }
        val titles = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = ContextCompat.getDrawable(context, R.drawable.glow_row)
            setPadding(Glass.dp(context, 10), Glass.dp(context, 8), Glass.dp(context, 10), Glass.dp(context, 8))
            setOnDialogClickListener { performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY); chooseWeek() }
            AnchoredTouch.installGlow(this)
        }
        titles.addView(weekLine)
        titles.addView(TagFlowLayout(context).apply {
            addView(dateLine)
            addView(lessonCountHost)
        })
        // 两侧分别约束宽度，大字体下换行展示，避免学期标题被周次挤出。
        header.addView(titles, LinearLayout.LayoutParams(
            0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        header.addView(semesterChip, LinearLayout.LayoutParams(
            0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        val headerShell = FrameLayout(context).apply {
            clipChildren = false
            addView(header, FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT))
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
        weekdayHost.setOnTouchListener { _, event -> handleWeekdayTouch(event) }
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
            onCourse = { course, origin -> handleCourseTap(course, origin) },
            onEmpty = { day, period, origin -> handleEmptyTap(day, period, origin) },
            onConflict = { course -> handleConflictTap(course) }
        )
        // 分页动画完成前刷新数据不能重置位置。
        pager.onWeekSettled = { delta -> setViewed(viewedWeek + delta, recenter = false) }
        pager.onJumpCancelled = { refresh(recenter = false) }
        val fabSize = Glass.dp(context, 60)
        addView(fabHolder, LayoutParams(fabSize, fabSize).apply {
            gravity = Gravity.BOTTOM or Gravity.END
            setMargins(0, 0, Glass.dp(context, 12), Glass.dp(context, 64))
        })
        fabHolder.addView(fab, FrameLayout.LayoutParams(fabSize, fabSize))
        fab.addView(fabLabel, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        // 容器保持固定，只变形内部液滴。
        clipChildren = false
        clipToPadding = false
        refreshFabMaterial()
        AnchoredTouch.install(fab, cornerDp = 30, pull = fabPull, onMotion = ::applyFabMotion)
        fab.setOnClickListener {
            fab.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY)
            returnToCurrentWeek()
        }
        // 绑定页面内容作为采样源，避免递归采样按钮。
        Glass.bind(fab, column)
        addView(refreshAction, LayoutParams(fabSize, fabSize, Gravity.BOTTOM or Gravity.END).apply {
            bottomMargin = Glass.dp(context, 14); rightMargin = Glass.dp(context, 12)
        })
        refreshAction.bind(column)
        addView(refreshFeedback, LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
            bottomMargin = Glass.dp(context, 82); marginStart = Glass.dp(context, 20); marginEnd = Glass.dp(context, 20)
        })
    }

    private fun ensureVerticalDragRange() {
        if (gridScroll.height == 0 || pager.height == 0) return
        val available = gridScroll.height
        val minimum = available + Glass.dp(context, 24)
        if (gridContent.minimumHeight != minimum) gridContent.minimumHeight = minimum
        val basePadding = dockPlacement?.contentBottomPadding(2, Glass.dp(context, 72), Glass.dp(context, 4)) ?: Glass.dp(context, 146)
        val extra = (available - pager.height - basePadding + Glass.dp(context, 24)).coerceAtLeast(0)
        val desired = basePadding + extra
        if (gridContent.paddingBottom != desired) {
            gridContent.setPadding(0, 0, 0, desired)
        }
    }

    private var dockPlacement: DockPlacement? = null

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
        if (pending.snapshot.week == viewedWeek) {
            applySnapshot(pending.snapshot, pending.recenter, pending.animateConflict, pending.animateUpdate)
        }
    }

    fun retheme(fraction: Float, startNight: Boolean, endNight: Boolean) {
        refreshAction.retheme(fraction, startNight, endNight)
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
        lessonCount.setTextColor(color(R.color.on_surface_muted))
        previousLessonCount.setTextColor(color(R.color.on_surface_muted))
        semesterChip.setTextColor(color(R.color.accent))
        fabLabel.setTextColor(GlassMaterial.floatingLabelColor(context,
            (if (startNight) 1f - fraction else 0f) + (if (endNight) fraction else 0f)))
        (fab as? com.qmdeve.liquidglass.widget.LiquidGlassView)?.let {
            GlassMaterial.rethemeDockButton(it, color(R.color.app_bg), fraction, startNight, endNight)
        }
    }

    private fun refreshFabMaterial() {
        (fab as? com.qmdeve.liquidglass.widget.LiquidGlassView)?.let {
            GlassMaterial.applyDockButton(it, context)
        }
    }

    private fun applyFabMotion(speedDp: Float) {
        (fab as? com.qmdeve.liquidglass.widget.LiquidGlassView)?.let {
            GlassMaterial.applyInteractiveMotion(it, GlassMaterial.Tier.BASE, context, speedDp)
        }
    }

    fun enter() {
        refreshFabMaterial()
        refreshExecutor.execute {
            val warmed = runCatching { prewarmed?.get() }.getOrNull()
                ?.takeIf { it.capturedDate == LocalDate.now(ZoneId.of("Asia/Shanghai")) }
            prewarmed = null
            val selectedSemester = prefs.selectedSemester.ifEmpty { defaultSemesterCode() }
            val savedWeek = prefs.lastWeek(selectedSemester)
            val initialWeek = if (savedWeek > 0) savedWeek
                else warmed?.takeIf { it.semester == selectedSemester }?.week ?: currentWeek(selectedSemester) ?: 1
            val snapshot = if (warmed?.semester == selectedSemester && warmed.week == initialWeek) warmed.snapshot
                else runCatching { loadSnapshot(selectedSemester, initialWeek) }.getOrNull()
            post {
                // 首屏读取期间已选择其他学期时，由最新的选择完成首屏。
                if (semester.isNotBlank()) return@post
                semester = selectedSemester
                viewedWeek = initialWeek
                if (snapshot != null) applySnapshot(snapshot, recenter = true, animateConflict = false)
                else refresh()
            }
        }
    }

    /** 设置页指定学期后同步更新当前页面实例，避免仍显示原学期。 */
    fun selectSemester(code: String) {
        if (code.isBlank() || semester == code) return
        semester = code
        prefs.selectedSemester = code
        viewedWeek = prefs.lastWeek(code).takeIf { it > 0 } ?: 1
        animatePickedWeek = false
        pendingSnapshot = null
        refreshGeneration.incrementAndGet()
        pager.reset()
        refresh()
        onDataChanged?.invoke()
    }

    /** 刷新课表；滑动动画完成后可保持当前位置。 */
    fun refresh(recenter: Boolean = true, animateConflict: Boolean = false, animateUpdate: Boolean = false) {
        val requestedSemester = semester
        if (requestedSemester.isBlank()) return
        val requestedWeek = viewedWeek
        val showUpdate = animateUpdate && hostActive
        val generation = refreshGeneration.incrementAndGet()
        refreshExecutor.execute {
            if (generation != refreshGeneration.get()) return@execute
            val snapshot = runCatching { loadSnapshot(requestedSemester, requestedWeek) }.getOrNull() ?: return@execute
            post {
                if (generation != refreshGeneration.get() || semester != requestedSemester ||
                    viewedWeek != requestedWeek) return@post
                if (pager.isMoving) {
                    pendingSnapshot = PendingSnapshot(snapshot, recenter, animateConflict, showUpdate)
                } else {
                    applySnapshot(snapshot, recenter, animateConflict, showUpdate)
                }
            }
        }
    }

    private fun loadSnapshot(requestedSemester: String, requestedWeek: Int): GridSnapshot =
        snapshotFor(repo, requestedSemester, requestedWeek)

    private fun handleWeekdayTouch(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                clearHeaderLongPress()
                headerLongPressed = false
                headerDownX = event.x
                headerDownY = event.y
                val day = weekdayHeaders[1].headerDayAt(event.x)
                val date = day?.let { headerDates[1][it] }
                headerTapDate = if (!pager.isMoving) date?.let(WeekMath::parseDate) else null
                if (date != null && WeekMath.parseDate(date) != null && !pager.isMoving) {
                    val action = Runnable { if (!pager.isMoving) {
                        headerLongPressed = true
                        headerTapDate = null
                        weekdayHost.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
                        val header = weekdayHeaders[1]
                        val origin = DialogOrigin(header) {
                            if (header === weekdayHeaders[1] && headerDates[1][day] == date)
                                day?.let(header::headerDayBounds) else null
                        }.withRoundness(0f)
                        DialogOrigin.withOrigin(origin) { chooseSwapDate(date) }
                    } }
                    headerLongPress = action
                    weekdayHost.postDelayed(action, ViewConfiguration.getLongPressTimeout().toLong())
                }
            }
            MotionEvent.ACTION_MOVE -> if (kotlin.math.hypot(event.x - headerDownX, event.y - headerDownY) > headerSlop) {
                clearHeaderLongPress()
                headerTapDate = null
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> clearHeaderLongPress()
        }
        if (headerLongPressed) {
            if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL)
                headerLongPressed = false
            return true
        }
        if (event.actionMasked == MotionEvent.ACTION_UP) {
            val date = headerTapDate
            headerTapDate = null
            if (date != null && !pager.isMoving) {
                pager.handleHeaderTouch(event)
                weekdayHost.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY)
                onOpenAgenda?.invoke(date)
                return true
            }
        }
        if (event.actionMasked == MotionEvent.ACTION_CANCEL) headerTapDate = null
        return pager.handleHeaderTouch(event)
    }

    private fun clearHeaderLongPress() {
        headerLongPress?.let(weekdayHost::removeCallbacks)
        headerLongPress = null
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow(); AppCore.syncEngine.addObserver(syncObserver)
        refreshAction.setBusy(AppCore.syncEngine.isRunning)
        updateActionOffsets(fabShown, animate = false)
    }

    override fun onDetachedFromWindow() {
        AppCore.syncEngine.removeObserver(syncObserver)
        onHostHidden()
        super.onDetachedFromWindow()
    }

    fun onHostResume() { hostActive = true }

    fun onHostPause() {
        hostActive = false
        finishContentTransition()
        finishLessonCount()
    }

    fun onHostHidden() {
        onHostPause()
        clearHeaderLongPress()
        headerTapDate = null
        removeCallbacks(scrollStop)
        pager.reset()
        setFabVisible(fabShown, animate = false)
    }

    private fun chooseSwapDate(source: String) {
        val partner = AppCore.daySwaps.load().partner(source)
        if (partner == null) {
            showSwapPicker(source)
        } else {
            showDialog(GlassDialog.showList(context as Activity, "$source 已与 $partner 调换",
                listOf("更换调换日期", "取消调换")) { choice ->
                if (choice == 0) showSwapPicker(source)
                else refreshExecutor.execute {
                    AppCore.daySwaps.save(AppCore.daySwaps.load().remove(source))
                    post { refresh(); onDataChanged?.invoke() }
                }
            })
        }
    }

    private fun showSwapPicker(source: String) {
        val picker = CalendarDatePicker(context, LocalDate.parse(source))
        showDialog(GlassDialog.show(context as Activity, "与哪一天调换课表", content = picker,
            positive = "调换", onPositive = {
                val target = picker.selectedDate.toString()
                val selectedSemester = semester
                val selectedWeek = viewedWeek
                refreshExecutor.execute {
                    val monday = WeekMath.parseDate(repo.dateForWeekDay(selectedSemester, selectedWeek, 1))
                    val calendarWeek = monday?.let {
                        selectedWeek + ChronoUnit.WEEKS.between(it, LocalDate.parse(target).minusDays(
                            (LocalDate.parse(target).dayOfWeek.value - 1).toLong())).toInt()
                    }
                    val targetWeek = repo.datesByWeek(selectedSemester).entries
                        .firstOrNull { dates -> dates.value.any { it.toString() == target } }?.key
                        ?: calendarWeek
                    val current = AppCore.daySwaps.load()
                    val base = current.remove(source)
                    val error = when {
                        target == source -> "请选择不同的日期"
                        targetWeek == null || targetWeek !in 1..WeekMath.MAX_WEEK -> "目标日期不在当前学期的课表范围内"
                        base.partner(target) != null -> "该日期已有调换，请先取消原有调换"
                        else -> {
                            if (!repo.hasDisplayedCourseOnDates(selectedSemester, setOf(source, target)))
                                "这两天都没有课，无法调换"
                            else null
                        }
                    }
                    if (error == null) AppCore.daySwaps.save(base.add(source, target) ?: base)
                    post {
                        if (error != null) Toast.makeText(context, error, Toast.LENGTH_SHORT).show()
                        else { refresh(); onDataChanged?.invoke() }
                    }
                }
            }, maxHeightRatio = 0.92f))
    }

    private fun applySnapshot(snapshot: GridSnapshot, recenter: Boolean, animateConflict: Boolean, animateUpdate: Boolean = false) {
        val firstSnapshot = displayedSemester.isBlank()
        // 切回缓存页仍核对后台数据，但相同内容不重设文字、颜色和三页表头。
        // 强制回中、冲突切换与跨学期操作继续走完整应用流程。
        if (!recenter && !animateConflict && displayedSemester == semester && snapshot == appliedSnapshot) return
        val kind = when {
            displayedSemester.isBlank() -> null
            displayedSemester != semester -> ContentTransition.SEMESTER
            animatePickedWeek && displayedWeek != snapshot.week -> ContentTransition.WEEK
            else -> null
        }
        val direction = (snapshot.week - displayedWeek).coerceIn(-1, 1)
        val showUpdate = animateUpdate && hostActive && isShown && kind == null && switchAnimator == null &&
            displayedWeek == snapshot.week && appliedSnapshot?.let { weekContentChanged(it, snapshot) } == true
        val overlay = if (kind != null) prepareContentTransition() else null
        if (recenter) pager.reset()
        pager.reloadColors()
        semesterChip.text = snapshot.semesterLabel + " ▾"
        val sharedColorSlots = CourseColorSlots.assign(
            (snapshot.previous + snapshot.current + snapshot.next).map { it.name },
            CourseColorSlots.DEFAULT_PALETTE_SIZE,
            colorSlotsBySemester[semester].orEmpty()
        )
        colorSlotsBySemester[semester] = sharedColorSlots
        pager.currentGrid.setCourses(
            snapshot.current, animateConflict = animateConflict, colorScope = semester,
            sharedColorSlots = sharedColorSlots
        )
        pager.previousGrid.setCourses(snapshot.previous, colorScope = semester,
            sharedColorSlots = sharedColorSlots)
        pager.nextGrid.setCourses(snapshot.next, colorScope = semester,
            sharedColorSlots = sharedColorSlots)
        pager.setWeekDates(snapshot.previousDates, snapshot.currentDates, snapshot.nextDates)
        currentTeachingWeek = snapshot.currentWeek
        headerDates = arrayOf(snapshot.previousDates, snapshot.currentDates, snapshot.nextDates)
        val agendaMarkers = AgendaBadge.markers(context, snapshot.agendaMarkers)
        weekdayHeaders.forEachIndexed { index, header ->
            header.setWeekDates(headerDates[index])
            header.setAgendaMarkers(agendaMarkers)
        }
        pager.visibilityOfNeighbours(previous = viewedWeek > 1, next = viewedWeek < WeekMath.MAX_WEEK)
        weekdayHeaders[0].visibility = if (viewedWeek > 1) View.VISIBLE else View.INVISIBLE
        weekdayHeaders[2].visibility = if (viewedWeek < WeekMath.MAX_WEEK) View.VISIBLE else View.INVISIBLE
        pager.neighboursReady()
        val today = LocalDate.now(ZoneId.of("Asia/Shanghai"))
        val isCurrentWeek = viewedWeek == snapshot.currentWeek
        applyTodayHighlight(snapshot.currentWeek, today.dayOfWeek.value)
        setFabVisible(snapshot.currentWeek != null && !isCurrentWeek, animate = hostActive)
        weekLine.text = if (isCurrentWeek) "第 $viewedWeek 周 ${weekdayName(today.dayOfWeek.value)}"
        else "第 $viewedWeek 周 （非本周）"
        val shown = snapshot.firstDate
        dateLine.text = shown?.let { "%d/%d/%d".format(it.year, it.monthValue, it.dayOfMonth) } ?: ""
        updateLessonCount()
        displayedSemester = semester
        displayedWeek = snapshot.week
        appliedSnapshot = snapshot
        animatePickedWeek = false
        if (overlay != null && kind != null) animateContentTransition(overlay, kind, direction)
        if (firstSnapshot) initialReveal.reveal(animate = hostActive && isShown)
        if (showUpdate) {
            initialReveal.finish()
            refreshTransition.revealUpdate()
        }
        onFirstSnapshot?.also { onFirstSnapshot = null; it() }
    }

    private fun weekContentChanged(before: GridSnapshot, after: GridSnapshot): Boolean {
        if (before.currentDates != after.currentDates || before.firstDate != after.firstDate ||
            before.currentDates.values.any { before.agendaMarkers[it] != after.agendaMarkers[it] }) return true
        // 同步重建的行号和详情字段不改变周视图中的课卡。
        fun card(course: cn.wyu.timetable.Course) = course.copy(sourceId = 0, rawText = "", courseType = "",
            courseSequence = "", assessmentMethod = "")
        return before.current != after.current && before.current.map(::card) != after.current.map(::card)
    }

    /** 快照只包含原生课表内容；底栏和液滴继续实时采样，不重建玻璃渲染器。 */
    private fun prepareContentTransition(): ImageView? {
        finishContentTransition()
        if (displayedSemester.isBlank() || !isShown || column.width == 0 || column.height == 0 ||
            !ValueAnimator.areAnimatorsEnabled()) return null
        val bitmap = runCatching {
            Bitmap.createBitmap(column.width, column.height, Bitmap.Config.ARGB_8888).also {
                it.eraseColor(ContextCompat.getColor(context, R.color.app_bg))
                column.draw(Canvas(it))
            }
        }.getOrNull() ?: return null
        return ImageView(context).apply {
            setImageBitmap(bitmap)
            scaleType = ImageView.ScaleType.FIT_XY
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            addView(this, indexOfChild(column) + 1, LayoutParams(column.width, column.height).apply {
                leftMargin = column.left
                topMargin = column.top
            })
            switchOverlay = this
        }
    }

    private fun animateContentTransition(overlay: ImageView, kind: ContentTransition, direction: Int) {
        val zoom = kind == ContentTransition.SEMESTER
        val travel = Glass.dp(context, 16).toFloat() * direction
        column.pivotX = column.width / 2f
        column.pivotY = column.height * 0.35f
        overlay.pivotX = column.pivotX
        overlay.pivotY = column.pivotY
        column.translationX = if (zoom) 0f else travel
        column.scaleX = if (zoom) 0.975f else 1f
        column.scaleY = column.scaleX
        column.alpha = 0.9f
        val transition = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = if (zoom) 280L else 240L
            interpolator = android.view.animation.DecelerateInterpolator(1.4f)
            addUpdateListener {
                val fraction = it.animatedValue as Float
                column.translationX = if (zoom) 0f else travel * (1f - fraction)
                column.scaleX = if (zoom) 0.975f + 0.025f * fraction else 1f
                column.scaleY = column.scaleX
                column.alpha = 0.9f + 0.1f * fraction
                overlay.translationX = if (zoom) 0f else -travel * fraction
                overlay.scaleX = if (zoom) 1f + 0.025f * fraction else 1f
                overlay.scaleY = overlay.scaleX
                overlay.alpha = 1f - fraction
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    if (switchAnimator === animation) finishContentTransition()
                }
            })
        }
        switchAnimator = transition
        transition.start()
    }

    private fun finishContentTransition() {
        initialReveal.finish()
        refreshTransition.finish()
        val running = switchAnimator
        switchAnimator = null
        running?.cancel()
        switchOverlay?.let { removeView(it); it.setImageDrawable(null) }
        switchOverlay = null
        column.alpha = 1f
        column.translationX = 0f
        column.scaleX = 1f
        column.scaleY = 1f
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN && (switchAnimator != null || refreshTransition.isRunning)) finishContentTransition()
        return super.dispatchTouchEvent(event)
    }

    private fun handleCourseTap(course: cn.wyu.timetable.Course, origin: DialogOrigin) {
        if (!claimTap()) return
        val selectedSemester = semester
        val selectedWeek = viewedWeek
        refreshExecutor.execute {
            val stored = repo.find(course.sourceId)?.takeIf { it.semester == selectedSemester } ?: return@execute
            post {
                if (semester != selectedSemester) return@post
                showDialog(CourseEditDialog.create(context as Activity, selectedSemester, stored, defaultWeek = selectedWeek,
                    displayedDate = WeekMath.parseDate(course.date), origin = origin) {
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

    private fun handleEmptyTap(day: Int, period: Int, origin: DialogOrigin) {
        if (!claimTap()) return
        showDialog(
            CourseEditDialog.create(
                context as Activity, semester, null,
                presetDay = day, presetPeriod = period, defaultWeek = viewedWeek,
                displayedDate = headerDates[1][day]?.let(WeekMath::parseDate), origin = origin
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
        GlassDialog.onDismissed(dialog) { if (openDialog === dialog) openDialog = null }
    }

    /** 将按钮放到底栏同一行并对齐中心。 */
    internal fun alignWithDock(placement: DockPlacement) {
        if (dockPlacement == placement) return
        dockPlacement = placement
        refreshAction.alignWithDock(placement)
        val params = fabHolder.layoutParams as LayoutParams
        val left = if (placement.rtl) placement.actionEndMargin else 0
        val right = if (placement.rtl) 0 else placement.actionEndMargin
        if (params.leftMargin != left || params.rightMargin != right || params.bottomMargin != placement.actionBottomMargin) {
            fabHolder.updateLayoutParams<LayoutParams> {
                gravity = Gravity.BOTTOM or Gravity.END
                setMargins(left, 0, right, placement.actionBottomMargin)
            }
        }
        // 在滚动内容中预留底栏区域。
        if (gridScroll.paddingBottom != 0) gridScroll.setPadding(0, 0, 0, 0)
        val bottom = placement.contentBottomPadding(2, Glass.dp(context, 72), Glass.dp(context, 4))
        if (gridContent.paddingBottom != bottom) {
            gridContent.setPadding(0, 0, 0, bottom)
        }
        gridScroll.post { ensureVerticalDragRange() }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w != oldw || h != oldh) gridScroll.post { ensureVerticalDragRange() }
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
            val snapshot = snapshotFor(repo, selectedSemester, target)
            val cards = snapshot.current
            val dates = snapshot.currentDates
            post {
                if (semester != selectedSemester || viewedWeek != fromWeek) return@post
                currentTeachingWeek = snapshot.currentWeek
                val delta = target - fromWeek
                pager.animateJump(delta) {
                    val targetGrid = if (delta < 0) pager.previousGrid else pager.nextGrid
                    targetGrid.setCourses(cards, colorScope = selectedSemester)
                    targetGrid.setWeekDates(dates)
                    val headerIndex = if (delta < 0) 0 else 2
                    headerDates[headerIndex] = dates
                    weekdayHeaders[headerIndex].setWeekDates(dates)
                    weekdayHeaders[headerIndex].setAgendaMarkers(AgendaBadge.markers(context, snapshot.agendaMarkers))
                    weekdayHeaders[headerIndex].visibility = View.VISIBLE
                    val today = LocalDate.now(ZoneId.of("Asia/Shanghai"))
                    pager.setNeighbourTodayHighlight(today.dayOfWeek.value, delta)
                    weekdayHeaders[headerIndex].setTodayHighlight(today.dayOfWeek.value)
                }
            }
        }
    }

    private fun setViewed(week: Int, recenter: Boolean = true, animateSelection: Boolean = false) {
        if (week !in 1..WeekMath.MAX_WEEK || week == viewedWeek) return
        viewedWeek = week
        animatePickedWeek = animateSelection
        prefs.setLastWeek(semester, week)
        if (recenter) {
            pendingSnapshot = null
            refreshGeneration.incrementAndGet()
            pager.reset()
        } else {
            displayedWeek = week
            val today = LocalDate.now(ZoneId.of("Asia/Shanghai"))
            val isCurrentWeek = viewedWeek == currentTeachingWeek
            weekLine.text = if (isCurrentWeek) "第 $viewedWeek 周 ${weekdayName(today.dayOfWeek.value)}"
            else "第 $viewedWeek 周 （非本周）"
            val shown = if (isCurrentWeek) today else headerDates[1][1]?.let { WeekMath.parseDate(it) }
            dateLine.text = shown?.let { "%d/%d/%d".format(it.year, it.monthValue, it.dayOfMonth) } ?: ""
            updateLessonCount()
            setFabVisible(currentTeachingWeek != null && !isCurrentWeek)
            applyTodayHighlight(currentTeachingWeek, today.dayOfWeek.value)
        }
        refresh(recenter)
    }

    /** 本周按钮沿用液滴的按压、回弹手感，出现和消失不再硬切。 */
    private fun setFabVisible(visible: Boolean, animate: Boolean = true) {
        val play = animate && isAttachedToWindow && isShown && ValueAnimator.areAnimatorsEnabled()
        updateActionOffsets(visible, play)
        if (visible) {
            if (play && fabShown && fabHolder.visibility == VISIBLE) return
            fabShown = true
            fabHolder.animate().cancel()
            fabHolder.visibility = VISIBLE
            if (!play) {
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
        if (!play) {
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

    /** 与日程“+”保持相同的 72dp 让位距离、时长和曲线，移动不重新计算底栏行高。 */
    private fun updateActionOffsets(showThisWeek: Boolean, animate: Boolean = true) {
        val target = if (showThisWeek) -Glass.dp(context, 72).toFloat() else 0f
        if (animate && refreshOffsetAnimator != null && refreshOffsetTarget == target) return
        refreshOffsetTarget = target
        val previous = refreshOffsetAnimator; refreshOffsetAnimator = null; previous?.cancel()
        fun apply(value: Float) {
            refreshAction.translationY = value
        }
        if (!animate || !isAttachedToWindow || !isShown || !ValueAnimator.areAnimatorsEnabled() || refreshAction.translationY == target) {
            apply(target); return
        }
        refreshOffsetAnimator = ValueAnimator.ofFloat(refreshAction.translationY, target).apply {
            duration = 300L
            interpolator = DecelerateInterpolator(1.5f)
            addUpdateListener { apply(it.animatedValue as Float) }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    if (refreshOffsetAnimator === animation) { refreshOffsetAnimator = null; apply(target) }
                }
            })
            start()
        }
    }

    private fun resetFabTransform() {
        fabHolder.alpha = 1f
        fabHolder.scaleX = 1f
        fabHolder.scaleY = 1f
        fabHolder.translationY = 0f
        fabPull.reset()
    }

    private fun updateLessonCount() {
        val count = pager.currentGrid.lessonCount
        if (lessonCountValue == count) return
        val animate = hostActive && lessonCountValue != null && lessonCount.isLaidOut && isShown && ValueAnimator.areAnimatorsEnabled()
        lessonCountValue = count
        // 连续切周沿用正在进行的交叠，只更新目标文字，避免透明度反复归零。
        if (lessonCountAnimator != null) { lessonCount.text = "· 共 $count 节"; return }
        lessonCountHost.visibility = VISIBLE
        lessonCount.visibility = VISIBLE
        if (!animate) { finishLessonCount(); return }
        previousLessonCount.text = lessonCount.text
        previousLessonCount.alpha = 1f
        previousLessonCount.visibility = VISIBLE
        lessonCount.text = "· 共 $count 节"
        lessonCount.alpha = 0f
        val transition = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 180L
            addUpdateListener {
                val fraction = it.animatedValue as Float
                previousLessonCount.alpha = 1f - fraction
                lessonCount.alpha = fraction
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    if (lessonCountAnimator === animation) finishLessonCount()
                }
            })
        }
        lessonCountAnimator = transition
        transition.start()
    }

    private fun finishLessonCount() {
        val previous = lessonCountAnimator
        lessonCountAnimator = null
        previous?.cancel()
        lessonCountValue?.let { lessonCount.text = "· 共 $it 节" }
        lessonCount.alpha = 1f
        previousLessonCount.visibility = GONE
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
                setViewed(options[index], animateSelection = true)
            }
        )
    }

    private fun chooseSemester() {
        val origin = DialogOrigin.current
        refreshExecutor.execute {
            val list = repo.semestersWithData()
            post {
                if (list.isEmpty()) {
                    Toast.makeText(
                        context, "还没有已同步的学期，请到设置页登录后同步", Toast.LENGTH_SHORT
                    ).show()
                    return@post
                }
                showDialog(
                    GlassDialog.showList(
                        context as Activity, "选择学期",
                        list.map { it.label.ifBlank { it.code } }, origin = origin
                    ) { index ->
                        val info = list[index]
                        selectSemester(info.code)
                    }
                )
            }
        }
    }

    private fun defaultSemesterCode(): String {
        return WeekMath.defaultSemesterCode(LocalDate.now(ZoneId.of("Asia/Shanghai")))
    }
}
