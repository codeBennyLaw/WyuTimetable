package cn.wyu.timetable.ui.agenda

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.app.Activity
import android.content.Context
import android.graphics.Canvas
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import cn.wyu.timetable.AppCore
import cn.wyu.timetable.BuildConfig
import cn.wyu.timetable.R
import cn.wyu.timetable.data.AgendaCountdown
import cn.wyu.timetable.data.AgendaEvent
import cn.wyu.timetable.data.AgendaTimeline
import cn.wyu.timetable.ui.AgendaBadge
import cn.wyu.timetable.ui.AnchoredTouch
import cn.wyu.timetable.ui.AppScrollView
import cn.wyu.timetable.ui.dialog.CalendarDatePicker
import cn.wyu.timetable.ui.dialog.DialogOrigin
import cn.wyu.timetable.ui.DockActionHost
import cn.wyu.timetable.ui.DockPlacement
import cn.wyu.timetable.ui.DockReturnButtonMotion
import cn.wyu.timetable.ui.Glass
import cn.wyu.timetable.ui.dialog.GlassDialog
import cn.wyu.timetable.ui.GlassMaterial
import cn.wyu.timetable.ui.GlassSceneColumn
import cn.wyu.timetable.ui.GlassSceneLayout
import cn.wyu.timetable.ui.InitialContentReveal
import cn.wyu.timetable.ui.feedback.RefreshFeedback
import cn.wyu.timetable.ui.SurfaceOpacity
import cn.wyu.timetable.ui.WrappingRow
import cn.wyu.timetable.ui.ThemePalette
import cn.wyu.timetable.ui.academic.DataValueText
import cn.wyu.timetable.ui.dialog.setOnDialogClickListener
import cn.wyu.timetable.ui.dialog.setOnDialogLongClickListener
import cn.wyu.timetable.ui.setAppTextSize
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import cn.wyu.timetable.concurrent.AppExecutors
import java.util.concurrent.Future
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.abs

class AgendaPage(context: Context) : FrameLayout(context) {
    private val surfaceOpacity = SurfaceOpacity()
    init { setWillNotDraw(false) }
    override fun onSetAlpha(alpha: Int): Boolean = surfaceOpacity.set(alpha)
    override fun draw(canvas: Canvas) = surfaceOpacity.draw(this, canvas) { super.draw(it) }
    var onDataChanged: ((Set<String>, Boolean) -> Unit)? = null
    private var agendaEditor: android.app.Dialog? = null
    private enum class CountdownMode(val label: String) {
        REAL("跟随真实课表"), FORCE_CLASS_END("距离这次下课"),
        FORCE_NEXT_START("距离下一次上课"), FORCE_HOLIDAY("恭喜放假啦！")
    }
    private enum class SectionSurface(val fill: Int, val outline: Int) {
        COMPLETED(R.color.agenda_completed_panel, R.color.agenda_completed_outline),
        ACTIVE(R.color.agenda_active_panel, R.color.agenda_active_outline),
        UPCOMING(R.color.agenda_upcoming_panel, R.color.agenda_upcoming_outline)
    }

    private val zone = ZoneId.of("Asia/Shanghai")
    private val theme = ThemePalette(context)
    private val executor = AppExecutors.single("agenda-read")
    private val generation = AtomicLong()
    private val timer = Handler(Looper.getMainLooper())
    private var events: List<AgendaEvent> = emptyList()
    private var teachingWeeks: Map<String, Map<Int, List<LocalDate>>> = emptyMap()
    private var eventsByDate: Map<String, List<AgendaEvent>> = emptyMap()
    private var readSnapshot: AgendaSnapshot? = null
    private var loadedDays: ClosedRange<LocalDate>? = null
    private var requestedDay: LocalDate? = null
    private var pendingJump: LocalDate? = null
    private val timeFormat = DateTimeFormatter.ofPattern("HH:mm")
    private var day = LocalDate.now(zone)
    private var running = false
    private var nextBoundary = Long.MAX_VALUE
    private var lastTimelineTick = System.currentTimeMillis()
    private var contentDirty = false
    private var initialDataReady = false
    // 日程弹窗只折射日期和列表；导航、液滴及悬浮按钮留在场景之外，避免多层玻璃相互重算。
    private val content = object : GlassSceneColumn(context) {
        override fun drawGlassSource(canvas: Canvas) {
            canvas.drawColor(theme.color(R.color.app_bg, toneFraction, toneFromNight, toneNight))
            if (!isShown) return
            var opacity = 1f
            var ancestor: View? = this
            while (ancestor != null) { opacity *= ancestor.alpha; ancestor = ancestor.parent as? View }
            val save = if (opacity < 1f) canvas.saveLayerAlpha(null, (opacity * 255).toInt()) else -1
            try { super.drawGlassSource(canvas) } finally { if (save >= 0) canvas.restoreToCount(save) }
        }
        override fun getGlassSourceRevision(): Long = super.getGlassSourceRevision() * 512L +
            (alpha * 255).toLong() * 2 + if (isShown) 1 else 0
    }.apply { orientation = LinearLayout.VERTICAL }
    internal fun dialogContentSource(): ViewGroup = content
    private val initialReveal = InitialContentReveal(content)
    private val moveNotice by lazy { RefreshFeedback(context, content) }
    private var observedToday = day
    private var toneFraction = 1f
    private var toneNight = (context.resources.configuration.uiMode and
        android.content.res.Configuration.UI_MODE_NIGHT_MASK) == android.content.res.Configuration.UI_MODE_NIGHT_YES
    private var toneFromNight = toneNight
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private var countdownMode = CountdownMode.REAL
    private var emptyNextDeadline = 0L

    private data class BadgeTone(val resource: Int?, val fixedColor: Int)
    private data class BoundRow(val event: AgendaEvent, val view: View, val time: TextView)
    private data class AgendaSnapshot(val owner: String, val days: ClosedRange<LocalDate>,
        val eventsByDate: Map<String, List<AgendaEvent>>, val weeks: Map<String, Map<Int, List<LocalDate>>>)

    companion object {
        private val warmExecutor = AppExecutors.single("agenda-prewarm")
        private var prewarmed: Future<AgendaSnapshot>? = null

        @Synchronized
        fun discardPrewarm() {
            prewarmed?.cancel(false)
            prewarmed = null
        }

        /** 首屏课表显示后在后台准备日程和倒计时快照。 */
        @Synchronized
        fun prewarm() {
            if (prewarmed != null) return
            prewarmed = warmExecutor.submit<AgendaSnapshot> { readAgenda(AppCore.db.currentOwner(), LocalDate.now(ZoneId.of("Asia/Shanghai"))) }
        }

        @Synchronized
        private fun takePrewarm(): Future<AgendaSnapshot>? = prewarmed.also { prewarmed = null }

        private fun readAgenda(owner: String, date: LocalDate): AgendaSnapshot {
            val window = date.minusDays(7)..date.plusDays(7)
            return AgendaSnapshot(owner, window, AppCore.agendaEvents.readBetween(window.start.toString(), window.endInclusive.toString()),
                AppCore.courses.teachingWeeks())
        }
    }
    private var countdownPhase: String? = null
    private val countdown = DataValueText(context).apply {
        setAppTextSize(12f)
        fontFeatureSettings = "'tnum'"
        tag = R.color.countdown_next
        setTextColor(theme.color(R.color.countdown_next, toneFraction, toneFromNight, toneNight))
        minHeight = Glass.dp(context, 48)
        gravity = Gravity.CENTER_VERTICAL or Gravity.END
        setTypeface(typeface, Typeface.BOLD)
        includeFontPadding = false
        isSoundEffectsEnabled = false
        contentDescription = "课程与考试倒计时"
        if (BuildConfig.DEBUG) setOnDialogLongClickListener { showCountdownDebugDialog(); true }
    }
    private val fabHolder = DockActionHost(context).apply {
        visibility = GONE
        clipChildren = false
        clipToPadding = false
    }
    private val fab = Glass.dockButton(context)
    private val fabPull by lazy {
        GlassMaterial.dockActionPull(fab)
    }
    private val returnButtonMotion by lazy { DockReturnButtonMotion(fabHolder, fabPull) }
    private val today = text(14, R.color.floating_control_foreground).apply {
        text = "今天"
        gravity = Gravity.CENTER
        setTextColor(GlassMaterial.floatingLabelColor(context))
        setTypeface(typeface, Typeface.BOLD)
    }
    private val addHolder = DockActionHost(context)
    private val addButton = Glass.dockButton(context).apply {
        contentDescription = "新增日程"
    }
    private val addPull by lazy {
        GlassMaterial.dockActionPull(addButton)
    }
    private val addLabel = text(30, R.color.floating_control_foreground).apply {
        text = "+"; gravity = Gravity.CENTER
        setTextColor(GlassMaterial.floatingLabelColor(context))
        setTypeface(typeface, Typeface.BOLD)
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }
    private val weekTitle = DataValueText(context).apply {
        tag = R.color.on_surface; setAppTextSize(21f)
        setTextColor(context.getColor(R.color.on_surface))
        setTypeface(typeface, Typeface.BOLD)
    }
    private val dateTitle = DataValueText(context).apply {
        tag = R.color.on_surface_muted; setAppTextSize(13f)
        setTextColor(context.getColor(R.color.on_surface_muted))
    }
    private val title = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        minimumHeight = Glass.dp(context, 48)
        background = androidx.core.content.ContextCompat.getDrawable(context, R.drawable.glow_row)
        setPadding(Glass.dp(context, 10), Glass.dp(context, 8), Glass.dp(context, 10), Glass.dp(context, 8))
        addView(weekTitle)
        addView(dateTitle)
        setOnDialogClickListener {
            performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY)
            showDatePicker()
        }
        AnchoredTouch.installGlow(this)
    }
    private val header = LinearLayout(context).apply {
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = Glass.dp(context, 72)
        setPadding(Glass.dp(context, 20), Glass.dp(context, 14), Glass.dp(context, 20), Glass.dp(context, 10))
        addView(title, LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        addView(countdown, LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
    }
    private inner class DayPane : LinearLayout(context) {
        val list = LinearLayout(context).apply { orientation = VERTICAL; clipChildren = false; clipToPadding = false }
        val motion = AgendaListMotion(list)
        var scrolling = false
            private set
        private var touched = false
        private val settleScroll = Runnable {
            if (!touched) {
                scrolling = false
                if (this === panes[1] && contentDirty && running && !pager.isMoving()) render()
            }
        }
        val scroll = object : AppScrollView(context) {
            override fun dispatchTouchEvent(event: MotionEvent): Boolean {
                if (event.actionMasked == MotionEvent.ACTION_DOWN) touched = true
                val handled = super.dispatchTouchEvent(event)
                if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) {
                    touched = false
                    if (scrolling) deferScrollSettlement()
                }
                return handled
            }
        }.apply {
            setOnScrollChangeListener { _, _, y, _, oldY ->
                if (y != oldY) { scrolling = true; deferScrollSettlement() }
            }
        }

        private fun deferScrollSettlement() {
            removeCallbacks(settleScroll)
            postDelayed(settleScroll, 120L)
        }

        fun clearScrollMotion() {
            removeCallbacks(settleScroll)
            touched = false
            scrolling = false
        }

        var renderedDate: LocalDate? = null
        var renderedRows: List<AgendaEvent> = emptyList()
        var renderedState = ""
        var rowsByName = emptyMap<String, BoundRow>()
        val sections = arrayOfNulls<LinearLayout>(3)
        val empty by lazy {
            text(15, R.color.on_surface_muted).apply {
                text = "当天没有任务哦"
                gravity = Gravity.CENTER
                setPadding(0, Glass.dp(context, 80), 0, 0)
            }
        }
        init {
            orientation = VERTICAL
            scroll.addView(list, FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
            addView(scroll, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
        }
    }
    private val panes = Array(3) { DayPane() }
    private val pager = object : GlassSceneLayout(context) {
        private var downX = 0f
        private var downY = 0f
        private var downAt = 0L
        private var dragging = false
        private var offset = 0f
        private var animator: ValueAnimator? = null
        private var target: LocalDate? = null

        init { panes.forEach { addView(it, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)) } }

        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
            super.onSizeChanged(w, h, oldw, oldh)
            positionPages()
        }

        private fun positionPages() {
            panes.forEachIndexed { index, pane -> pane.translationX = (index - 1) * width.toFloat() + offset }
        }

        override fun onInterceptTouchEvent(event: MotionEvent): Boolean {
            if (animator?.isRunning == true) return true
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.x; downY = event.y; downAt = event.eventTime; dragging = false
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.x - downX
                    if (!dragging && abs(dx) > touchSlop && abs(dx) > abs(event.y - downY) * 1.2f) {
                        dragging = true
                        parent?.requestDisallowInterceptTouchEvent(true)
                    }
                }
            }
            return dragging || super.onInterceptTouchEvent(event)
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            if (animator?.isRunning == true) return true
            when (event.actionMasked) {
                MotionEvent.ACTION_MOVE -> {
                    offset = (event.x - downX).coerceIn(-width.toFloat(), width.toFloat())
                    positionPages()
                }
                MotionEvent.ACTION_UP -> {
                    val dx = event.x - downX
                    val velocity = dx / (event.eventTime - downAt).coerceAtLeast(1L) * 1000f
                    val delta = when {
                        dx < -width * 0.30f || velocity < -1400f -> 1
                        dx > width * 0.30f || velocity > 1400f -> -1
                        else -> 0
                    }
                    settle(delta, if (delta == 0) null else day.plusDays(delta.toLong()))
                    dragging = false
                }
                MotionEvent.ACTION_CANCEL -> { settle(0, null); dragging = false }
            }
            return true
        }

        fun jumpTo(selected: LocalDate) {
            if (selected == day) return
            animator?.cancel()
            offset = 0f
            positionPages()
            val delta = if (selected > day) 1 else -1
            target = selected
            renderPane(panes[1 + delta], selected)
            settle(delta, selected)
        }

        private fun settle(delta: Int, selected: LocalDate?) {
            animator?.cancel()
            // 平移页面的 RenderNode；整段分页器每帧都在变化，无需额外栅格化为纹理。
            val destination = -delta * width.toFloat()
            animator = ValueAnimator.ofFloat(offset, destination).apply {
                duration = if (delta == 0) 280L else 320L
                interpolator = DecelerateInterpolator(1.5f)
                addUpdateListener { offset = it.animatedValue as Float; positionPages() }
                addListener(object : AnimatorListenerAdapter() {
                    private var cancelled = false
                    override fun onAnimationCancel(animation: Animator) { cancelled = true }
                    override fun onAnimationEnd(animation: Animator) {
                        if (cancelled) return
                        offset = 0f
                        if (selected != null) {
                            // 复用已显示的相邻页，滑动完成后只补齐新进入的一页。
                            val recycled = panes[1 - delta]
                            panes[1 - delta] = panes[1]
                            panes[1] = panes[1 + delta]
                            panes[1 + delta] = recycled
                            day = selected
                            target = null
                            panes[1].scroll.scrollTo(0, 0)
                            panes[1].clearScrollMotion()
                            render()
                            ensureDayWindow(day)
                        } else if (contentDirty) render()
                        positionPages()
                        animator = null
                    }
                })
                start()
            }
        }

        fun stop() {
            animator?.cancel(); animator = null; target = null; offset = 0f
            positionPages()
        }
        fun isMoving() = animator?.isRunning == true || dragging
        fun pendingDay() = target
    }
    private val tick = object : Runnable {
        override fun run() {
            if (!running) return
            updateCountdown()
            val actualToday = LocalDate.now(zone)
            if (actualToday != observedToday) {
                if (day == observedToday) day = actualToday
                observedToday = actualToday
                refresh()
                render()
            } else if (!pager.isMoving()) {
                val now = System.currentTimeMillis()
                if (contentDirty) render()
                else if (now < lastTimelineTick || now >= nextBoundary) {
                    if (panes[1].scrolling) contentDirty = true else renderList()
                }
                lastTimelineTick = now
            }
            timer.postDelayed(this, 1_000L - System.currentTimeMillis() % 1_000L)
        }
    }

    init {
        content.addView(header, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        content.addView(pager, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
        addView(content, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        addView(moveNotice, LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
            bottomMargin = Glass.dp(context, 86)
        })
        val fabSize = Glass.dp(context, 60)
        addView(fabHolder, LayoutParams(fabSize, fabSize).apply {
            gravity = Gravity.BOTTOM or Gravity.END
            setMargins(0, 0, Glass.dp(context, 12), Glass.dp(context, 10))
        })
        fabHolder.addView(fab, FrameLayout.LayoutParams(fabSize, fabSize))
        fab.addView(today, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        clipChildren = false
        fabHolder.clipChildren = false
        refreshFabMaterial()
        AnchoredTouch.install(fab, cornerDp = 30, pull = fabPull, onMotion = ::applyFabMotion)
        fab.contentDescription = "返回今天"
        fab.setOnClickListener {
            fab.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY)
            pager.jumpTo(LocalDate.now(zone))
        }
        addView(addHolder, LayoutParams(fabSize, fabSize).apply {
            gravity = Gravity.BOTTOM or Gravity.END
            setMargins(0, 0, Glass.dp(context, 12), Glass.dp(context, 10))
        })
        addHolder.addView(addButton, LayoutParams(fabSize, fabSize))
        addButton.addView(addLabel, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        addHolder.clipChildren = false
        addHolder.clipToPadding = false
        AnchoredTouch.install(addButton, cornerDp = 30, pull = addPull, onMotion = { speed ->
            (addButton as? com.qmdeve.liquidglass.widget.LiquidGlassView)?.let {
                GlassMaterial.applyInteractiveMotion(it, GlassMaterial.Tier.BASE, context, speed)
            }
        })
        addButton.setOnDialogClickListener {
            addButton.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY)
            showAgendaEditor()
        }
        Glass.bind(addButton, pager)
        Glass.bind(fab, pager)
        render()
    }

    private var dockPlacement: DockPlacement? = null
    internal fun alignWithDock(placement: DockPlacement) {
        if (dockPlacement == placement) return
        dockPlacement = placement
        moveNotice.alignWithDock(placement)
        val left = if (placement.rtl) placement.actionEndMargin else 0
        val right = if (placement.rtl) 0 else placement.actionEndMargin
        listOf(fabHolder, addHolder).forEach { holder ->
            (holder.layoutParams as? LayoutParams)?.let {
                if (it.bottomMargin != placement.actionBottomMargin || it.leftMargin != left || it.rightMargin != right) {
                    it.bottomMargin = placement.actionBottomMargin
                    it.leftMargin = left
                    it.rightMargin = right
                    holder.layoutParams = it
                }
            }
        }
        updateBottomPadding(returnButtonMotion.shown)
    }

    private fun updateBottomPadding(showToday: Boolean) {
        val placement = dockPlacement ?: return
        val count = 1 + (if (showToday) 1 else 0)
        val padding = placement.contentBottomPadding(count, Glass.dp(context, 72), Glass.dp(context, 14))
        panes.forEach {
            if (it.scroll.paddingBottom != padding) it.scroll.setPadding(0, 0, 0, padding)
            it.scroll.clipToPadding = false
        }
    }

    fun refresh() = refresh(emptySet())

    internal fun refresh(dates: Set<String>, manualOnly: Boolean = true) {
        if (executor.isShutdown) return
        val token = generation.incrementAndGet()
        val center = pendingJump ?: pager.pendingDay() ?: day
        requestedDay = center
        executor.execute {
            val owner = AppCore.db.currentOwner()
            val snapshot = runCatching {
                val cached = readSnapshot?.takeIf { it.owner == owner }
                if (dates.isNotEmpty() && cached != null && center in cached.days) {
                    val within = dates.filterTo(mutableSetOf()) { it in cached.days.start.toString()..cached.days.endInclusive.toString() }
                    val updated = if (manualOnly) AppCore.agendaEvents.refreshManualDates(cached.eventsByDate, within)
                        else AppCore.agendaEvents.refreshDates(cached.eventsByDate, within)
                    cached.copy(eventsByDate = updated)
                } else {
                    val warmed = runCatching { takePrewarm()?.get() }.getOrNull()
                    warmed?.takeIf { it.owner == owner && center in it.days } ?: readAgenda(owner, center)
                }
            }.getOrElse {
                post { if (token == generation.get()) requestedDay = null }
                return@execute
            }
            if (AppCore.db.currentOwner() != owner) return@execute
            // 每次改期都先更新后台快照，后来一笔编辑可以接上前一笔的日期变化。
            readSnapshot = snapshot
            if (token != generation.get()) return@execute
            val timeline = AppCore.backgroundEvents.read()
            if (timeline.owner != owner) return@execute
            post {
                if (token == generation.get()) {
                    requestedDay = null
                    val firstLoad = !initialDataReady
                    initialDataReady = true
                    events = timeline.timeline
                    val layoutChanged = firstLoad || loadedDays != snapshot.days ||
                        snapshot.eventsByDate != eventsByDate || snapshot.weeks != teachingWeeks
                    loadedDays = snapshot.days
                    teachingWeeks = snapshot.weeks
                    eventsByDate = snapshot.eventsByDate
                    val jump = pendingJump
                    pendingJump = null
                    when {
                        jump != null && jump in snapshot.days && jump != day -> pager.jumpTo(jump)
                        layoutChanged -> {
                            contentDirty = true
                            if (!pager.isMoving()) render(animateContent = !firstLoad)
                        }
                        running -> updateCountdown()
                    }
                }
            }
        }
    }

    private fun text(size: Int, color: Int) = TextView(context).apply {
        tag = color
        setAppTextSize(size.toFloat())
        setTextColor(theme.color(color, toneFraction, toneFromNight, toneNight))
    }

    private fun badge(label: String, colors: Map<String, Int>): TextView {
        val resource = AgendaBadge.resource(label)
        val color = resource?.let { theme.color(it, toneFraction, toneFromNight, toneNight) } ?: colors.getValue(label)
        val background = theme.color(R.color.app_bg, toneFraction, toneFromNight, toneNight)
        return AgendaBadge.create(context, label, color, background).apply { tag = BadgeTone(resource, colors.getValue(label)) }
    }
    private fun showAgendaEditor(existing: cn.wyu.timetable.data.ManualAgenda? = null,
        origin: DialogOrigin? = DialogOrigin.current) {
        val activity = context as? Activity ?: return
        if (agendaEditor?.isShowing == true) return
        agendaEditor = AgendaEditDialog.show(activity, day, existing, origin = origin) { saved ->
            val dates = listOfNotNull(existing?.date, saved?.date).toSet()
            val id = saved?.id ?: existing?.id
            val window = loadedDays
            if (id != null && window != null) {
                val visibleDates = dates.filterTo(hashSetOf()) {
                    it in window.start.toString()..window.endInclusive.toString()
                }
                eventsByDate = AppCore.agendaEvents.applyManualEdit(eventsByDate, visibleDates, id,
                    saved?.let(AgendaEvent::from))
                if (running && !pager.isMoving() && !panes[1].scrolling) renderList()
                else contentDirty = true
            }
            val examsChanged = existing?.tags?.contains("考试") == true || saved?.tags?.contains("考试") == true
            onDataChanged?.invoke(dates, examsChanged)
            refresh(dates)
            val destination = saved?.date?.takeIf { existing != null && it != existing.date }
                ?.let(LocalDate::parse)
            if (running && destination != null) {
                moveNotice.show("已移至 ${destination.monthValue} 月 ${destination.dayOfMonth} 日",
                    busy = false, autoDismissMillis = 4200L, action = { if (running) jumpToDate(destination) })
            }
        }
    }

    private fun editAgenda(event: AgendaEvent) {
        val origin = DialogOrigin.current
        val id = event.manualId ?: return
        executor.execute {
            val task = AppCore.agendaTasks.find(id) ?: return@execute
            post { if (isAttachedToWindow) showAgendaEditor(task, origin) }
        }
    }
    private fun showDatePicker() {
        val activity = context as? Activity ?: return
        val picker = CalendarDatePicker(context, day)
        GlassDialog.show(activity, "选择日期", content = picker, positive = "确定", onPositive = {
            jumpToDate(picker.selectedDate)
        }, maxHeightRatio = 0.92f)
    }

    fun jumpToDate(date: LocalDate) {
        if (loadedDays?.contains(date) == true) {
            pendingJump = null
            pager.jumpTo(date)
        } else {
            pendingJump = date
            refresh()
        }
    }

    private fun ensureDayWindow(date: LocalDate) {
        val range = loadedDays
        val request = requestedDay
        if (request != null && date in request.minusDays(5)..request.plusDays(5)) return
        if (range == null || date.minusDays(2) !in range || date.plusDays(2) !in range) refresh()
    }

    internal fun selectedDate(): LocalDate = day

    /** 页面进入前准备目标日期，页面滑入时就展示正确的日程。 */
    fun prepareDate(date: LocalDate) {
        pager.stop()
        pendingJump = null
        day = date
        panes[1].scroll.scrollTo(0, 0)
        ensureDayWindow(date)
        render(animateContent = false)
    }

    private fun syncDayActions(animate: Boolean) {
        val showToday = day != LocalDate.now(zone)
        val play = animate && running && isShown && ValueAnimator.areAnimatorsEnabled()
        if (play && returnButtonMotion.shown == showToday) return

        updateBottomPadding(showToday)
        val offset = if (showToday) -Glass.dp(context, 72).toFloat() else 0f
        addHolder.animate().cancel()
        if (play && addHolder.translationY != offset) {
            addHolder.animate().translationY(offset).setDuration(300L)
                .setInterpolator(DecelerateInterpolator(1.5f)).start()
        } else {
            addHolder.translationY = offset
        }
        returnButtonMotion.setVisible(showToday, play)
    }

    private fun refreshFabMaterial() {
        listOf(fab, addButton).forEach { button ->
            (button as? com.qmdeve.liquidglass.widget.LiquidGlassView)?.let {
                GlassMaterial.applyDockButton(it, context)
            }
        }
    }

    private fun applyFabMotion(speedDp: Float) {
        (fab as? com.qmdeve.liquidglass.widget.LiquidGlassView)?.let {
            GlassMaterial.applyInteractiveMotion(it, GlassMaterial.Tier.BASE, context, speedDp)
        }
    }

    private fun render(animateContent: Boolean = true) {
        syncDayActions(animate = animateContent)
        if (running && panes[1].scrolling && panes[1].renderedDate == day) { contentDirty = true; return }
        contentDirty = false
        val week = teachingWeeks.values.firstNotNullOfOrNull {
            cn.wyu.timetable.net.WeekMath.currentWeekFor(day, it)
        }
        val weekday = day.format(DateTimeFormatter.ofPattern("E", Locale.CHINA))
        val animateHeader = animateContent && running && isShown
        val headerDuration = AppCore.prefs.animationDurationMillis.toLong()
        val weekText = week?.let { "第 $it 周 $weekday" } ?: "非教学周 $weekday"
        weekTitle.show(weekText, weekTitle.text.takeIf { animateHeader && it.isNotEmpty() }, duration = headerDuration)
        dateTitle.show(day.format(DateTimeFormatter.ofPattern("yyyy/M/d")),
            dateTitle.text.takeIf { animateHeader && it.isNotEmpty() }, numbersOnly = true, duration = headerDuration)
        panes.forEachIndexed { index, pane ->
            val pending = pager.pendingDay()
            val dateForPane = if (pending != null && index == if (pending > day) 2 else 0) pending
                else day.plusDays((index - 1).toLong())
            renderPane(pane, dateForPane, animateContent)
        }
        updateCountdown()
        if (initialDataReady) initialReveal.reveal(animate = running && isShown)
    }

    private fun updateCountdown() {
        val now = System.currentTimeMillis()
        val selection = when (countdownMode) {
            CountdownMode.REAL -> AgendaCountdown.select(events, now)
            CountdownMode.FORCE_CLASS_END -> AgendaCountdown.selectEnd(events, now)
            CountdownMode.FORCE_NEXT_START -> AgendaCountdown.selectNext(events, now)?.also {
                emptyNextDeadline = 0L
            } ?: run {
                    if (emptyNextDeadline <= now) emptyNextDeadline = now + 60_000L
                    AgendaCountdown.Result("距离下一次上课", emptyNextDeadline - now, false)
                }
            CountdownMode.FORCE_HOLIDAY -> null
        }
        if (countdownMode != CountdownMode.FORCE_NEXT_START) emptyNextDeadline = 0L
        val value = if (countdownMode == CountdownMode.FORCE_HOLIDAY) "恭喜放假啦！"
        else if (selection == null) "暂无后续课程或考试" else {
            val seconds = (selection.remaining + 999) / 1_000
            val days = seconds / 86_400
            val clock = "%02d:%02d:%02d".format((seconds % 86_400) / 3_600, (seconds % 3_600) / 60, seconds % 60)
            "${selection.label}\n${if (days > 0) "${days}天 " else ""}$clock"
        }
        val phase = value.substringBefore('\n')
        val previous = countdown.text.takeIf { countdownPhase != null && countdownPhase != phase && running && isShown }
        val oldColor = countdown.currentTextColor
        countdownPhase = phase
        if (previous != null) countdown.show(value, previous, oldColor = oldColor)
        else if (countdown.text.toString() != value) countdown.text = value
        countdown.contentDescription = value.replace('\n', '，')
        countdown.tag = when {
            countdownMode == CountdownMode.FORCE_HOLIDAY -> R.color.countdown_holiday
            selection == null -> R.color.agenda_idle_countdown
            selection.active -> R.color.countdown_live
            else -> R.color.countdown_next
        }
        countdown.setTextColor(theme.color(countdown.tag as Int, toneFraction, toneFromNight, toneNight))
    }

    private fun showCountdownDebugDialog() {
        if (!BuildConfig.DEBUG) return
        val activity = context as? Activity ?: return
        var pending = countdownMode
        val rows = mutableListOf<TextView>()
        val content = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        fun refreshRows() {
            rows.forEachIndexed { index, row ->
                val selected = CountdownMode.values()[index] == pending
                row.setTextColor(theme.color(if (selected) R.color.accent else R.color.on_surface,
                    toneFraction, toneFromNight, toneNight))
                row.setTypeface(null, if (selected) Typeface.BOLD else Typeface.NORMAL)
                row.setBackgroundResource(if (selected) R.drawable.glass_button else R.drawable.glass_row)
            }
        }
        CountdownMode.values().forEach { mode ->
            val row = TextView(context).apply {
                text = mode.label
                setAppTextSize(15f)
                gravity = Gravity.CENTER_VERTICAL
                minHeight = Glass.dp(context, 48)
                setPadding(Glass.dp(context, 14), Glass.dp(context, 10), Glass.dp(context, 14), Glass.dp(context, 10))
                setOnClickListener { pending = mode; refreshRows() }
            }
            rows += row
            content.addView(row)
        }
        refreshRows()
        GlassDialog.show(activity, "倒计时调试", content = content,
            positive = "确认", onPositive = { countdownMode = pending; emptyNextDeadline = 0L; updateCountdown() },
            negative = "取消", neutral = "恢复",
            onNeutral = { countdownMode = CountdownMode.REAL; emptyNextDeadline = 0L; updateCountdown() })
    }

    private fun renderList() {
        panes.forEachIndexed { index, pane -> renderPane(pane, day.plusDays((index - 1).toLong())) }
    }

    private fun eventTransitionName(event: AgendaEvent): String = event.manualId?.let { "agenda:manual:$it" }
        ?: event.examId?.let { "agenda:exam:${event.semester}:$it" }
        ?: event.courseId?.let { "agenda:course:${event.semester}:$it:${event.date}" }
        ?: "agenda:event:${event.semester}:${event.start}:${event.end}:${event.title}:${event.location}:${event.exam}"

    private fun renderPane(pane: DayPane, selected: LocalDate, animateContent: Boolean = true) {
        val list = pane.list
        val now = System.currentTimeMillis()
        val rows = eventsByDate[selected.toString()].orEmpty()
        val reading = loadedDays?.contains(selected) != true
        val state = if (reading) "reading" else AgendaTimeline.stateKey(rows, now)
        if (selected == day) nextBoundary = AgendaTimeline.nextBoundary(rows, now)
        if (pane.renderedDate == selected && pane.renderedRows == rows && pane.renderedState == state) return
        val previousRows = pane.renderedRows
        val occurrences = mutableMapOf<String, Int>()
        val names = rows.map { event ->
            val base = eventTransitionName(event)
            val count = occurrences.getOrDefault(base, 0)
            occurrences[base] = count + 1
            if (count == 0) base else "$base:duplicate:$count"
        }
        val motion = if (animateContent && running && isShown && pane.renderedDate == selected && selected == day &&
            list.width > 0 && list.height > 0 && !pager.isMoving() && ValueAnimator.areAnimatorsEnabled() &&
            (pane.renderedState != state || rows.map { it.copy(courseId = null) } != previousRows.map { it.copy(courseId = null) })) {
            pane.motion.capture(names.toSet() + if (rows.isEmpty() && !reading) setOf(AgendaListMotion.EMPTY_ROW) else emptySet())
        } else { pane.motion.finish(); null }
        pane.renderedDate = selected
        pane.renderedRows = rows
        pane.renderedState = state
        val groups = Array(pane.sections.size) { mutableListOf<View>() }
        val nextRows = linkedMapOf<String, BoundRow>()
        rows.forEachIndexed { index, event ->
            val name = names[index]
            val phase = AgendaTimeline.phase(event, now)
            val tone = sectionTone(phase)
            val row = pane.rowsByName[name]?.takeIf { it.event == event } ?: createRow(event, name, tone)
            if (row.time.tag != tone) {
                row.time.tag = tone
                row.time.setTextColor(theme.color(tone, toneFraction, toneFromNight, toneNight))
            }
            nextRows[name] = row
            groups[phase] += row.view
        }
        pane.rowsByName = nextRows
        val sections = groups.mapIndexedNotNull { phase, children ->
            if (children.isEmpty()) {
                pane.sections[phase] = null
                null
            } else {
                val section = pane.sections[phase] ?: createSection(phase).also { pane.sections[phase] = it }
                syncChildren(section, children)
                section
            }
        }
        val children = if (rows.isNotEmpty()) sections else listOf(pane.empty.apply {
            transitionName = if (reading) null else AgendaListMotion.EMPTY_ROW
            text = if (reading) "正在读取日程…" else "当天没有任务哦"
            setTextColor(theme.color(R.color.on_surface_muted, toneFraction, toneFromNight, toneNight))
        })
        syncChildren(list, children)
        motion?.let(pane.motion::play)
    }

    private fun sectionTone(phase: Int) = when (phase) {
        AgendaTimeline.COMPLETED -> R.color.on_surface_muted
        AgendaTimeline.ACTIVE -> R.color.countdown_live
        else -> R.color.accent
    }

    private fun createSection(phase: Int) = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        clipChildren = false
        clipToPadding = false
        transitionName = "agenda:section:$phase"
        tag = when (phase) {
            AgendaTimeline.COMPLETED -> SectionSurface.COMPLETED
            AgendaTimeline.ACTIVE -> SectionSurface.ACTIVE
            else -> SectionSurface.UPCOMING
        }
        background = GradientDrawable().apply {
            cornerRadius = Glass.dp(context, 8).toFloat()
        }
        colorSection(this)
        setPadding(Glass.dp(context, 16), Glass.dp(context, 12), Glass.dp(context, 16), Glass.dp(context, 12))
        layoutParams = LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
            setMargins(Glass.dp(context, 20), Glass.dp(context, 8), Glass.dp(context, 20), Glass.dp(context, 8))
        }
    }

    private fun colorSection(view: View) {
        val surface = view.tag as SectionSurface
        (view.background as GradientDrawable).apply {
            setColor(theme.color(surface.fill, toneFraction, toneFromNight, toneNight))
            setStroke(Glass.dp(context, 1), theme.color(surface.outline, toneFraction, toneFromNight, toneNight))
        }
    }

    private fun syncChildren(parent: ViewGroup, desired: List<View>) {
        val retained = desired.toSet()
        for (index in parent.childCount - 1 downTo 0) {
            if (parent.getChildAt(index) !in retained) parent.removeViewAt(index)
        }
        desired.forEachIndexed { index, view ->
            if (parent.getChildAt(index) !== view) {
                (view.parent as? ViewGroup)?.removeView(view)
                parent.addView(view, index)
            }
        }
    }

    private fun createRow(event: AgendaEvent, name: String, tone: Int): BoundRow {
        val entry = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        val start = Instant.ofEpochMilli(event.start).atZone(zone).format(timeFormat)
        val end = Instant.ofEpochMilli(event.end).atZone(zone).format(timeFormat)
        val time = text(14, tone).apply {
            text = "$start-$end"
            includeFontPadding = false
            minHeight = Glass.dp(context, 22)
            gravity = Gravity.CENTER_VERTICAL
            setSingleLine()
        }
        val meta = WrappingRow(context)
        meta.addView(time)
        val labels = event.labels
        val colors = AgendaBadge.colors(context, labels)
        labels.forEach { label -> meta.addView(badge(label, colors)) }
        entry.addView(meta)
        entry.addView(text(17, R.color.on_surface).apply {
            text = event.title
            setTypeface(typeface, Typeface.BOLD)
        })
        if (event.location.isNotBlank() || event.seat.isNotBlank()) entry.addView(text(14, R.color.on_surface_muted).apply {
            text = listOf(event.location, event.seat.takeIf { it.isNotBlank() }?.let { "座位 $it" })
                .filterNotNull().filter { it.isNotBlank() }.joinToString(" · ")
        })
        if (event.notes.isNotBlank()) entry.addView(text(14, R.color.on_surface_muted).apply { text = event.notes })
        val row = if (event.manualId == null) entry else LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            clipChildren = false
            clipToPadding = false
            addView(entry, LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
            addView(android.widget.ImageButton(context).apply {
                setImageResource(R.drawable.ic_agenda_edit)
                imageTintList = android.content.res.ColorStateList.valueOf(
                    theme.color(R.color.accent, toneFraction, toneFromNight, toneNight))
                background = androidx.core.content.ContextCompat.getDrawable(context, R.drawable.glass_row)
                contentDescription = "编辑日程"
                AnchoredTouch.install(this)
                setPadding(Glass.dp(context, 12), Glass.dp(context, 12), Glass.dp(context, 12), Glass.dp(context, 12))
                setOnDialogClickListener {
                    performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY)
                    editAgenda(event)
                }
            }, LinearLayout.LayoutParams(Glass.dp(context, 48), Glass.dp(context, 48)))
        }
        row.transitionName = name
        row.layoutParams = LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = Glass.dp(context, 12)
        }
        return BoundRow(event, row, time)
    }

    fun retheme(fraction: Float, fromNight: Boolean, toNight: Boolean) {
        panes.forEach { it.motion.finish() }
        toneFraction = fraction
        toneFromNight = fromNight
        toneNight = toNight
        val background = theme.color(R.color.app_bg, fraction, fromNight, toNight)
        fun recolor(view: View) {
            if (view is android.widget.ImageButton) view.imageTintList = android.content.res.ColorStateList.valueOf(
                theme.color(R.color.accent, fraction, fromNight, toNight))
            if (view is TextView) when (val tag = view.tag) {
                is Int -> view.setTextColor(theme.color(tag, fraction, fromNight, toNight))
                is BadgeTone -> {
                    val color = tag.resource?.let { theme.color(it, fraction, fromNight, toNight) } ?: tag.fixedColor
                    AgendaBadge.retheme(view, color, background)
                }
            }
            if (view.tag is SectionSurface) colorSection(view)
            if (view is android.view.ViewGroup) (0 until view.childCount).forEach { recolor(view.getChildAt(it)) }
        }
        recolor(this)
        val controlNight = (if (fromNight) 1f - fraction else 0f) + (if (toNight) fraction else 0f)
        val controlText = GlassMaterial.floatingLabelColor(context, controlNight)
        today.setTextColor(controlText)
        addLabel.setTextColor(controlText)
        listOf(fab, addButton).forEach { button ->
            (button as? com.qmdeve.liquidglass.widget.LiquidGlassView)?.let {
                GlassMaterial.rethemeDockButton(it, theme.color(R.color.app_bg, fraction, fromNight, toNight),
                    fraction, fromNight, toNight)
            }
        }
        moveNotice.retheme(fraction, fromNight, toNight)
        panes.forEach { it.scroll.rethemeScrollbar(theme.color(R.color.scrollbar_thumb, fraction, fromNight, toNight)) }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        syncDayActions(animate = false)
        running = isShown
        if (!initialDataReady) refresh()
        if (running) tick.run()
    }
    override fun onDetachedFromWindow() {
        onHostPause()
        pager.stop()
        super.onDetachedFromWindow()
    }
    internal fun dispose() {
        generation.incrementAndGet()
        executor.shutdown()
    }

    fun onHostResume() {
        if (!isAttachedToWindow || !isShown || running) return
        AnchoredTouch.handoff(fab)
        AnchoredTouch.handoff(addButton)
        returnButtonMotion.resetForHostPause()
        syncDayActions(animate = false)
        if (contentDirty && !pager.isMoving()) render(animateContent = false)
        running = true
        timer.removeCallbacks(tick)
        tick.run()
        if (!initialDataReady) refresh()
    }
    fun onHostPause() {
        running = false
        AnchoredTouch.handoff(fab)
        AnchoredTouch.handoff(addButton)
        returnButtonMotion.resetForHostPause()
        addHolder.animate().cancel()
        addHolder.translationY = if (day != LocalDate.now(zone)) -Glass.dp(context, 72).toFloat() else 0f
        syncDayActions(animate = false)
        timer.removeCallbacks(tick)
        initialReveal.finish()
        panes.forEach { it.motion.finish(); it.clearScrollMotion() }
    }
    fun onHostHidden() {
        onHostPause()
        if (moveNotice.visibility == VISIBLE) moveNotice.hideImmediately()
        pager.stop()
    }
}
