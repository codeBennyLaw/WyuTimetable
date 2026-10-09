package cn.wyu.timetable.ui

import android.app.DatePickerDialog
import android.app.Activity
import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.animation.OvershootInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import cn.wyu.timetable.AppCore
import cn.wyu.timetable.BuildConfig
import cn.wyu.timetable.R
import cn.wyu.timetable.data.AgendaCountdown
import cn.wyu.timetable.data.AgendaEvent
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.abs

class AgendaPage(context: Context) : FrameLayout(context) {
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
    private var day = LocalDate.now(zone)
    private var running = false
    private var nextBoundary = Long.MAX_VALUE
    private var observedToday = day
    private var toneFraction = 1f
    private var toneNight = (context.resources.configuration.uiMode and
        android.content.res.Configuration.UI_MODE_NIGHT_MASK) == android.content.res.Configuration.UI_MODE_NIGHT_YES
    private var toneFromNight = toneNight
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private var countdownMode = CountdownMode.REAL
    private var emptyNextDeadline = 0L
    private val countdown = text(12, R.color.countdown_next).apply {
        minHeight = Glass.dp(context, 48)
        gravity = Gravity.CENTER_VERTICAL or Gravity.END
        setTypeface(typeface, Typeface.BOLD)
        maxLines = 2
        includeFontPadding = false
        isSoundEffectsEnabled = false
        contentDescription = "课程与考试倒计时"
        if (BuildConfig.DEBUG) setOnLongClickListener { showCountdownDebugDialog(); true }
    }
    private val date = text(19, R.color.on_surface).apply { setTypeface(typeface, Typeface.BOLD) }
    private val fabHolder = FrameLayout(context).apply { visibility = GONE }
    private val fab = Glass.circle(context, 60)
    private var fabShown = false
    private val today = text(14, R.color.accent).apply {
        text = "今天"
        gravity = Gravity.CENTER
    }
    private val list = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    private val scroll = object : AppScrollView(context) {
        private var downX = 0f
        private var downY = 0f
        private var swiping = false

        override fun onInterceptTouchEvent(event: MotionEvent): Boolean {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.x; downY = event.y; swiping = false
                    animate().cancel()
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.x - downX
                    if (!swiping && abs(dx) > touchSlop && abs(dx) > abs(event.y - downY) * 1.3f) {
                        swiping = true
                        parent?.requestDisallowInterceptTouchEvent(true)
                        return true
                    }
                }
            }
            return swiping || super.onInterceptTouchEvent(event)
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            if (!swiping) return super.onTouchEvent(event)
            when (event.actionMasked) {
                MotionEvent.ACTION_MOVE -> translationX = (event.x - downX).coerceIn(-width.toFloat(), width.toFloat())
                MotionEvent.ACTION_UP -> {
                    val dx = event.x - downX
                    if (abs(dx) > maxOf(touchSlop * 5f, width * 0.16f)) {
                        val direction = if (dx < 0f) 1L else -1L
                        animate().translationX(if (dx < 0f) -width.toFloat() else width.toFloat())
                            .setDuration(140L).withEndAction {
                                selectDay(day.plusDays(direction))
                                translationX = -direction * width.toFloat()
                                animate().translationX(0f).setDuration(180L).start()
                            }.start()
                    } else animate().translationX(0f).setDuration(180L).start()
                    swiping = false
                }
                MotionEvent.ACTION_CANCEL -> {
                    swiping = false
                    animate().translationX(0f).setDuration(180L).start()
                }
            }
            return true
        }
    }
    private val tick = object : Runnable {
        override fun run() {
            if (!running) return
            updateCountdown()
            val actualToday = LocalDate.now(zone)
            if (actualToday != observedToday) {
                if (day == observedToday) day = actualToday
                observedToday = actualToday
                render()
            } else if (System.currentTimeMillis() >= nextBoundary) renderList()
            timer.postDelayed(this, 1_000L - System.currentTimeMillis() % 1_000L)
        }
    }

    init {
        val column = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        addView(column, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        val header = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(Glass.dp(context, 20), Glass.dp(context, 14), Glass.dp(context, 12), Glass.dp(context, 10))
        }
        header.addView(date, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        date.setOnClickListener {
            DatePickerDialog(context, { _, year, month, selected ->
                selectDay(LocalDate.of(year, month + 1, selected))
            }, day.year, day.monthValue - 1, day.dayOfMonth).show()
        }
        header.addView(countdown, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        column.addView(header)
        scroll.addView(list, FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        column.addView(scroll, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
        val fabSize = Glass.dp(context, 60)
        addView(fabHolder, LayoutParams(fabSize, fabSize).apply {
            gravity = Gravity.BOTTOM or Gravity.END
            setMargins(0, 0, Glass.dp(context, 12), Glass.dp(context, 10))
        })
        fabHolder.addView(fab, FrameLayout.LayoutParams(fabSize, fabSize))
        fab.addView(today, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        clipChildren = false
        fabHolder.clipChildren = false
        (fab as? com.qmdeve.liquidglass.widget.LiquidGlassView)?.let {
            GlassMaterial.applyInteractive(it, GlassMaterial.Tier.ACCENT, context, cornerDp = 30)
            if (!Glass.isNight(context)) {
                it.setTintColorRed(0.92f)
                it.setTintColorGreen(0.95f)
                it.setTintColorBlue(1f)
                it.setTintAlpha(0.035f)
                it.setSurfaceAlpha(0.60f)
            }
        }
        AnchoredTouch.install(fab, cornerDp = 30)
        fab.setOnClickListener { selectDay(LocalDate.now(zone)) }
        Glass.bind(fab, column)
        render()
    }

    fun alignWithDock(bottomInset: Int) {
        scroll.setPadding(0, 0, 0, Glass.dp(context, 84) + bottomInset)
        scroll.clipToPadding = false
        (fabHolder.layoutParams as? LayoutParams)?.let {
            it.bottomMargin = bottomInset + Glass.dp(context, 10)
            fabHolder.layoutParams = it
        }
    }

    fun refresh() {
        val token = generation.incrementAndGet()
        executor.execute {
            val snapshot = runCatching {
                AppCore.courses.displayedDatedCourses().mapNotNull(AgendaEvent::from) +
                    AppCore.exams.all().mapNotNull(AgendaEvent::from)
            }.getOrNull() ?: return@execute
            post {
                if (token == generation.get()) {
                    events = snapshot.sortedWith(compareBy<AgendaEvent> { it.start }.thenByDescending { it.exam })
                    render()
                }
            }
        }
    }

    private fun text(size: Int, color: Int) = TextView(context).apply {
        tag = color
        textSize = size.toFloat()
        setTextColor(theme.color(color, toneFraction, toneFromNight, toneNight))
    }

    private fun selectDay(selected: LocalDate) {
        day = selected
        scroll.scrollTo(0, 0)
        render()
    }

    private fun showTodayButton(show: Boolean) {
        if (fabShown == show) return
        fabShown = show
        fabHolder.animate().cancel()
        if (show) {
            fabHolder.visibility = VISIBLE
            fabHolder.alpha = 0f
            fabHolder.scaleX = 0.76f
            fabHolder.scaleY = 0.76f
            fabHolder.animate().alpha(1f).scaleX(1f).scaleY(1f)
                .setDuration(250L).setInterpolator(OvershootInterpolator(1.35f)).start()
        } else {
            fabHolder.animate().alpha(0f).scaleX(0.76f).scaleY(0.76f)
                .setDuration(190L).withEndAction { fabHolder.visibility = GONE }.start()
        }
    }

    private fun render() {
        date.text = "${day.monthValue}月${day.dayOfMonth}日 · ${day.format(DateTimeFormatter.ofPattern("EEEE", java.util.Locale.CHINA))}"
        showTodayButton(day != LocalDate.now(zone))
        updateCountdown()
        renderList()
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
        val now = System.currentTimeMillis()
        nextBoundary = events.filter { it.date == day.toString() }
            .flatMap { listOf(it.start, it.end) }.filter { it > now }.minOrNull() ?: Long.MAX_VALUE
        list.removeAllViews()
        val rows = events.filter { it.date == day.toString() }
        val groups = listOf(rows.filter { it.end <= now }, rows.filter { it.start <= now && it.end > now },
            rows.filter { it.start > now })
        if (rows.isEmpty()) {
            list.addView(text(15, R.color.on_surface_muted).apply {
                text = "当天没有课程或考试"
                gravity = Gravity.CENTER
                setPadding(0, Glass.dp(context, 80), 0, 0)
            })
        }
        groups.forEachIndexed { index, items ->
            if (items.isEmpty()) return@forEachIndexed
            val section = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
            val tone = when (index) { 0 -> R.color.on_surface_muted; 1 -> R.color.countdown_live; else -> R.color.accent }
            val background = theme.color(tone, toneFraction, toneFromNight, toneNight)
            section.tag = tone
            section.background = GradientDrawable().apply {
                cornerRadius = Glass.dp(context, 8).toFloat()
                setColor((background and 0x00ffffff) or 0x16000000)
            }
            section.setPadding(Glass.dp(context, 16), Glass.dp(context, 12), Glass.dp(context, 16), Glass.dp(context, 12))
            items.forEach { event ->
                val time = DateTimeFormatter.ofPattern("HH:mm")
                val start = Instant.ofEpochMilli(event.start).atZone(zone).format(time)
                val end = Instant.ofEpochMilli(event.end).atZone(zone).format(time)
                section.addView(text(14, tone).apply {
                    text = "$start-$end  ${if (event.exam) if (event.deferred) "缓考" else "考试" else "课程"}"
                })
                section.addView(text(17, R.color.on_surface).apply {
                    text = event.title
                    setTypeface(typeface, Typeface.BOLD)
                })
                if (event.location.isNotBlank() || event.seat.isNotBlank()) section.addView(text(14, R.color.on_surface_muted).apply {
                    text = listOf(event.location, event.seat.takeIf { it.isNotBlank() }?.let { "座位 $it" })
                        .filterNotNull().filter { it.isNotBlank() }.joinToString(" · ")
                })
                section.addView(View(context), LinearLayout.LayoutParams(1, Glass.dp(context, 12)))
            }
            list.addView(section, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                setMargins(Glass.dp(context, 20), Glass.dp(context, 8), Glass.dp(context, 20), Glass.dp(context, 8))
            })
        }
    }

    fun retheme(fraction: Float, fromNight: Boolean, toNight: Boolean) {
        toneFraction = fraction
        toneFromNight = fromNight
        toneNight = toNight
        fun recolor(view: View) {
            if (view is TextView) (view.tag as? Int)?.let {
                view.setTextColor(theme.color(it, fraction, fromNight, toNight))
            }
            if (view is LinearLayout && view.tag is Int) {
                val color = theme.color(view.tag as Int, fraction, fromNight, toNight)
                (view.background as? GradientDrawable)?.setColor((color and 0x00ffffff) or 0x16000000)
            }
            if (view is android.view.ViewGroup) (0 until view.childCount).forEach { recolor(view.getChildAt(it)) }
        }
        recolor(this)
        (fab as? com.qmdeve.liquidglass.widget.LiquidGlassView)?.let {
            val night = (if (fromNight) 1f - fraction else 0f) + (if (toNight) fraction else 0f)
            it.setTintColorRed(0.92f - 0.10f * night)
            it.setTintColorGreen(0.95f - 0.09f * night)
            it.setTintColorBlue(1f - 0.06f * night)
            it.setTintAlpha(0.035f + 0.055f * night)
            it.setSurfaceAlpha(0.60f + 0.08f * night)
        }
        scroll.rethemeScrollbar(theme.color(R.color.scrollbar_thumb, fraction, fromNight, toNight))
    }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); running = true; refresh(); tick.run() }
    override fun onDetachedFromWindow() {
        running = false
        timer.removeCallbacks(tick)
        scroll.animate().cancel()
        scroll.translationX = 0f
        super.onDetachedFromWindow()
    }
    fun onHostResume() { if (isAttachedToWindow) { running = true; timer.removeCallbacks(tick); tick.run(); refresh() } }
    fun onHostPause() { running = false; timer.removeCallbacks(tick) }
}
