package cn.wyu.timetable.ui.timetable

import cn.wyu.timetable.ui.academic.DataValueText
import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Picture
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Typeface
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.core.text.buildSpannedString
import androidx.core.text.scale
import androidx.core.view.updateLayoutParams
import cn.wyu.timetable.AppCore
import cn.wyu.timetable.R
import cn.wyu.timetable.data.DaySwapEditor.Rejection
import cn.wyu.timetable.data.TimetableWeekSnapshot
import cn.wyu.timetable.net.DefaultTimetablePosition
import cn.wyu.timetable.net.WeekMath
import cn.wyu.timetable.ui.AgendaBadge
import cn.wyu.timetable.ui.AnchoredTouch
import cn.wyu.timetable.ui.AppScrollView
import cn.wyu.timetable.ui.dialog.CalendarDatePicker
import cn.wyu.timetable.ui.dialog.DialogOrigin
import cn.wyu.timetable.ui.DockActionHost
import cn.wyu.timetable.ui.DockPlacement
import cn.wyu.timetable.ui.DockRefreshButton
import cn.wyu.timetable.ui.DockReturnButtonMotion
import cn.wyu.timetable.ui.Glass
import cn.wyu.timetable.ui.dialog.GlassDialog
import cn.wyu.timetable.ui.GlassMaterial
import cn.wyu.timetable.ui.GlassSceneColumn
import cn.wyu.timetable.ui.InitialContentReveal
import cn.wyu.timetable.ui.feedback.RefreshFeedback
import cn.wyu.timetable.ui.SurfaceOpacity
import cn.wyu.timetable.ui.WrappingRow
import cn.wyu.timetable.ui.ThemePalette
import cn.wyu.timetable.ui.dialog.setOnDialogClickListener
import cn.wyu.timetable.ui.setAppTextSize
import cn.wyu.timetable.ui.feedback.localWriteFailure
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import cn.wyu.timetable.concurrent.AppExecutors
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

    var onDataChanged: ((Boolean) -> Unit)? = null
    var onSemesterSelected: (() -> Unit)? = null
    var onOpenAgenda: ((LocalDate) -> Unit)? = null
    /** 首屏课表真正绘制之后才启动组件和提醒的全量读取。 */
    var onFirstSnapshot: (() -> Unit)? = null

    /** 课表滚动时降低底栏玻璃强度。 */
    var onScrolling: ((Boolean) -> Unit)? = null

    private data class BootSnapshot(val semester: String, val snapshot: TimetableWeekSnapshot, val capturedDate: LocalDate)

    companion object {
        private val warmExecutor = AppExecutors.single("timetable-prewarm")
        @Volatile private var prewarmed: java.util.concurrent.Future<BootSnapshot>? = null

        fun discardPrewarm() { prewarmed?.cancel(false); prewarmed = null }

        /** 页面创建期间并行读取本地课表；不等待网络同步。 */
        fun prewarm() {
            prewarmed = warmExecutor.submit<BootSnapshot> {
                val reader = AppCore.timetableWeeks
                val today = LocalDate.now(ZoneId.of("Asia/Shanghai"))
                val position = reader.defaultPosition(today)
                BootSnapshot(position.semester, reader.load(position.semester, position.week, today = today), today)
            }
        }
    }

    private val repo = AppCore.courses
    private val weekReader = AppCore.timetableWeeks
    private val prefs = AppCore.prefs
    private var semester = ""
    private var displayedSemester = ""
    private var displayedWeek = 0
    private var hostActive = true
    private var animatePickedWeek = false
    private enum class ContentTransition { SEMESTER, WEEK }
    private var switchAnimator: ValueAnimator? = null
    private var switchOverlay: View? = null
    private var viewedWeek = 1
    private var needsInitialWeek = false
    private var openDialog: Dialog? = null
    private val editorTapGate = EditorTapGate()
    private val refreshExecutor = AppExecutors.single("timetable-refresh")
    private val conflictExecutor = AppExecutors.single("course-conflicts")
    private val refreshGeneration = AtomicLong()
    private val conflictPending = AtomicBoolean(false)
    private val themePalette = ThemePalette(context)
    private data class PendingSnapshot(val generation: Long, val snapshot: TimetableWeekSnapshot, val recenter: Boolean,
        val animateConflict: Boolean, val animateUpdate: Boolean, val moves: Map<Long, String>)
    private val moveDestinations = linkedSetOf<String>()
    private var pendingSnapshot: PendingSnapshot? = null
    private data class PreparedJump(val semester: String, val generation: Long, val snapshot: TimetableWeekSnapshot)
    private var preparedJump: PreparedJump? = null
    private var appliedSnapshot: TimetableWeekSnapshot? = null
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
        setBackgroundColor(ContextCompat.getColor(context, R.color.timetable_header_surface))
    }
    private val weekdayHint = TextView(context).apply {
        text = "点日期看日程 · 长按日期调换课表"
        setAppTextSize(10.5f)
        gravity = Gravity.CENTER_HORIZONTAL
        setTextColor(ContextCompat.getColor(context, R.color.timetable_header_hint))
        setPaddingRelative(Glass.dp(context, 30), 0, Glass.dp(context, 30), Glass.dp(context, 6))
    }
    private var weekdayHeaders = arrayOf(
        cn.wyu.timetable.ui.timetable.TimetableGridView(context).apply { headerOnly = true },
        cn.wyu.timetable.ui.timetable.TimetableGridView(context).apply { headerOnly = true },
        cn.wyu.timetable.ui.timetable.TimetableGridView(context).apply { headerOnly = true }
    )
    private val fabPull by lazy { GlassMaterial.dockActionPull(fab) }

    // 表头、网格与切换快照共用视口，顶部固定栏由外层布局独立测量。
    private val timetableViewport = FrameLayout(context)
    private val column = GlassSceneColumn(context).apply {
        orientation = LinearLayout.VERTICAL
    }
    private val initialReveal = InitialContentReveal(column)
    private var verticalScrolling = false
    private var gridTouched = false
    private val gridScroll = object : AppScrollView(context) {
        override fun dispatchTouchEvent(event: MotionEvent): Boolean {
            if (event.actionMasked == MotionEvent.ACTION_DOWN) gridTouched = true
            val handled = super.dispatchTouchEvent(event)
            if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) {
                gridTouched = false
                if (verticalScrolling) scheduleScrollStop()
            }
            return handled
        }
    }
    private val fixedHeader = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setBackgroundColor(ContextCompat.getColor(context, R.color.app_bg))
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }
    private var highlightDate: LocalDate? = null
    private val weekLine = DataValueText(context).apply {
        setAppTextSize(21f)
        setTextColor(ContextCompat.getColor(context, R.color.on_surface))
        setTypeface(typeface, android.graphics.Typeface.BOLD)
    }
    private val dateLine = object : DataValueText(context) {
        private val dateSamples = (0..9).map { "%04d/%02d/%02d".format(it * 1111, it * 11, it * 11) }
        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            // 四位年份、两位月日的列宽随实际字号计算，短日期也不挤动后面的统计。
            val reserved = kotlin.math.ceil(dateSamples.maxOf { paint.measureText(it) }.toDouble()).toInt() +
                compoundPaddingLeft + compoundPaddingRight
            super.onMeasure(MeasureSpec.makeMeasureSpec(resolveSize(reserved, widthMeasureSpec), MeasureSpec.EXACTLY),
                heightMeasureSpec)
        }
    }.apply {
        setAppTextSize(13f)
        setSingleLine(true)
        setTextColor(ContextCompat.getColor(context, R.color.on_surface_muted))
    }
    private fun lessonCountLabel() = TextView(context).apply {
        setAppTextSize(12f)
        setSingleLine(true)
        setTextColor(ContextCompat.getColor(context, R.color.on_surface_muted))
        gravity = Gravity.CENTER
        visibility = GONE
    }
    private val lessonCountPrefix = lessonCountLabel().apply { text = "· 共 " }
    private val lessonCountSuffix = lessonCountLabel().apply { text = " 节" }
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
        val digits = kotlin.math.ceil((0..9).maxOf { lessonCount.paint.measureText(it.toString()) } * 2.0).toInt() + 1
        addView(previousLessonCount, LayoutParams(digits, -2))
        addView(lessonCount, LayoutParams(digits, -2))
    }
    private val lessonCountRow = LinearLayout(context).apply {
        gravity = Gravity.CENTER_VERTICAL
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
        visibility = GONE
        addView(lessonCountPrefix)
        addView(lessonCountHost)
        addView(lessonCountSuffix)
        lessonCountPrefix.visibility = VISIBLE
        lessonCountSuffix.visibility = VISIBLE
        lessonCountPrefix.importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        lessonCountSuffix.importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        lessonCount.importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }
    private var lessonCountValue: Int? = null
    private var lessonCountAnimator: ValueAnimator? = null
    private val semesterChip = DataValueText(context).apply {
        setAppTextSize(12f)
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
        text = "本周"; setAppTextSize(14f); gravity = Gravity.CENTER
        setTextColor(GlassMaterial.floatingLabelColor(context))
        setTypeface(typeface, Typeface.BOLD)
    }
    private val returnButtonMotion by lazy { DockReturnButtonMotion(fabHolder, fabPull) }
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
        override fun onManualRefreshCancelled(semester: String) {
            if (manualRefreshSemester == semester) {
                manualRefreshSemester = null
                refreshFeedback.show("已取消刷新", false)
            }
        }
        override fun onFailed(message: String) {
            if (manualRefreshSemester != null) {
                manualRefreshSemester = null
                refreshFeedback.show(message, busy = false, success = false,
                    shortMessage = cn.wyu.timetable.ui.feedback.shortFailureMessage(message, "课表刷新失败"),
                    warning = cn.wyu.timetable.ui.feedback.isRefreshWarning(message))
            }
        }
        override fun onReLoginNeeded(username: String) = onFailed("登录已失效，请到设置重新登录")
    }

    private fun refreshFromPortal() {
        if (AppCore.syncEngine.isRunning) return
        if (AppCore.account.get() == null) {
            refreshFeedback.show("请先到设置登录教务系统", busy = false, warning = true)
            return
        }
        val code = semester.ifBlank { prefs.selectedSemester.ifBlank { defaultSemesterCode() } }
        manualRefreshSemester = code
        val cancellation = cn.wyu.timetable.sync.RefreshCancellation()
        if (AppCore.syncEngine.syncManualSemester(code, repo.semesterLabel(code) ?: code, cancellation)) {
            refreshAction.setBusy(true)
            refreshFeedback.show("正在更新课表", true, cancelRefresh = cancellation)
        } else {
            manualRefreshSemester = null
        }
    }
    private val scrollStop = Runnable {
        if (!gridTouched) {
            verticalScrolling = false
            onScrolling?.invoke(false)
            flushPendingSnapshot()
        }
    }

    private fun scheduleScrollStop() {
        removeCallbacks(scrollStop)
        postDelayed(scrollStop, 120L)
    }
    init {
        val pageContent = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        addView(pageContent, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        pageContent.addView(fixedHeader, LinearLayout.LayoutParams(
            LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        pageContent.addView(timetableViewport, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
        timetableViewport.addView(column, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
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
        titles.addView(WrappingRow(context).apply {
            addView(dateLine)
            addView(lessonCountRow)
        })
        // 为周次和日期统计多留一些空间，学期入口仍可按可用宽度换行。
        header.addView(titles, LinearLayout.LayoutParams(
            0, LinearLayout.LayoutParams.WRAP_CONTENT, 3f))
        header.addView(semesterChip, LinearLayout.LayoutParams(
            0, LinearLayout.LayoutParams.WRAP_CONTENT, 2f))
        fixedHeader.addView(header, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        fixedHeader.addView(weekdayHint, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        weekdayHeaders.forEachIndexed { index, grid ->
            grid.setAccessibilityCurrent(index == 1)
            grid.onHeaderClick = { day -> openHeaderAgenda(headerDates[1][day]?.let(WeekMath::parseDate)) }
            grid.onHeaderLongClick = { day -> openHeaderSwap(day, headerDates[1][day]) }
            weekdayHost.addView(grid, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        }
        column.addView(weekdayHost, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        weekdayHost.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            positionWeekdayHeaders(pager.currentOffset)
        }
        weekdayHost.setOnTouchListener { _, event -> handleWeekdayTouch(event) }
        column.addView(gridScroll, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        gridScroll.overScrollMode = View.OVER_SCROLL_ALWAYS
        gridScroll.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> ensureVerticalDragRange() }
        pager.previousGrid.showWeekHeader = false
        pager.currentGrid.showWeekHeader = false
        pager.nextGrid.showWeekHeader = false
        // 课表在独立滚动容器中使用自然高度。
        gridScroll.addView(pager, LayoutParams(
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
                header.setAccessibilityCurrent(index == 1)
                header.setWeekDates(headerDates[index])
                if (index != 1) header.visibility = View.INVISIBLE
            }
        }
        pager.onSettledWithoutChange = { flushPendingSnapshot() }
        gridScroll.setOnScrollChangeListener { _, _, scrollY, _, oldScrollY ->
            if (scrollY != oldScrollY) {
                verticalScrolling = true
                onScrolling?.invoke(true)
                scheduleScrollStop()
            }
        }
        pager.setOnGridCallbacks(
            onCourse = { course, origin -> handleCourseTap(course, origin) },
            onEmpty = { day, period, origin -> handleEmptyTap(day, period, origin) },
            onConflict = { course -> handleConflictTap(course) }
        )
        // 分页动画完成前刷新数据不能重置位置。
        pager.onWeekSettled = { delta -> setViewed(viewedWeek + delta, recenter = false) }
        pager.onJumpCancelled = { preparedJump = null; refresh(recenter = false) }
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
        if (gridScroll.height == 0) return
        val minimum = gridScroll.height + Glass.dp(context, 24)
        val bottomSpace = dockPlacement?.contentBottomPadding(2, Glass.dp(context, 72), Glass.dp(context, 4))
            ?: Glass.dp(context, 146)
        pager.setVerticalSpace(minimum, bottomSpace)
    }

    private var dockPlacement: DockPlacement? = null

    private fun positionWeekdayHeaders(offset: Float) {
        val w = weekdayHost.width.toFloat()
        weekdayHeaders.forEachIndexed { index, header ->
            header.translationX = (index - 1) * w + offset
        }
    }

    private fun flushPendingSnapshot() {
        if (pager.isMoving || verticalScrolling) return
        val pending = pendingSnapshot ?: return
        pendingSnapshot = null
        if (pending.generation == refreshGeneration.get() && pending.snapshot.week == viewedWeek) {
            applySnapshot(pending.snapshot, pending.recenter, pending.animateConflict, pending.animateUpdate, pending.moves)
        }
    }

    fun retheme(fraction: Float, startNight: Boolean, endNight: Boolean) {
        refreshAction.retheme(fraction, startNight, endNight)
        gridScroll.rethemeScrollbar(themePalette.color(R.color.scrollbar_thumb, fraction, startNight, endNight))
        val color: (Int) -> Int = { resId ->
            themePalette.color(resId, fraction, startNight, endNight)
        }
        fixedHeader.setBackgroundColor(color(R.color.app_bg))
        weekdayHost.setBackgroundColor(color(R.color.timetable_header_surface))
        pager.retheme(color)
        weekdayHeaders.forEach { it.retheme(color) }
        weekLine.setTextColor(color(R.color.on_surface))
        dateLine.setTextColor(color(R.color.on_surface_muted))
        weekdayHint.setTextColor(color(R.color.timetable_header_hint))
        lessonCount.setTextColor(color(R.color.on_surface_muted))
        lessonCountPrefix.setTextColor(color(R.color.on_surface_muted))
        lessonCountSuffix.setTextColor(color(R.color.on_surface_muted))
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
            val today = LocalDate.now(ZoneId.of("Asia/Shanghai"))
            val position = warmed?.let { DefaultTimetablePosition(it.semester, it.snapshot.week) }
                ?: weekReader.defaultPosition(today)
            val selectedSemester = position.semester
            val snapshot = warmed?.takeIf { it.semester == selectedSemester &&
                it.snapshot.week == position.week }?.snapshot
                ?: runCatching { weekReader.load(selectedSemester, position.week, today = today) }.getOrNull()
            post {
                // 首屏读取期间已选择其他学期时，由最新的选择完成首屏。
                if (semester.isNotBlank()) return@post
                prefs.selectedSemester = selectedSemester
                prefs.setLastWeek(selectedSemester, position.week)
                semester = selectedSemester
                viewedWeek = snapshot?.week ?: position.week
                needsInitialWeek = false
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
        val savedWeek = prefs.lastWeek(code).takeIf { it in 1..WeekMath.MAX_WEEK }
        viewedWeek = savedWeek ?: 1
        needsInitialWeek = savedWeek == null
        animatePickedWeek = false
        pendingSnapshot = null
        refreshGeneration.incrementAndGet()
        pager.reset()
        refresh()
        onSemesterSelected?.invoke()
    }

    internal fun refreshSemesters(semesters: Set<String>) {
        if (semester in semesters) refresh(recenter = false, animateUpdate = true)
    }

    internal fun refreshAgendaMarkers(dates: Set<String>) {
        if (semester != displayedSemester || viewedWeek != displayedWeek ||
            headerDates.any { week -> week.values.any { it in dates } }) {
            refresh(recenter = false, animateUpdate = true)
        }
    }

    /** 刷新课表；滑动动画完成后可保持当前位置。 */
    fun refresh(recenter: Boolean = true, animateConflict: Boolean = false, animateUpdate: Boolean = false) {
        val requestedSemester = semester
        if (requestedSemester.isBlank()) return
        val requestedWeek = viewedWeek
        val resolveInitialWeek = needsInitialWeek
        val showUpdate = animateUpdate && hostActive
        val original = appliedSnapshot?.current.orEmpty().takeIf {
            showUpdate && displayedSemester == requestedSemester && displayedWeek == requestedWeek
        }.orEmpty()
        val generation = refreshGeneration.incrementAndGet()
        refreshExecutor.execute {
            if (generation != refreshGeneration.get()) return@execute
            val snapshot = runCatching {
                weekReader.load(requestedSemester, requestedWeek.takeUnless { resolveInitialWeek })
            }.getOrNull() ?: return@execute
            val moves = findMoveDestinations(original, snapshot, requestedSemester)
            post {
                if (generation != refreshGeneration.get() || semester != requestedSemester ||
                    viewedWeek != requestedWeek) return@post
                if (resolveInitialWeek) {
                    viewedWeek = snapshot.week
                    needsInitialWeek = false
                }
                if (pager.isMoving || (showUpdate && verticalScrolling)) {
                    pendingSnapshot = PendingSnapshot(generation, snapshot, recenter, animateConflict, showUpdate, moves)
                } else {
                    applySnapshot(snapshot, recenter, animateConflict, showUpdate, moves)
                }
            }
        }
    }

    private fun findMoveDestinations(
        original: List<cn.wyu.timetable.Course>, current: TimetableWeekSnapshot, semester: String
    ): Map<Long, String> {
        if (original.isEmpty()) return emptyMap()
        val old = original.filter { it.sourceId > 0 }.associateBy { it.sourceId }
        val visible = current.current.mapTo(hashSetOf()) { it.sourceId }
        val missing = old.keys - visible
        if (missing.isEmpty()) return emptyMap()
        val adjacent = (current.previous + current.next).filter { it.sourceId in missing }
            .associate { it.sourceId to it.date }
        val nearbyDates = (current.previousDates.values + current.currentDates.values + current.nextDates.values).toSet()
        val distant = runCatching {
            repo.findActiveCourses(missing - adjacent.keys).filter { it.semester == semester }.mapNotNull { course ->
                val date = WeekMath.parseDate(course.date) ?: return@mapNotNull null
                val shown = AppCore.daySwapEditor.partner(date) ?: course.date
                if (shown in nearbyDates || shown == old[course.id]?.date) null else course.id to shown
            }.toMap()
        }.getOrDefault(emptyMap())
        return adjacent + distant
    }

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
                if (day != null && headerTapDate != null) {
                    val action = Runnable {
                        if (openHeaderSwap(day, date)) {
                            headerLongPressed = true
                            headerTapDate = null
                        }
                    }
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
                return openHeaderAgenda(date)
            }
        }
        if (event.actionMasked == MotionEvent.ACTION_CANCEL) headerTapDate = null
        return pager.handleHeaderTouch(event)
    }

    private fun openHeaderAgenda(date: LocalDate?): Boolean {
        val open = onOpenAgenda ?: return false
        if (date == null || pager.isMoving) return false
        weekdayHost.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY)
        open(date)
        return true
    }

    private fun openHeaderSwap(day: Int, date: String?): Boolean {
        if (date == null || WeekMath.parseDate(date) == null || headerDates[1][day] != date || pager.isMoving) return false
        weekdayHost.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
        val header = weekdayHeaders[1]
        val origin = DialogOrigin(header) {
            if (header === weekdayHeaders[1] && headerDates[1][day] == date) header.headerDayBounds(day) else null
        }.withRoundness(0f)
        DialogOrigin.withOrigin(origin) { chooseSwapDate(date) }
        return true
    }

    private fun clearHeaderLongPress() {
        headerLongPress?.let(weekdayHost::removeCallbacks)
        headerLongPress = null
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow(); AppCore.syncEngine.addObserver(syncObserver)
        refreshAction.setBusy(AppCore.syncEngine.isRunning)
        updateActionOffsets(returnButtonMotion.shown, animate = false)
    }

    override fun onDetachedFromWindow() {
        AppCore.syncEngine.removeObserver(syncObserver)
        onHostHidden()
        super.onDetachedFromWindow()
    }

    internal fun dispose() {
        refreshGeneration.incrementAndGet()
        refreshExecutor.shutdown()
        conflictExecutor.shutdown()
    }

    fun onHostResume() {
        hostActive = true
        resetFloatingControls()
        updateClassHighlight()
    }

    internal fun onHostWindowFocusReturned() {
        if (!hostActive) return
        resetFloatingControls()
    }

    private fun resetFloatingControls() {
        AnchoredTouch.handoff(fab)
        refreshAction.resetInteraction()
        returnButtonMotion.resetForHostPause()
        setFabVisible(currentTeachingWeek != null && viewedWeek != currentTeachingWeek, animate = false)
    }

    internal fun updateClassHighlight(animate: Boolean = false) {
        if (hostActive) pager.updateClassHighlight(ZonedDateTime.now(ZoneId.of("Asia/Shanghai")), animate)
    }

    fun onHostPause() {
        AnchoredTouch.handoff(fab)
        refreshAction.resetInteraction()
        returnButtonMotion.resetForHostPause()
        updateActionOffsets(returnButtonMotion.shown, animate = false)
        highlightDate = null
        weekLine.finish()
        dateLine.finish()
        hostActive = false
        finishContentTransition()
        finishLessonCount()
        moveDestinations.clear()
        weekdayHeaders.forEach { it.finishDetailsTransition(); it.finishMarkerAnimation() }
    }

    fun onHostHidden() {
        onHostPause()
        clearHeaderLongPress()
        headerTapDate = null
        removeCallbacks(scrollStop)
        gridTouched = false
        verticalScrolling = false
        pager.reset()
        flushPendingSnapshot()
        setFabVisible(returnButtonMotion.shown, animate = false)
    }

    private fun chooseSwapDate(source: String) {
        val date = LocalDate.parse(source)
        val partner = AppCore.daySwapEditor.partner(date)
        if (partner == null) {
            showSwapPicker(date)
        } else {
            showDialog(GlassDialog.showList(context as Activity, "$source 已与 $partner 调换",
                listOf("更换调换日期", "取消调换")) { choice ->
                if (choice == 0) showSwapPicker(date)
                else refreshExecutor.execute {
                    val result = runCatching { AppCore.daySwapEditor.cancel(date) }
                    post {
                        result.onSuccess {
                            refresh(recenter = false, animateUpdate = true)
                            onDataChanged?.invoke(false)
                        }.onFailure {
                            Toast.makeText(context, localWriteFailure(it, "取消调换失败"), Toast.LENGTH_SHORT).show()
                        }
                    }
                }
            })
        }
    }

    private fun showSwapPicker(source: LocalDate) {
        val picker = CalendarDatePicker(context, source)
        showDialog(GlassDialog.show(context as Activity, "与哪一天调换课表", content = picker,
            positive = "调换", onPositive = {
                val target = picker.selectedDate
                val selectedSemester = semester
                val selectedWeek = viewedWeek
                refreshExecutor.execute {
                    val error = runCatching {
                        when (AppCore.daySwapEditor.swap(selectedSemester, selectedWeek, source, target)) {
                            Rejection.SAME_DATE -> "请选择不同日期"
                            Rejection.OUTSIDE_SEMESTER -> "日期超出学期"
                            Rejection.ALREADY_PAIRED -> "请先取消原调换"
                            Rejection.NO_COURSES -> "两天均无课"
                            null -> null
                        }
                    }.getOrElse { localWriteFailure(it, "日期调换失败") }
                    post {
                        if (error != null) Toast.makeText(context, error, Toast.LENGTH_SHORT).show()
                        else { refresh(recenter = false, animateUpdate = true); onDataChanged?.invoke(false) }
                    }
                }
            }, maxHeightRatio = 0.92f))
    }

    private fun applySnapshot(snapshot: TimetableWeekSnapshot, recenter: Boolean, animateConflict: Boolean,
        animateUpdate: Boolean = false, moves: Map<Long, String> = emptyMap()) {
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
        val semesterLabel = snapshot.semesterLabel + " ▾"
        semesterChip.show(semesterLabel, semesterChip.text.takeIf {
            kind == ContentTransition.SEMESTER && hostActive && isShown
        })
        val sharedColorSlots = colorSlots(snapshot)
        if (displayedSemester != semester) moveDestinations.clear()
        if (showUpdate) moveDestinations.addAll(moves.values)
        pager.currentGrid.setCourses(
            snapshot.current, animateConflict = animateConflict, colorScope = semester,
            sharedColorSlots = sharedColorSlots, animateUpdate = showUpdate,
            movedOutsideWeek = if (showUpdate) moves.keys else emptySet()
        )
        if (showUpdate) moveDestinations.addAll(pager.currentGrid.hiddenMoveDates)
        pager.previousGrid.setCourses(snapshot.previous, colorScope = semester,
            sharedColorSlots = sharedColorSlots)
        pager.nextGrid.setCourses(snapshot.next, colorScope = semester,
            sharedColorSlots = sharedColorSlots)
        pager.setWeekDates(snapshot.previousDates, snapshot.currentDates, snapshot.nextDates)
        updateClassHighlight()
        currentTeachingWeek = snapshot.currentWeek
        headerDates = arrayOf(snapshot.previousDates, snapshot.currentDates, snapshot.nextDates)
        val agendaMarkers = AgendaBadge.markers(context, snapshot.agendaMarkers)
        weekdayHeaders.forEachIndexed { index, header ->
            header.setWeekDates(headerDates[index])
            header.setAgendaMarkers(agendaMarkers, animate = showUpdate && index == 1)
            if (index == 1 && hostActive) {
                val arrived = headerDates[index].values.filterTo(hashSetOf()) { it in moveDestinations }
                if (arrived.isNotEmpty()) {
                    header.highlightMoveDestination(arrived)
                    moveDestinations.removeAll(arrived)
                }
            }
        }
        pager.visibilityOfNeighbours(previous = viewedWeek > 1, next = viewedWeek < WeekMath.MAX_WEEK)
        weekdayHeaders[0].visibility = if (viewedWeek > 1) View.VISIBLE else View.INVISIBLE
        weekdayHeaders[2].visibility = if (viewedWeek < WeekMath.MAX_WEEK) View.VISIBLE else View.INVISIBLE
        pager.neighboursReady()
        val today = LocalDate.now(ZoneId.of("Asia/Shanghai"))
        val isCurrentWeek = viewedWeek == snapshot.currentWeek
        val dayChanged = highlightDate?.let { it != today } == true && hostActive && isShown && kind == null
        highlightDate = today
        applyTodayHighlight(snapshot.currentWeek, today.dayOfWeek.value, dayChanged)
        // 首个快照属于冷启动布局，按钮应直接落在最终锚点，后续换周再使用入场动画。
        setFabVisible(snapshot.currentWeek != null && !isCurrentWeek, animate = hostActive && !firstSnapshot)
        updateWeekLine(today, isCurrentWeek, dayChanged)
        val shown = snapshot.firstDate
        dateLine.show(shown?.let { "%d/%d/%d".format(it.year, it.monthValue, it.dayOfMonth) }.orEmpty(),
            dateLine.text.takeIf { dayChanged && it.isNotEmpty() })
        updateLessonCount()
        displayedSemester = semester
        displayedWeek = snapshot.week
        appliedSnapshot = snapshot
        animatePickedWeek = false
        if (overlay != null && kind != null) animateContentTransition(overlay, kind, direction)
        if (firstSnapshot) initialReveal.reveal(animate = hostActive && isShown)
        if (showUpdate) initialReveal.finish()
        onFirstSnapshot?.also { onFirstSnapshot = null; it() }
    }

    private fun colorSlots(snapshot: TimetableWeekSnapshot): Map<String, Int> = CourseColorSlots.assign(
        (snapshot.previous + snapshot.current + snapshot.next).map { it.name },
        CourseColorSlots.DEFAULT_PALETTE_SIZE,
        colorSlotsBySemester[semester].orEmpty()
    ).also { colorSlotsBySemester[semester] = it }

    private fun weekContentChanged(before: TimetableWeekSnapshot, after: TimetableWeekSnapshot): Boolean {
        if (before.currentDates != after.currentDates || before.firstDate != after.firstDate ||
            before.currentDates.values.any { before.agendaMarkers[it] != after.agendaMarkers[it] }) return true
        // 同步重建的行号和详情字段不改变周视图中的课卡。
        fun card(course: cn.wyu.timetable.Course) = course.copy(sourceId = 0, rawText = "", courseType = "",
            courseSequence = "", assessmentMethod = "")
        return before.current != after.current && before.current.map(::card) != after.current.map(::card)
    }

    /** 记录旧课表的绘制指令，底栏和液滴继续独立实时采样。 */
    private fun prepareContentTransition(): View? {
        finishContentTransition()
        if (displayedSemester.isBlank() || !isShown || column.width == 0 || column.height == 0 ||
            !ValueAnimator.areAnimatorsEnabled()) return null
        val picture = runCatching {
            Picture().apply {
                val canvas = beginRecording(column.width, column.height)
                try {
                    canvas.drawColor(ContextCompat.getColor(context, R.color.app_bg))
                    column.draw(canvas)
                } finally {
                    endRecording()
                }
            }
        }.getOrNull() ?: return null
        return object : View(context) {
            override fun onDraw(canvas: Canvas) { canvas.drawPicture(picture) }
        }.apply {
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            if (column.isHardwareAccelerated) setLayerType(View.LAYER_TYPE_HARDWARE, null)
            timetableViewport.addView(this, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
            switchOverlay = this
        }
    }

    private fun animateContentTransition(overlay: View, kind: ContentTransition, direction: Int) {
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
            duration = cn.wyu.timetable.ui.MotionTiming.duration(if (zoom) 280 else 240)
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
        pager.currentGrid.finishDetailsTransition()
        val running = switchAnimator
        switchAnimator = null
        running?.cancel()
        switchOverlay?.let(timetableViewport::removeView)
        switchOverlay = null
        column.alpha = 1f
        column.translationX = 0f
        column.scaleX = 1f
        column.scaleY = 1f
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN && switchAnimator != null) finishContentTransition()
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
                    refresh(recenter = false, animateUpdate = true)
                    onDataChanged?.invoke(true)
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
                    onDataChanged?.invoke(false)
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
                onDataChanged?.invoke(true)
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
        val placementChanged = dockPlacement != placement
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
        if (placementChanged) gridScroll.post { ensureVerticalDragRange() }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w != oldw || h != oldh) gridScroll.post { ensureVerticalDragRange() }
    }


    private fun weekdayName(day: Int): String =
        listOf("周一", "周二", "周三", "周四", "周五", "周六", "周日")[day.coerceIn(1, 7) - 1]

    private fun updateWeekLine(today: LocalDate, isCurrentWeek: Boolean, animate: Boolean = false) {
        val value = buildSpannedString {
            append("第 $viewedWeek 周 ")
            if (isCurrentWeek) append(weekdayName(today.dayOfWeek.value))
            else scale(0.65f) { append("（非本周）") }
        }
        weekLine.show(value, weekLine.text.takeIf { animate })
    }

    private fun returnToCurrentWeek() {
        val selectedSemester = semester
        val fromWeek = viewedWeek
        if (selectedSemester.isBlank() || pager.isMoving) return
        val generation = refreshGeneration.get()
        refreshExecutor.execute {
            if (generation != refreshGeneration.get()) return@execute
            val target = weekReader.currentWeek(selectedSemester) ?: return@execute
            if (target == fromWeek) {
                post { if (semester == selectedSemester) pager.reset() }
                return@execute
            }
            val snapshot = weekReader.load(selectedSemester, target, knownCurrentWeek = target)
            val cards = snapshot.current
            val dates = snapshot.currentDates
            post {
                if (generation != refreshGeneration.get() || semester != selectedSemester || viewedWeek != fromWeek ||
                    pager.isMoving) return@post
                currentTeachingWeek = snapshot.currentWeek
                val delta = target - fromWeek
                pager.animateJump(delta) {
                    preparedJump = PreparedJump(selectedSemester, generation, snapshot)
                    val targetGrid = if (delta < 0) pager.previousGrid else pager.nextGrid
                    targetGrid.setCourses(cards, colorScope = selectedSemester, sharedColorSlots = colorSlots(snapshot))
                    targetGrid.setWeekDates(dates)
                    updateClassHighlight()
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
        if (week !in 1..WeekMath.MAX_WEEK || week == viewedWeek && !needsInitialWeek) return
        needsInitialWeek = false
        viewedWeek = week
        animatePickedWeek = animateSelection
        prefs.setLastWeek(semester, week)
        val jump = preparedJump
        preparedJump = null
        if (!recenter && jump != null && jump.semester == semester && jump.snapshot.week == week &&
            jump.generation == refreshGeneration.get()) {
            pendingSnapshot = null
            applySnapshot(jump.snapshot, recenter = false, animateConflict = false)
            return
        }
        if (recenter) {
            pendingSnapshot = null
            refreshGeneration.incrementAndGet()
            pager.reset()
        } else {
            displayedWeek = week
            val today = LocalDate.now(ZoneId.of("Asia/Shanghai"))
            val isCurrentWeek = viewedWeek == currentTeachingWeek
            updateWeekLine(today, isCurrentWeek)
            val shown = if (isCurrentWeek) today else headerDates[1][1]?.let { WeekMath.parseDate(it) }
            dateLine.show(shown?.let { "%d/%d/%d".format(it.year, it.monthValue, it.dayOfMonth) }.orEmpty(),
                dateLine.text.takeIf { hostActive && isShown && it.isNotEmpty() }, numbersOnly = true)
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
        returnButtonMotion.setVisible(visible, play)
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
            duration = cn.wyu.timetable.ui.MotionTiming.duration(300)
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

    private fun updateLessonCount() {
        val count = pager.currentGrid.lessonCount
        if (lessonCountValue == count) return
        val animate = hostActive && lessonCountValue != null && lessonCount.isLaidOut && isShown && ValueAnimator.areAnimatorsEnabled()
        lessonCountValue = count
        lessonCountRow.contentDescription = "共 $count 节"
        // 连续切周沿用正在进行的交叠，只更新目标文字，避免透明度反复归零。
        if (lessonCountAnimator != null) { lessonCount.text = count.toString(); return }
        lessonCountRow.visibility = VISIBLE
        lessonCount.visibility = VISIBLE
        if (!animate) { finishLessonCount(); return }
        previousLessonCount.text = lessonCount.text
        previousLessonCount.alpha = 1f
        previousLessonCount.visibility = VISIBLE
        lessonCount.text = count.toString()
        lessonCount.alpha = 0f
        val transition = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = cn.wyu.timetable.ui.MotionTiming.duration(180)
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
        lessonCountValue?.let { lessonCount.text = it.toString() }
        lessonCount.alpha = 1f
        previousLessonCount.visibility = GONE
    }

    private fun applyTodayHighlight(currentWeek: Int?, day: Int, animate: Boolean = false) {
        pager.setTodayHighlight(viewedWeek, currentWeek, day, animate)
        weekdayHeaders.forEachIndexed { index, header ->
            header.setTodayHighlight(if (viewedWeek + index - 1 == currentWeek) day else 0, animate && index == 1)
        }
    }

    /** 获取当前教学周，缺少周日期时使用课程日期推算。 */
    private fun chooseWeek() {
        // 未同步或空周仍需允许添加课程。
        val options = (1..WeekMath.MAX_WEEK).toList()
        showDialog(
            GlassDialog.showList(context as Activity, "选择周次", options.map { "第 $it 周" },
                selectedIndex = options.indexOf(viewedWeek)) { index ->
                setViewed(options[index], animateSelection = true)
            }
        )
    }

    private fun chooseSemester() {
        val origin = DialogOrigin.current
        refreshExecutor.execute {
            val list = runCatching { repo.semestersWithData() }.getOrNull()
            val warning = when {
                list == null -> "学期读取失败"
                list.isNotEmpty() -> null
                AppCore.account.get() == null -> "请先登录"
                else -> "课表尚未同步"
            }
            post {
                if (list.isNullOrEmpty()) {
                    Toast.makeText(context, warning, Toast.LENGTH_SHORT).show()
                    return@post
                }
                showDialog(
                    GlassDialog.showList(
                        context as Activity, "选择学期",
                        list.map { it.label.ifBlank { it.code } }, origin = origin,
                        selectedIndex = list.indexOfFirst { it.code == semester }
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
