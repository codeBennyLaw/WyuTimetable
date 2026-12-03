package cn.wyu.timetable.ui

import android.app.Activity
import android.content.Context
import android.graphics.Canvas
import android.graphics.Typeface
import android.os.Bundle
import android.os.Parcelable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import androidx.core.widget.doAfterTextChanged
import cn.wyu.timetable.net.AcademicReadClient
import cn.wyu.timetable.AppCore
import cn.wyu.timetable.R
import cn.wyu.timetable.data.AcademicReadRepository
import cn.wyu.timetable.data.Exam
import cn.wyu.timetable.data.GradePresentation
import cn.wyu.timetable.data.GradeSort
import cn.wyu.timetable.data.FitnessPresentation
import cn.wyu.timetable.data.FitnessCardContent
import cn.wyu.timetable.data.FitnessGraduation
import cn.wyu.timetable.net.FitnessRecord
import cn.wyu.timetable.net.GradeRecord
import cn.wyu.timetable.net.CreditRecord
import cn.wyu.timetable.data.ExamPresentation
import cn.wyu.timetable.data.ExamAssessment
import cn.wyu.timetable.data.ExamClassification
import cn.wyu.timetable.data.ExamRecordProjection
import cn.wyu.timetable.data.ExamResultOrdering
import cn.wyu.timetable.net.AcademicContent
import cn.wyu.timetable.net.SemesterDiscovery
import cn.wyu.timetable.net.WeekMath
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.ExecutorService

/** 考试安排与成绩合并阅读，体测沿用可复用的原生列表。 */
internal class AcademicRecordPage(context: Context, val tab: MoreTab, private val executor: ExecutorService,
    private val onDate: (LocalDate) -> Unit, private val onExamsChanged: (Set<String>) -> Unit,
    private val onLogin: () -> Unit, private val currentTime: () -> Long = System::currentTimeMillis) : FrameLayout(context) {
    private val opacity = SurfaceOpacity()
    init { setWillNotDraw(false); clipChildren = false; clipToPadding = false }
    override fun onSetAlpha(alpha: Int) = opacity.set(alpha)
    override fun draw(canvas: Canvas) = opacity.draw(this, canvas) { super.draw(it) }

    private data class Row(override val title: String, val value: String, val details: String, override val semester: String = "",
        val date: LocalDate? = null, override val exam: Exam? = null, val examTag: String = "",
        val section: ExamPresentation.Phase? = null, override val grade: GradeRecord? = null, val fitness: FitnessCardContent? = null,
        val tags: List<String> = emptyList(), val credit: CreditRecord? = null, val fitnessRecord: FitnessRecord? = null,
        val timing: ExamPresentation.Timing? = null, val assessment: ExamAssessment = ExamAssessment.UNKNOWN) : ExamResultOrdering.Item
    private val palette = ThemePalette(context)
    private var fraction = 1f
    private var fromNight = Glass.isNight(context)
    private var toNight = fromNight
    private var rows = emptyList<Row>()
    private var visibleRows = emptyList<Row>()
    private var semesterOptions = emptyList<String>()
    // null 跟随当前学期，空串为全部学期，其余值为手动选择。
    private var selectedSemester: String? = null
    private var gradeSort = GradeSort.SCORE_DESC
    private var endedStartPosition = Int.MAX_VALUE
    private var completedRows = emptyList<Row>()
    private var nextRowId = 1L
    private val rowIds = java.util.IdentityHashMap<Row, Long>()
    private data class Binding(val row: Row, val fraction: Float, val from: Boolean, val to: Boolean,
        val examState: ExamPresentation? = null, val semesterLabel: String? = null)
    private val bindings = java.util.WeakHashMap<View, Binding>()
    private val positions = mutableMapOf<String, Parcelable?>()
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
    private val materialScene = GlassSceneLayout(context).apply { setBackgroundColor(context.getColor(R.color.app_bg)) }
    private val summary = label("", 12, R.color.on_surface_muted)
    private val filter = AcademicFilterChip(context, materialScene, size = 12, fixedWidthDp = 216, glass = false, alignEnd = true) { chooseSemester() }.apply { text = "全部学期 ▾" }
    private val sort = DockRefreshButton(context, "排序", R.drawable.ic_sort, dialogAction = true) { chooseSort() }
    private val refresh = DockRefreshButton(context, "刷新${tab.label}", refreshControl = true) { load(true) }
    private val bodyScene = GlassSceneLayout(context)
    private val refreshFeedback by lazy { RefreshFeedback(context, bodyScene) }
    private val status = label("", 13, R.color.on_surface_muted).apply {
        setPadding(0, dp(8), 0, dp(8)); accessibilityLiveRegion = ACCESSIBILITY_LIVE_REGION_POLITE
        gravity = Gravity.CENTER
        minimumHeight = dp(48)
        visibility = GONE
        doAfterTextChanged { visibility = if (it.isNullOrBlank()) GONE else VISIBLE }
    }
    private val list = ListView(context).apply {
        divider = null; dividerHeight = dp(6); isVerticalScrollBarEnabled = false
        clipToPadding = false; setPadding(dp(20), dp(if (tab == MoreTab.EXAMS) 64 else 72), dp(20), dp(184))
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
    private val contentTransition = ReadingContentTransition(list)
    private val endedTransition = ListSectionTransition(list) { endedStartPosition }
    private val adapter = object : BaseAdapter() {
        override fun getCount() = visibleRows.size
        override fun getItem(position: Int) = visibleRows[position]
        override fun hasStableIds() = true
        override fun getItemId(position: Int): Long {
            val row = visibleRows[position]
            return row.section?.let { -10L - it.ordinal } ?: rowIds.getOrPut(row) { nextRowId++ }
        }
        override fun areAllItemsEnabled() = false
        override fun isEnabled(position: Int) = visibleRows[position].date != null
        override fun getViewTypeCount() = 3
        override fun getItemViewType(position: Int) = when { visibleRows[position].section != null -> 1; visibleRows[position].exam != null || visibleRows[position].grade != null || visibleRows[position].credit != null -> 2; else -> 0 }
        override fun getView(position: Int, recycled: View?, parent: ViewGroup): View {
            val row = visibleRows[position]
            val binding = bindingFor(row)
            if (recycled != null && bindings[recycled] == binding) {
                endedTransition.style(recycled, position)
                return recycled
            }
            val view = when (getItemViewType(position)) {
                1 -> ((recycled as? TextView) ?: label("", 16, R.color.on_surface).apply {
                    setTypeface(typeface, Typeface.BOLD); setPadding(dp(4), dp(14), dp(4), dp(2))
                    androidx.core.view.ViewCompat.setAccessibilityHeading(this, true)
                }).apply { text = "${row.title} · ${row.value}"; setTextColor(palette.color(phaseColor(row.section!!), fraction, fromNight, toNight)) }
                2 -> ((recycled as? AcademicCardView) ?: AcademicCardView(context, materialScene, onDate)).apply {
                    bind(richCard(row), fraction, fromNight, toNight)
                }
                else -> ((recycled as? FitnessCardView) ?: FitnessCardView(context)).apply {
                    bind(requireNotNull(row.fitness), fraction, fromNight, toNight)
                }
            }
            bindings[view] = binding
            endedTransition.style(view, position)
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
                summary.textSize = 13f
                summary.includeFontPadding = false
                addView(summary)
            }, LinearLayout.LayoutParams(0, -2, 1f))
            if (tab == MoreTab.EXAMS) addView(semesterSlot, LinearLayout.LayoutParams(dp(232), -2))
        }
        column.addView(heading)
        // Header 属于列表内容，不以固定背景遮住顶部玻璃的采样。
        list.addHeaderView(column, null, false)
        list.adapter = adapter
        bodyScene.addView(listViewport, LayoutParams(-1, -1))
        addView(materialScene, LayoutParams(-1, -1))
        addView(bodyScene, LayoutParams(-1, -1))
        addView(refresh, LayoutParams(dp(60), dp(60), Gravity.BOTTOM or Gravity.END).apply { bottomMargin = dp(14); rightMargin = dp(12) })
        refresh.bind(bodyScene)
        if (tab == MoreTab.EXAMS) {
            addView(sort, LayoutParams(dp(60), dp(60), Gravity.BOTTOM or Gravity.END).apply { bottomMargin = dp(86); rightMargin = dp(12) })
            sort.bind(bodyScene)
        }
        addView(refreshFeedback, LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
            bottomMargin = dp(82)
            marginStart = dp(20); marginEnd = dp(20)
        })
    }

    private fun label(value: String, size: Int, color: Int) = TextView(context).apply {
        text = value; textSize = size.toFloat(); tag = color
        setTextColor(palette.color(color, fraction, fromNight, toNight))
    }
    private fun dp(value: Int) = Glass.dp(context, value)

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
        timer.removeCallbacks(examTick)
        initialReveal.finish()
        contentTransition.finish()
        endedTransition.finish()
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
        if (now < examTime || now >= nextExamBoundary) render(false) else scheduleExamTick(now)
    }

    private fun clearRowsIfOwnerChanged() {
        if (!loaded || owner == AppCore.db.currentOwner().ifBlank { null }) return
        contentTransition.finish()
        endedTransition.finish()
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
        render(false)
    }
    fun alignWithDock(placement: DockPlacement) {
        refresh.alignWithDock(placement)
        sort.takeIf { it.parent != null }?.alignWithDock(placement, 1)
        list.setPadding(dp(20), systemTopInset + dp(if (tab == MoreTab.EXAMS) 64 else 72), dp(20),
            placement.contentBottomPadding(if (tab == MoreTab.EXAMS) 2 else 1, dp(72), dp(14)))
    }

    fun applyTopInset(inset: Int) {
        systemTopInset = inset
        list.setPadding(list.paddingLeft, inset + dp(if (tab == MoreTab.EXAMS) 64 else 72), list.paddingRight, list.paddingBottom)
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

    private fun chooseSort() {
        if (filterDialog?.isShowing == true) return
        filterDialog = GlassDialog.showList(context as Activity, "排序", GradeSort.entries.map { it.label }, cancelLabel = null) { index ->
            val choice = GradeSort.entries[index]
            if (choice == gradeSort) return@showList
            val baseline = completedRows
            val ordered = ExamResultOrdering.sorted(baseline, choice)
            gradeSort = choice
            sort.describe("排序：${gradeSort.label}")
            if (visibleRows.takeLast(baseline.size) == ordered) {
                endedTransition.finish()
                return@showList
            }
            endedTransition.change {
                val next = if (completedRows === baseline && gradeSort == choice) ordered else ExamResultOrdering.sorted(completedRows, gradeSort)
                if (visibleRows.takeLast(next.size) == next) return@change
                val first = list.firstVisiblePosition
                val offset = (list.getChildAt(0)?.top ?: list.paddingTop) - list.paddingTop
                visibleRows = visibleRows.dropLast(next.size) + next
                adapter.notifyDataSetChanged()
                list.setSelectionFromTop(first, offset)
            }
        }
    }

    private fun chooseSemester() {
        if (filterDialog?.isShowing == true) return
        val options = listOf("") + (semesterOptions + currentSemester() + effectiveSemester())
            .filter { it.isNotBlank() }.distinct().sortedDescending()
        filterDialog = GlassDialog.showList(context as Activity, "选择学期", options.map {
            if (it.isEmpty()) "全部学期" else semesterLabel(it)
        }) { index ->
            val choice = options[index]
            if (choice != selectedSemester) changeReading {
                positions[effectiveSemester()] = list.onSaveInstanceState()
                selectedSemester = choice; render(true)
            }
        }
    }

    private fun changeReading(action: () -> Unit) {
        endedTransition.finish()
        if (loaded) contentTransition.change(action) else action()
    }

    private fun semesterLabel(code: String) = if (code.matches(Regex("20\\d{4}")))
        SemesterDiscovery.synthesizeLabel(code) else code.ifBlank { "学期待定" }

    private fun examDate(now: Long): LocalDate = Instant.ofEpochMilli(now).atZone(examZone).toLocalDate()

    private fun currentSemester(now: Long = currentTime()): String = WeekMath.defaultSemesterCode(examDate(now))

    private fun effectiveSemester(now: Long = currentTime()): String = selectedSemester ?: currentSemester(now)

    /** 槽位只随窗口和字号调整，切换不同学期的文本及统计时保持宽度稳定。 */
    private fun semesterSlotWidth(available: Int): Int {
        val fontScale = resources.configuration.fontScale.coerceAtLeast(1f)
        val reserve = minOf((dp(116) * fontScale).toInt(), (available - dp(120)).coerceAtLeast(0))
        return minOf(dp(232), (available - reserve).coerceAtLeast(0))
    }

    private fun filterCaption(semester: String): String {
        if (semester.isEmpty()) return "全部学期 ▾"
        val available = (width.takeIf { it > 0 } ?: dp(resources.configuration.screenWidthDp)) - dp(40)
        val slot = semesterSlotWidth(available)
        val full = "${semesterLabel(semester)} ▾"
        if (!semester.matches(Regex("20\\d{4}"))) return full
        val year = semester.take(4).toInt()
        val term = semester.takeLast(2).toInt()
        val compact = "$year–${(year + 1) % 100}·$term ▾"
        val shortest = "${year % 100}–${(year + 1) % 100}·$term ▾"
        return listOf(full, compact, shortest).firstOrNull { filter.fitsLabel(it, slot - dp(16)) } ?: shortest
    }

    private fun render(restoreScroll: Boolean, animateUpdate: Boolean = false) {
        val now = currentTime()
        val semester = effectiveSemester(now)
        val today = examDate(now)
        val previousRows = visibleRows
        val scopeChanged = presentedSemester != semester
        val clockChanged = tab == MoreTab.EXAMS && previousRows.any { row ->
            row.timing != null && ExamPresentation.of(row.timing, now, today) != ExamPresentation.of(row.timing, examTime, examDay)
        }
        examTime = now; examDay = today; presentedSemester = semester
        val filtered = if (tab != MoreTab.EXAMS || semester.isEmpty()) rows else rows.filter { it.semester == semester }
        val groups = if (tab == MoreTab.EXAMS) buildMap<ExamPresentation.Phase, MutableList<Row>> {
            for (row in rows) {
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
            val ordered = if (results == completedRows) previousRows.takeLast(results.size) else ExamResultOrdering.sorted(results, gradeSort)
            if (results != completedRows) completedRows = results
            heading + ordered
        } else filtered
        val changed = previousRows != projectedRows
        visibleRows = projectedRows
        endedStartPosition = if (completedRows.isEmpty()) Int.MAX_VALUE else visibleRows.size - completedRows.size - 1
        sort.describe("排序：${gradeSort.label}")
        val nextSummary = when (tab) {
            MoreTab.EXAMS -> {
                filter.updateText(filterCaption(semester), animate = hostActive && isShown)
                filter.contentDescription = "${tab.label}学期筛选：${if (semester.isEmpty()) "全部学期" else semesterLabel(semester)}"
                val compactSummary = resources.configuration.screenWidthDp < 360 && resources.configuration.fontScale > 1.2f
                val published = filtered.count { it.grade?.let(GradePresentation::isPublished) == true }
                statistics("待考 ${groups[ExamPresentation.Phase.UPCOMING].orEmpty().size} 场", "${if (compactSummary) "成绩" else "已出成绩"} $published 门")
            }
            MoreTab.CREDITS -> creditTotal()
            MoreTab.FITNESS -> fitnessTotal()
            else -> ""
        }
        if (!android.text.TextUtils.equals(summary.text, nextSummary)) summary.text = nextSummary
        if (changed || scopeChanged) adapter.notifyDataSetChanged()
        else if (clockChanged) rebindVisibleExamCards()
        if (tab == MoreTab.EXAMS) {
            nextExamBoundary = today.plusDays(1).atStartOfDay(examZone).toInstant().toEpochMilli()
            for (row in rows) row.timing?.let { timing ->
                if (timing.start > now) nextExamBoundary = minOf(nextExamBoundary, timing.start)
                if (timing.end > now) nextExamBoundary = minOf(nextExamBoundary, timing.end)
            }
            scheduleExamTick(now)
        }
        if (loaded) initialReveal.reveal(animate = hostActive && isShown)
        if (restoreScroll) positions[semester]?.let(list::onRestoreInstanceState) ?: list.setSelection(0)
        renderStatus()
        if (animateUpdate && changed) {
            initialReveal.finish()
            contentTransition.revealUpdate()
        }
    }

    private fun examState(row: Row) = ExamPresentation.of(row.timing, examTime, examDay)

    private fun bindingFor(row: Row) = Binding(row, fraction, fromNight, toNight, row.exam?.let { examState(row) },
        row.takeIf { it.exam != null || it.grade != null }?.let { visibleSemesterLabel(it.semester) })

    private fun rebindVisibleExamCards() {
        for (index in 0 until list.childCount) {
            val view = list.getChildAt(index) as? AcademicCardView ?: continue
            val row = visibleRows.getOrNull(list.firstVisiblePosition + index - list.headerViewsCount) ?: continue
            val binding = bindingFor(row)
            if (bindings[view] == binding) continue
            view.bind(richCard(row), fraction, fromNight, toNight)
            bindings[view] = binding
        }
    }

    private fun renderStatus() {
        val noRows = visibleRows.isEmpty()
        val showError = noRows && !loading && readError != null
        status.text = when {
            !noRows -> ""
            loading -> "正在读取${tab.label}…"
            showError && readErrorNeedsLogin -> "请先登录教务系统 · 前往设置"
            showError -> "读取${tab.label}失败 · 点击重试"
            networkDeferred -> "等待读取${tab.label}…"
            !loaded -> ""
            tab == MoreTab.EXAMS -> "当前范围暂无考试记录"
            else -> "暂无${tab.label}记录"
        }
        status.setOnClickListener(when {
            showError && readErrorNeedsLogin -> OnClickListener { onLogin() }
            showError -> OnClickListener { load(true) }
            else -> null
        })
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

    private fun load(force: Boolean) {
        if (loading) return
        val manualPermit = if (force) AppCore.syncEngine.acquireReadRefresh() ?: return else null
        val request = ++token
        loading = true
        updateRefreshAvailability()
        renderStatus()
        if (force) {
            manualRefreshPending = true; manualRefreshError = null
            refreshFeedback.show("正在更新${tab.label}", true)
        }
        try { executor.execute {
            var permit = manualPermit
            var waiting = false
            fun <T> network(fallback: T, work: () -> T): T {
                if (permit == null) permit = AppCore.syncEngine.acquireReadRefresh()
                if (permit == null) { waiting = true; return fallback }
                return work()
            }
            try {
                val accountOwner = AppCore.db.currentOwner().ifBlank { null }
                val cache = AcademicReadRepository(AppCore.db)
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
                            if (tab == MoreTab.FITNESS || creditTotalChanged) render(false) else renderStatus()
                            retryDeferredRead()
                            return@post
                        }
                        val animateUpdate = loaded && !changedOwner && hostActive && isShown
                        contentTransition.finish()
                        endedTransition.finish()
                        if (changedOwner) { positions.clear(); selectedSemester = null; bindings.clear() }
                        val nextRows = if (!changedOwner) reuseUnchangedRows(data) else data.also { rowIds.clear() }
                        owner = accountOwner; rows = nextRows; semesterOptions = options; updated = time
                        fitnessGraduation = graduation
                        loaded = true; loading = false; updateRefreshAvailability()
                        render(false, animateUpdate = animateUpdate)
                        retryDeferredRead()
                    }
                }
                if (tab == MoreTab.EXAMS) {
                    val savedGrades = accountOwner?.let { cache.get(it, "GRADES") }
                    val previousGrades = savedGrades?.let { runCatching { AcademicContent.grades(it.body) }.getOrNull() }
                    val result = runCatching {
                        if (force && accountOwner != null) {
                            if (!AppCore.session.ensureSession(silent = true)) throw cn.wyu.timetable.net.HttpEngine.SessionExpired("请到设置中重新登录教务系统")
                            // 待考跨学期展示，刷新范围取教务学期和已有考试，独立于当前筛选及自建安排。
                            val codes = (AppCore.courses.semesters().map { it.code } + AppCore.exams.semesterCodes() +
                                previousGrades.orEmpty().map { it.semester } + currentSemester())
                                .filter { it.matches(Regex("20\\d{4}")) }.distinct().sortedDescending()
                            val client = cn.wyu.timetable.net.AcademicApiClient(AppCore.session.engineForOwner(accountOwner))
                            AppCore.exams.refreshSemesters(accountOwner, codes, client::fetchExams).also { refresh ->
                                if (refresh.changed.isNotEmpty()) post {
                                    if (AppCore.account.get()?.username == accountOwner) onExamsChanged(refresh.changed)
                                }
                            }
                        } else null
                    }
                    val exams = AppCore.exams.all()
                    val manualTasks = AppCore.agendaTasks.all().filter { "考试" in it.tags && it.validationError() == null }
                    val manual = manualTasks.map {
                        Exam("manual:${it.id}", WeekMath.defaultSemesterCode(LocalDate.parse(it.date)), it.title,
                            it.tags.firstOrNull { t -> t in listOf("缓考", "已缓考", "补考") }.orEmpty(),
                            it.date, it.startTime, it.endTime, it.location)
                    }
                    val all = exams + manual
                    val classifications = classifyExams(exams)
                    // 两个来源各自刷新与保留缓存；考试接口失败不能清空成绩，反之亦然。
                    val gradeResult = if (accountOwner != null && (force || previousGrades == null)) runCatching { network(previousGrades.orEmpty()) {
                        if (!AppCore.session.ensureSession(silent = true)) throw cn.wyu.timetable.net.HttpEngine.SessionExpired("请到设置中重新登录教务系统")
                        val body = AcademicReadClient(AppCore.session.engineForOwner(accountOwner)).grades()
                        val data = AcademicContent.grades(body)
                        cache.put(accountOwner, "GRADES", body)
                        data
                    } } else Result.success(previousGrades.orEmpty())
                    val grades = gradeResult.getOrNull() ?: previousGrades.orEmpty()
                    val hints = AppCore.courses.semesters().flatMap { AppCore.courses.allRows(it.code) }
                        .filter { it.userState != cn.wyu.timetable.data.StoredCourse.STATE_DELETED }.map { course ->
                        val task = runCatching { JSONObject(course.raw).optString("kcrwdm").takeUnless { it == "null" }.orEmpty() }.getOrDefault("")
                        ExamRecordProjection.CourseHint(course.semester, course.name, task, course.isRetake)
                    }
                    val mapped = ExamRecordProjection.merge(all, grades, classifications, hints,
                        manualTasks.associate { "manual:${it.id}" to it.tags }).map { record ->
                        val exam = record.exam
                        Row(record.name, "", "", record.semester, exam?.date?.let { runCatching { LocalDate.parse(it) }.getOrNull() },
                            exam = exam, grade = record.grade,
                            examTag = record.tags.firstOrNull { it in listOf("缓考", "已缓考", "补考") }.orEmpty(), tags = record.tags,
                            timing = exam?.let(ExamPresentation::timing), assessment = exam?.let(ExamAssessment::of) ?: ExamAssessment.UNKNOWN)
                    }
                    val options = (mapped.map { it.semester } + AppCore.courses.semesters().map { it.code }).filter { it.isNotBlank() }.distinct().sortedDescending()
                    val examRefresh = result.getOrNull()
                    val examErrors = examRefresh?.failures.orEmpty()
                    val failures = listOfNotNull(result.exceptionOrNull()?.let { "考试：${it.message}" },
                        examErrors.takeIf { it.isNotEmpty() }?.let { "${it.size} 个学期的考试更新失败：${it.values.first().message}" },
                        gradeResult.exceptionOrNull()?.let { "成绩：${it.message}；已保留本地记录" })
                    val partial = force && failures.isNotEmpty() &&
                        ((examRefresh?.refreshed ?: 0) > 0 || (accountOwner != null && gradeResult.isSuccess))
                    deliver(mapped, options, accountOwner?.let { cache.get(it, "GRADES")?.updatedAt } ?: 0L,
                        failures.takeIf { it.isNotEmpty() }?.joinToString("\n", prefix = if (partial) "部分更新失败\n" else "")
                            ?: if (accountOwner == null && (force || mapped.isEmpty())) "请先在设置中登录教务系统，点击前往" else null,
                        fromNetwork = force && accountOwner != null,
                        needsLogin = accountOwner == null || (examErrors.values + result.exceptionOrNull() + gradeResult.exceptionOrNull())
                            .any { it is cn.wyu.timetable.net.HttpEngine.SessionExpired },
                        retryOnResume = accountOwner != null && previousGrades == null && gradeResult.isFailure)
                    return@execute
                }
                if (accountOwner == null) {
                    deliver(emptyList(), emptyList(), 0L, "请先在设置中登录教务系统，点击前往", needsLogin = true)
                    return@execute
                }
                val kind = tab.name
                val saved = cache.get(accountOwner, kind)
                val previous = saved?.let { runCatching { decode(it.body) }.getOrNull() }
                if (!force && previous != null) {
                    deliver(previous, emptyList(), saved.updatedAt)
                    return@execute
                }
                val result = runCatching { network(previous.orEmpty()) {
                    if (!AppCore.session.ensureSession(silent = true)) throw cn.wyu.timetable.net.HttpEngine.SessionExpired("请到设置中重新登录教务系统")
                    val client = AcademicReadClient(AppCore.session.engineForOwner(accountOwner))
                    val body = if (tab == MoreTab.CREDITS) client.credits() else client.fitness(saved?.body)
                    val decoded = decode(body)
                    cache.put(accountOwner, kind, body)
                    decoded
                } }
                val data = result.getOrNull() ?: previous.orEmpty()
                val snapshotTime = when {
                    result.isSuccess && !waiting -> cache.get(accountOwner, kind)?.updatedAt ?: 0L
                    previous != null -> saved.updatedAt
                    else -> 0L
                }
                deliver(data, emptyList(), snapshotTime,
                    result.exceptionOrNull()?.let { "${it.message ?: "读取失败"}${if (previous != null) "；显示上次结果" else "；点击刷新重试"}" },
                    fromNetwork = !waiting, needsLogin = result.exceptionOrNull() is cn.wyu.timetable.net.HttpEngine.SessionExpired,
                    retryOnResume = previous == null && result.isFailure)
            } catch (error: Exception) {
                post {
                    if (request == token && isAttachedToWindow) {
                        retryReadOnResume = true
                        readError = error.message ?: "读取失败"
                        readErrorNeedsLogin = error is cn.wyu.timetable.net.HttpEngine.SessionExpired
                        loading = false; updateRefreshAvailability(); renderStatus()
                        if (manualRefreshPending) finishManualRefresh(error.message ?: "刷新失败", false)
                    }
                }
            } finally { permit?.close() }
        } } catch (error: java.util.concurrent.RejectedExecutionException) {
            manualPermit?.close()
            readError = "无法启动刷新"
            readErrorNeedsLogin = false
            loading = false; updateRefreshAvailability(); renderStatus()
            if (manualRefreshPending) finishManualRefresh("无法启动刷新", false)
        }
    }

    private fun reuseUnchangedRows(data: List<Row>): List<Row> {
        val originalRows = rows.associateByTo(HashMap()) { it }
        val updatedRows = data.map { originalRows.remove(it) ?: it }
        val retained = java.util.Collections.newSetFromMap(java.util.IdentityHashMap<Row, Boolean>())
        retained.addAll(updatedRows)
        rowIds.keys.retainAll(retained)
        return updatedRows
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
            shortMessage = error?.let { if (it.startsWith("部分更新失败")) "部分更新失败" else shortFailureMessage(it, "刷新失败") })
    }

    private fun classifyExams(exams: List<Exam>): Map<String, String> =
        ExamClassification.tagsForCourses(exams, AppCore.courses.displayedDatedCourses(includeConflicts = true))

    private fun decode(body: String): List<Row> {
        if (tab == MoreTab.CREDITS) return AcademicContent.credits(body).map { record -> Row(record.title, "", "", credit = record) }
        val columns = JSONObject(body).optJSONObject("columns")
        val names = columns?.keys()?.asSequence()?.associateWith { columns.optString(it) }.orEmpty()
        return FitnessPresentation.sorted(AcademicContent.fitness(body, names)).map { record ->
            Row(record.title, "", "", fitness = FitnessPresentation.of(record), fitnessRecord = record)
        }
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
        val pending = !GradePresentation.isPublished(grade)
        val color = when { pending -> R.color.on_surface_muted; score != null && score < 60 -> R.color.countdown_next
            score != null -> R.color.countdown_live; else -> R.color.accent }
        val status = when { grade.pendingEvaluation -> "未评教"; pending -> "待公布"
            score != null && score < 60 -> "未通过"; else -> "已出成绩" }
        val arrangement = row.exam?.let { examCard(row) }
        val phase = if (arrangement != null) examState(row).phase else null
        val showCountdown = pending && (phase == ExamPresentation.Phase.UPCOMING || phase == ExamPresentation.Phase.ACTIVE)
        val footer = listOfNotNull(visibleSemesterLabel(grade.semester), grade.category.takeIf { it.isNotBlank() },
            grade.credits.takeIf { arrangement != null && it.isNotBlank() }?.let { "$it 学分" },
            grade.points.takeIf { arrangement != null && !pending && it.isNotBlank() }?.let { "绩点 $it" }).joinToString(" · ")
        return AcademicCardContent(grade.name, arrangement?.badge ?: status,
            if (showCountdown) requireNotNull(arrangement).hero else grade.score.takeUnless { pending }.orEmpty(),
            if (showCountdown) requireNotNull(arrangement).heroCaption else if (pending) "" else "总评成绩", color,
            arrangement?.fields ?: listOf("学分" to grade.credits.ifBlank { "—" }, "绩点" to if (pending) "—" else grade.points.ifBlank { "—" }),
            footer, agendaDate = row.date, tags = (arrangement?.tags ?: row.tags) +
                listOfNotNull(status.takeIf { arrangement != null && (pending && !showCountdown || !pending && score != null && score < 60) }))
    }

    private fun examCard(row: Row): AcademicCardContent {
        val exam = requireNotNull(row.exam)
        val state = examState(row)
        val assessment = row.assessment
        val hero = when (state.phase) {
            ExamPresentation.Phase.UPCOMING -> if (state.remainingDays == 0L) "今天" else "${state.remainingDays} 天"
            ExamPresentation.Phase.ACTIVE, ExamPresentation.Phase.COMPLETED, ExamPresentation.Phase.UNSCHEDULED -> ""
        }
        val date = row.date?.format(java.time.format.DateTimeFormatter.ofPattern("M月d日 E", java.util.Locale.CHINA)) ?: "日期待定"
        val kind = if (exam.id.startsWith("manual:")) "自建考试" else exam.kind.takeIf { it.isNotBlank() && !it.all(Char::isDigit) } ?: "教务考试"
        return AcademicCardContent(exam.name, state.phase.label, hero,
            when (state.phase) {
                ExamPresentation.Phase.UPCOMING -> "距离考试"
                else -> ""
            }, phaseColor(state.phase),
            buildList {
                val time = listOf(exam.startTime, exam.endTime).filter(String::isNotBlank).joinToString("–")
                add("时间" to listOf(date, time).filter(String::isNotBlank).joinToString(" · "))
                val room = exam.location.takeIf(String::isNotBlank)
                val seat = exam.seat.takeIf(String::isNotBlank)?.let { "$it 号座" }
                if (room != null || seat != null || state.phase != ExamPresentation.Phase.COMPLETED)
                    add("考场" to listOfNotNull(room ?: "地点待定", seat).joinToString(" · "))
            },
            listOf(visibleSemesterLabel(exam.semester).orEmpty(), kind.takeUnless {
                (row.examTag.isNotBlank() && it.contains(row.examTag)) || it == "${assessment.label}考试" || it == assessment.label
            }.orEmpty())
                .filter { it.isNotBlank() }.distinct().joinToString(" · "),
            muted = state.phase == ExamPresentation.Phase.COMPLETED, agendaDate = row.date,
            tags = row.tags + listOfNotNull(assessment.label.takeIf(String::isNotBlank)))
    }

    private fun visibleSemesterLabel(code: String): String? = if (code == presentedSemester) null else semesterLabel(code)

    private fun scheduleExamTick(now: Long) {
        timer.removeCallbacks(examTick)
        if (tab != MoreTab.EXAMS || !hostActive || !isShown) return
        timer.postDelayed(examTick, (nextExamBoundary - now + 20L).coerceAtLeast(100L))
    }

    fun retheme(t: Float, from: Boolean, to: Boolean) {
        bindings.clear()
        fraction = t; fromNight = from; toNight = to
        materialScene.setBackgroundColor(palette.color(R.color.app_bg, t, from, to))
        refresh.retheme(t, from, to)
        filter.retheme(t, from, to); sort.retheme(t, from, to)
        listOf(summary, status).forEach {
            it.setTextColor(palette.color(it.tag as Int, t, from, to))
        }
        for (i in 0 until list.childCount) {
            val row = visibleRows.getOrNull(list.firstVisiblePosition + i - list.headerViewsCount) ?: continue
            when (val view = list.getChildAt(i)) {
                is AcademicCardView -> view.bind(richCard(row), t, from, to)
                is FitnessCardView -> view.bind(requireNotNull(row.fitness), t, from, to)
                is TextView -> row.section?.let { view.setTextColor(palette.color(phaseColor(it), t, from, to)) }
            }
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
