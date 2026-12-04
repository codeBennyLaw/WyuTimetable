package cn.wyu.timetable.ui.dialog

import android.content.Context
import android.graphics.Paint
import android.graphics.Typeface
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import cn.wyu.timetable.R
import cn.wyu.timetable.ui.AppFontScale
import cn.wyu.timetable.ui.Glass
import cn.wyu.timetable.ui.setAppTextSize
import java.time.LocalDate
import java.time.YearMonth
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.min

internal fun monthDays(month: YearMonth): List<LocalDate?> {
    val first = month.atDay(1)
    val offset = first.dayOfWeek.value - 1
    return List(42) { index -> (index - offset + 1).takeIf { it in 1..month.lengthOfMonth() }
        ?.let(month::atDay) }
}

/** Fixed-size calendar with explicit navigation; never contains a scrollable month view. */
internal class CalendarDatePicker(context: Context, initial: LocalDate) : LinearLayout(context) {
    var selectedDate: LocalDate = initial
        private set
    private var visibleMonth = YearMonth.from(initial)
    private val dates = mutableListOf<TextView>()
    private val weeks = mutableListOf<LinearLayout>()
    private var gridHeight = 0
    private val datePaint = Paint()
    private val preferredDateSize = AppFontScale.textSizePx(context, 15f)
    private val selectedLabel = label(17, R.color.on_surface).apply {
        setTypeface(typeface, Typeface.BOLD)
        gravity = Gravity.CENTER_VERTICAL
    }
    private val monthLabel = label(15, R.color.on_surface).apply {
        gravity = Gravity.CENTER
        setSingleLine(true)
    }

    init {
        orientation = VERTICAL
        val metrics = resources.displayMetrics
        // Reserve room for the dialog title, actions, padding and calendar navigation.
        val availableDp = metrics.heightPixels * 0.92f / metrics.density
        val cellHeight = ((availableDp - 225) / 6).toInt().coerceIn(24, 44)
        gridHeight = Glass.dp(context, cellHeight) * 6
        selectedLabel.minHeight = Glass.dp(context, 42)
        addView(selectedLabel, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        val navigation = CalendarNavigation(context, monthLabel)
        fun nav(symbol: String, description: String, months: Long) {
            navigation.addView(label(24, R.color.accent).apply {
                text = symbol
                contentDescription = description
                gravity = Gravity.CENTER
                isClickable = true
                isFocusable = true
                setOnClickListener { visibleMonth = visibleMonth.plusMonths(months); updateMonth() }
            })
        }
        nav("«", "上一年", -12)
        nav("‹", "上个月", -1)
        navigation.addView(monthLabel)
        nav("›", "下个月", 1)
        nav("»", "下一年", 12)
        addView(navigation)
        val weekdays = LinearLayout(context).apply { isBaselineAligned = false }
        listOf("一", "二", "三", "四", "五", "六", "日").forEach { weekday ->
            weekdays.addView(label(12, R.color.on_surface_muted).apply {
                text = weekday; gravity = Gravity.CENTER
            }, LayoutParams(0, Glass.dp(context, 24), 1f))
        }
        addView(weekdays)
        repeat(6) { row ->
            // 不让换行或选中态的文字基线参与整行的布局。
            val line = LinearLayout(context).apply { isBaselineAligned = false }
            repeat(7) { column ->
                val cell = label(15, R.color.on_surface).apply {
                    gravity = Gravity.CENTER
                    setSingleLine(true)
                    setHorizontallyScrolling(false)
                    includeFontPadding = false
                    setBackgroundResource(R.drawable.calendar_date_background)
                    setPadding(0, 0, 0, 0)
                    minimumWidth = 0
                    minimumHeight = 0
                    isFocusable = true
                }
                dates += cell
                line.addView(cell, LayoutParams(0, Glass.dp(context, cellHeight), 1f))
            }
            weeks += line
            addView(line, LayoutParams(LayoutParams.MATCH_PARENT, Glass.dp(context, cellHeight)))
        }
        updateMonth()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        // 全月使用同一字号；窄弹窗、大字号和较宽的厂商字体都以两位日期能完整显示为准。
        // 自适应宽度的首轮测量会按日期文字分配权重；确定月历宽度后再等分七列，
        // 避免只剩一天的末行变窄，或新显示的周行被当作零宽度而缩小整月字号。
        val resolvedWidthSpec = MeasureSpec.makeMeasureSpec(measuredWidth, MeasureSpec.EXACTLY)
        super.onMeasure(resolvedWidthSpec, heightMeasureSpec)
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

    private fun updateMonth() {
        selectedLabel.text = "${selectedDate.year}年${selectedDate.monthValue}月${selectedDate.dayOfMonth}日"
        monthLabel.text = "${visibleMonth.year}/${visibleMonth.monthValue}"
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
                isClickable = date != null
                // 背景保持挂载，只切换状态，避免重置 TextView 的内边距和测量尺寸。
                isSelected = date == selectedDate
                setTextColor(ContextCompat.getColor(context,
                    if (date == selectedDate) R.color.accent else R.color.on_surface))
                setOnClickListener(if (date == null) null else View.OnClickListener {
                    selectedDate = date
                    updateMonth()
                })
            }
        }
    }
}

/** 月份放不进四个导航按钮之间时，把完整月份放到独立一行。 */
private class CalendarNavigation(context: Context, private val month: TextView) : ViewGroup(context) {
    private val actionWidth = Glass.dp(context, 44)
    private val actionHeight = Glass.dp(context, 48)
    private var separateHeading = false

    override fun generateDefaultLayoutParams() = LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT)

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val year = month.text.toString().substringBefore('/')
        val monthWidth = (1..12).maxOf { number ->
            ceil(month.paint.measureText("$year/${number.toString().padStart(2, '0')}")).toInt()
        } + Glass.dp(context, 8)
        val preferredWidth = actionWidth * 4 + monthWidth
        val width = resolveSize(preferredWidth, widthMeasureSpec)
        separateHeading = width < preferredWidth
        val buttonWidth = if (separateHeading) minOf(actionWidth, width / 4) else actionWidth
        val buttonSpec = MeasureSpec.makeMeasureSpec(buttonWidth, MeasureSpec.EXACTLY)
        val buttonHeight = MeasureSpec.makeMeasureSpec(actionHeight, MeasureSpec.EXACTLY)
        val headingWidth = if (separateHeading) width else width - buttonWidth * 4
        val headingHeight = if (separateHeading) MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED) else buttonHeight
        month.measure(MeasureSpec.makeMeasureSpec(headingWidth, MeasureSpec.EXACTLY), headingHeight)
        for (index in 0 until childCount) {
            val child = getChildAt(index)
            if (child !== month) child.measure(buttonSpec, buttonHeight)
        }
        val height = actionHeight + if (separateHeading) month.measuredHeight else 0
        setMeasuredDimension(width, resolveSize(height, heightMeasureSpec))
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        val rtl = layoutDirection == LAYOUT_DIRECTION_RTL
        val buttonRowTop = if (separateHeading) month.measuredHeight else 0
        if (separateHeading) month.layout(0, 0, width, buttonRowTop)
        var x = if (separateHeading) (width - getChildAt(0).measuredWidth * 4) / 2 else 0
        for (index in 0 until childCount) {
            val child = getChildAt(index)
            if (separateHeading && child === month) continue
            val start = if (rtl) width - x - child.measuredWidth else x
            child.layout(start, buttonRowTop, start + child.measuredWidth, buttonRowTop + child.measuredHeight)
            x += child.measuredWidth
        }
    }
}
