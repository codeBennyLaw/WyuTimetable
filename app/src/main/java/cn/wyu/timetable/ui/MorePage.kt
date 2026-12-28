package cn.wyu.timetable.ui

import android.content.Context
import android.graphics.Canvas
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import androidx.core.view.doOnPreDraw
import cn.wyu.timetable.R
import java.time.LocalDate
import java.util.concurrent.ExecutorService
import cn.wyu.timetable.concurrent.AppExecutors
import cn.wyu.timetable.ui.agenda.AgendaPage
import cn.wyu.timetable.ui.academic.AcademicRecordPage
import cn.wyu.timetable.ui.dialog.DialogOriginMotion

/** 更多页负责子导航，日程继续拥有原来的日期、编辑和计时状态。 */
internal class MorePage(context: Context) : FrameLayout(context) {
    private val opacity = SurfaceOpacity()
    init { setWillNotDraw(false); clipChildren = false; clipToPadding = false }
    override fun onSetAlpha(alpha: Int) = opacity.set(alpha)
    override fun draw(canvas: Canvas) = opacity.draw(this, canvas) { super.draw(it) }
    var onAgendaChanged: ((Set<String>) -> Unit)? = null
    var onExamsChanged: ((Set<String>, Set<String>) -> Unit)? = null
    var onOpenSettings: (() -> Unit)? = null
    val agenda = AgendaPage(context)
    // 联网刷新由 SyncEngine 互斥，各子页读取本地缓存时可以独立执行。
    private val recordExecutors = mutableMapOf<MoreTab, ExecutorService>()
    private val palette = ThemePalette(context)
    private val source = GlassSceneLayout(context).apply {
        setBackgroundColor(context.getColor(R.color.app_bg)); clipChildren = false; clipToPadding = false
    }
    private val host = PageTransitionHost(context).apply { clipChildren = false; clipToPadding = false }
    private val dock = MoreTabDock(context)
    private data class Entry(val view: View, val motion: DialogOriginMotion)
    private val entries = linkedMapOf<MoreTab, Entry>()
    private var selected = MoreTab.AGENDA
    private var active = false
    private var placement: DockPlacement? = null
    private var fromNight = Glass.isNight(context)
    private var toNight = fromNight
    private var tone = 1f
    private var restoredState: Bundle? = null
    private var systemTopInset = 0

    fun applyTopInset(inset: Int) {
        systemTopInset = inset
        dock.layoutParams = (dock.layoutParams as LayoutParams).apply { topMargin = inset + Glass.dp(context, 8) }
        val agendaParams = agenda.layoutParams as LayoutParams
        val agendaTop = inset + Glass.dp(context, 64)
        if (agendaParams.topMargin != agendaTop) agenda.layoutParams = agendaParams.apply { topMargin = agendaTop }
        entries.values.forEach { (it.view as? AcademicRecordPage)?.applyTopInset(inset) }
    }

    init {
        addView(source, LayoutParams(-1, -1))
        source.addView(host, LayoutParams(-1, -1))
        addView(dock, LayoutParams(-1, Glass.dp(context, 48), Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply {
            topMargin = Glass.dp(context, 8); marginStart = Glass.dp(context, 20); marginEnd = Glass.dp(context, 20)
        })
        dock.bind(source)
        dock.onTab = { show(it) }
        host.transitioning = { entries.values.any { it.motion.isAnimating } }
        agenda.onDataChanged = { dates, examsChanged ->
            if (examsChanged) refreshRecord(MoreTab.EXAMS)
            onAgendaChanged?.invoke(dates)
        }
        show(MoreTab.AGENDA, animate = false)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val available = MeasureSpec.getSize(widthMeasureSpec) - Glass.dp(context, 40)
        val desired = minOf(Glass.dp(context, MoreTab.entries.size * 60), available.coerceAtLeast(0))
        if (dock.layoutParams.width != desired) dock.layoutParams = (dock.layoutParams as LayoutParams).apply { width = desired }
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }

    fun openAgenda(date: LocalDate? = null) {
        date?.let(agenda::prepareDate)
        show(MoreTab.AGENDA)
    }

    private fun show(tab: MoreTab, animate: Boolean = true) {
        if (selected != tab) {
            if (selected == MoreTab.AGENDA) agenda.onHostHidden()
            (entries[selected]?.view as? AcademicRecordPage)?.pause()
        }
        val previous = entries[selected]
        selected = tab
        dock.select(tab, animate)
        val entry = entries.getOrPut(tab) {
            val page: View = when (tab) {
                MoreTab.AGENDA -> agenda
                else -> AcademicRecordPage(context, tab, recordExecutors.getOrPut(tab) { AppExecutors.single("record-${tab.name.lowercase(java.util.Locale.ROOT)}") },
                    { date -> openAgenda(date) },
                    { semesters, dates -> onExamsChanged?.invoke(semesters, dates) }, { onOpenSettings?.invoke() })
            }
            page.setBackgroundColor(palette.color(R.color.app_bg, tone, fromNight, toNight))
            (page as? AcademicRecordPage)?.let {
                it.applyTopInset(systemTopInset)
                restoredState?.let(it::restoreState); placement?.let(it::alignWithDock); it.retheme(tone, fromNight, toNight)
            }
            host.addView(page, LayoutParams(-1, -1).apply {
                // 日程保留日期栏；阅读页的顶端留空属于列表，允许内容滚入 dock 下方。
                if (tab == MoreTab.AGENDA) topMargin = systemTopInset + Glass.dp(context, 64)
            })
            Entry(page, DialogOriginMotion(page, dock.originFor(tab), expandedCornerDp = 0))
        }
        entry.view.visibility = VISIBLE; entry.view.invalidate()
        entry.view.importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_AUTO
        host.bringChildToFront(entry.view)
        if (previous === entry) {
            // 更新已选日程的日期也会请求布局；它仍由当前转场显示，不能再次置透明。
            // 首次布局若尚未完成，原来的预绘制回调会继续负责展开。
            entry.motion.cancelBack()
        } else {
            fun reveal() {
                if (selected != tab) return
                if (animate && previous != null && isShown) entry.motion.enter() else entry.motion.showImmediately()
            }
            if (entry.view.isLaidOut && !entry.view.isLayoutRequested) reveal()
            else { entry.view.alpha = 0f; entry.view.doOnPreDraw { reveal() } }
        }
        entries.filterKeys { it != tab }.values.filter { it.view.visibility == VISIBLE }.forEach { outgoing ->
            outgoing.view.importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            fun hide() { if (entries[selected] !== outgoing) { outgoing.motion.hide(); outgoing.view.visibility = INVISIBLE } }
            if (animate && isShown) { if (!outgoing.motion.exit { hide() }) hide() } else hide()
        }
        if (active && isShown) resumeSelected()
    }

    fun alignWithDock(value: DockPlacement) {
        placement = value; agenda.alignWithDock(value)
        entries.values.forEach {
            (it.view as? AcademicRecordPage)?.alignWithDock(value)
        }
    }

    fun refreshRecord(tab: MoreTab) {
        (entries[tab]?.view as? AcademicRecordPage)?.invalidateData()
    }

    fun refreshExamClock() {
        (entries[MoreTab.EXAMS]?.view as? AcademicRecordPage)?.refreshClock()
    }
    private fun resetSelectedTransition() {
        entries.forEach { (tab, entry) ->
            if (tab == selected) {
                entry.view.visibility = VISIBLE
                entry.view.importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_AUTO
                entry.motion.showImmediately()
                entry.view.alpha = 1f
            } else {
                entry.motion.hide()
                entry.view.visibility = INVISIBLE
                entry.view.importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            }
        }
    }

    fun onHostResume() {
        active = true
        resetSelectedTransition()
        if (isShown) resumeSelected()
    }
    private fun resumeSelected() {
        if (selected == MoreTab.AGENDA) agenda.onHostResume()
        (entries[selected]?.view as? AcademicRecordPage)?.resume()
    }
    fun onHostPause(preserveSearch: Boolean = false) {
        active = false
        resetSelectedTransition()
        agenda.onHostPause()
        entries.forEach { (tab, entry) ->
            (entry.view as? AcademicRecordPage)?.pause(preserveSearch && tab == selected && isShown)
        }
    }
    fun onHostHidden() {
        onHostPause(); agenda.onHostHidden()
        entries.forEach { (tab, entry) ->
            entry.motion.cancel()
            if (tab == selected) entry.motion.showImmediately()
            else { entry.motion.hide(); entry.view.visibility = INVISIBLE }
        }
    }

    fun saveState(state: Bundle) {
        // 延迟创建的子页也要延续上次恢复的筛选，不能在第二次重建时丢失。
        restoredState?.let { previous ->
            MoreTab.entries.forEach { tab ->
                listOf("moreFilter", "moreSort").forEach { prefix ->
                    val key = "$prefix:${tab.name}"
                    if (previous.containsKey(key)) state.putString(key, previous.getString(key))
                }
                val searchKey = "moreSearch:${tab.name}"
                previous.getBundle(searchKey)?.let { state.putBundle(searchKey, Bundle(it)) }
            }
        }
        state.putString("moreTab", selected.name)
        state.putString("moreAgendaDate", agenda.selectedDate().toString())
        entries.values.forEach { (it.view as? AcademicRecordPage)?.saveState(state) }
    }
    fun restoreState(state: Bundle) {
        restoredState = Bundle(state).apply {
            if (getString("moreTab") == "GRADES") {
                putString("moreTab", MoreTab.EXAMS.name)
                if (containsKey("moreFilter:GRADES")) putString("moreFilter:EXAMS", getString("moreFilter:GRADES"))
                if (containsKey("moreSort:GRADES")) putString("moreSort:EXAMS", getString("moreSort:GRADES"))
            }
            if (!containsKey("moreSort:EXAMS") && containsKey("moreSort:GRADES"))
                putString("moreSort:EXAMS", getString("moreSort:GRADES"))
        }
        state.getString("moreAgendaDate")?.let { runCatching { LocalDate.parse(it) }.getOrNull() }?.let(agenda::prepareDate)
        entries.values.forEach { (it.view as? AcademicRecordPage)?.restoreState(restoredState!!) }
        show(MoreTab.entries.firstOrNull { it.name == restoredState!!.getString("moreTab") } ?: MoreTab.AGENDA, animate = false)
    }

    fun retheme(fraction: Float, from: Boolean, to: Boolean) {
        tone = fraction; fromNight = from; toNight = to
        source.setBackgroundColor(palette.color(R.color.app_bg, fraction, from, to))
        dock.retheme(fraction, from, to)
        agenda.retheme(fraction, from, to)
        entries.values.forEach {
            it.view.setBackgroundColor(palette.color(R.color.app_bg, fraction, from, to))
            (it.view as? AcademicRecordPage)?.retheme(fraction, from, to)
        }
    }

    /** 只在宿主销毁或换号丢弃页面时释放执行器，临时 detach 后仍可挂回。 */
    internal fun dispose() {
        onHostPause()
        entries.values.forEach { it.motion.cancel() }
        recordExecutors.values.forEach { it.shutdownNow() }
        recordExecutors.clear()
        agenda.dispose()
    }

    override fun onDetachedFromWindow() {
        onHostPause()
        entries.values.forEach { it.motion.cancel() }
        super.onDetachedFromWindow()
    }
}
