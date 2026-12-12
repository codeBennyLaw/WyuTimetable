package cn.wyu.timetable.ui.academic

import android.animation.ValueAnimator
import android.app.Activity
import android.content.Context
import android.graphics.Canvas
import android.graphics.Typeface
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.AbsListView
import android.widget.BaseAdapter
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import cn.wyu.timetable.AppCore
import cn.wyu.timetable.R
import cn.wyu.timetable.data.AcademicRecordLoader
import cn.wyu.timetable.data.AcademicRecordRow as Row
import cn.wyu.timetable.data.CreditOrdering
import cn.wyu.timetable.data.ExamPresentation
import cn.wyu.timetable.data.ExamResultOrdering
import cn.wyu.timetable.data.FitnessGraduation
import cn.wyu.timetable.data.GradePresentation
import cn.wyu.timetable.data.GradeSort
import cn.wyu.timetable.data.AcademicRecordSearch
import cn.wyu.timetable.net.CreditRecord
import cn.wyu.timetable.net.SemesterDiscovery
import cn.wyu.timetable.net.WeekMath
import cn.wyu.timetable.ui.DockPlacement
import cn.wyu.timetable.ui.DockRefreshButton
import cn.wyu.timetable.ui.Glass
import cn.wyu.timetable.ui.dialog.GlassDialog
import cn.wyu.timetable.ui.GlassSceneLayout
import cn.wyu.timetable.ui.InitialContentReveal
import cn.wyu.timetable.ui.MoreTab
import cn.wyu.timetable.ui.feedback.RefreshFeedback
import cn.wyu.timetable.ui.SurfaceOpacity
import cn.wyu.timetable.ui.ThemePalette
import cn.wyu.timetable.ui.feedback.isRefreshWarning
import cn.wyu.timetable.ui.feedback.shortFailureMessage
import cn.wyu.timetable.net.PortalIssue
import cn.wyu.timetable.ui.setAppTextSize
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.ExecutorService

/** 考试安排与成绩合并阅读，体测沿用可复用的原生列表。 */
internal class AcademicRecordPage(context: Context, val tab: MoreTab, private val executor: ExecutorService,
    private val onDate: (LocalDate) -> Unit, private val onExamsChanged: (Set<String>, Set<String>) -> Unit,
    private val onLogin: () -> Unit, private val currentTime: () -> Long = System::currentTimeMillis) : FrameLayout(context) {
    private val opacity = SurfaceOpacity()
    init { setWillNotDraw(false); clipChildren = false; clipToPadding = false }
    override fun onSetAlpha(alpha: Int) = opacity.set(alpha)
    override fun draw(canvas: Canvas) = opacity.draw(this, canvas) { super.draw(it) }

    private val palette = ThemePalette(context)
    private var fraction = 1f
    private var fromNight = Glass.isNight(context)
    private var toNight = fromNight
    private var searchIndex: AcademicRecordSearch? = null
    private var rows = emptyList<Row>()
        set(value) {
            field = value
            searchIndex = null
        }
    private var visibleRows = emptyList<Row>()
    private var semesterOptions = emptyList<String>()
    // null 跟随当前学期，空串为全部学期，其余值为手动选择。
    private var selectedSemester: String? = null
    private var gradeSort = GradeSort.SCORE_DESC
    private var appliedGradeSort = gradeSort
    private val supportsSort = tab == MoreTab.EXAMS || tab == MoreTab.CREDITS
    private var searchKeywords = emptyList<String>()
    private var searchAcrossSemesters = false
    private var hasMatchesInOtherSemesters = false
    private var readingScroll = false
    private data class PendingProjection(val restore: Boolean, val animate: Boolean, val preserve: Boolean)
    private var pendingProjection: PendingProjection? = null
    private var endedStartPosition = Int.MAX_VALUE
    private var completedRows = emptyList<Row>()
    private var nextRowId = 1L
    private val rowIds = java.util.IdentityHashMap<Row, Long>()
    private data class Binding(val id: Long, val row: Row, val fraction: Float, val from: Boolean, val to: Boolean,
        val examState: ExamPresentation? = null, val semesterLabel: String? = null)
    private val bindings = java.util.WeakHashMap<View, Binding>()
    private data class ReadingPosition(val id: Long?, val index: Int, val offset: Int, val following: List<Long> = emptyList())
    private val positions = mutableMapOf<String, ReadingPosition>()
    private var hostActive = false
    private val timer = android.os.Handler(android.os.Looper.getMainLooper())
    private val examTick = Runnable { refreshClock() }
    private val examZone = ZoneId.of("Asia/Shanghai")
    private var examTime = currentTime()
    private var examDay = examDate(examTime)
    private var presentedSemester = ""
    private var nextExamBoundary = Long.MIN_VALUE
    private var retryReadOnResume = false
    private var fitnessGraduation: FitnessGraduation.Result? = null
    private var cachedCreditTotal: String? = null
    private var token = 0
    private var loading = false
    private var networkDeferred = false
    private val refreshObserver = object : cn.wyu.timetable.sync.SyncEngine.Listener {
        override fun onRunningChanged(running: Boolean) {
            updateRefreshAvailability()
            retryDeferredRead()
        }
    }
    private var reloadAfterLoad = false
    private var manualRefreshPending = false
    private var manualRefreshError: String? = null
    private var loaded = false
    private var owner: String? = null
    private var updated = 0L
    private var readError: String? = null
    private var readErrorNeedsLogin = false
    private var filterDialog: android.app.Dialog? = null
    private var systemTopInset = 0
    private var keyboardBottom = 0
    private var dockBottomPadding = dp(184)
    private val searchBar = when (tab) {
        MoreTab.EXAMS -> AcademicSearchBar(context, "搜索课程名、考场", ::updateSearchQuery)
        MoreTab.CREDITS -> AcademicSearchBar(context, "搜索项目名、分类", ::updateSearchQuery)
        else -> null
    }
    private val materialScene = GlassSceneLayout(context).apply { setBackgroundColor(context.getColor(R.color.app_bg)) }
    private val summary = DataValueText(context).apply {
        setAppTextSize(12f)
        tag = R.color.academic_summary
        setTextColor(palette.color(R.color.academic_summary, fraction, fromNight, toNight))
    }
    private val creditMatchCount = label("", 12, R.color.on_surface_muted).apply { visibility = GONE }
    private val filter = AcademicFilterChip(context, materialScene, size = 12, fixedWidthDp = 216, glass = false, alignEnd = true) { chooseSemester() }.apply { text = "全部学期 ▾" }
    private val sort = DockRefreshButton(context, "排序", R.drawable.ic_sort, dialogAction = true) { chooseSort() }
    private val refresh = DockRefreshButton(context, "刷新${tab.label}", refreshControl = true) { load(true) }
    private val bodyScene = GlassSceneLayout(context)
    private val refreshFeedback by lazy { RefreshFeedback(context, bodyScene) }
    private var statusTarget = ""
    private val status = DataValueText(context).apply {
        setAppTextSize(13f)
        tag = R.color.on_surface_muted
        setTextColor(palette.color(R.color.on_surface_muted, fraction, fromNight, toNight))
        setPadding(0, dp(8), 0, dp(8)); accessibilityLiveRegion = ACCESSIBILITY_LIVE_REGION_POLITE
        gravity = Gravity.CENTER
        minimumHeight = dp(48)
        visibility = GONE
    }
    private val list = ListView(context).apply {
        divider = null; dividerHeight = dp(6); isVerticalScrollBarEnabled = false
        val side = listSidePadding()
        clipToPadding = false; setPadding(side, controlsTop(), side, dockBottomPadding)
        itemsCanFocus = true
        setSelector(android.R.color.transparent)
    }
    private val listViewport = FrameLayout(context).apply {
        // 只裁切整个阅读页；顶端空位和标题随列表滚动，dock 独立叠在其上。
        clipChildren = true; clipToPadding = true
        addView(list, LayoutParams(-1, -1))
        addView(status, LayoutParams(-1, -2, Gravity.CENTER).apply {
            marginStart = dp(28); marginEnd = dp(28)
        })
        addOnLayoutChangeListener { view, _, _, _, _, _, _, _, _ ->
            view.clipBounds = android.graphics.Rect(0, 0, view.width, view.height)
        }
    }
    private val initialReveal = InitialContentReveal(list)
    private var priorRecordCards = emptyMap<Long, AcademicCardContent>()
    private var priorFitnessCards = emptyMap<Long, cn.wyu.timetable.data.FitnessCardContent>()
    private val rowMotion = AcademicRowMotion(list) { visibleRows.getOrNull(it)?.let(::stableId) }
    private val adapter = object : BaseAdapter() {
        override fun getCount() = visibleRows.size
        override fun getItem(position: Int) = visibleRows[position]
        override fun hasStableIds() = true
        override fun getItemId(position: Int): Long = stableId(visibleRows[position])
        override fun areAllItemsEnabled() = false
        override fun isEnabled(position: Int) = visibleRows[position].date != null
        override fun getViewTypeCount() = 3
        override fun getItemViewType(position: Int) = when { visibleRows[position].section != null -> 1; visibleRows[position].exam != null || visibleRows[position].grade != null || visibleRows[position].credit != null -> 2; else -> 0 }
        override fun getView(position: Int, recycled: View?, parent: ViewGroup): View {
            val row = visibleRows[position]
            val binding = bindingFor(row)
            val sectionTop = if (position == 0) 0 else dp(14)
            if (recycled != null && bindings[recycled] == binding &&
                (row.section == null || recycled.paddingTop == sectionTop)) {
                return recycled
            }
            val view = when (getItemViewType(position)) {
                1 -> ((recycled as? TextView) ?: label("", 16, R.color.on_surface).apply {
                    setTypeface(typeface, Typeface.BOLD)
                    androidx.core.view.ViewCompat.setAccessibilityHeading(this, true)
                }).apply {
                    setPadding(dp(4), sectionTop, dp(4), dp(2))
                    text = "${row.title} · ${row.value}"
                    setTextColor(palette.color(phaseColor(row.section!!), fraction, fromNight, toNight))
                }
                2 -> ((recycled as? AcademicCardView) ?: AcademicCardView(context, materialScene, onDate)).apply {
                    bind(richCard(row), fraction, fromNight, toNight, priorRecordCards[binding.id])
                }
                else -> ((recycled as? FitnessCardView) ?: FitnessCardView(context)).apply {
                    bind(requireNotNull(row.fitness), fraction, fromNight, toNight, priorFitnessCards[binding.id])
                }
            }
            bindings[view] = binding
            return view
        }
    }

    init {
        val column = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        val semesterSlot = filterSlot(filter)
        val heading = object : LinearLayout(context) {
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                if (tab == MoreTab.EXAMS) {
                    val available = MeasureSpec.getSize(widthMeasureSpec) - paddingLeft - paddingRight
                    val target = semesterSlotWidth(available)
                    if (semesterSlot.layoutParams.width != target)
                        semesterSlot.layoutParams = semesterSlot.layoutParams.apply { width = target }
                }
                super.onMeasure(widthMeasureSpec, heightMeasureSpec)
            }
        }.apply {
            gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(12), 0, dp(8))
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                summary.setAppTextSize(13f)
                summary.includeFontPadding = false
                addView(summary)
            }, LinearLayout.LayoutParams(0, -2, 1f))
            if (tab == MoreTab.EXAMS) addView(semesterSlot, LinearLayout.LayoutParams(dp(232), -2))
            if (tab == MoreTab.CREDITS) addView(creditMatchCount, LinearLayout.LayoutParams(-2, -2).apply {
                marginStart = dp(8)
            })
        }
        searchBar?.let { column.addView(it, LinearLayout.LayoutParams(-1, -2)) }
        column.addView(heading)
        // Header 属于列表内容，不以固定背景遮住顶部玻璃的采样。
        list.addHeaderView(column, null, false)
        list.adapter = adapter
        list.setOnScrollListener(object : AbsListView.OnScrollListener {
            override fun onScrollStateChanged(view: AbsListView, scrollState: Int) {
                readingScroll = scrollState != AbsListView.OnScrollListener.SCROLL_STATE_IDLE
                if (readingScroll) rowMotion.finish()
                else list.post { if (!readingScroll) flushProjection() }
            }

            override fun onScroll(view: AbsListView, firstVisibleItem: Int, visibleItemCount: Int, totalItemCount: Int) = Unit
        })
        if (searchBar != null) ViewCompat.setOnApplyWindowInsetsListener(listViewport) { _, insets ->
            keyboardBottom = insets.getInsets(WindowInsetsCompat.Type.ime()).bottom
            updateRecordInsets()
            insets
        }
        bodyScene.addView(listViewport, LayoutParams(-1, -1))
        addView(materialScene, LayoutParams(-1, -1))
        addView(bodyScene, LayoutParams(-1, -1))
        addView(refresh, LayoutParams(dp(60), dp(60), Gravity.BOTTOM or Gravity.END).apply { bottomMargin = dp(14); rightMargin = dp(12) })
        refresh.bind(bodyScene)
        if (supportsSort) {
            addView(sort, LayoutParams(dp(60), dp(60), Gravity.BOTTOM or Gravity.END).apply { bottomMargin = dp(86); rightMargin = dp(12) })
            sort.bind(bodyScene)
        }
        addView(refreshFeedback, LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
            bottomMargin = dp(82)
            marginStart = dp(20); marginEnd = dp(20)
        })
    }

    private fun label(value: String, size: Int, color: Int) = TextView(context).apply {
        text = value; setAppTextSize(size.toFloat()); tag = color
        setTextColor(palette.color(color, fraction, fromNight, toNight))
    }
    private fun dp(value: Int) = Glass.dp(context, value)

    private fun pageWidth(): Int = width.takeIf { it > 0 } ?: dp(resources.configuration.screenWidthDp)

    private fun listSidePadding(): Int = dp(if (pageWidth() < dp(350)) 14 else 20)

    private fun controlsTop() = systemTopInset + dp(if (tab == MoreTab.EXAMS) 64 else 72)

    private fun updateRecordInsets() {
        val side = listSidePadding()
        val top = controlsTop()
        val bottom = maxOf(dockBottomPadding, keyboardBottom)
        if (list.paddingLeft != side || list.paddingTop != top || list.paddingBottom != bottom)
            list.setPadding(side, top, side, bottom)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w == oldw || w <= 0) return
        updateRecordInsets()
        if (tab == MoreTab.EXAMS) filter.updateText(filterCaption(effectiveSemester()), animate = false)
    }

    private fun filterSlot(chip: View) = FrameLayout(context).apply {
        // 入口保留独立留白，不把周边空位扩成点击区域。
        setPadding(dp(8), dp(6), dp(8), dp(6))
        clipChildren = false; clipToPadding = false
        addView(chip, LayoutParams(-2, -2, Gravity.CENTER_VERTICAL or Gravity.END))
    }

    fun resume() {
        hostActive = true
        clearRowsIfOwnerChanged()
        if (loaded && tab == MoreTab.EXAMS) refreshClock()
        if (!loaded || retryReadOnResume || networkDeferred) load(false)
    }
    fun pause() {
        hostActive = false
        searchBar?.finishEditing()
        readingScroll = false
        flushProjection()
        timer.removeCallbacks(examTick)
        initialReveal.finish()
        rowMotion.finish()
        priorRecordCards = emptyMap()
        priorFitnessCards = emptyMap()
        finishVisibleValueTransitions()
        summary.finish()
        status.finish()
        status.animate().cancel()
        if (statusTarget.isEmpty()) { status.visibility = GONE; status.text = "" }
        status.alpha = 1f
        filter.finishText()
    }
    fun invalidateData() {
        clearRowsIfOwnerChanged()
        if (tab == MoreTab.EXAMS) refreshClock()
        if (loading) reloadAfterLoad = true else load(false)
    }

    fun refreshClock() {
        if (!hostActive || !isShown) return
        val now = currentTime()
        if (now < examTime || now >= nextExamBoundary) render(false, preserveReading = true) else scheduleExamTick(now)
    }

    private fun clearRowsIfOwnerChanged() {
        if (!loaded || owner == AppCore.db.currentOwner().ifBlank { null }) return
        rowMotion.finish()
        priorRecordCards = emptyMap()
        priorFitnessCards = emptyMap()
        summary.finish()
        pendingProjection = null
        loaded = false
        retryReadOnResume = false
        networkDeferred = false
        rows = emptyList()
        fitnessGraduation = null
        cachedCreditTotal = null
        updated = 0L
        semesterOptions = emptyList()
        selectedSemester = null
        positions.clear()
        rowIds.clear()
        bindings.clear()
        readError = null
        readErrorNeedsLogin = false
        resetSearch()
        render(false)
    }
    fun alignWithDock(placement: DockPlacement) {
        refresh.alignWithDock(placement)
        sort.takeIf { it.parent != null }?.alignWithDock(placement, 1)
        dockBottomPadding = placement.contentBottomPadding(if (supportsSort) 2 else 1, dp(72), dp(14))
        updateRecordInsets()
    }

    fun applyTopInset(inset: Int) {
        systemTopInset = inset
        updateRecordInsets()
    }

    fun saveState(state: Bundle) {
        state.putString("moreFilter:${tab.name}", selectedSemester)
        state.putString("moreSort:${tab.name}", gradeSort.name)
    }
    fun restoreState(state: Bundle) {
        selectedSemester = state.getString("moreFilter:${tab.name}")
        gradeSort = GradeSort.entries.firstOrNull { it.name == state.getString("moreSort:${tab.name}") } ?: GradeSort.SCORE_DESC
        render(false)
    }

    private fun sortLabel(mode: GradeSort): String =
        if (tab == MoreTab.CREDITS) mode.label.replace("成绩", "学分") else mode.label

    private fun chooseSort() {
        if (filterDialog?.isShowing == true) return
        searchBar?.finishEditing()
        filterDialog = GlassDialog.showList(context as Activity, "排序", GradeSort.entries.map(::sortLabel),
            cancelLabel = null, selectedIndex = gradeSort.ordinal) { index ->
            val choice = GradeSort.entries[index]
            if (choice == gradeSort) return@showList
            gradeSort = choice
            sort.describe("排序：${sortLabel(gradeSort)}")
            if (!readingScroll) applySort()
        }
    }

    private fun applySort() {
        if (gradeSort == appliedGradeSort) return
        val credits = tab == MoreTab.CREDITS
        val ordered = if (credits) CreditOrdering.sorted(visibleRows, gradeSort) else ExamResultOrdering.sorted(completedRows, gradeSort)
        appliedGradeSort = gradeSort
        if (visibleRows.takeLast(ordered.size) == ordered) return
        val previous = if (hostActive) rowMotion.capture(if (credits) 0 else endedStartPosition) else emptyMap()
        val first = list.firstVisiblePosition
        val offset = (list.getChildAt(0)?.top ?: list.paddingTop) - list.paddingTop
        visibleRows = visibleRows.dropLast(ordered.size) + ordered
        adapter.notifyDataSetChanged()
        list.setSelectionFromTop(first, offset)
        rowMotion.play(previous)
    }

    private fun chooseSemester() {
        if (filterDialog?.isShowing == true) return
        searchBar?.finishEditing()
        val options = listOf("") + (semesterOptions + currentSemester() + effectiveSemester())
            .filter { it.isNotBlank() }.distinct().sortedDescending()
        filterDialog = GlassDialog.showList(context as Activity, "选择学期", options.map {
            if (it.isEmpty()) "全部学期" else semesterLabel(it)
        }, selectedIndex = options.indexOf(effectiveSemester())) { index ->
            val choice = options[index]
            if (choice != selectedSemester || searchAcrossSemesters) {
                if (searchKeywords.isEmpty()) positions[presentedSemester] = readingPosition()
                searchAcrossSemesters = false
                selectedSemester = choice
                render(true)
            }
        }
    }

    private fun updateSearchQuery(query: String) {
        val keywords = AcademicRecordSearch.keywords(query)
        if (keywords == searchKeywords) return
        if (searchKeywords.isEmpty()) positions[presentedSemester] = readingPosition()
        searchKeywords = keywords
        if (keywords.isEmpty()) searchAcrossSemesters = false
        rowMotion.finish()
        render(false)
        if (keywords.isEmpty()) positions[presentedSemester]?.let(::restoreReading) ?: list.setSelection(0)
        else if (list.firstVisiblePosition != 0) list.setSelection(0)
    }

    private fun resetSearch() {
        searchKeywords = emptyList()
        searchAcrossSemesters = false
        searchBar?.clearQuery()
    }

    private fun readingPosition(rememberFollowing: Boolean = false): ReadingPosition {
        val index = list.firstVisiblePosition - list.headerViewsCount
        val offset = (list.getChildAt(0)?.top ?: list.paddingTop) - list.paddingTop
        val following = if (rememberFollowing) visibleRows.asSequence().drop((index + 1).coerceAtLeast(0))
            .filter { it.section == null }.map(::stableId).toList() else emptyList()
        return ReadingPosition(visibleRows.getOrNull(index)?.let(::stableId), index, offset, following)
    }

    private fun restoreReading(position: ReadingPosition) {
        if (position.index < 0) { list.setSelectionFromTop(0, position.offset); return }
        val indexes = visibleRows.withIndex().associate { (index, row) -> stableId(row) to index }
        val matched = indexes[position.id] ?: position.following.firstNotNullOfOrNull { indexes[it] }
        val index = matched ?: position.index.coerceIn(0, visibleRows.lastIndex.coerceAtLeast(0))
        list.setSelectionFromTop(index + list.headerViewsCount, position.offset)
    }

    private fun semesterLabel(code: String) = if (code.matches(Regex("20\\d{4}")))
        SemesterDiscovery.synthesizeLabel(code) else code.ifBlank { "学期待定" }

    private fun examDate(now: Long): LocalDate = Instant.ofEpochMilli(now).atZone(examZone).toLocalDate()

    private fun currentSemester(now: Long = currentTime()): String = WeekMath.defaultSemesterCode(examDate(now))

    private fun effectiveSemester(now: Long = currentTime()): String =
        if (searchAcrossSemesters) "" else selectedSemester ?: currentSemester(now)

    /** 槽位只随窗口和字号调整，切换不同学期的文本及统计时保持宽度稳定。 */
    private fun semesterSlotWidth(available: Int): Int {
        val fontScale = resources.configuration.fontScale.coerceAtLeast(1f)
        val reserve = minOf((dp(116) * fontScale).toInt(), (available - dp(120)).coerceAtLeast(0))
        return minOf(dp(232), (available - reserve).coerceAtLeast(0))
    }

    private fun filterCaption(semester: String): String {
        if (semester.isEmpty()) return "全部学期 ▾"
        val available = pageWidth() - 2 * listSidePadding()
        val slot = semesterSlotWidth(available)
        val full = "${semesterLabel(semester)} ▾"
        if (!semester.matches(Regex("20\\d{4}"))) return full
        val year = semester.take(4).toInt()
        val term = semester.takeLast(2).toInt()
        val compact = "$year–${(year + 1) % 100}·$term ▾"
        val shortest = "${year % 100}–${(year + 1) % 100}·$term ▾"
        return listOf(full, compact, shortest).firstOrNull { filter.fitsLabel(it, slot - dp(16)) } ?: shortest
    }

    private fun flushProjection() {
        val pending = pendingProjection
        pendingProjection = null
        if (pending != null) render(pending.restore, pending.animate && hostActive, pending.preserve)
        else applySort()
    }

    private fun render(restoreScroll: Boolean, animateUpdate: Boolean = false, preserveReading: Boolean = false) {
        if (readingScroll && (restoreScroll || preserveReading)) {
            val pending = pendingProjection
            pendingProjection = PendingProjection(restoreScroll || pending?.restore == true,
                animateUpdate || pending?.animate == true, preserveReading || pending?.preserve == true)
            return
        }
        val now = currentTime()
        val semester = effectiveSemester(now)
        val today = examDate(now)
        val previousRows = visibleRows
        val anchor = if (preserveReading && list.childCount > 0) readingPosition(rememberFollowing = true) else null
        val scopeChanged = presentedSemester != semester
        val clockChanged = tab == MoreTab.EXAMS && previousRows.any { row ->
            row.timing != null && ExamPresentation.of(row.timing, now, today) != ExamPresentation.of(row.timing, examTime, examDay)
        }
        val animateRows = hostActive && isShown &&
            (animateUpdate || (tab == MoreTab.EXAMS && (clockChanged || (scopeChanged && restoreScroll))))
        val previousPositions = if (animateRows) rowMotion.capture() else emptyMap()
        if (animateRows || (tab == MoreTab.CREDITS && animateUpdate)) captureRecordCards()
        if (tab == MoreTab.FITNESS && animateUpdate) captureFitnessCards()
        examTime = now; examDay = today; presentedSemester = semester
        val matches = if (searchKeywords.isEmpty()) rows else {
            val index = searchIndex ?: AcademicRecordSearch(rows).also { searchIndex = it }
            index.find(searchKeywords)
        }
        val filtered = if (tab != MoreTab.EXAMS || semester.isEmpty()) matches else matches.filter { it.semester == semester }
        val groups = if (tab == MoreTab.EXAMS) buildMap<ExamPresentation.Phase, MutableList<Row>> {
            for (row in matches) {
                if (row.exam == null) continue
                val phase = examState(row).phase
                if (phase == ExamPresentation.Phase.UPCOMING || phase == ExamPresentation.Phase.ACTIVE ||
                    semester.isEmpty() || row.semester == semester) {
                    getOrPut(phase) { mutableListOf() }.add(row)
                }
            }
        } else emptyMap()
        val projectedRows = if (tab == MoreTab.EXAMS) ExamPresentation.Phase.entries.filter { it != ExamPresentation.Phase.COMPLETED }.flatMap { phase ->
            val entries = groups[phase].orEmpty()
            val ordered = entries.sortedWith(compareBy<Row> { it.exam!!.date }.thenBy { it.exam!!.startTime }.thenBy { it.title })
            if (entries.isEmpty()) emptyList() else listOf(Row(phase.label, "${entries.size} 场", "", section = phase)) +
                ordered
        } + run {
            // 已结束安排和只有成绩的课程一起排序，不能把部分成绩锁在另一组中。
            val completed = groups[ExamPresentation.Phase.COMPLETED].orEmpty()
            val results = completed + filtered.filter { it.exam == null }
            val unit = when {
                results.all { it.exam == null } -> "门"
                results.all { it.grade == null } -> "场"
                else -> "条"
            }
            val heading = if (results.isEmpty()) emptyList() else listOf(Row(
                "已结束", "${results.size} $unit", "", section = ExamPresentation.Phase.COMPLETED))
            val ordered = if (results == completedRows && appliedGradeSort == gradeSort) previousRows.takeLast(results.size)
                else ExamResultOrdering.sorted(results, gradeSort)
            completedRows = results
            appliedGradeSort = gradeSort
            heading + ordered
        } else if (tab == MoreTab.CREDITS) {
            appliedGradeSort = gradeSort
            CreditOrdering.sorted(filtered, gradeSort)
        } else filtered
        val changed = previousRows != projectedRows
        val previousIds = if (animateRows && changed) previousRows.mapTo(hashSetOf(), ::stableId) else emptySet()
        val nextIds = if (animateRows && changed) projectedRows.mapTo(hashSetOf(), ::stableId) else emptySet()
        val removed = if (animateUpdate && !scopeChanged) rowMotion.captureRemoved(previousIds - nextIds) else emptyList()
        visibleRows = projectedRows
        val searching = searchKeywords.isNotEmpty()
        val matchCount = if (searching) projectedRows.count { it.section == null } else 0
        hasMatchesInOtherSemesters = searching && tab == MoreTab.EXAMS && semester.isNotEmpty() && matches.size > matchCount
        endedStartPosition = if (completedRows.isEmpty()) Int.MAX_VALUE else visibleRows.size - completedRows.size - 1
        sort.describe("排序：${sortLabel(gradeSort)}")
        val nextSummary = when (tab) {
            MoreTab.EXAMS -> {
                filter.updateText(filterCaption(semester), animate = hostActive && isShown)
                filter.contentDescription = "${tab.label}学期筛选：${if (semester.isEmpty()) "全部学期" else semesterLabel(semester)}"
                val upcoming = groups[ExamPresentation.Phase.UPCOMING].orEmpty().size
                val compactSummary = pageWidth() - listSidePadding() * 2 - semesterSlotWidth(pageWidth() - listSidePadding() * 2) <
                    android.text.Layout.getDesiredWidth("已出成绩 00 门", summary.paint)
                val published = filtered.count { it.grade?.let(GradePresentation::isPublished) == true }
                if (searching) statistics("匹配 $matchCount 条", "待考 $upcoming 场")
                else statistics("待考 $upcoming 场", "${if (compactSummary) "成绩" else "已出成绩"} $published 门")
            }
            MoreTab.CREDITS -> {
                creditMatchCount.visibility = if (searching) VISIBLE else GONE
                if (searching) creditMatchCount.text = "匹配 $matchCount 条"
                creditTotal()
            }
            MoreTab.FITNESS -> fitnessTotal()
            else -> ""
        }
        if (!android.text.TextUtils.equals(summary.text, nextSummary)) {
            val previous = summary.text.takeIf { it.isNotEmpty() && hostActive && isShown &&
                (animateUpdate || clockChanged) }
            summary.show(nextSummary, previous, numbersOnly = tab == MoreTab.EXAMS)
        }
        if (changed || scopeChanged) {
            adapter.notifyDataSetChanged()
            if (animateRows) rowMotion.play(previousPositions, if (scopeChanged) emptySet() else nextIds - previousIds, removed)
        } else if (clockChanged) rebindVisibleExamCards()
        if (tab == MoreTab.EXAMS) {
            nextExamBoundary = today.plusDays(1).atStartOfDay(examZone).toInstant().toEpochMilli()
            for (row in rows) row.timing?.let { timing ->
                if (timing.start > now) nextExamBoundary = minOf(nextExamBoundary, timing.start)
                if (timing.end > now) nextExamBoundary = minOf(nextExamBoundary, timing.end)
            }
            scheduleExamTick(now)
        }
        if (loaded) initialReveal.reveal(animate = hostActive && isShown)
        if (restoreScroll) {
            val position = positions[semester].takeIf { searchKeywords.isEmpty() }
            if (position == null) list.setSelection(0) else restoreReading(position)
        }
        else if (changed && anchor != null) restoreReading(anchor)
        pruneRowIds()
        renderStatus()
        if (animateUpdate && changed) initialReveal.finish()
    }

    private fun captureFitnessCards() {
        val captured = buildMap {
            for (index in 0 until list.childCount) {
                val card = list.getChildAt(index) as? FitnessCardView ?: continue
                val binding = bindings[card] ?: continue
                card.boundContent?.let { put(binding.id, it) }
            }
        }
        priorFitnessCards = captured
        androidx.core.view.OneShotPreDrawListener.add(list) {
            if (priorFitnessCards === captured) priorFitnessCards = emptyMap()
        }
    }

    private fun captureRecordCards() {
        val captured = buildMap {
            for (index in 0 until list.childCount) {
                val card = list.getChildAt(index) as? AcademicCardView ?: continue
                val binding = bindings[card] ?: continue
                card.boundContent?.let { put(binding.id, it) }
            }
        }
        priorRecordCards = captured
        androidx.core.view.OneShotPreDrawListener.add(list) {
            if (priorRecordCards === captured) priorRecordCards = emptyMap()
        }
    }

    private fun examState(row: Row) = ExamPresentation.of(row.timing, examTime, examDay)

    private fun bindingFor(row: Row) = Binding(stableId(row), row, fraction, fromNight, toNight, row.exam?.let { examState(row) },
        row.takeIf { it.exam != null || it.grade != null }?.let { visibleSemesterLabel(it.semester) })

    private fun rebindVisibleExamCards() {
        for (index in 0 until list.childCount) {
            val view = list.getChildAt(index) as? AcademicCardView ?: continue
            val row = visibleRows.getOrNull(list.firstVisiblePosition + index - list.headerViewsCount) ?: continue
            val binding = bindingFor(row)
            if (bindings[view] == binding) continue
            view.bind(richCard(row), fraction, fromNight, toNight, priorRecordCards[binding.id])
            bindings[view] = binding
        }
    }

    private fun renderStatus() {
        val noRows = visibleRows.isEmpty()
        val noMatch = noRows && searchKeywords.isNotEmpty() && rows.isNotEmpty()
        val offerAllSemesters = noMatch && hasMatchesInOtherSemesters
        val showError = noRows && !noMatch && !loading && readError != null
        val next = when {
            !noRows -> ""
            offerAllSemesters -> "所选学期无匹配 · 搜索全部学期"
            noMatch -> "没有匹配的记录"
            loading -> "正在读取${tab.label}…"
            showError && readErrorNeedsLogin -> "${shortFailureMessage(readError.orEmpty(), "请先登录")} · 前往设置"
            showError -> "${recordFailureLabel(readError.orEmpty())} · 重试"
            networkDeferred -> "等待读取${tab.label}…"
            !loaded -> ""
            tab == MoreTab.EXAMS -> "当前范围暂无考试记录"
            else -> "暂无${tab.label}记录"
        }
        if (next != statusTarget) {
            val previous = statusTarget
            statusTarget = next
            status.animate().cancel()
            val visibleUpdate = hostActive && isShown && status.isLaidOut && ValueAnimator.areAnimatorsEnabled()
            if (next.isEmpty() && visibleUpdate) {
                status.finish()
                status.importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
                status.animate().alpha(0f).setDuration(150L).withEndAction {
                    if (statusTarget.isEmpty()) { status.visibility = GONE; status.text = "" }
                }.start()
            } else {
                status.alpha = 1f
                status.importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_AUTO
                status.visibility = if (next.isEmpty()) GONE else VISIBLE
                status.show(next, previous.takeIf { visibleUpdate && it.isNotEmpty() })
            }
        }
        val click = when {
            offerAllSemesters -> OnClickListener {
                searchBar?.finishEditing()
                searchAcrossSemesters = true
                render(restoreScroll = true)
            }
            showError && readErrorNeedsLogin -> OnClickListener { onLogin() }
            showError -> OnClickListener { load(true) }
            else -> null
        }
        status.setOnClickListener(click)
        status.isClickable = click != null
        val tone = if (offerAllSemesters) R.color.accent else R.color.on_surface_muted
        status.tag = tone
        status.setTextColor(palette.color(tone, fraction, fromNight, toNight))
    }

    private fun statistics(total: String, detail: String): CharSequence = android.text.SpannableString("$total\n$detail").apply {
        setSpan(android.text.style.RelativeSizeSpan(1.45f), 0, total.length, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        setSpan(android.text.style.StyleSpan(Typeface.BOLD), 0, total.length, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    }

    private fun creditTotal(): CharSequence {
        val label = "累计学分  "
        val total = cachedCreditTotal ?: "—"
        return android.text.SpannableString(label + total).apply {
            setSpan(android.text.style.RelativeSizeSpan(1.6f), label.length, length, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            setSpan(android.text.style.StyleSpan(Typeface.BOLD), label.length, length, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
    }

    private fun fitnessTotal(): CharSequence {
        val readable = loaded && owner != null && (updated > 0L || readError == null)
        val result = fitnessGraduation.takeIf { readable }
        val label = result?.heading ?: "毕业体测分"
        val value = result?.score ?: "—"
        val detail = if (readable) result?.detail ?: "暂无体测成绩" else ""
        val text = "$label  $value${if (result?.score != null) " 分" else ""}" +
            if (detail.isBlank()) "" else "\n$detail"
        return android.text.SpannableString(text).apply {
            val start = label.length + 2
            setSpan(android.text.style.RelativeSizeSpan(1.6f), start, start + value.length, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            setSpan(android.text.style.StyleSpan(Typeface.BOLD), start, start + value.length, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
    }

    private fun load(force: Boolean, allowNetwork: Boolean = true) {
        if (loading) return
        val manualPermit = if (force) AppCore.syncEngine.acquireReadRefresh() ?: return else null
        val cancellation = if (force || allowNetwork) cn.wyu.timetable.sync.RefreshCancellation() else null
        val request = ++token
        loading = true
        updateRefreshAvailability()
        renderStatus()
        if (force) {
            manualRefreshPending = true; manualRefreshError = null
            refreshFeedback.show("正在更新${tab.label}", true, cancelRefresh = cancellation)
        }
        try { executor.execute {
            var permit = manualPermit
            var waiting = false
            fun tryNetwork(): Boolean {
                if (!allowNetwork) return false
                if (permit == null) permit = AppCore.syncEngine.acquireReadRefresh()
                if (permit == null) waiting = true
                return permit != null
            }
            try {
                val accountOwner = AppCore.db.currentOwner().ifBlank { null }
                fun deliver(data: List<Row>, options: List<String>, time: Long, error: String? = null,
                    fromNetwork: Boolean = false, needsLogin: Boolean = false, retryOnResume: Boolean = false) {
                    val graduation = if (tab == MoreTab.FITNESS && data.isNotEmpty())
                        FitnessGraduation.calculate(data.mapNotNull { it.fitnessRecord }) else null
                    val creditTotal = if (tab == MoreTab.CREDITS && time > 0L && accountOwner != null)
                        CreditRecord.total(data.mapNotNull { it.credit }) else null
                    post {
                        if (request != token || !isAttachedToWindow) return@post
                        networkDeferred = waiting
                        if (AppCore.db.currentOwner().ifBlank { null } != accountOwner) {
                            if (manualRefreshPending) finishManualRefresh("账号已变化，请重新刷新", false)
                            loading = false; load(false); return@post
                        }
                        if (manualRefreshPending && (force || fromNetwork || error != null)) manualRefreshError = error
                        // 保存日程可能发生在本次查询读取快照之后；先补读，不把旧快照回填到界面。
                        if (reloadAfterLoad) {
                            if (fromNetwork || error != null) { readError = error; readErrorNeedsLogin = error != null && needsLogin }
                            reloadAfterLoad = false; loading = false; load(false); return@post
                        }
                        val changedOwner = loaded && owner != accountOwner
                        val unchanged = loaded && !changedOwner && rows == data && semesterOptions == options
                        val firstCreditSnapshot = cachedCreditTotal == null && creditTotal != null
                        val creditTotalChanged = cachedCreditTotal != creditTotal
                        cachedCreditTotal = creditTotal
                        retryReadOnResume = retryOnResume
                        loading = false; updateRefreshAvailability()
                        if (!loaded || changedOwner || fromNetwork || error != null || firstCreditSnapshot) {
                            readError = error; readErrorNeedsLogin = error != null && needsLogin
                        }
                        if (manualRefreshPending) finishManualRefresh(manualRefreshError, !unchanged || firstCreditSnapshot)
                        if (unchanged) {
                            updated = time
                            if (tab == MoreTab.FITNESS || creditTotalChanged) render(false, animateUpdate = hostActive && isShown) else renderStatus()
                            retryDeferredRead()
                            return@post
                        }
                        val animateUpdate = loaded && !changedOwner && hostActive && isShown
                        if (changedOwner) {
                            pendingProjection = null; positions.clear(); selectedSemester = null; bindings.clear()
                            resetSearch()
                        }
                        val nextRows = if (!changedOwner) reuseUnchangedRows(data) else data.also { rowIds.clear() }
                        owner = accountOwner; rows = nextRows; semesterOptions = options; updated = time
                        fitnessGraduation = graduation
                        loaded = true; loading = false; updateRefreshAvailability()
                        render(false, animateUpdate = animateUpdate, preserveReading = !changedOwner)
                        retryDeferredRead()
                    }
                }
                val loader = AcademicRecordLoader(accountOwner, force, ::tryNetwork)
                fun readSnapshot() = when (tab) {
                    MoreTab.EXAMS -> loader.exams(currentSemester())
                    MoreTab.FITNESS -> loader.fitness()
                    MoreTab.CREDITS -> loader.credits()
                    else -> error("Unsupported record page")
                }
                val snapshot = if (cancellation == null) readSnapshot() else cancellation.run(::readSnapshot)
                if (snapshot.changedExamSemesters.isNotEmpty()) post {
                    if (AppCore.db.currentOwner() == accountOwner) onExamsChanged(snapshot.changedExamSemesters, snapshot.changedExamDates)
                }
                deliver(snapshot.rows, snapshot.semesters, snapshot.updated, snapshot.error,
                    snapshot.fromNetwork, snapshot.needsLogin, snapshot.retryOnResume)
            } catch (cancelled: java.util.concurrent.CancellationException) {
                if (cancellation?.isCancelled != true) throw cancelled
                post {
                    if (request != token || !isAttachedToWindow) return@post
                    manualRefreshPending = false
                    manualRefreshError = null
                    loading = false
                    refreshFeedback.show("已取消刷新", false)
                    updateRefreshAvailability()
                    renderStatus()
                    if (reloadAfterLoad) {
                        reloadAfterLoad = false
                        load(force = false, allowNetwork = false)
                    }
                }
            } catch (error: Exception) {
                post {
                    if (request == token && isAttachedToWindow) {
                        retryReadOnResume = true
                        readError = PortalIssue.message(error) ?: "读取失败"
                        readErrorNeedsLogin = error is cn.wyu.timetable.net.HttpEngine.SessionExpired
                        loading = false; updateRefreshAvailability(); renderStatus()
                        if (manualRefreshPending) finishManualRefresh(readError, false)
                    }
                }
            } finally { permit?.close() }
        } } catch (error: java.util.concurrent.RejectedExecutionException) {
            manualPermit?.close()
            readError = "刷新启动失败"
            readErrorNeedsLogin = false
            loading = false; updateRefreshAvailability(); renderStatus()
            if (manualRefreshPending) finishManualRefresh(readError, false)
        }
    }

    private fun stableId(row: Row) = row.section?.let { -10L - it.ordinal } ?: rowIds.getOrPut(row) { nextRowId++ }

    private fun rowKey(row: Row): List<Any> = when {
        row.exam != null -> listOf("exam", row.exam.id)
        row.grade != null -> listOf("grade", row.semester, row.grade.id, row.grade.taskId, row.title)
        row.credit != null -> listOf("credit", row.credit.id)
        else -> listOf("fitness", row.fitnessRecord?.semesterCode.orEmpty(), row.title)
    }

    private fun alternateExamKey(row: Row): List<Any>? = row.exam?.takeUnless { it.id.startsWith("manual:") }
        ?.let { listOf(row.semester, it.name.trim(), row.assessment, row.examTag) }

    private fun reuseUnchangedRows(data: List<Row>): List<Row> {
        val originals = rows.groupBy(::rowKey)
        val updated = data.groupBy(::rowKey)
        val originalExams = rows.mapNotNull { row -> alternateExamKey(row)?.let { it to row } }.groupBy({ it.first }, { it.second })
        val updatedExams = data.mapNotNull { row -> alternateExamKey(row)?.let { it to row } }.groupBy({ it.first }, { it.second })
        val available = rows.groupBy { it }.mapValues { ArrayDeque(it.value) }
        val usedIds = hashSetOf<Long>()
        return data.map { row ->
            val key = rowKey(row)
            val exact = available[row]?.removeFirstOrNull()
            val prior = exact ?: originals[key]?.singleOrNull()?.takeIf { updated[key]?.size == 1 }
                ?: alternateExamKey(row)?.let { alternate ->
                    originalExams[alternate]?.singleOrNull()?.takeIf {
                        updatedExams[alternate]?.size == 1 && rowKey(it) !in updated
                    }
                }
            if (prior != null) {
                val id = stableId(prior)
                if (usedIds.add(id)) rowIds[exact ?: row] = id
            }
            exact ?: row
        }
    }

    private fun pruneRowIds() {
        val retained = java.util.Collections.newSetFromMap(java.util.IdentityHashMap<Row, Boolean>())
        retained.addAll(rows)
        rowIds.keys.retainAll(retained)
    }

    private fun updateRefreshAvailability() { refresh.setBusy(loading || AppCore.syncEngine.isRunning) }
    private fun retryDeferredRead() {
        if (networkDeferred && !loading && !AppCore.syncEngine.isRunning && isAttachedToWindow && hostActive && isShown) {
            networkDeferred = false
            load(false)
        }
    }

    private fun finishManualRefresh(error: String?, changed: Boolean) {
        manualRefreshPending = false; manualRefreshError = null
        refreshFeedback.show(error ?: if (changed) "${tab.label}已更新" else "${tab.label}已是最新", false, error == null,
            warning = error != null && isRefreshWarning(error),
            shortMessage = error?.let(::recordFailureLabel))
    }

    private fun recordFailureLabel(error: String): String = when (error) {
        "考试读取失败", "成绩读取失败", "刷新启动失败" -> error
        "考试和成绩读取失败" -> "考务读取失败"
        else -> shortFailureMessage(error, "${tab.label}读取失败")
    }

    private fun phaseColor(phase: ExamPresentation.Phase): Int = when (phase) {
        ExamPresentation.Phase.ACTIVE -> R.color.countdown_live
        ExamPresentation.Phase.UPCOMING -> R.color.accent
        else -> R.color.on_surface_muted
    }

    private fun richCard(row: Row): AcademicCardContent = when {
        row.credit != null -> creditCard(row.credit)
        row.grade != null -> gradeCard(row)
        else -> examCard(row)
    }

    private fun creditCard(credit: CreditRecord): AcademicCardContent {
        val color = when {
            credit.isRejected -> R.color.countdown_next
            credit.isApproved -> R.color.countdown_live
            else -> R.color.countdown_holiday
        }
        val fields = buildList {
            if (credit.type.isNotBlank() && credit.type != credit.title) add("项目类型" to credit.type)
            if (credit.category.isNotBlank() && credit.category != credit.title && credit.category != credit.type) add("项目分类" to credit.category)
            if (credit.award.isNotBlank()) add("奖励" to credit.award)
        }
        val notes = listOfNotNull(credit.createdDate.takeIf(String::isNotBlank)?.let { "申报日期 $it" },
            credit.reviewedDate.takeIf(String::isNotBlank)?.let { "审核日期 $it" }, credit.notes.takeIf(String::isNotBlank)).joinToString("\n")
        val amount = credit.countedAmount
        val hero = amount ?: when {
            credit.isRejected -> ""
            credit.isApproved -> "学分未提供"
            else -> "待认定"
        }
        return AcademicCardContent(credit.title, if (credit.isApproved) "" else credit.status.ifBlank { "审核状态未提供" },
            hero, if (amount != null) "学分" else "", color, fields, notes)
    }

    private fun gradeCard(row: Row): AcademicCardContent {
        val grade = requireNotNull(row.grade)
        val score = GradePresentation.score(grade)
        // 原考试已改期时，门户的低分占位不能作为该场考试的结果。
        val postponed = row.examTag == "已缓考" && score != null && score < 60
        val pending = postponed || !GradePresentation.isPublished(grade)
        val failed = !pending && score != null && score < 60
        val color = when { pending -> R.color.on_surface_muted; failed -> R.color.countdown_next
            score != null -> R.color.countdown_live; else -> R.color.accent }
        val status = when { grade.pendingEvaluation -> "未评教"; pending -> "待公布"
            failed -> "未通过"; else -> "已出成绩" }
        val arrangement = row.exam?.let { examCard(row) }
        if (postponed && arrangement != null) return arrangement
        val phase = if (arrangement != null) examState(row).phase else null
        val showCountdown = pending && (phase == ExamPresentation.Phase.UPCOMING || phase == ExamPresentation.Phase.ACTIVE)
        val footer = listOfNotNull(visibleSemesterLabel(grade.semester), grade.category.takeIf { it.isNotBlank() }).joinToString(" · ")
        val pendingHero = when { postponed -> ""; pending -> status; else -> grade.score }
        val metrics = listOf("绩点" to grade.points.takeUnless { pending }.orEmpty(), "学分" to grade.credits)
        val resultFields = if (arrangement == null) metrics.map { (label, value) -> label to value.ifBlank { "—" } }
            else arrangement.fields + metrics.filter { it.second.isNotBlank() }
        val badge = arrangement?.badge ?: status.takeUnless { pending }.orEmpty()
        val published = !pending && (phase == null || phase == ExamPresentation.Phase.COMPLETED)
        val tags = (arrangement?.tags ?: row.tags) + listOfNotNull(
            "已出成绩".takeIf { published && badge != it },
            status.takeIf { arrangement != null && failed })
        return AcademicCardContent(grade.name, badge,
            if (showCountdown) requireNotNull(arrangement).hero else pendingHero,
            if (showCountdown) requireNotNull(arrangement).heroCaption else if (postponed) "" else if (pending) "成绩状态" else "总评成绩", color,
            resultFields,
            footer, agendaDate = row.date, tags = tags, active = phase == ExamPresentation.Phase.ACTIVE)
    }

    private fun examCard(row: Row): AcademicCardContent {
        val exam = requireNotNull(row.exam)
        val state = examState(row)
        val assessment = row.assessment
        val hero = when (state.phase) {
            ExamPresentation.Phase.UPCOMING -> if (state.remainingDays == 0L) "今天" else "${state.remainingDays} 天"
            ExamPresentation.Phase.COMPLETED -> "—"
            ExamPresentation.Phase.ACTIVE, ExamPresentation.Phase.UNSCHEDULED -> ""
        }
        val date = row.date?.format(java.time.format.DateTimeFormatter.ofPattern("M月d日 E", java.util.Locale.CHINA)) ?: "日期待定"
        val kind = if (exam.id.startsWith("manual:")) "自建考试" else exam.kind.takeIf { it.isNotBlank() && !it.all(Char::isDigit) } ?: "教务考试"
        return AcademicCardContent(exam.name, state.phase.label, hero,
            when (state.phase) {
                ExamPresentation.Phase.UPCOMING -> "距离考试"
                ExamPresentation.Phase.COMPLETED -> "暂无成绩"
                else -> ""
            }, phaseColor(state.phase),
            buildList {
                val time = listOf(exam.startTime, exam.endTime).filter(String::isNotBlank).joinToString("–")
                add("时间" to listOf(date, time).filter(String::isNotBlank).joinToString(" · "))
                val room = exam.location.takeIf(String::isNotBlank)
                val seat = exam.seat.takeIf(String::isNotBlank)?.let { "$it 号座" }
                if (room != null || seat != null || state.phase != ExamPresentation.Phase.COMPLETED)
                    add("考场" to (room ?: "地点待定"))
                if (seat != null) add("座位" to seat)
            },
            listOf(visibleSemesterLabel(exam.semester).orEmpty(), kind.takeUnless {
                (row.examTag.isNotBlank() && it.contains(row.examTag)) || it == "${assessment.label}考试" || it == assessment.label
            }.orEmpty())
                .filter { it.isNotBlank() }.distinct().joinToString(" · "),
            muted = state.phase == ExamPresentation.Phase.COMPLETED, agendaDate = row.date,
            tags = row.tags, active = state.phase == ExamPresentation.Phase.ACTIVE)
    }

    private fun visibleSemesterLabel(code: String): String? = if (code == presentedSemester) null else semesterLabel(code)

    private fun scheduleExamTick(now: Long) {
        timer.removeCallbacks(examTick)
        if (tab != MoreTab.EXAMS || !hostActive || !isShown) return
        timer.postDelayed(examTick, (nextExamBoundary - now + 20L).coerceAtLeast(100L))
    }

    private fun finishVisibleValueTransitions() {
        fun settle(view: View) {
            if (view is DataValueText) view.finish()
            if (view is ViewGroup) for (index in 0 until view.childCount) settle(view.getChildAt(index))
        }
        for (index in 0 until list.childCount) settle(list.getChildAt(index))
    }

    fun retheme(t: Float, from: Boolean, to: Boolean) {
        fraction = t; fromNight = from; toNight = to
        materialScene.setBackgroundColor(palette.color(R.color.app_bg, t, from, to))
        refresh.retheme(t, from, to)
        filter.retheme(t, from, to); sort.retheme(t, from, to)
        searchBar?.retheme(palette, t, from, to)
        listOf(summary, status, creditMatchCount).forEach {
            it.setTextColor(palette.color(it.tag as Int, t, from, to))
        }
        for (i in 0 until list.childCount) {
            val view = list.getChildAt(i)
            val binding = bindings[view] ?: continue
            when (view) {
                is AcademicCardView -> view.retheme(t, from, to)
                is FitnessCardView -> view.retheme(t, from, to)
                is TextView -> binding.row.section?.let { view.setTextColor(palette.color(phaseColor(it), t, from, to)) }
            }
            bindings[view] = binding.copy(fraction = t, from = from, to = to)
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        AppCore.syncEngine.addObserver(refreshObserver)
        updateRefreshAvailability()
    }
    override fun onDetachedFromWindow() {
        AppCore.syncEngine.removeObserver(refreshObserver)
        pause(); token++; loading = false; manualRefreshPending = false; manualRefreshError = null
        filterDialog?.dismiss(); super.onDetachedFromWindow()
    }
}
