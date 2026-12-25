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
import androidx.core.view.doOnPreDraw
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import cn.wyu.timetable.AppCore
import cn.wyu.timetable.R
import cn.wyu.timetable.data.AcademicRecordLoader
import cn.wyu.timetable.data.AcademicRecordRow as Row
import cn.wyu.timetable.data.CreditOrdering
import cn.wyu.timetable.data.ExamPresentation
import cn.wyu.timetable.data.ExamListProjection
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
            historyContent = null
        }
    private var fitnessByProject = true
    private var expandedFitnessProject: String? = null
    private var historyContent: List<cn.wyu.timetable.data.FitnessProjectHistory>? = null
    private var visibleItems = emptyList<AcademicListItem>()
    private var visibleRows = emptyList<Row>()
        set(value) {
            field = value
            visibleItems = if (tab == MoreTab.FITNESS && fitnessByProject && value.isNotEmpty())
                fitnessHistories().map { AcademicListItem.FitnessProject(it) } else AcademicListItem.project(value, tab == MoreTab.EXAMS)
        }
    private var semesterOptions = emptyList<String>()
    // null 跟随当前学期，空串为全部学期，其余值为手动选择。
    private var selectedSemester: String? = null
    private val defaultSort = if (tab == MoreTab.CREDITS) GradeSort.TIME_ASC else GradeSort.SCORE_DESC
    private var gradeSort = defaultSort
    private var appliedGradeSort = gradeSort
    private val supportsSort = tab == MoreTab.EXAMS || tab == MoreTab.CREDITS
    private var searchEditing = false
    private var restoreSearchEditing = false
    private var pausedSearchState: Bundle? = null
    private var searchKeywords = emptyList<String>()
    private var searchAcrossSemesters = false
    private var hasMatchesInOtherSemesters = false
    private var readingScroll = false
    private data class PendingProjection(val restore: Boolean, val animate: Boolean, val preserve: Boolean,
        val transitionResults: Boolean)
    private var pendingProjection: PendingProjection? = null
    private var endedStartPosition = Int.MAX_VALUE
    private var completedRows = emptyList<Row>()
    private var nextRowId = 1L
    private val rowIds = java.util.IdentityHashMap<Row, Long>()
    private val fitnessProjectIds = mutableMapOf<String, Long>()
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
    private val materialScene = GlassSceneLayout(context).apply { setBackgroundColor(context.getColor(R.color.app_bg)) }
    private val searchBar = when (tab) {
        MoreTab.EXAMS -> AcademicSearchBar(context, materialScene, "考试名/考场", ::updateSearchQuery, ::searchEditingChanged)
        MoreTab.CREDITS -> AcademicSearchBar(context, materialScene, "项目名/类型", ::updateSearchQuery, ::searchEditingChanged)
        else -> null
    }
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
        // 标题和卡片内的液态操作可拖出原布局，阅读页的最终裁切统一留给 listViewport。
        clipChildren = false
        clipToPadding = false; setPadding(side, controlsTop(), side, dockBottomPadding)
        itemsCanFocus = true
        descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
        setSelector(android.R.color.transparent)
    }
    private val fitnessMode = AcademicFilterChip(context, materialScene, size = 12, raiseThrough = list) { toggleFitnessMode() }.apply {
        text = "按次查看"
        contentDescription = "切换为按次查看体测"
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
    private val rowMotion = AcademicRowMotion(list) {
        // 固定表头拥有独立身份，列表回正时也能从原位置接续动画。
        if (it == -1) Long.MIN_VALUE else visibleItems.getOrNull(it)?.let(::itemId)
    }
    private val adapter = object : BaseAdapter() {
        override fun getCount() = visibleItems.size
        override fun getItem(position: Int) = visibleItems[position]
        override fun hasStableIds() = true
        override fun getItemId(position: Int): Long = itemId(visibleItems[position])
        override fun areAllItemsEnabled() = false
        override fun isEnabled(position: Int) = visibleItems[position] === AcademicListItem.Search || recordAt(position)?.date != null
        override fun getViewTypeCount() = 4
        override fun getItemViewType(position: Int): Int {
            if (visibleItems[position] is AcademicListItem.FitnessProject) return 3
            // 和固定表头一样排除在通用回收池外，不能把持有输入法连接的 View 当作普通卡片复用。
            val row = recordAt(position) ?: return android.widget.Adapter.IGNORE_ITEM_VIEW_TYPE
            return when {
                row.section != null -> 1
                row.exam != null || row.grade != null || row.credit != null -> 2
                else -> 0
            }
        }
        override fun getView(position: Int, recycled: View?, parent: ViewGroup): View {
            if (visibleItems[position] === AcademicListItem.Search) return requireNotNull(searchBar)
            val project = visibleItems[position] as? AcademicListItem.FitnessProject
            if (project != null) {
                return ((recycled as? FitnessHistoryCardView) ?: FitnessHistoryCardView(context)).apply {
                    onToggle = ::toggleFitnessHistory
                    bind(project.history, fitnessHistoryExpanded(project.history.key), fraction, fromNight, toNight)
                }
            }
            val row = requireNotNull(recordAt(position))
            val binding = bindingFor(row)
            val sectionTop = when {
                position == 0 -> 0
                visibleItems[position - 1] === AcademicListItem.Search -> dp(4)
                else -> dp(14)
            }
            if (recycled != null && bindings[recycled] == binding &&
                (row.section == null || recycled.paddingTop == sectionTop)) {
                return recycled
            }
            val view = when (getItemViewType(position)) {
                1 -> ((recycled as? DataValueText) ?: DataValueText(context).apply {
                    setAppTextSize(16f)
                    setTypeface(typeface, Typeface.BOLD)
                    androidx.core.view.ViewCompat.setAccessibilityHeading(this, true)
                }).apply {
                    setPadding(dp(4), sectionTop, dp(4), dp(2))
                    val previous = bindings[this]?.row?.takeIf {
                        it.section == row.section && hostActive && this@AcademicRecordPage.isShown
                    }?.let { "${it.title} · ${it.value}" }
                    show("${row.title} · ${row.value}", previous, numbersOnly = true)
                    setTextColor(palette.color(AcademicCardColors.phase(row.section!!), fraction, fromNight, toNight))
                }
                2 -> ((recycled as? AcademicCardView) ?: AcademicCardView(context, materialScene, onDate)).apply {
                    val content = richCard(row)
                    bind(content, fraction, fromNight, toNight, priorRecordCards[binding.id])
                    setScoreEditor(if (content.editableScore && tab == MoreTab.EXAMS) ({ editScore(row) }) else null)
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
        val column = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false; clipToPadding = false
        }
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
            clipChildren = false; clipToPadding = false
            gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(12), 0, dp(8))
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                summary.setAppTextSize(13f)
                summary.includeFontPadding = false
                addView(summary)
            }, LinearLayout.LayoutParams(0, -2, 1f))
            if (tab == MoreTab.FITNESS) addView(filterSlot(fitnessMode), LinearLayout.LayoutParams(-2, -2))
            if (tab == MoreTab.EXAMS) addView(semesterSlot, LinearLayout.LayoutParams(dp(232), -2))
            if (tab == MoreTab.CREDITS) addView(creditMatchCount, LinearLayout.LayoutParams(-2, -2).apply {
                marginStart = dp(8)
            })
        }
        if (tab == MoreTab.CREDITS) searchBar?.let { column.addView(it, LinearLayout.LayoutParams(-1, -2)) }
        column.addView(heading)
        // Header 属于列表内容，不以固定背景遮住顶部玻璃的采样。
        list.addHeaderView(column, null, tab == MoreTab.CREDITS)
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
        pausedSearchState?.let {
            searchBar?.restoreState(it)
            restoreSearchEditing = it.getBoolean("editing")
            pausedSearchState = null
        }
        clearRowsIfOwnerChanged()
        if (loaded && tab == MoreTab.EXAMS) refreshClock()
        restoreSearchInput()
        if (!loaded || retryReadOnResume || networkDeferred) load(false)
    }
    fun pause(preserveSearch: Boolean = false) {
        if (preserveSearch) pausedSearchState = searchBar?.saveState()
        else { pausedSearchState = null; restoreSearchEditing = false }
        hostActive = false
        searchBar?.finishEditing()
        readingScroll = false
        flushProjection()
        timer.removeCallbacks(examTick)
        pendingSearch?.let { timer.removeCallbacks(it); pendingSearch = null; it.run() }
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
        expandedFitnessProject = null
        fitnessProjectIds.clear()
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
        if (tab == MoreTab.FITNESS) {
            state.putBoolean("fitnessByProject", fitnessByProject)
            state.putString("fitnessHistoryProject", expandedFitnessProject)
        }
        state.putString("moreFilter:${tab.name}", selectedSemester)
        state.putString("moreSort:${tab.name}", gradeSort.name)
        searchBar?.let { search ->
            state.putBundle("moreSearch:${tab.name}", (pausedSearchState?.let(::Bundle) ?: search.saveState()).apply {
                putBoolean("allSemesters", searchAcrossSemesters)
            })
        }
    }
    fun restoreState(state: Bundle) {
        if (tab == MoreTab.FITNESS) {
            fitnessByProject = state.getBoolean("fitnessByProject", true)
            expandedFitnessProject = state.getString("fitnessHistoryProject")
            updateFitnessMode(false)
        }
        selectedSemester = state.getString("moreFilter:${tab.name}")
        gradeSort = GradeSort.entries.firstOrNull { it.name == state.getString("moreSort:${tab.name}") } ?: defaultSort
        state.getBundle("moreSearch:${tab.name}")?.let { saved ->
            searchBar?.restoreState(saved)
            searchKeywords = AcademicRecordSearch.keywords(saved.getString("text").orEmpty())
            searchAcrossSemesters = saved.getBoolean("allSemesters") && searchKeywords.isNotEmpty()
            restoreSearchEditing = saved.getBoolean("editing")
        }
        render(false)
    }

    private fun searchEditingChanged(editing: Boolean) { searchEditing = editing }

    private fun restoreSearchInput() {
        if (!restoreSearchEditing || !hostActive || !isShown || !loaded) return
        restoreSearchEditing = false
        val position = if (tab == MoreTab.EXAMS) visibleItems.indexOf(AcademicListItem.Search) + list.headerViewsCount else 0
        list.setSelectionFromTop(position, 0)
        androidx.core.view.OneShotPreDrawListener.add(list) {
            if (hostActive && isShown) searchBar?.startEditing()
        }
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
        val before = visibleRows.takeLast(ordered.size)
        if (before == ordered) return
        val previous = if (hostActive) rowMotion.captureSort(before.map(::stableId)) else null
        val first = list.firstVisiblePosition
        val offset = (list.getChildAt(0)?.top ?: list.paddingTop) - list.paddingTop
        visibleRows = visibleRows.dropLast(ordered.size) + ordered
        adapter.notifyDataSetChanged()
        list.setSelectionFromTop(first, offset)
        rowMotion.playSort(previous, ordered.map(::stableId))
    }

    private fun fitnessHistories(): List<cn.wyu.timetable.data.FitnessProjectHistory> = historyContent
        ?: cn.wyu.timetable.data.FitnessHistory.create(rows.mapNotNull { it.fitnessRecord }).also { historyContent = it }

    private fun fitnessHistoryExpanded(key: String): Boolean = key ==
        (expandedFitnessProject ?: fitnessHistories().firstOrNull()?.key)

    private fun toggleFitnessHistory(key: String) {
        rowMotion.finish()
        expandedFitnessProject = if (fitnessHistoryExpanded(key)) "" else key
        for (index in 0 until list.childCount) {
            val card = list.getChildAt(index) as? FitnessHistoryCardView ?: continue
            card.boundContent?.let { card.setExpanded(fitnessHistoryExpanded(it.key), hostActive && isShown) }
        }
    }

    private fun updateFitnessMode(animate: Boolean) {
        fitnessMode.updateText(if (fitnessByProject) "按次查看" else "按项目查看", animate)
        fitnessMode.contentDescription = if (fitnessByProject) "切换为按次查看体测" else "切换为按项目查看体测"
    }

    private fun toggleFitnessMode() {
        rowMotion.finish()
        val previous = rowMotion.capture()
        val oldIds = visibleItems.mapTo(hashSetOf(), ::itemId)
        val outgoing = rowMotion.captureRemoved(oldIds)
        fitnessByProject = !fitnessByProject
        visibleRows = visibleRows
        updateFitnessMode(hostActive && isShown)
        adapter.notifyDataSetChanged()
        list.setSelection(0)
        val nextIds = visibleItems.mapTo(hashSetOf(), ::itemId)
        rowMotion.play(previous, nextIds - oldIds, outgoing)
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
            if (choice != effectiveSemester() || searchAcrossSemesters) {
                searchAcrossSemesters = false
                selectedSemester = choice
                // 切换筛选沿用当前可见位置，不跳回顶部或另一个学期的旧阅读位置。
                render(false, preserveReading = true, transitionResults = true)
            }
        }
    }

    private var pendingSearch: Runnable? = null
    private fun updateSearchQuery(query: String) {
        pendingSearch?.let(timer::removeCallbacks)
        val task = Runnable { pendingSearch = null; applySearchQuery(query) }
        pendingSearch = task
        timer.postDelayed(task, if (query.isEmpty()) 0L else 180L)
    }

    private fun applySearchQuery(query: String) {
        val keywords = AcademicRecordSearch.keywords(query)
        if (keywords == searchKeywords) return
        if (searchKeywords.isEmpty()) positions[presentedSemester] = readingPosition()
        searchKeywords = keywords
        if (keywords.isEmpty()) searchAcrossSemesters = false
        render(false, preserveReading = true, transitionResults = true)
    }

    private fun resetSearch() {
        pausedSearchState = null
        restoreSearchEditing = false
        searchKeywords = emptyList()
        searchAcrossSemesters = false
        searchBar?.clearQuery()
    }

    private fun readingPosition(rememberFollowing: Boolean = false): ReadingPosition {
        val index = list.firstVisiblePosition - list.headerViewsCount
        val offset = (list.getChildAt(0)?.top ?: list.paddingTop) - list.paddingTop
        val following = if (rememberFollowing) visibleItems.asSequence().drop((index + 1).coerceAtLeast(0))
            .filterIsInstance<AcademicListItem.Record>().map { it.row }.filter { it.section == null }.map(::stableId).toList() else emptyList()
        return ReadingPosition(visibleItems.getOrNull(index)?.let(::itemId), index, offset, following)
    }

    private fun restoreReading(position: ReadingPosition) {
        if (position.index < 0) { list.setSelectionFromTop(0, position.offset); return }
        val indexes = visibleItems.withIndex().associate { (index, item) -> itemId(item) to index }
        val matched = indexes[position.id] ?: position.following.firstNotNullOfOrNull { indexes[it] }
        val index = matched ?: position.index.coerceIn(0, visibleItems.lastIndex.coerceAtLeast(0))
        list.setSelectionFromTop(index + list.headerViewsCount, position.offset)
    }

    private fun semesterLabel(code: String) = if (code.matches(Regex("20\\d{4}")))
        SemesterDiscovery.synthesizeLabel(code) else code.ifBlank { "学期待定" }

    private fun examDate(now: Long): LocalDate = Instant.ofEpochMilli(now).atZone(examZone).toLocalDate()

    private fun currentSemester(now: Long = currentTime()): String = WeekMath.defaultSemesterCode(examDate(now))

    private fun effectiveSemester(now: Long = currentTime()): String =
        selectedSemester ?: currentSemester(now)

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
        if (pending != null) render(pending.restore, pending.animate && hostActive, pending.preserve,
            pending.transitionResults)
        else applySort()
    }

    private fun render(restoreScroll: Boolean, animateUpdate: Boolean = false, preserveReading: Boolean = false,
        transitionResults: Boolean = false) {
        if (readingScroll && (restoreScroll || preserveReading)) {
            val pending = pendingProjection
            pendingProjection = PendingProjection(restoreScroll || pending?.restore == true,
                animateUpdate || pending?.animate == true, preserveReading || pending?.preserve == true,
                transitionResults || pending?.transitionResults == true)
            return
        }
        val now = currentTime()
        val semester = effectiveSemester(now)
        val today = examDate(now)
        val previousItems = visibleItems
        val previousRows = visibleRows
        val anchor = if (preserveReading && list.childCount > 0) readingPosition(rememberFollowing = true) else null
        val scopeChanged = presentedSemester != semester
        val clockChanged = tab == MoreTab.EXAMS && previousRows.any { row ->
            row.timing != null && ExamPresentation.of(row.timing, now, today) != ExamPresentation.of(row.timing, examTime, examDay)
        }
        val animateRows = hostActive && isShown &&
            (transitionResults || animateUpdate || (tab == MoreTab.EXAMS && (clockChanged || (scopeChanged && restoreScroll))))
        fun animatedIds(records: List<Row>): Set<Long> {
            val affected = if (transitionResults && tab == MoreTab.EXAMS)
                records.dropWhile { it.section != ExamPresentation.Phase.COMPLETED } else records
            return affected.mapTo(hashSetOf(), ::stableId)
        }
        val previousPositions = if (animateRows) rowMotion.capture(includePadding = transitionResults) else emptyMap()
        if (animateRows || (tab == MoreTab.CREDITS && animateUpdate)) captureRecordCards()
        if (tab == MoreTab.FITNESS && animateUpdate) captureFitnessCards()
        val matches = if (searchKeywords.isEmpty()) rows else {
            val index = searchIndex ?: AcademicRecordSearch(rows).also { searchIndex = it }
            index.find(searchKeywords)
        }
        val filtered = if (tab != MoreTab.EXAMS || semester.isEmpty()) matches else matches.filter { it.semester == semester }
        val exams = if (tab == MoreTab.EXAMS) ExamListProjection.create(rows, matches, semester, now, today,
            completedSemester = if (searchAcrossSemesters) "" else semester) else null
        val groups = exams?.groups.orEmpty()
        val projectedRows = if (exams != null) {
            val results = exams.completed
            val ordered = if (results == completedRows && appliedGradeSort == gradeSort) previousRows.takeLast(results.size)
                else ExamResultOrdering.sorted(results, gradeSort)
            completedRows = results
            appliedGradeSort = gradeSort
            exams.rows(ordered)
        } else if (tab == MoreTab.CREDITS) {
            appliedGradeSort = gradeSort
            CreditOrdering.sorted(filtered, gradeSort)
        } else filtered
        val changed = previousRows != projectedRows
        val byProject = tab == MoreTab.FITNESS && fitnessByProject
        val previousIds = if (animateRows && (changed || transitionResults)) {
            if (byProject) previousItems.mapTo(hashSetOf(), ::itemId) else animatedIds(previousRows)
        } else emptySet()
        val nextIds = if (animateRows && (changed || transitionResults)) {
            if (byProject) fitnessHistories().mapTo(hashSetOf()) { itemId(AcademicListItem.FitnessProject(it)) }
            else animatedIds(projectedRows)
        } else emptySet()
        val removed = if (animateRows && (transitionResults || (animateUpdate && !scopeChanged))) {
            rowMotion.captureRemoved(previousIds - nextIds, includePadding = transitionResults)
        } else emptyList()
        examTime = now; examDay = today; presentedSemester = semester
        visibleRows = projectedRows
        val searching = searchKeywords.isNotEmpty()
        val matchCount = if (searching) (if (tab == MoreTab.EXAMS) completedRows.size else projectedRows.size) else 0
        hasMatchesInOtherSemesters = searching && exams?.hasMatchesInOtherSemesters == true
        if (tab == MoreTab.EXAMS) searchBar?.showResult(when {
            !searching -> ""
            matchCount > 0 -> if (searchAcrossSemesters) "全部学期 · 匹配 $matchCount 条" else "匹配 $matchCount 条"
            hasMatchesInOtherSemesters -> "本学期无匹配 · 搜索全部学期"
            else -> "无匹配考试"
        }, animate = hostActive && isShown && transitionResults, action = if (hasMatchesInOtherSemesters && matchCount == 0) ({
            searchBar?.finishEditing()
            searchAcrossSemesters = true
            render(false, preserveReading = true, transitionResults = true)
        }) else null)
        endedStartPosition = if (completedRows.isEmpty()) Int.MAX_VALUE else visibleItems.size - completedRows.size - 1
        sort.describe("排序：${sortLabel(gradeSort)}")
        val nextSummary = when (tab) {
            MoreTab.EXAMS -> {
                filter.updateText(filterCaption(semester), animate = hostActive && isShown)
                filter.contentDescription = "${tab.label}学期筛选：${if (semester.isEmpty()) "全部学期" else semesterLabel(semester)}"
                val upcoming = groups[ExamPresentation.Phase.UPCOMING].orEmpty().size
                val compactSummary = pageWidth() - listSidePadding() * 2 - semesterSlotWidth(pageWidth() - listSidePadding() * 2) <
                    android.text.Layout.getDesiredWidth("已出成绩 00 门", summary.paint)
                val published = rows.count { (semester.isEmpty() || it.semester == semester) &&
                    !it.hasDeferredPlaceholder && it.grade?.let(GradePresentation::isPublished) == true }
                statistics("待考 $upcoming 场", "${if (compactSummary) "成绩" else "已出成绩"} $published 门")
            }
            MoreTab.CREDITS -> {
                creditMatchCount.visibility = GONE
                searchBar?.showResult(when {
                    !searching -> ""
                    matchCount == 0 -> "无匹配记录"
                    else -> "匹配 $matchCount 条"
                }, animate = hostActive && isShown && transitionResults)
                creditTotal()
            }
            MoreTab.FITNESS -> fitnessTotal()
            else -> ""
        }
        if (!android.text.TextUtils.equals(summary.text, nextSummary)) {
            val previous = summary.text.takeIf { it.isNotEmpty() && hostActive && isShown &&
                (transitionResults || animateUpdate || clockChanged) }
            summary.show(nextSummary, previous, numbersOnly = tab == MoreTab.EXAMS)
        }
        if (changed || scopeChanged) adapter.notifyDataSetChanged()
        else if (clockChanged) rebindVisibleExamCards()
        if (animateRows && transitionResults) {
            // 短列表会由 ListView 校正滚动边界，学期切换时连同标题和检索栏一起衔接这段位移。
            rowMotion.play(if (scopeChanged) previousPositions else previousPositions.filterKeys { it in previousIds },
                nextIds - previousPositions.keys, removed, if (scopeChanged) ({ 0 }) else ::resultsTop)
        } else if (animateRows && (changed || scopeChanged)) {
            rowMotion.play(previousPositions, if (scopeChanged) emptySet() else nextIds - previousIds, removed)
        }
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
        else if ((changed || scopeChanged) && anchor != null && !searchEditing) restoreReading(anchor)
        pruneRowIds()
        renderStatus()
        if ((animateUpdate || transitionResults) && changed) initialReveal.finish()
        restoreSearchInput()
    }

    private fun resultsTop(): Int {
        // 成绩区从检索栏后开始，学分区从固定表头后开始。
        val boundary = if (tab == MoreTab.EXAMS) {
            visibleItems.indexOf(AcademicListItem.Search) + list.headerViewsCount
        } else 0
        return list.getChildAt(boundary - list.firstVisiblePosition)?.bottom?.coerceAtLeast(0) ?: 0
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
            val row = recordAt(list.firstVisiblePosition + index - list.headerViewsCount) ?: continue
            val binding = bindingFor(row)
            if (bindings[view] == binding) continue
            view.bind(richCard(row), fraction, fromNight, toNight, priorRecordCards[binding.id])
            bindings[view] = binding
        }
    }

    private fun renderStatus() {
        val noRows = visibleRows.isEmpty()
        val noMatch = noRows && searchKeywords.isNotEmpty() && rows.isNotEmpty()
        val offerAllSemesters = noMatch && hasMatchesInOtherSemesters && tab != MoreTab.EXAMS
        val showError = noRows && !noMatch && !loading && readError != null
        val next = when {
            !noRows -> ""
            offerAllSemesters -> "本学期无匹配 · 搜索全部学期"
            noMatch -> ""
            loading -> "读取${tab.label}…"
            showError && readErrorNeedsLogin -> "${shortFailureMessage(readError.orEmpty(), "请先登录")} · 前往设置"
            showError -> "${recordFailureLabel(readError.orEmpty())} · 重试"
            networkDeferred -> "等待读取${tab.label}…"
            !loaded -> ""
            tab == MoreTab.EXAMS -> "暂无考试"
            else -> "暂无${tab.label}"
        }
        if (next != statusTarget) {
            statusTarget = next
            status.animate().cancel()
            val visibleUpdate = hostActive && isShown && status.isLaidOut && ValueAnimator.areAnimatorsEnabled()
            if (next.isEmpty() && visibleUpdate) {
                status.finish()
                status.importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
                status.animate().alpha(0f).setDuration(cn.wyu.timetable.ui.MotionTiming.duration(150)).withEndAction {
                    if (statusTarget.isEmpty()) { status.visibility = GONE; status.text = "" }
                }.start()
            } else {
                val hidden = status.visibility != VISIBLE
                status.importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_AUTO
                status.visibility = if (next.isEmpty()) GONE else VISIBLE
                if (visibleUpdate) {
                    if (hidden) status.alpha = 0f
                    status.animate().alpha(1f).setDuration(cn.wyu.timetable.ui.MotionTiming.duration(170)).start()
                } else status.alpha = 1f
                status.show(next, status.text.takeIf { visibleUpdate && !hidden && it.isNotEmpty() })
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

    private fun recordAt(position: Int) = (visibleItems.getOrNull(position) as? AcademicListItem.Record)?.row
    private fun itemId(item: AcademicListItem): Long = when (item) {
        AcademicListItem.Search -> -20L
        is AcademicListItem.FitnessProject -> fitnessProjectIds.getOrPut(item.history.key) { nextRowId++ }
        is AcademicListItem.Record -> stableId(item.row)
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
        if (tab == MoreTab.FITNESS) fitnessProjectIds.keys.retainAll(fitnessHistories().map { it.key }.toSet())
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

    private fun editScore(row: Row) {
        val activity = context as? Activity ?: return
        val account = owner ?: run {
            refreshFeedback.show("请先登录", false, warning = true)
            return
        }
        val edits = cn.wyu.timetable.data.GradeScoreEdits(AppCore.prefs)
        val input = androidx.appcompat.widget.AppCompatEditText(context).apply {
            hint = "分数或等级"
            inputType = android.text.InputType.TYPE_CLASS_TEXT
            setSingleLine()
            cn.wyu.timetable.ui.Widgets.styleField(this)
            setText(row.grade?.takeUnless { it.pendingEvaluation }?.score.orEmpty())
            selectAll()
        }
        var saving = false
        lateinit var dialog: android.app.Dialog
        fun canUpdatePage() = isAttachedToWindow && !activity.isFinishing && !activity.isDestroyed &&
            AppCore.db.currentOwner() == account
        fun save(restore: Boolean) {
            // 页面与执行器都在主线程销毁，关闭后无需再提交编辑。
            if (saving || executor.isShutdown || !canUpdatePage()) return
            val score = input.text.toString().trim()
            if (!restore) cn.wyu.timetable.data.GradeScoreEdits.validationError(score)?.let {
                input.error = it
                return
            }
            saving = true
            executor.execute {
                val result = runCatching {
                    AppCore.db.withTransaction {
                        AppCore.db.requireOwner(account)
                        if (restore) edits.restore(account, row) else edits.save(account, row, score)
                    }
                }
                activity.runOnUiThread {
                    saving = false
                    if (!canUpdatePage()) return@runOnUiThread
                    result.onSuccess {
                        val update = {
                            if (canUpdatePage()) {
                                refreshFeedback.show(if (restore) "已恢复成绩" else "分数已保存", false)
                                if (loading) reloadAfterLoad = true else load(false, allowNetwork = false)
                            }
                        }
                        if (dialog.isShowing) GlassDialog.dismissThen(dialog, update) else update()
                    }.onFailure { if (dialog.isShowing) input.error = "保存失败" }
                }
            }
        }
        dialog = GlassDialog.show(activity, "编辑分数", message = "仅本机", content = input,
            positive = "保存", dismissOnPositive = false, onPositive = { save(false) },
            neutral = "恢复教务成绩".takeIf { row.localScore }, dismissOnNeutral = false,
            onNeutral = { save(true) })
        input.doOnPreDraw {
            if (dialog.isShowing) {
                input.requestFocus()
                androidx.core.view.SoftwareKeyboardControllerCompat(input).show()
            }
        }
    }

    private fun richCard(row: Row): AcademicCardContent =
        AcademicCardPresentation.create(row, examState(row), ::visibleSemesterLabel)

    private fun visibleSemesterLabel(code: String): String? = if (tab == MoreTab.EXAMS && code == presentedSemester) null else semesterLabel(code)

    private fun scheduleExamTick(now: Long) {
        timer.removeCallbacks(examTick)
        if (tab != MoreTab.EXAMS || !hostActive || !isShown) return
        timer.postDelayed(examTick, (nextExamBoundary - now + 20L).coerceAtLeast(100L))
    }

    private fun finishVisibleValueTransitions() {
        fun settle(view: View) {
            if (view is DataValueText) view.finish()
            if (view is AcademicRevealFrame) view.finishReveal()
            // 历史记录结束退场时会移出父容器，从后向前收尾，避免跳过兄弟节点。
            if (view is ViewGroup) for (index in view.childCount - 1 downTo 0) settle(view.getChildAt(index))
        }
        for (index in 0 until list.childCount) settle(list.getChildAt(index))
    }

    fun retheme(t: Float, from: Boolean, to: Boolean) {
        fraction = t; fromNight = from; toNight = to
        materialScene.setBackgroundColor(palette.color(R.color.app_bg, t, from, to))
        refresh.retheme(t, from, to)
        filter.retheme(t, from, to); sort.retheme(t, from, to); fitnessMode.retheme(t, from, to)
        searchBar?.retheme(palette, t, from, to)
        listOf(summary, status, creditMatchCount).forEach {
            it.setTextColor(palette.color(it.tag as Int, t, from, to))
        }
        for (i in 0 until list.childCount) {
            val view = list.getChildAt(i)
            if (view is FitnessHistoryCardView) { view.retheme(t, from, to); continue }
            val binding = bindings[view] ?: continue
            when (view) {
                is AcademicCardView -> view.retheme(t, from, to)
                is FitnessCardView -> view.retheme(t, from, to)
                is TextView -> binding.row.section?.let { view.setTextColor(palette.color(AcademicCardColors.phase(it), t, from, to)) }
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
