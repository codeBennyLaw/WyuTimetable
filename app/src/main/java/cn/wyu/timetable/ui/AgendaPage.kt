package cn.wyu.timetable.ui

import android.content.Context
import android.app.DatePickerDialog
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import cn.wyu.timetable.AppCore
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
    private val zone = ZoneId.of("Asia/Shanghai")
    private val theme = ThemePalette(context)
    private val executor = Executors.newSingleThreadExecutor()
    private val generation = AtomicLong()
    private val timer = Handler(Looper.getMainLooper())
    private var events: List<AgendaEvent> = emptyList()
    private var day = LocalDate.now(zone)
    private var running = false
    private var nextBoundary = Long.MAX_VALUE
    private var renderedDate = day
    private var observedToday = day
    private var toneFraction = 1f
    private var toneNight = (context.resources.configuration.uiMode and
        android.content.res.Configuration.UI_MODE_NIGHT_MASK) == android.content.res.Configuration.UI_MODE_NIGHT_YES
    private var toneFromNight = toneNight
    private var downX = 0f
    private var downY = 0f
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private val countdown = text(15, R.color.countdown_next).apply {
        minHeight = Glass.dp(context, 68)
        gravity = Gravity.CENTER_VERTICAL
        setTypeface(typeface, Typeface.BOLD)
        setPadding(Glass.dp(context, 20), Glass.dp(context, 12), Glass.dp(context, 20), Glass.dp(context, 12))
    }
    private val date = text(22, R.color.on_surface).apply { setTypeface(typeface, Typeface.BOLD) }
    private val today = text(14, R.color.accent).apply {
        text = "今天"
        minWidth = Glass.dp(context, 48)
        minHeight = Glass.dp(context, 48)
        gravity = Gravity.CENTER
        setOnClickListener { selectDay(LocalDate.now(zone)) }
    }
    private val previous = text(22, R.color.accent).apply {
        text = "‹"; contentDescription = "前一天"
        gravity = Gravity.CENTER; minWidth = Glass.dp(context, 48); minHeight = Glass.dp(context, 48)
        setOnClickListener { selectDay(day.minusDays(1)) }
    }
    private val next = text(22, R.color.accent).apply {
        text = "›"; contentDescription = "后一天"
        gravity = Gravity.CENTER; minWidth = Glass.dp(context, 48); minHeight = Glass.dp(context, 48)
        setOnClickListener { selectDay(day.plusDays(1)) }
    }
    private val list = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    private val scroll = AppScrollView(context)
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
        header.addView(previous)
        header.addView(date, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        date.setOnClickListener {
            DatePickerDialog(context, { _, year, month, selected ->
                selectDay(LocalDate.of(year, month + 1, selected))
            }, day.year, day.monthValue - 1, day.dayOfMonth).show()
        }
        header.addView(next)
        header.addView(today)
        column.addView(header)
        column.addView(countdown, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        scroll.addView(list, FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        column.addView(scroll, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
        scroll.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> { downX = event.x; downY = event.y }
                MotionEvent.ACTION_UP -> {
                    val dx = event.x - downX
                    if (abs(dx) > touchSlop * 5 && abs(dx) > abs(event.y - downY) * 1.3f) {
                        selectDay(day.plusDays(if (dx < 0) 1 else -1))
                        return@setOnTouchListener true
                    }
                }
            }
            false
        }
        render()
    }

    fun alignWithDock(bottomInset: Int) {
        scroll.setPadding(0, 0, 0, Glass.dp(context, 84) + bottomInset)
        scroll.clipToPadding = false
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

    private fun render() {
        date.text = "${day.monthValue}月${day.dayOfMonth}日 · ${day.format(DateTimeFormatter.ofPattern("EEEE", java.util.Locale.CHINA))}"
        today.visibility = if (day == LocalDate.now(zone)) GONE else VISIBLE
        updateCountdown()
        renderList()
    }

    private fun updateCountdown() {
        val selection = AgendaCountdown.select(events, System.currentTimeMillis())
        countdown.text = if (selection == null) "暂无后续课程或考试" else {
            val seconds = (selection.remaining + 999) / 1_000
            val days = seconds / 86_400
            val clock = "%02d:%02d:%02d".format((seconds % 86_400) / 3_600, (seconds % 3_600) / 60, seconds % 60)
            "${selection.label}  ${if (days > 0) "${days}天 " else ""}$clock"
        }
        countdown.tag = if (selection?.active == true) R.color.countdown_live else R.color.countdown_next
        countdown.setTextColor(theme.color(countdown.tag as Int, toneFraction, toneFromNight, toneNight))
    }

    private fun renderList() {
        renderedDate = day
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
        scroll.rethemeScrollbar(theme.color(R.color.scrollbar_thumb, fraction, fromNight, toNight))
    }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); running = true; refresh(); tick.run() }
    override fun onDetachedFromWindow() { running = false; timer.removeCallbacks(tick); super.onDetachedFromWindow() }
    fun onHostResume() { if (isAttachedToWindow) { running = true; timer.removeCallbacks(tick); tick.run(); refresh() } }
    fun onHostPause() { running = false; timer.removeCallbacks(tick) }
}
