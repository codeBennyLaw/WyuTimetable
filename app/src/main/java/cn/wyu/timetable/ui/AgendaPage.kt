package cn.wyu.timetable.ui

import android.graphics.Canvas

import android.app.Activity
import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.icu.text.Collator
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.animation.OvershootInterpolator
import android.view.animation.AccelerateDecelerateInterpolator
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
import cn.wyu.timetable.data.SemesterExamOverview
import cn.wyu.timetable.data.ExamClassification
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.abs

class AgendaPage(context: Context) : FrameLayout(context) {
    private val surfaceOpacity = SurfaceOpacity()
    init { setWillNotDraw(false) }
    override fun onSetAlpha(alpha: Int): Boolean = surfaceOpacity.set(alpha)
    override fun draw(canvas: Canvas) = surfaceOpacity.draw(this, canvas) { super.draw(it) }
    var onDataChanged: (() -> Unit)? = null
    var onOpenExams: (() -> Unit)? = null
    private var agendaEditor: android.app.Dialog? = null
    private enum class CountdownMode(val label: String) {
        REAL("跟随真实课表"), FORCE_CLASS_END("距离这次下课"),
        FORCE_NEXT_START("距离下一次上课"), FORCE_HOLIDAY("恭喜放假啦！")
    }

    private val zone = ZoneId.of("Asia/Shanghai")
    private val theme = ThemePalette(context)
    private val executor = Executors.newSingleThreadExecutor()
    private val generation = AtomicLong()
    private val timer = Handler(Looper.getMainLooper())
    private var events: List<AgendaEvent> = emptyList()
    private var teachingWeeks: Map<String, Map<Int, List<LocalDate>>> = emptyMap()
    private var eventsByDate: Map<String, List<AgendaEvent>> = emptyMap()
    private val timeFormat = DateTimeFormatter.ofPattern("HH:mm")
    private var day = LocalDate.now(zone)
    private var running = false
    private var nextBoundary = Long.MAX_VALUE
    private var lastTimelineTick = System.currentTimeMillis()
    private var contentDirty = false
    private var initialDataReady = false
    private val content = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    private val initialReveal = InitialContentReveal(content)
    private var observedToday = day
    private var toneFraction = 1f
    private var toneNight = (context.resources.configuration.uiMode and
        android.content.res.Configuration.UI_MODE_NIGHT_MASK) == android.content.res.Configuration.UI_MODE_NIGHT_YES
    private var toneFromNight = toneNight
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private var countdownMode = CountdownMode.REAL
    private var emptyNextDeadline = 0L

    private var semesterExams = SemesterExamOverview.create(emptyList(), LocalDate.now(zone))
    private var examDialog: android.app.Dialog? = null
    private data class AgendaSnapshot(val events: List<AgendaEvent>, val exams: SemesterExamOverview)
    private data class BadgeTone(val resource: Int?, val fixedColor: Int)

    companion object {
        private val warmExecutor = Executors.newSingleThreadExecutor()
        @Volatile private var prewarmed: Future<AgendaSnapshot?>? = null
        private val titleCollator = Collator.getInstance(Locale.CHINA).apply {
            strength = Collator.PRIMARY
        }
        private val eventOrder = Comparator<AgendaEvent> { left, right ->
            val start = left.start.compareTo(right.start)
            if (start != 0) return@Comparator start
            val priority = fun(event: AgendaEvent) = when {
                event.exam -> 0
                event.manualId != null -> 1
                else -> 2
            }
            val priorityDiff = priority(left).compareTo(priority(right))
            if (priorityDiff != 0) return@Comparator priorityDiff
            val first = titleCollator.compare(left.title.take(1), right.title.take(1))
            if (first != 0) return@Comparator first
            val title = titleCollator.compare(left.title, right.title)
            if (title != 0) return@Comparator title
            left.end.compareTo(right.end)
        }

        @Synchronized
        fun discardPrewarm() {
            prewarmed?.cancel(false)
            prewarmed = null
        }

        /** 首屏课表显示后在后台准备日程和倒计时快照。 */
        @Synchronized
        fun prewarm() {
            if (prewarmed != null) return
            prewarmed = warmExecutor.submit<AgendaSnapshot?> { loadEvents() }
        }

        @Synchronized
        private fun takePrewarm(): Future<AgendaSnapshot?>? = prewarmed.also { prewarmed = null }

        private fun loadEvents(): AgendaSnapshot? = runCatching {
            val courses = AppCore.courses.displayedDatedCourses(includeConflicts = true)
            val exams = AppCore.exams.all()
            val manual = AppCore.agendaTasks.all()
            val courseNames = courses.groupBy { it.semester }
                .mapValues { (_, rows) -> rows.map { it.name }.toSet() }
            val tags = ExamClassification.tags(exams, courseNames)
            val events = cn.wyu.timetable.data.AgendaConflictOrder.promote((courses.mapNotNull(AgendaEvent::from) +
                exams.mapNotNull { AgendaEvent.from(it, tags[it.id]) } +
                manual.mapNotNull(AgendaEvent::from))
                .sortedWith(eventOrder))
            AgendaSnapshot(events, SemesterExamOverview.create(exams, LocalDate.now(ZoneId.of("Asia/Shanghai")), tags, manual))
        }.getOrNull()
    }
    private val countdown = text(12, R.color.countdown_next).apply {
        minHeight = Glass.dp(context, 48)
        gravity = Gravity.CENTER_VERTICAL or Gravity.END
        setTypeface(typeface, Typeface.BOLD)
        includeFontPadding = false
        isSoundEffectsEnabled = false
        contentDescription = "课程与考试倒计时"
        if (BuildConfig.DEBUG) setOnDialogLongClickListener { showCountdownDebugDialog(); true }
    }
    private val fabHolder = FrameLayout(context).apply {
        visibility = GONE
        clipChildren = false
        clipToPadding = false
    }
    private val fab = Glass.dockButton(context)
    private val fabPull by lazy {
        GlassMaterial.AnchoredPull(fab, maxStretch = 0.06f, pressSwell = 0.085f,
            damping = 0.58f, maxDragDp = 6f)
    }
    private var fabShown = false
    private val today = text(14, R.color.floating_control_foreground).apply {
        text = "今天"
        gravity = Gravity.CENTER
        setTextColor(GlassMaterial.floatingLabelColor(context))
        setTypeface(typeface, Typeface.BOLD)
    }
    private val examHolder = FrameLayout(context).apply { visibility = GONE; clipChildren = false; clipToPadding = false }
    private val examButton = Glass.dockButton(context).apply { contentDescription = "本学期考试" }
    private val examPull by lazy { GlassMaterial.AnchoredPull(examButton, maxStretch = .06f, pressSwell = .085f, damping = .58f, maxDragDp = 6f) }
    private val examLabel = text(14, R.color.floating_control_foreground).apply {
        text = "考试"; gravity = Gravity.CENTER; setTypeface(typeface, Typeface.BOLD)
        setTextColor(GlassMaterial.floatingLabelColor(context))
    }
    private val addHolder = FrameLayout(context)
    private val addButton = Glass.dockButton(context).apply {
        contentDescription = "新增日程"
    }
    private val addPull by lazy {
        GlassMaterial.AnchoredPull(addButton, maxStretch = 0.06f, pressSwell = 0.085f,
            damping = 0.58f, maxDragDp = 6f)
    }
    private val addLabel = text(30, R.color.floating_control_foreground).apply {
        text = "+"; gravity = Gravity.CENTER
        setTextColor(GlassMaterial.floatingLabelColor(context))
        setTypeface(typeface, Typeface.BOLD)
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }
    private val weekTitle = text(21, R.color.on_surface).apply {
        setTypeface(typeface, Typeface.BOLD)
    }
    private val dateTitle = text(13, R.color.on_surface_muted)
    private val title = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        minimumHeight = Glass.dp(context, 48)
        background = androidx.core.content.ContextCompat.getDrawable(context, R.drawable.glass_row)
        setPadding(Glass.dp(context, 10), Glass.dp(context, 8), Glass.dp(context, 10), Glass.dp(context, 8))
        addView(weekTitle)
        addView(dateTitle)
        setOnDialogClickListener {
            performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY)
            showDatePicker()
        }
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
        val scroll = AppScrollView(context)
        var renderedDate: LocalDate? = null
        var renderedRows: List<AgendaEvent> = emptyList()
        var renderedState = ""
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
                            render()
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
                else if (now < lastTimelineTick || now >= nextBoundary) renderList()
                lastTimelineTick = now
            }
            timer.postDelayed(this, 1_000L - System.currentTimeMillis() % 1_000L)
        }
    }

    init {
        content.addView(header, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        content.addView(pager, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
        addView(content, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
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
        addView(examHolder, LayoutParams(fabSize, fabSize).apply {
            gravity = Gravity.BOTTOM or Gravity.END
            setMargins(0, 0, Glass.dp(context, 12), Glass.dp(context, 10))
        })
        examHolder.addView(examButton, LayoutParams(fabSize, fabSize))
        examButton.addView(examLabel, LayoutParams(-1, -1))
        AnchoredTouch.install(examButton, cornerDp = 30, pull = examPull)
        examButton.setOnDialogClickListener {
            onOpenExams?.let { it(); return@setOnDialogClickListener }
            if (examDialog?.isShowing != true && semesterExams.exams.isNotEmpty()) {
                examButton.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY)
                examDialog = SemesterExamsDialog.show(context as Activity, semesterExams) { date ->
                    if (isAttachedToWindow) jumpToDate(date)
                }
            }
        }
        Glass.bind(examButton, pager)
        Glass.bind(addButton, pager)
        Glass.bind(fab, pager)
        render()
    }

    private var dockPlacement: DockPlacement? = null
    internal fun alignWithDock(placement: DockPlacement) {
        if (dockPlacement == placement) return
        dockPlacement = placement
        val left = if (placement.rtl) placement.actionEndMargin else 0
        val right = if (placement.rtl) 0 else placement.actionEndMargin
        listOf(fabHolder, examHolder, addHolder).forEach { holder ->
            (holder.layoutParams as? LayoutParams)?.let {
                if (it.bottomMargin != placement.actionBottomMargin || it.leftMargin != left || it.rightMargin != right) {
                    it.bottomMargin = placement.actionBottomMargin
                    it.leftMargin = left
                    it.rightMargin = right
                    holder.layoutParams = it
                }
            }
        }
        updateBottomPadding(fabShown)
    }

    private fun updateBottomPadding(showToday: Boolean) {
        val placement = dockPlacement ?: return
        val count = 1 + (if (showToday) 1 else 0) + (if (semesterExams.exams.isNotEmpty()) 1 else 0)
        val padding = placement.contentBottomPadding(count, Glass.dp(context, 72), Glass.dp(context, 14))
        panes.forEach {
            if (it.scroll.paddingBottom != padding) it.scroll.setPadding(0, 0, 0, padding)
            it.scroll.clipToPadding = false
        }
    }

    fun refresh() {
        val token = generation.incrementAndGet()
        executor.execute {
            if (token != generation.get()) return@execute
            val warmed = runCatching { takePrewarm()?.get() }.getOrNull()
            val loaded = warmed ?: loadEvents() ?: return@execute
            val snapshot = loaded.events
            val byDate = snapshot.groupBy { it.date }
            val weeks = AppCore.courses.teachingWeeks()
            post {
                if (token == generation.get()) {
                    val firstLoad = !initialDataReady
                    initialDataReady = true
                    if (semesterExams != loaded.exams) {
                        semesterExams = loaded.exams
                        examHolder.visibility = if (semesterExams.exams.isEmpty()) GONE else VISIBLE
                        updateActionOffsets(fabShown)
                    }
                    if (firstLoad || snapshot != events || weeks != teachingWeeks) {
                        teachingWeeks = weeks
                        events = snapshot
                        eventsByDate = byDate
                        contentDirty = true
                        // 保留手势中的页面内容，数据到达后在过渡结束时统一刷新。
                        if (isShown && !pager.isMoving()) render()
                    }
                }
            }
        }
    }

    private fun text(size: Int, color: Int) = TextView(context).apply {
        tag = color
        textSize = size.toFloat()
        setTextColor(theme.color(color, toneFraction, toneFromNight, toneNight))
    }

    private fun badge(label: String, colors: Map<String, Int>): TextView {
        val resource = AgendaBadge.resource(label)
        val color = resource?.let { theme.color(it, toneFraction, toneFromNight, toneNight) } ?: colors.getValue(label)
        return AgendaBadge.create(context, label, color).apply { tag = BadgeTone(resource, colors.getValue(label)) }
    }
    private fun showAgendaEditor(existing: cn.wyu.timetable.data.ManualAgenda? = null,
        origin: DialogOrigin? = DialogOrigin.current) {
        val activity = context as? Activity ?: return
        if (agendaEditor?.isShowing == true) return
        try {
            agendaEditor = AgendaEditDialog.show(activity, day, existing, origin = origin) {
                refresh()
                onDataChanged?.invoke()
            }
        } catch (error: Throwable) {
            Log.e("WyuTimetable", "Agenda editor failed to open", error)
            android.widget.Toast.makeText(context, "新增日程暂时无法打开，请重试", android.widget.Toast.LENGTH_SHORT).show()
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
            pager.jumpTo(picker.selectedDate)
        }, scrollContent = false, maxHeightRatio = 0.92f)
    }

    fun jumpToDate(date: LocalDate) {
        pager.jumpTo(date)
    }

    /** 页面进入前准备目标日期，页面滑入时就展示正确的日程。 */
    fun prepareDate(date: LocalDate) {
        pager.stop()
        day = date
        panes[1].scroll.scrollTo(0, 0)
        render()
    }

    private fun showTodayButton(show: Boolean) {
        updateActionOffsets(show)
        if (show) {
            if (fabShown && fabHolder.visibility == VISIBLE) return
            fabShown = true
            fabHolder.animate().cancel()
            fabHolder.visibility = VISIBLE
            fabHolder.alpha = 0f
            fabHolder.scaleX = 0.76f
            fabHolder.scaleY = 0.76f
            fabHolder.translationY = Glass.dp(context, 12).toFloat()
            fabPull.press()
            fabPull.pull(0f, -Glass.dp(context, 14).toFloat())
            fabHolder.animate().alpha(1f).scaleX(1.10f).scaleY(1.10f).translationY(0f)
                .setDuration(250L).setInterpolator(OvershootInterpolator(1.35f))
                .withEndAction {
                    fabHolder.animate().scaleX(1f).scaleY(1f).setDuration(110L)
                        .setInterpolator(AccelerateDecelerateInterpolator())
                        .withEndAction { fabPull.release() }.start()
                }.start()
        } else {
            if (!fabShown && fabHolder.visibility != VISIBLE) return
            fabShown = false
            fabHolder.animate().cancel()
            fabPull.press()
            fabPull.pull(0f, Glass.dp(context, 10).toFloat())
            fabHolder.animate().alpha(0f).scaleX(0.72f).scaleY(0.72f)
                .translationY(Glass.dp(context, 10).toFloat())
                .setDuration(190L).setInterpolator(AccelerateDecelerateInterpolator())
                .withEndAction {
                    fabHolder.visibility = GONE
                    fabHolder.alpha = 1f
                    fabHolder.scaleX = 1f
                    fabHolder.scaleY = 1f
                    fabHolder.translationY = 0f
                    fabPull.reset()
                }.start()
        }
    }

    private fun updateActionOffsets(showToday: Boolean, animate: Boolean = true) {
        updateBottomPadding(showToday)
        val exams = semesterExams.exams.isNotEmpty()
        val step = Glass.dp(context, 72).toFloat()
        listOf(examHolder to if (showToday) -step else 0f,
            addHolder to -step * ((if (showToday) 1 else 0) + if (exams) 1 else 0)).forEach { (holder, target) ->
            if (holder.translationY == target) return@forEach
            holder.animate().cancel()
            if (animate && ValueAnimator.areAnimatorsEnabled()) holder.animate().translationY(target).setDuration(300L)
                .setInterpolator(DecelerateInterpolator(1.5f)).start()
            else holder.translationY = target
        }
    }

    private fun refreshFabMaterial() {
        listOf(fab, examButton, addButton).forEach { button ->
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

    private fun render() {
        contentDirty = false
        val week = teachingWeeks.values.firstNotNullOfOrNull {
            cn.wyu.timetable.net.WeekMath.currentWeekFor(day, it)
        }
        val weekday = day.format(DateTimeFormatter.ofPattern("E", Locale.CHINA))
        weekTitle.text = week?.let { "第 $it 周 $weekday" } ?: "非教学周 $weekday"
        dateTitle.text = day.format(DateTimeFormatter.ofPattern("yyyy/M/d"))
        panes.forEachIndexed { index, pane ->
            val pending = pager.pendingDay()
            val dateForPane = if (pending != null && index == if (pending > day) 2 else 0) pending
                else day.plusDays((index - 1).toLong())
            renderPane(pane, dateForPane)
        }
        showTodayButton(day != LocalDate.now(zone))
        updateCountdown()
        if (initialDataReady) initialReveal.reveal()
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
        countdown.text = if (countdownMode == CountdownMode.FORCE_HOLIDAY) "恭喜放假啦！"
        else if (selection == null) "暂无后续课程或考试" else {
            val seconds = (selection.remaining + 999) / 1_000
            val days = seconds / 86_400
            val clock = "%02d:%02d:%02d".format((seconds % 86_400) / 3_600, (seconds % 3_600) / 60, seconds % 60)
            "${selection.label}\n${if (days > 0) "${days}天 " else ""}$clock"
        }
        countdown.contentDescription = countdown.text.toString().replace('\n', '，')
        countdown.tag = when {
            countdownMode == CountdownMode.FORCE_HOLIDAY -> R.color.countdown_holiday
            selection?.active == true -> R.color.countdown_live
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
                textSize = 15f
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
        ?: event.courseId?.let { "agenda:course:${event.semester}:$it:${event.date}" }
        ?: "agenda:event:${event.semester}:${event.start}:${event.end}:${event.title}:${event.location}:${event.exam}"

    private fun renderPane(pane: DayPane, selected: LocalDate) {
        val list = pane.list
        val now = System.currentTimeMillis()
        val rows = eventsByDate[selected.toString()].orEmpty()
        val state = AgendaTimeline.stateKey(rows, now)
        if (selected == day) nextBoundary = AgendaTimeline.nextBoundary(rows, now)
        if (pane.renderedDate == selected && pane.renderedRows == rows && pane.renderedState == state) return
        val previousRows = pane.renderedRows
        val addedIds = rows.mapNotNull { it.manualId }.toSet() - previousRows.mapNotNull { it.manualId }.toSet()
        val removedIds = previousRows.mapNotNull { it.manualId }.toSet() - rows.mapNotNull { it.manualId }.toSet()
        val previousNames = previousRows.map(::eventTransitionName)
        val names = rows.map(::eventTransitionName)
        val reordered = previousNames != names && previousNames.toSet() == names.toSet()
        val stateChanged = pane.renderedState != state
        // 缓存页面刚重新挂载时会请求布局，但旧行尺寸仍可用于过渡快照。
        val motion = if (pane.renderedDate == selected && selected == day && list.width > 0 && list.height > 0 && isAttachedToWindow &&
            !pager.isMoving() && ValueAnimator.areAnimatorsEnabled() &&
            (stateChanged || addedIds.isNotEmpty() || removedIds.isNotEmpty() || reordered)) {
            pane.motion.capture(rows.map(::eventTransitionName).toSet() + if (rows.isEmpty()) setOf("agenda:empty") else emptySet())
        } else { pane.motion.finish(); null }
        pane.renderedDate = selected
        pane.renderedRows = rows
        pane.renderedState = state
        list.removeAllViews()
        val groups = listOf(rows.filter { it.end <= now }, rows.filter { it.start <= now && it.end > now },
            rows.filter { it.start > now })
        if (rows.isEmpty()) {
            list.addView(text(15, R.color.on_surface_muted).apply {
                transitionName = "agenda:empty"
                text = "当天没有任务哦"
                gravity = Gravity.CENTER
                setPadding(0, Glass.dp(context, 80), 0, 0)
            })
        }
        groups.forEachIndexed { index, items ->
            if (items.isEmpty()) return@forEachIndexed
            val section = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                clipChildren = false
                clipToPadding = false
                transitionName = "agenda:section:$index"
            }
            val tone = when (index) { 0 -> R.color.on_surface_muted; 1 -> R.color.countdown_live; else -> R.color.accent }
            val background = theme.color(tone, toneFraction, toneFromNight, toneNight)
            section.tag = tone
            section.background = GradientDrawable().apply {
                cornerRadius = Glass.dp(context, 8).toFloat()
                setColor((background and 0x00ffffff) or 0x16000000)
            }
            section.setPadding(Glass.dp(context, 16), Glass.dp(context, 12), Glass.dp(context, 16), Glass.dp(context, 12))
            items.forEach { event ->
                val entry = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    if (event.manualId == null) transitionName = eventTransitionName(event)
                }
                val start = Instant.ofEpochMilli(event.start).atZone(zone).format(timeFormat)
                val end = Instant.ofEpochMilli(event.end).atZone(zone).format(timeFormat)
                val meta = TagFlowLayout(context)
                meta.addView(text(14, tone).apply {
                    text = "$start-$end"
                    includeFontPadding = false
                    minHeight = Glass.dp(context, 22)
                    gravity = Gravity.CENTER_VERTICAL
                    setSingleLine()
                })
                val colors = AgendaBadge.colors(context, event.labels)
                event.labels.forEach { label ->
                    val capsule = badge(label, colors)
                    meta.addView(capsule)
                }
                entry.addView(meta)
                entry.addView(text(17, R.color.on_surface).apply {
                    text = event.title
                    setTypeface(typeface, Typeface.BOLD)
                })
                if (event.location.isNotBlank() || event.seat.isNotBlank()) entry.addView(text(14, R.color.on_surface_muted).apply {
                    text = listOf(event.location, event.seat.takeIf { it.isNotBlank() }?.let { "座位 $it" })
                        .filterNotNull().filter { it.isNotBlank() }.joinToString(" · ")
                })
                if (event.notes.isNotBlank()) entry.addView(text(14, R.color.on_surface_muted).apply {
                    text = event.notes
                })
                if (event.manualId != null) {
                    val row = LinearLayout(context).apply {
                        gravity = Gravity.CENTER_VERTICAL
                        transitionName = eventTransitionName(event)
                        clipChildren = false
                        clipToPadding = false
                    }
                    row.addView(entry, LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
                    row.addView(android.widget.ImageButton(context).apply {
                        setImageResource(R.drawable.ic_agenda_edit)
                        imageTintList = android.content.res.ColorStateList.valueOf(
                            theme.color(R.color.accent, toneFraction, toneFromNight, toneNight))
                        this.background = androidx.core.content.ContextCompat.getDrawable(context, R.drawable.glass_row)
                        contentDescription = "编辑日程"
                        AnchoredTouch.install(this)
                        setPadding(Glass.dp(context, 12), Glass.dp(context, 12), Glass.dp(context, 12), Glass.dp(context, 12))
                        setOnDialogClickListener {
                            performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY)
                            editAgenda(event)
                        }
                    }, LinearLayout.LayoutParams(Glass.dp(context, 48), Glass.dp(context, 48)))
                    section.addView(row)
                } else section.addView(entry)
                section.addView(View(context), LinearLayout.LayoutParams(1, Glass.dp(context, 12)))
            }
            list.addView(section, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                setMargins(Glass.dp(context, 20), Glass.dp(context, 8), Glass.dp(context, 20), Glass.dp(context, 8))
            })
        }
        motion?.let { pane.motion.play(it, reordered = reordered) }
    }

    fun retheme(fraction: Float, fromNight: Boolean, toNight: Boolean) {
        panes.forEach { it.motion.finish() }
        toneFraction = fraction
        toneFromNight = fromNight
        toneNight = toNight
        fun recolor(view: View) {
            if (view is android.widget.ImageButton) view.imageTintList = android.content.res.ColorStateList.valueOf(
                theme.color(R.color.accent, fraction, fromNight, toNight))
            if (view is TextView) when (val tag = view.tag) {
                is Int -> view.setTextColor(theme.color(tag, fraction, fromNight, toNight))
                is BadgeTone -> {
                    val color = tag.resource?.let { theme.color(it, fraction, fromNight, toNight) } ?: tag.fixedColor
                    view.setTextColor(color)
                    (view.background as? GradientDrawable)?.apply {
                        setColor(Color.argb(44, Color.red(color), Color.green(color), Color.blue(color)))
                        setStroke(Glass.dp(context, 1), Color.argb(92, Color.red(color), Color.green(color), Color.blue(color)))
                    }
                }
            }
            if (view is LinearLayout && view.tag is Int) {
                val color = theme.color(view.tag as Int, fraction, fromNight, toNight)
                (view.background as? GradientDrawable)?.setColor((color and 0x00ffffff) or 0x16000000)
            }
            if (view is android.view.ViewGroup) (0 until view.childCount).forEach { recolor(view.getChildAt(it)) }
        }
        recolor(this)
        val controlNight = (if (fromNight) 1f - fraction else 0f) + (if (toNight) fraction else 0f)
        val controlText = GlassMaterial.floatingLabelColor(context, controlNight)
        today.setTextColor(controlText)
        addLabel.setTextColor(controlText)
        examLabel.setTextColor(controlText)
        listOf(fab, examButton, addButton).forEach { button ->
            (button as? com.qmdeve.liquidglass.widget.LiquidGlassView)?.let {
                GlassMaterial.rethemeDockButton(it, theme.color(R.color.app_bg, fraction, fromNight, toNight),
                    fraction, fromNight, toNight)
            }
        }
        panes.forEach { it.scroll.rethemeScrollbar(theme.color(R.color.scrollbar_thumb, fraction, fromNight, toNight)) }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        updateActionOffsets(fabShown, animate = false)
        running = isShown; refresh(); if (running) tick.run()
    }
    override fun onDetachedFromWindow() {
        running = false
        timer.removeCallbacks(tick)
        addHolder.animate().cancel()
        examHolder.animate().cancel()
        pager.stop()
        panes.forEach { it.motion.finish() }
        super.onDetachedFromWindow()
    }
    fun onHostResume() { if (isAttachedToWindow && isShown && !running) { running = true; timer.removeCallbacks(tick); tick.run(); refresh() } }
    fun onHostPause() { running = false; timer.removeCallbacks(tick) }
    fun onHostHidden() {
        initialReveal.finish()
        onHostPause()
        addHolder.animate().cancel()
        examHolder.animate().cancel()
        pager.stop()
        panes.forEach { it.motion.finish() }
    }
}
