package cn.wyu.timetable.ui.dialog

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Picture
import android.graphics.Typeface
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.widget.AppCompatTextView
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import androidx.core.view.ViewCompat
import cn.wyu.timetable.R
import cn.wyu.timetable.ui.AnchoredTouch
import cn.wyu.timetable.ui.AppFontScale
import cn.wyu.timetable.ui.Glass
import cn.wyu.timetable.ui.academic.DataValueText
import cn.wyu.timetable.ui.setAppTextSize
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.min

internal fun monthDays(month: YearMonth): List<LocalDate?> {
    val first = month.atDay(1)
    val offset = first.dayOfWeek.value - 1
    return List(42) { index -> (index - offset + 1).takeIf { it in 1..month.lengthOfMonth() }
        ?.let(month::atDay) }
}

/** 日期选择和月份浏览相互独立，确认时由调用方读取已选日期。 */
internal class CalendarDatePicker(context: Context, initial: LocalDate,
    private val today: LocalDate = LocalDate.now(ZoneId.of("Asia/Shanghai"))) : LinearLayout(context) {
    var selectedDate: LocalDate = initial
        private set
    private var visibleMonth = YearMonth.from(initial)
    private val dates = mutableListOf<CalendarDay>()
    private val weeks = mutableListOf<LinearLayout>()
    private var gridHeight = 0
    private val datePaint = Paint()
    private val preferredDateSize = AppFontScale.textSizePx(context, 15f)
    private val weekdays = listOf("一", "二", "三", "四", "五", "六", "日")
    private val selectedLabel = DataValueText(context).apply {
        setAppTextSize(16f)
        setTextColor(context.getColor(R.color.on_surface))
        setTypeface(typeface, Typeface.BOLD)
        gravity = Gravity.CENTER_VERTICAL
        setSingleLine(true)
        ellipsize = TextUtils.TruncateAt.END
        accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
    }
    private val monthLabel = label(16, R.color.on_surface).apply {
        gravity = Gravity.CENTER
        setSingleLine(true)
        setTypeface(typeface, Typeface.BOLD)
        ViewCompat.setAccessibilityHeading(this, true)
    }
    private val monthHeading = CalendarSlidePane(monthLabel, travelDp = 12)
    private val monthRows = CalendarDayGrid(context)
    private val monthGrid = CalendarSlidePane(monthRows, travelDp = 24).apply {
        // 空日期格也能起手翻月，读屏仍直接遍历有日期的子项。
        isClickable = true
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private var maySwipe = false
    private var swipeX = 0f
    private var swipeY = 0f
    private val monthMotion = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = cn.wyu.timetable.ui.MotionTiming.duration(220)
        interpolator = DecelerateInterpolator(1.4f)
        addUpdateListener {
            val fraction = it.animatedValue as Float
            monthHeading.slide(fraction)
            monthGrid.slide(fraction)
        }
    }

    init {
        orientation = VERTICAL
        val metrics = resources.displayMetrics
        // Reserve room for the dialog title, actions, padding and calendar navigation.
        val availableDp = metrics.heightPixels * 0.92f / metrics.density
        val cellHeight = ((availableDp - 225) / 6).toInt().coerceIn(24, 44)
        gridHeight = Glass.dp(context, cellHeight) * 6
        addView(LinearLayout(context).apply {
            isBaselineAligned = false
            gravity = Gravity.CENTER_VERTICAL
            clipChildren = false
            addView(selectedLabel, LayoutParams(0, Glass.dp(context, 48), 1f))
            addView(label(14, R.color.accent).apply {
                text = "今天"
                contentDescription = "选择今天"
                gravity = Gravity.CENTER
                setPadding(Glass.dp(context, 10), 0, Glass.dp(context, 10), 0)
                minWidth = Glass.dp(context, 48)
                isFocusable = true
                setOnClickListener {
                    val target = YearMonth.from(today)
                    val distance = java.time.temporal.ChronoUnit.MONTHS.between(visibleMonth, target)
                    selectedDate = today
                    if (distance == 0L) updateSelection(animateLabel = true, animateIndicator = true) else changeMonth(distance)
                }
                AnchoredTouch.installGlow(this, 24)
            }, LayoutParams(LayoutParams.WRAP_CONTENT, Glass.dp(context, 48)))
        }, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        val navigation = CalendarNavigation(context, monthHeading, monthLabel)
        fun nav(description: String, months: Long) {
            navigation.addView(CalendarArrow(context, months).apply {
                contentDescription = description
                isFocusable = true
                setOnClickListener { changeMonth(months) }
                AnchoredTouch.installGlow(this, 22)
            })
        }
        nav("上一年", -12)
        nav("上个月", -1)
        navigation.addView(monthHeading)
        nav("下个月", 1)
        nav("下一年", 12)
        addView(navigation)
        val weekdayRow = LinearLayout(context).apply { isBaselineAligned = false }
        weekdays.forEachIndexed { index, weekday ->
            weekdayRow.addView(label(12, if (index >= 5) R.color.accent else R.color.on_surface_muted).apply {
                text = weekday
                gravity = Gravity.CENTER
                contentDescription = "星期$weekday"
            }, LayoutParams(0, Glass.dp(context, 28), 1f))
        }
        addView(weekdayRow)
        repeat(6) {
            // 不让换行或选中态的文字基线参与整行的布局。
            val line = LinearLayout(context).apply { isBaselineAligned = false }
            repeat(7) {
                val cell = CalendarDay(context).apply {
                    gravity = Gravity.CENTER
                    setAppTextSize(15f)
                    setSingleLine(true)
                    setHorizontallyScrolling(false)
                    includeFontPadding = false
                    setPadding(0, 0, 0, 0)
                    minimumWidth = 0
                    minimumHeight = 0
                }
                dates += cell
                line.addView(cell, LayoutParams(0, Glass.dp(context, cellHeight), 1f))
            }
            weeks += line
            monthRows.addView(line, LayoutParams(LayoutParams.MATCH_PARENT, Glass.dp(context, cellHeight)))
        }
        addView(monthGrid, LayoutParams(LayoutParams.MATCH_PARENT, gridHeight))
        updateMonth()
    }

    private fun changeMonth(months: Long) {
        val animate = isAttachedToWindow && isLaidOut && ValueAnimator.areAnimatorsEnabled()
        if (animate) {
            monthMotion.cancel()
            val direction = if ((months > 0) == (layoutDirection != LAYOUT_DIRECTION_RTL)) 1 else -1
            monthHeading.capture(direction)
            monthGrid.capture(direction)
        } else if (monthMotion.isStarted) monthMotion.end()
        visibleMonth = visibleMonth.plusMonths(months)
        updateMonth(animateLabel = animate)
        if (animate) {
            monthHeading.slide(0f)
            monthGrid.slide(0f)
            monthMotion.start()
        }
    }

    override fun onInterceptTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                swipeX = event.x
                swipeY = event.y
                maySwipe = event.y >= monthGrid.top && event.y < monthGrid.bottom
            }
            MotionEvent.ACTION_MOVE -> if (maySwipe) {
                val dx = abs(event.x - swipeX)
                val dy = abs(event.y - swipeY)
                if (dx > touchSlop && dx > dy * 1.35f) {
                    parent.requestDisallowInterceptTouchEvent(true)
                    return true
                }
                if (dy > touchSlop) maySwipe = false
            }
            MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> maySwipe = false
        }
        return false
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_UP -> {
                val dx = event.x - swipeX
                if (maySwipe && abs(dx) >= Glass.dp(context, 40)) {
                    val next = (dx < 0) == (layoutDirection != LAYOUT_DIRECTION_RTL)
                    changeMonth(if (next) 1 else -1)
                }
                maySwipe = false
            }
            MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_CANCEL -> maySwipe = false
        }
        return true
    }

    override fun onDetachedFromWindow() {
        if (monthMotion.isStarted) monthMotion.end()
        monthRows.finishSelection()
        super.onDetachedFromWindow()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        // 全月使用同一字号；窄弹窗、大字号和较宽的厂商字体都以两位日期能完整显示为准。
        // 自适应宽度的首轮测量会按日期文字分配权重；确定月历宽度后再等分七列，
        // 避免只剩一天的末行变窄，或新显示的周行被当作零宽度而缩小整月字号。
        val resolvedWidthSpec = MeasureSpec.makeMeasureSpec(measuredWidth, MeasureSpec.EXACTLY)
        if (MeasureSpec.getMode(widthMeasureSpec) != MeasureSpec.EXACTLY) {
            super.onMeasure(resolvedWidthSpec, heightMeasureSpec)
        }
        val width = dates.filter { (it.parent as View).visibility != View.GONE }
            .minOf { it.measuredWidth - it.compoundPaddingLeft - it.compoundPaddingRight } - Glass.dp(context, 2)
        val height = weeks.filter { it.visibility == View.VISIBLE }.minOf { it.layoutParams.height }
        if (width <= 0 || height <= 0) return
        datePaint.set(dates.first().paint)
        datePaint.textSize = preferredDateSize
        val widest = (1..31).maxOf { datePaint.measureText(it.toString()) }
        val fontHeight = datePaint.fontMetrics.let { it.descent - it.ascent }
        val size = preferredDateSize * min(1f, min(width / widest, height / fontHeight))
        if (dates.any { abs(it.textSize - size) > 0.1f }) {
            dates.forEach { it.setTextSize(TypedValue.COMPLEX_UNIT_PX, size) }
            super.onMeasure(resolvedWidthSpec, heightMeasureSpec)
        }
    }

    private fun label(size: Int, color: Int) = TextView(context).apply {
        setAppTextSize(size.toFloat())
        setTextColor(ContextCompat.getColor(context, color))
    }

    private fun updateMonth(animateLabel: Boolean = false) {
        monthLabel.text = "${visibleMonth.year}年${visibleMonth.monthValue}月"
        val days = monthDays(visibleMonth)
        val rowCount = days.indexOfLast { it != null } / 7 + 1
        // 月历总高度不变，将空间均匀分给实际周数，底部不再保留整行空白。
        weeks.forEachIndexed { index, row ->
            row.visibility = if (index < rowCount) View.VISIBLE else View.GONE
            val rowHeight = gridHeight / rowCount + if (index == rowCount - 1) gridHeight % rowCount else 0
            row.layoutParams = row.layoutParams.apply {
                height = rowHeight
            }
            for (cell in 0 until row.childCount) {
                row.getChildAt(cell).layoutParams = row.getChildAt(cell).layoutParams.apply { height = rowHeight }
            }
        }
        days.forEachIndexed { index, date ->
            dates[index].apply {
                text = date?.dayOfMonth?.toString().orEmpty()
                contentDescription = date?.let { "${it.year}年${it.monthValue}月${it.dayOfMonth}日" }
                isFocusable = date != null
                isToday = date == today
                ViewCompat.setStateDescription(this, if (isToday) "今天" else null)
                setOnClickListener(if (date == null) null else View.OnClickListener {
                    if (selectedDate != date) {
                        selectedDate = date
                        performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                        updateSelection(animateLabel = true, animateIndicator = true)
                    }
                })
                isClickable = date != null
            }
        }
        updateSelection(animateLabel = animateLabel)
    }

    private fun updateSelection(animateLabel: Boolean = false, animateIndicator: Boolean = false) {
        val year = if (selectedDate.year == visibleMonth.year) "" else "${selectedDate.year}年"
        val day = "${selectedDate.monthValue}月${selectedDate.dayOfMonth}日"
        val caption = "$year$day 周${weekdays[selectedDate.dayOfWeek.value - 1]}"
        if (selectedLabel.text != caption) {
            selectedLabel.show(caption, selectedLabel.text.takeIf { animateLabel && it.isNotEmpty() },
                duration = cn.wyu.timetable.ui.MotionTiming.duration(220))
        }
        val position = monthDays(visibleMonth).indexOf(selectedDate)
        monthRows.select(dates.getOrNull(position), dates, animateIndicator)
    }
}

/** 选中底色由网格统一绘制，日期格的触摸范围、文字和布局保持各自原位。 */
private class CalendarDayGrid(context: Context) : LinearLayout(context) {
    private data class Marker(val x: Float, val y: Float, val radius: Float)
    private data class TextTone(val day: CalendarDay, val from: Int, val to: Int)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = calendarSelectionColor(context) }
    private var selected: CalendarDay? = null
    private var origin: Marker? = null
    private var selectionProgress = 1f
    private var textTones = emptyList<TextTone>()
    private val selectionMotion = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = cn.wyu.timetable.ui.MotionTiming.duration(220)
        interpolator = DecelerateInterpolator(1.4f)
        addUpdateListener {
            selectionProgress = it.animatedValue as Float
            textTones.forEach { tone ->
                tone.day.setTextColor(ColorUtils.blendARGB(tone.from, tone.to, selectionProgress))
            }
            invalidate()
        }
    }

    init { orientation = VERTICAL }

    fun select(target: CalendarDay?, dates: List<CalendarDay>, animate: Boolean) {
        if (animate && selected === target) return
        val start = marker()
        selectionMotion.cancel()
        selected = target
        val moving = animate && isAttachedToWindow && isLaidOut && target != null && ValueAnimator.areAnimatorsEnabled()
        textTones = buildList {
            dates.forEach { day ->
                day.isSelected = day === target
                val color = day.restingTextColor()
                if (day.currentTextColor != color) {
                    if (moving) add(TextTone(day, day.currentTextColor, color))
                    else day.setTextColor(color)
                }
            }
        }
        origin = if (moving) start ?: target?.let { spot(it).copy(radius = 0f) } else null
        selectionProgress = if (moving) 0f else 1f
        if (moving) selectionMotion.start()
        invalidate()
    }

    fun finishSelection() {
        if (selectionMotion.isStarted) selectionMotion.end()
    }

    private fun spot(day: CalendarDay): Marker {
        val row = day.parent as View
        return Marker(row.left + day.left + day.width / 2f, row.top + day.top + day.height / 2f, day.markerRadius)
    }

    private fun marker(): Marker? {
        val target = selected?.let(::spot) ?: return null
        val from = origin?.takeIf { selectionProgress < 1f } ?: return target
        fun position(start: Float, end: Float) = start + (end - start) * selectionProgress
        return Marker(position(from.x, target.x), position(from.y, target.y), position(from.radius, target.radius))
    }

    override fun dispatchDraw(canvas: Canvas) {
        marker()?.let { canvas.drawCircle(it.x, it.y, it.radius, paint) }
        super.dispatchDraw(canvas)
    }
}

private fun calendarSelectionColor(context: Context): Int =
    ColorUtils.setAlphaComponent(context.getColor(R.color.accent), if (Glass.isNight(context)) 56 else 36)

private class CalendarDay(context: Context) : AppCompatTextView(context) {
    var isToday = false
    private val marker = Paint(Paint.ANTI_ALIAS_FLAG)
    private val accent = context.getColor(R.color.accent)
    private val selection = calendarSelectionColor(context)
    private val normalText = context.getColor(R.color.on_surface)
    private val selectedText = context.getColor(R.color.dialog_selection_text)
    val markerRadius: Float
        get() = minOf(Glass.dp(context, 17).toFloat(), min(width, height) / 2f - Glass.dp(context, 2)).coerceAtLeast(0f)

    fun restingTextColor(): Int = when {
        isSelected -> selectedText
        isToday -> accent
        else -> normalText
    }

    override fun onDraw(canvas: Canvas) {
        val x = width / 2f
        val y = height / 2f
        if (!isSelected && (isPressed || isFocused)) {
            marker.color = selection
            canvas.drawCircle(x, y, markerRadius, marker)
        }
        super.onDraw(canvas)
        if (isToday) {
            marker.color = accent
            val dotY = minOf(height - Glass.dp(context, 3).toFloat(), baseline + Glass.dp(context, 5).toFloat())
            canvas.drawCircle(x, dotY, Glass.dp(context, 2).toFloat(), marker)
        }
    }
}

private class CalendarArrow(context: Context, private val months: Long) : View(context) {
    private val unit = resources.displayMetrics.density
    private val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = context.getColor(if (abs(months) == 1L) R.color.accent else R.color.on_surface_muted)
        style = Paint.Style.STROKE
        strokeWidth = 1.8f * unit
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val arrow = android.graphics.Path().apply {
        moveTo(-2.5f * unit, -4.5f * unit)
        lineTo(2f * unit, 0f)
        lineTo(-2.5f * unit, 4.5f * unit)
    }

    override fun onDraw(canvas: Canvas) {
        val save = canvas.save()
        canvas.translate(width / 2f, height / 2f)
        val forward = (months > 0) == (layoutDirection != LAYOUT_DIRECTION_RTL)
        if (!forward) canvas.scale(-1f, 1f)
        if (abs(months) == 1L) canvas.drawPath(arrow, ink) else {
            canvas.translate(-3f * unit, 0f)
            canvas.drawPath(arrow, ink)
            canvas.translate(6f * unit, 0f)
            canvas.drawPath(arrow, ink)
        }
        canvas.restoreToCount(save)
    }

    override fun getAccessibilityClassName() = android.widget.Button::class.java.name
}

/** 只有当前月份参与布局和触摸，滑出的月份只保留一份绘制记录。 */
private class CalendarSlidePane(private val content: View, travelDp: Int) : FrameLayout(content.context) {
    private val travel = Glass.dp(context, travelDp).toFloat()
    private var offset = 0f
    private var previous: Picture? = null
    private var progress = 1f

    init { addView(content, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, Gravity.CENTER_VERTICAL)) }

    fun capture(direction: Int) {
        offset = travel * direction
        if (!isLaidOut) return
        // 连点时从当前占主要画面的月份继续，避免短暂闪过尚未布局的月份。
        if (previous != null && (isLayoutRequested || progress < .5f)) return
        previous = Picture().apply {
            val canvas = beginRecording(width, height)
            canvas.translate(content.left.toFloat(), content.top.toFloat())
            content.draw(canvas)
            endRecording()
        }
    }

    fun slide(fraction: Float) {
        progress = fraction
        content.translationX = offset * (1f - fraction)
        content.alpha = fraction
        if (fraction == 1f) previous = null
        invalidate()
    }

    override fun dispatchDraw(canvas: Canvas) {
        previous?.let { picture ->
            val clip = canvas.save()
            canvas.clipRect(0, 0, width, height)
            val layer = canvas.saveLayerAlpha(0f, 0f, width.toFloat(), height.toFloat(),
                ((1f - progress) * 255).toInt())
            canvas.translate(-offset * progress, 0f)
            canvas.drawPicture(picture)
            canvas.restoreToCount(layer)
            canvas.restoreToCount(clip)
        }
        super.dispatchDraw(canvas)
    }
}

/** 月份放不进四个导航按钮之间时，把完整月份放到独立一行。 */
private class CalendarNavigation(context: Context, private val heading: View, private val month: TextView) : ViewGroup(context) {
    private val actionWidth = Glass.dp(context, 44)
    private val actionHeight = Glass.dp(context, 48)
    private var separateHeading = false

    override fun generateDefaultLayoutParams() = LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT)

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val year = month.text.toString().substringBefore('年')
        val monthWidth = (1..12).maxOf { number ->
            ceil(month.paint.measureText("${year}年${number}月")).toInt()
        } + Glass.dp(context, 8)
        val preferredWidth = actionWidth * 4 + monthWidth
        val width = resolveSize(preferredWidth, widthMeasureSpec)
        separateHeading = width < preferredWidth
        val buttonWidth = minOf(actionWidth, width / 4)
        val buttonSpec = MeasureSpec.makeMeasureSpec(buttonWidth, MeasureSpec.EXACTLY)
        val buttonHeight = MeasureSpec.makeMeasureSpec(actionHeight, MeasureSpec.EXACTLY)
        val headingWidth = if (separateHeading) width else width - buttonWidth * 4
        val headingHeight = if (separateHeading) MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED) else buttonHeight
        heading.measure(MeasureSpec.makeMeasureSpec(headingWidth, MeasureSpec.EXACTLY), headingHeight)
        for (index in 0 until childCount) {
            val child = getChildAt(index)
            if (child !== heading) child.measure(buttonSpec, buttonHeight)
        }
        val height = actionHeight + if (separateHeading) heading.measuredHeight else 0
        setMeasuredDimension(width, resolveSize(height, heightMeasureSpec))
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        val rtl = layoutDirection == LAYOUT_DIRECTION_RTL
        val buttonRowTop = if (separateHeading) heading.measuredHeight else 0
        if (separateHeading) heading.layout(0, 0, width, buttonRowTop)
        var x = if (separateHeading) (width - getChildAt(0).measuredWidth * 4) / 2 else 0
        for (index in 0 until childCount) {
            val child = getChildAt(index)
            if (separateHeading && child === heading) continue
            val start = if (rtl) width - x - child.measuredWidth else x
            child.layout(start, buttonRowTop, start + child.measuredWidth, buttonRowTop + child.measuredHeight)
            x += child.measuredWidth
        }
    }
}
