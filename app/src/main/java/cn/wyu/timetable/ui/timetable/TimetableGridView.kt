package cn.wyu.timetable.ui.timetable

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Camera
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.os.Bundle
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.view.MotionEvent
import android.view.View
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import androidx.customview.widget.ExploreByTouchHelper
import cn.wyu.timetable.Course
import cn.wyu.timetable.R
import cn.wyu.timetable.data.AgendaEvent
import cn.wyu.timetable.net.TimetableParser
import cn.wyu.timetable.net.WeekMath
import cn.wyu.timetable.ui.AgendaBadge
import cn.wyu.timetable.ui.AppFontScale
import java.time.ZonedDateTime

/** 一周课表网格，每两节课组成一张课程卡片。 */
class TimetableGridView(context: Context) : View(context) {
    private val density = resources.displayMetrics.density
    private var fontScale = AppFontScale.factor
    private fun textPx(value: Float) = value * density * fontScale
    private var textLayoutScale = fontScale.coerceAtLeast(1f)
    private var labelWidth = 42f * density
    private var dayWidth = 46f * density
    private var rowHeight = ROW_HEIGHT_DP * density * CARD_HEIGHT_SCALE
    private var headerHeight = 54f * density
    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = density
    }
    /** 同一课程两节之间使用粗分隔线。 */
    private val pairPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
    }
    /** 午间、晚间用细线与文字区分，避免整行高亮遮住课程。 */
    private val sessionBoundaryPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.5f * density
    }
    private val sessionLabelPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = textPx(9.5f)
        isFakeBoldText = true
    }
    private val namePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = textPx(12.5f); isFakeBoldText = true; color = android.graphics.Color.WHITE
    }
    private val placePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = textPx(10.5f); color = android.graphics.Color.WHITE; alpha = 232
    }
    private val slotPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = textPx(13f); isFakeBoldText = true
    }
    private val slotTimePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = textPx(8.5f)
    }
    private val headerPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = textPx(13f); isFakeBoldText = true
    }
    private val datePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = textPx(11f)
    }
    private val agendaMarkerPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val blockPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val classHighlight = CurrentClassHighlight(density, ::invalidate)
    private val highlightPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val switchPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = android.graphics.Color.argb(85, 0, 0, 0)
    }
    private val switchTextPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = android.graphics.Color.WHITE
        textSize = textPx(10f)
        isFakeBoldText = true
    }
    private val retakePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = android.graphics.Color.WHITE
        textSize = textPx(8f)
        isFakeBoldText = true
        textAlign = Paint.Align.CENTER
    }
    private data class CardText(val name: StaticLayout, val teacher: StaticLayout?, val place: StaticLayout?)
    private data class CardHit(val course: Course, val rect: RectF, val switchRect: RectF?,
        var text: CardText? = null) {
        val conflictLabel = if (switchRect == null) "" else "⇄${course.conflictCount}"
    }
    private val badgeRect = RectF()
    private val generatedColors = android.util.SparseIntArray()
    private val movingRect = RectF()
    private val movingSwitchRect = RectF()
    internal var hiddenMoveDates = emptySet<String>()
        private set
    private val leavingHits = mutableListOf<CardHit>()
    private val enteringHits = mutableSetOf<CardHit>()
    private var destinationDays = emptySet<Int>()
    private val destinationPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val previousDetails = java.util.IdentityHashMap<CardHit, CardHit>()
    private var detailsAnimator: ValueAnimator? = null
    private var detailsProgress = 1f
    private var outgoingHits: List<CardHit> = emptyList()
    private val sectionLabels = (1..SECTION_COUNT).map(Int::toString)
    private val startLabels = (1..SECTION_COUNT).map(::sectionTime)
    private val endLabels = (1..SECTION_COUNT).map(::sectionEndTime)
    private val cardHits = mutableListOf<CardHit>()
    private var courses: List<Course> = emptyList()
    /** 每张连续课次卡片计一节，单独小节也计一节；稀疏节次由 merge 拆开。 */
    internal val lessonCount: Int get() = cardHits.size
    private var outgoingCards: List<Course> = emptyList()
    private var fadingGroups: Set<String> = emptySet()
    private var cardProgress = 1f
    private var cardAnimator: ValueAnimator? = null
    private val flipCamera = Camera().apply { setLocation(0f, 0f, -8f * density) }
    private val flipMatrix = Matrix()
    private var weekDates: Map<Int, String> = emptyMap()
    private var dateLabels = emptyMap<Int, String>()
    private var agendaMarkers: Map<String, List<AgendaBadge.Tone>> = emptyMap()
    private var agendaMarkerColors: Map<String, List<Int>> = emptyMap()
    var showWeekHeader = true
        set(value) {
            if (field == value) return
            field = value
            requestLayout()
            invalidate()
        }
    var headerOnly = false
        set(value) {
            if (field == value) return
            field = value
            requestLayout()
            invalidate()
        }
    private var todayColumn = 0
    private var previousTodayColumn = 0
    private var todayProgress = 1f
    private var todayAnimator: ValueAnimator? = null
    private val touchSlop = android.view.ViewConfiguration.get(context).scaledTouchSlop
    private var downX = 0f
    private var downY = 0f
    private var moved = false
    private var conflictDown = false
    private var palette = intArrayOf()
    private var colorSlots = emptyMap<String, Int>()
    private var courseColorScope = ""
    private val colorSlotsByScope = mutableMapOf<String, Map<String, Int>>()
    var onCourseClick: ((Course) -> Unit)? = null
    var onConflictClick: ((Course) -> Unit)? = null
    var onEmptyCellClick: ((day: Int, period: Int) -> Unit)? = null
    internal var onHeaderClick: ((Int) -> Boolean)? = null
    internal var onHeaderLongClick: ((Int) -> Boolean)? = null

    /** 使用实际绘制的卡片边界；刷新或切周后来源消失时不再回收到旧位置。 */
    internal val courseCardCornerRadius: Float get() = CARD_RADIUS_DP * density
    fun courseCardBounds(course: Course): RectF? =
        cardHits.lastOrNull { it.course == course }?.let { RectF(cardBounds(it)) }
    fun emptyCellBounds(day: Int, period: Int): RectF? {
        if (day !in 1..7 || period !in 1..SECTION_COUNT ||
            courses.any { it.dayOfWeek == day && period in sectionsOf(it) }) return null
        val left = labelWidth + (day - 1) * dayWidth
        val top = headerHeight + (period - 1) * rowHeight
        return RectF(left, top, left + dayWidth, top + rowHeight)
    }

    fun headerDayBounds(day: Int): RectF? {
        if (day !in 1..7 || headerHeight <= 0f) return null
        val left = labelWidth + (day - 1) * dayWidth
        return RectF(left, 0f, left + dayWidth, headerHeight)
    }

    private val days = listOf("一", "二", "三", "四", "五", "六", "日")

    private fun weekdayWithDate(day: Int, date: String): String {
        val label = "星期${days[day - 1]}"
        val parsed = WeekMath.parseDate(date) ?: return label
        return "$label，${parsed.year}年${parsed.monthValue}月${parsed.dayOfMonth}日"
    }

    private fun CardHit.accessibilityId() = days.size + (course.dayOfWeek - 1) * SECTION_COUNT + course.periodStart

    private val accessibility = object : ExploreByTouchHelper(this) {
        override fun getVirtualViewAt(x: Float, y: Float): Int {
            return if (headerOnly) {
                headerDayAt(x)?.takeIf { y in 0f..headerHeight && it in weekDates } ?: INVALID_ID
            } else cardHits.lastOrNull { cardBounds(it).contains(x, y) }?.accessibilityId() ?: INVALID_ID
        }

        override fun getVisibleVirtualViews(ids: MutableList<Int>) {
            if (headerOnly) (1..7).filterTo(ids) { !weekDates[it].isNullOrBlank() }
            else cardHits.sortedWith(compareBy<CardHit> { it.course.periodStart }.thenBy { it.course.dayOfWeek })
                .mapTo(ids) { it.accessibilityId() }
        }

        override fun onPopulateNodeForVirtualView(id: Int, node: AccessibilityNodeInfoCompat) {
            val bounds = Rect()
            if (headerOnly && id in 1..7 && id in weekDates) {
                headerDayBounds(id)?.roundOut(bounds)
                node.contentDescription = weekdayWithDate(id, weekDates[id].orEmpty())
                node.isHeading = true
                node.isLongClickable = true
                node.addAction(AccessibilityNodeInfoCompat.AccessibilityActionCompat(
                    AccessibilityNodeInfoCompat.ACTION_LONG_CLICK, "调换课表"))
            } else {
                val hit = cardHits.firstOrNull { it.accessibilityId() == id }
                if (hit == null) {
                    node.contentDescription = ""
                    node.setBoundsInParent(bounds)
                    return
                }
                val course = hit.course
                cardBounds(hit).roundOut(bounds)
                val start = course.startTime.ifBlank { sectionTime(course.periodStart) }
                val end = course.endTime.ifBlank { sectionEndTime(course.periodEnd) }
                node.contentDescription = listOf(course.name, weekdayWithDate(course.dayOfWeek,
                    weekDates[course.dayOfWeek] ?: course.date), "$start 至 $end",
                    if (classHighlight.isActive(course)) "正在上课" else "", course.teacher, course.location)
                    .filter(String::isNotBlank).joinToString("，")
                if (hit.switchRect != null) node.addAction(AccessibilityNodeInfoCompat.AccessibilityActionCompat(
                    R.id.accessibility_switch_conflict, "切换冲突课程"))
            }
            node.className = "android.widget.Button"
            node.isClickable = true
            node.addAction(AccessibilityNodeInfoCompat.AccessibilityActionCompat(AccessibilityNodeInfoCompat.ACTION_CLICK,
                if (headerOnly) "查看日程" else "查看课程"))
            node.setBoundsInParent(bounds)
        }

        override fun onPerformActionForVirtualView(id: Int, action: Int, args: Bundle?): Boolean {
            if (importantForAccessibility != IMPORTANT_FOR_ACCESSIBILITY_YES) return false
            if (headerOnly) return when (action) {
                AccessibilityNodeInfoCompat.ACTION_CLICK -> onHeaderClick?.invoke(id) == true
                AccessibilityNodeInfoCompat.ACTION_LONG_CLICK -> onHeaderLongClick?.invoke(id) == true
                else -> false
            }
            val hit = cardHits.firstOrNull { it.accessibilityId() == id } ?: return false
            val callback = when (action) {
                AccessibilityNodeInfoCompat.ACTION_CLICK -> onCourseClick
                R.id.accessibility_switch_conflict -> onConflictClick?.takeIf { hit.switchRect != null }
                else -> null
            } ?: return false
            callback(hit.course)
            return true
        }
    }

    internal fun setAccessibilityCurrent(current: Boolean) {
        val mode = if (current) IMPORTANT_FOR_ACCESSIBILITY_YES else IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        if (importantForAccessibility == mode) return
        if (!current) {
            val focused = accessibility.accessibilityFocusedVirtualViewId
            if (focused != ExploreByTouchHelper.INVALID_ID) accessibility.getAccessibilityNodeProvider(this)
                ?.performAction(focused, AccessibilityNodeInfoCompat.ACTION_CLEAR_ACCESSIBILITY_FOCUS, null)
        }
        importantForAccessibility = mode
        if (current) accessibility.invalidateRoot()
    }

    override fun dispatchHoverEvent(event: MotionEvent): Boolean =
        (importantForAccessibility == IMPORTANT_FOR_ACCESSIBILITY_YES && accessibility.dispatchHoverEvent(event)) ||
            super.dispatchHoverEvent(event)

    fun headerDayAt(x: Float): Int? = if (x >= labelWidth && x < width) {
        ((x - labelWidth) / dayWidth).toInt().plus(1).takeIf { it in 1..7 }
    } else null

    init {
        ViewCompat.setAccessibilityDelegate(this, accessibility)
        reloadColors()
    }

    /** 已缓存的各周网格同步字号，保留课程、当前周和冲突选择。 */
    fun fontSizeFrame(): (Float) -> Unit {
        val paints = listOf(sessionLabelPaint to 9.5f, namePaint to 12.5f, placePaint to 10.5f,
            slotPaint to 13f, slotTimePaint to 8.5f, headerPaint to 13f, datePaint to 11f,
            switchTextPaint to 10f, retakePaint to 8f)
        val starts = paints.map { it.first.textSize }
        val startScale = fontScale
        val targetScale = AppFontScale.factor
        return { fraction ->
            fontScale = startScale + (targetScale - startScale) * fraction
            paints.forEachIndexed { index, (paint, size) ->
                paint.textSize = starts[index] + (size * density * targetScale - starts[index]) * fraction
            }
            textLayoutScale = fontScale.coerceAtLeast(1f)
            (cardHits + outgoingHits).forEach { it.text = null }
            requestLayout()
            invalidate()
        }
    }

    /** 切换主题后重新读取颜色。 */
    fun reloadColors() {
        gridPaint.color = ContextCompat.getColor(context, R.color.grid_line)
        pairPaint.color = ContextCompat.getColor(context, R.color.grid_line)
        pairPaint.strokeWidth = 2f * density
        sessionBoundaryPaint.color = ContextCompat.getColor(context, R.color.on_surface_muted)
        sessionBoundaryPaint.alpha = 128
        sessionLabelPaint.color = ContextCompat.getColor(context, R.color.on_surface_muted)
        slotPaint.color = ContextCompat.getColor(context, R.color.on_surface)
        slotTimePaint.color = ContextCompat.getColor(context, R.color.on_surface_muted)
        headerPaint.color = ContextCompat.getColor(context, R.color.accent)
        datePaint.color = ContextCompat.getColor(context, R.color.on_surface_muted)
        updateAgendaMarkerColors(context::getColor)
        classHighlight.retheme(context::getColor)
        highlightPaint.color = ContextCompat.getColor(context, R.color.today_highlight)
        palette = intArrayOf(
            ContextCompat.getColor(context, R.color.course_1),
            ContextCompat.getColor(context, R.color.course_2),
            ContextCompat.getColor(context, R.color.course_3),
            ContextCompat.getColor(context, R.color.course_4),
            ContextCompat.getColor(context, R.color.course_5),
            ContextCompat.getColor(context, R.color.course_6),
            ContextCompat.getColor(context, R.color.course_7),
            ContextCompat.getColor(context, R.color.course_8),
            ContextCompat.getColor(context, R.color.course_9),
            ContextCompat.getColor(context, R.color.course_10),
            ContextCompat.getColor(context, R.color.course_11),
            ContextCompat.getColor(context, R.color.course_12)
        )
        invalidate()
    }

    fun retheme(color: (Int) -> Int) {
        gridPaint.color = color(R.color.grid_line)
        pairPaint.color = color(R.color.grid_line)
        sessionBoundaryPaint.color = color(R.color.on_surface_muted)
        sessionBoundaryPaint.alpha = 128
        sessionLabelPaint.color = color(R.color.on_surface_muted)
        slotPaint.color = color(R.color.on_surface)
        slotTimePaint.color = color(R.color.on_surface_muted)
        headerPaint.color = color(R.color.accent)
        datePaint.color = color(R.color.on_surface_muted)
        updateAgendaMarkerColors(color)
        classHighlight.retheme(color)
        highlightPaint.color = color(R.color.today_highlight)
        palette = intArrayOf(
            color(R.color.course_1), color(R.color.course_2), color(R.color.course_3),
            color(R.color.course_4), color(R.color.course_5), color(R.color.course_6),
            color(R.color.course_7), color(R.color.course_8), color(R.color.course_9),
            color(R.color.course_10), color(R.color.course_11), color(R.color.course_12)
        )
        invalidate()
    }

    /** 设置今日列，0 表示不标记。 */
    fun setTodayHighlight(day: Int, animate: Boolean = false) {
        if (todayColumn == day) return
        val old = todayColumn
        finishTodayHighlight()
        todayColumn = day
        if (animate && isShown && isLaidOut && ValueAnimator.areAnimatorsEnabled()) {
            previousTodayColumn = old
            todayProgress = 0f
            todayAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 200L
                addUpdateListener { todayProgress = it.animatedFraction; invalidate() }
                start()
            }
        }
        invalidate()
    }

    internal fun finishTodayHighlight() {
        todayAnimator?.cancel()
        todayAnimator = null
        previousTodayColumn = 0
        todayProgress = 1f
        invalidate()
    }

    internal fun updateClassHighlight(now: ZonedDateTime, animate: Boolean) {
        val today = now.toLocalDate().toString()
        val millis = now.toInstant().toEpochMilli()
        val active = courses.filterTo(mutableSetOf()) { course ->
            val date = course.date.ifBlank { weekDates[course.dayOfWeek].orEmpty() }
            if (date != today) return@filterTo false
            val start = AgendaEvent.millis(date, course.startTime.ifBlank { sectionTime(course.periodStart) })
            val end = AgendaEvent.millis(date, course.endTime.ifBlank { sectionEndTime(course.periodEnd) })
            start != null && end != null && millis >= start && millis < end
        }
        if (classHighlight.update(active, animate && isShown) &&
            importantForAccessibility == IMPORTANT_FOR_ACCESSIBILITY_YES) accessibility.invalidateRoot()
    }

    /** 设置一周日期并显示在星期下方。 */
    fun setWeekDates(dates: Map<Int, String>) {
        if (weekDates == dates) return
        finishMarkerAnimation()
        weekDates = dates
        dateLabels = dates.mapValues { (_, date) -> shortDate(date) }
        if (importantForAccessibility == IMPORTANT_FOR_ACCESSIBILITY_YES) accessibility.invalidateRoot()
        invalidate()
    }

    private var markerAnimator: ValueAnimator? = null
    private var markerProgress = 1f
    private var oldMarkerColors = emptyMap<String, List<Int>>()

    internal fun setAgendaMarkers(markers: Map<String, List<AgendaBadge.Tone>>, animate: Boolean = false) {
        if (agendaMarkers == markers) return
        val previous = agendaMarkerColors
        finishMarkerAnimation()
        agendaMarkers = markers
        updateAgendaMarkerColors(context::getColor)
        if (animate && isShown && isLaidOut && ValueAnimator.areAnimatorsEnabled() &&
            weekDates.values.any { previous[it].orEmpty() != agendaMarkerColors[it].orEmpty() }) {
            oldMarkerColors = previous
            markerProgress = 0f
            val animation = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 180L
                addUpdateListener {
                    markerProgress = it.animatedFraction
                    invalidate()
                }
                addListener(object : AnimatorListenerAdapter() {
                    override fun onAnimationEnd(animation: Animator) {
                        if (markerAnimator === animation) finishMarkerAnimation()
                    }
                })
            }
            markerAnimator = animation
            animation.start()
        }
        invalidate()
    }

    internal fun finishMarkerAnimation() {
        val animation = markerAnimator
        markerAnimator = null
        animation?.cancel()
        markerProgress = 1f
        oldMarkerColors = emptyMap()
        invalidate()
    }

    private fun updateAgendaMarkerColors(color: (Int) -> Int) {
        agendaMarkerColors = agendaMarkers.mapValues { (_, tones) ->
            tones.map { tone -> tone.resource?.let(color) ?: tone.color }.distinct()
        }
    }

    fun setCourses(
        value: List<Course>,
        animateConflict: Boolean = false,
        colorScope: String = courseColorScope,
        sharedColorSlots: Map<String, Int>? = null,
        animateUpdate: Boolean = false,
        movedOutsideWeek: Set<Long> = emptySet()
    ) {
        val next = merge(value)
        // 本地选择后可能立即刷新相同投影。
        if (next == courses && colorScope == courseColorScope) return
        val previous = courses
        val animateDetails = animateUpdate && !animateConflict && isShown && isLaidOut &&
            colorScope == courseColorScope && ValueAnimator.areAnimatorsEnabled()
        val oldHits = if (animateDetails) cardHits.map { hit ->
                val from = previousDetails[hit] ?: return@map hit
                hit.copy(rect = RectF(interpolateRect(from.rect, hit.rect, movingRect)),
                    switchRect = hit.switchRect?.let { RectF(interpolateRect(from.switchRect, it, movingSwitchRect)) })
            } else emptyList()
        finishDetailsTransition()
        finishCardTransition()
        courses = next
        // 各学期分别分配并保留颜色，切回学期或切换冲突课时沿用原来的槽位。
        courseColorScope = colorScope
        colorSlots = CourseColorSlots.assign(
            next.map { it.name }, palette.size,
            sharedColorSlots ?: colorSlotsByScope[colorScope].orEmpty()
        )
        colorSlotsByScope[colorScope] = colorSlots
        rebuildCardHits()
        if (animateDetails) beginDetailsTransition(oldHits, movedOutsideWeek)
        if (importantForAccessibility == IMPORTANT_FOR_ACCESSIBILITY_YES) accessibility.invalidateRoot()
        if (animateConflict && isShown && width > 0 && height > 0 && ValueAnimator.areAnimatorsEnabled()) {
            val oldGroups = previous.filter { it.conflictGroup.isNotEmpty() }.groupBy { it.conflictGroup }
            val newGroups = next.filter { it.conflictGroup.isNotEmpty() }.groupBy { it.conflictGroup }
            // 冲突切换保留过渡动画。
            fadingGroups = (oldGroups.keys + newGroups.keys)
                .filterTo(mutableSetOf()) { oldGroups[it] != newGroups[it] }
                .ifEmpty { setOf(ALL_CARDS_GROUP) }
            outgoingCards = if (ALL_CARDS_GROUP in fadingGroups) previous
            else previous.filter { it.conflictGroup in fadingGroups }
            if (outgoingCards.isNotEmpty()) {
                outgoingHits = outgoingCards.mapNotNull(::cardHit)
                cardProgress = 0f
                val transition = ValueAnimator.ofFloat(0f, 1f).apply {
                    duration = 620L
                    interpolator = android.view.animation.AccelerateDecelerateInterpolator()
                    addUpdateListener {
                        cardProgress = it.animatedValue as Float
                        invalidate()
                    }
                    addListener(object : AnimatorListenerAdapter() {
                        override fun onAnimationEnd(animation: Animator) {
                            if (cardAnimator !== animation) return
                            cardAnimator = null
                            outgoingCards = emptyList()
                            outgoingHits = emptyList()
                            fadingGroups = emptySet()
                            cardProgress = 1f
                            invalidate()
                        }
                    })
                }
                cardAnimator = transition
                // 下一帧启动，避免布局阶段取消动画。
                post { if (cardAnimator === transition) transition.start() }
            }
        }
        invalidate()
    }

    private fun finishCardTransition() {
        val running = cardAnimator
        cardAnimator = null
        running?.cancel()
        outgoingCards = emptyList()
        outgoingHits = emptyList()
        fadingGroups = emptySet()
        cardProgress = 1f
    }

    internal val isUpdatingDetails: Boolean get() = detailsAnimator != null

    internal fun finishDetailsTransition() {
        val running = detailsAnimator
        detailsAnimator = null
        running?.cancel()
        previousDetails.clear()
        leavingHits.clear()
        enteringHits.clear()
        destinationDays = emptySet()
        detailsProgress = 1f
        hiddenMoveDates = emptySet()
        if (running != null && importantForAccessibility == IMPORTANT_FOR_ACCESSIBILITY_YES) accessibility.invalidateRoot()
        invalidate()
    }

    private fun beginDetailsTransition(oldHits: List<CardHit>, movedOutsideWeek: Set<Long>) {
        val bySource = oldHits.filter { it.course.sourceId != 0L }.groupBy { it.course.sourceId }
        val currentSources = cardHits.mapTo(hashSetOf()) { it.course.sourceId }
        val visible = Rect().takeIf(::getLocalVisibleRect)?.let(::RectF) ?: return
        val hiddenDates = linkedSetOf<String>()
        cardHits.forEach { hit ->
            val candidates = bySource[hit.course.sourceId].orEmpty()
            val old = candidates.singleOrNull() ?: candidates.firstOrNull { it.rect == hit.rect }
            if (old == null) {
                if (hit.course.sourceId != 0L && candidates.isEmpty() && RectF.intersects(visible, hit.rect)) enteringHits += hit
                return@forEach
            }
            val fromVisible = RectF.intersects(visible, old.rect)
            val toVisible = RectF.intersects(visible, hit.rect)
            if (fromVisible && !toVisible) {
                leavingHits += old
                weekDates[hit.course.dayOfWeek]?.let(hiddenDates::add)
            } else if (toVisible && (old.rect != hit.rect || old.course.teacher != hit.course.teacher ||
                    old.course.location != hit.course.location)) previousDetails[hit] = old
        }
        hiddenMoveDates = hiddenDates
        oldHits.filterTo(leavingHits) {
            it !in leavingHits && (it.course.sourceId in movedOutsideWeek ||
                (it.course.sourceId != 0L && it.course.sourceId !in currentSources)) && RectF.intersects(visible, it.rect)
        }
        if (previousDetails.isEmpty() && leavingHits.isEmpty() && enteringHits.isEmpty()) return
        startDetailsTransition()
    }

    internal fun highlightMoveDestination(dates: Set<String>) {
        if (!isShown || !isLaidOut || !ValueAnimator.areAnimatorsEnabled()) return
        val days = weekDates.filterValues { it in dates }.keys
        if (days.isEmpty()) return
        finishDetailsTransition()
        destinationDays = days
        startDetailsTransition()
    }

    private fun startDetailsTransition() {
        detailsProgress = 0f
        val animation = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 220L
            addUpdateListener {
                detailsProgress = it.animatedFraction
                invalidate()
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    if (detailsAnimator === animation) finishDetailsTransition()
                }
            })
        }
        detailsAnimator = animation
        animation.start()
    }

    override fun onDetachedFromWindow() {
        finishTodayHighlight()
        classHighlight.finish()
        finishDetailsTransition()
        finishCardTransition()
        finishMarkerAnimation()
        super.onDetachedFromWindow()
    }

    /** 课表按可用高度均分十个节次。 */
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val oldLabelWidth = labelWidth
        val oldDayWidth = dayWidth
        val oldRowHeight = rowHeight
        val oldHeaderHeight = headerHeight
        val screenWidth = resources.displayMetrics.widthPixels
        val width = when (MeasureSpec.getMode(widthMeasureSpec)) {
            MeasureSpec.EXACTLY, MeasureSpec.AT_MOST -> MeasureSpec.getSize(widthMeasureSpec)
            else -> screenWidth
        }.coerceAtLeast(1)
        labelWidth = maxOf(40 * density, slotTimePaint.measureText("00:00") + 12 * density,
            headerPaint.measureText("节次") + 8 * density).coerceAtMost(width * 0.20f)
        dayWidth = (width - labelWidth) / 7f
        headerHeight = if (showWeekHeader || headerOnly) 54 * density * textLayoutScale else 0f
        if (headerOnly) {
            setMeasuredDimension(width, headerHeight.toInt())
            return
        }
        val available = MeasureSpec.getSize(heightMeasureSpec)
        rowHeight = (if (MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.UNSPECIFIED || available <= 0) {
            // 滚动容器未限制高度时使用固定行高。
            ROW_HEIGHT_DP * density * textLayoutScale
        } else {
            ((available - headerHeight) / SECTION_COUNT).coerceAtLeast(46 * density * textLayoutScale)
        }) * CARD_HEIGHT_SCALE
        val rowsHeight = (headerHeight + rowHeight * SECTION_COUNT).toInt()
        setMeasuredDimension(width, maxOf(rowsHeight + paddingBottom, suggestedMinimumHeight))
        if (labelWidth != oldLabelWidth || dayWidth != oldDayWidth || rowHeight != oldRowHeight || headerHeight != oldHeaderHeight) {
            rebuildCardHits()
            outgoingHits = outgoingCards.mapNotNull(::cardHit)
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (headerOnly) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x
                downY = event.y
                moved = false
                // 先保留冲突标记手势，普通卡片仍交给分页器。
                conflictDown = cardHits.lastOrNull {
                    conflictBounds(it)?.contains(event.x, event.y) == true
                } != null
                if (conflictDown) parent?.requestDisallowInterceptTouchEvent(true)
            }
            MotionEvent.ACTION_MOVE -> {
                if (kotlin.math.hypot(event.x - downX, event.y - downY) > touchSlop) moved = true
            }
            MotionEvent.ACTION_POINTER_DOWN -> moved = true
            MotionEvent.ACTION_UP -> {
                if (conflictDown) parent?.requestDisallowInterceptTouchEvent(false)
                conflictDown = false
                // 滑动、多指或拖动不触发编辑。
                if (kotlin.math.hypot(event.x - downX, event.y - downY) > touchSlop) moved = true
                if (!moved && event.x >= labelWidth && event.x < width &&
                    event.y >= headerHeight && event.y < headerHeight + SECTION_COUNT * rowHeight) {
                    val hit = cardHits.lastOrNull { cardBounds(it).contains(event.x, event.y) }
                    if (hit != null) {
                        val switch = conflictBounds(hit)
                        if (switch != null && switch.contains(event.x, event.y) &&
                            switch.contains(downX, downY)) {
                            onConflictClick?.invoke(hit.course)
                        }
                        else onCourseClick?.invoke(hit.course)
                    } else if (leavingHits.none { it.rect.contains(event.x, event.y) }) {
                        val day = ((event.x - labelWidth) / dayWidth).toInt() + 1
                        val period = ((event.y - headerHeight) / rowHeight).toInt() + 1
                        // 卡片边距仍属于课程，不视为空白添加格。
                        val course = courses.firstOrNull { it.dayOfWeek == day && period in sectionsOf(it) }
                        if (course == null) onEmptyCellClick?.invoke(day, period)
                        else if (cardHits.none { it.course == course && previousDetails[it]?.rect != null &&
                                previousDetails[it]?.rect != it.rect }) onCourseClick?.invoke(course)
                    }
                    performClick()
                }
            }
            MotionEvent.ACTION_CANCEL -> {
                if (conflictDown) parent?.requestDisallowInterceptTouchEvent(false)
                conflictDown = false
                moved = true
            }
        }
        return true
    }

    override fun performClick(): Boolean { super.performClick(); return true }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val dayAlpha = highlightPaint.alpha
        fun drawTodayColumn(day: Int, fraction: Float) {
            if (day !in 1..7 || fraction <= 0f) return
            val left = labelWidth + (day - 1) * dayWidth
            highlightPaint.alpha = (dayAlpha * fraction).toInt()
            canvas.drawRect(left, 0f, left + dayWidth, height.toFloat(), highlightPaint)
        }
        drawTodayColumn(previousTodayColumn, 1f - todayProgress)
        drawTodayColumn(todayColumn, todayProgress)
        highlightPaint.alpha = dayAlpha
        if (showWeekHeader || headerOnly) {
            val titleSize = headerPaint.textSize
            val dateSize = datePaint.textSize
            val spacing = 6f * density
            val titleWidth = (minOf(labelWidth, dayWidth) - spacing).coerceAtLeast(1f)
            val dateWidth = (dayWidth - spacing).coerceAtLeast(1f)
            headerPaint.textSize *= (titleWidth / headerPaint.measureText("周日")).coerceAtMost(1f)
            datePaint.textSize *= (dateWidth / datePaint.measureText("00/00")).coerceAtMost(1f)
            drawCentered(canvas, "节次", labelWidth / 2, headerHeight / 2, headerPaint)
            days.forEachIndexed { index, day ->
                val centerX = labelWidth + index * dayWidth + dayWidth / 2
                val date = weekDates[index + 1]
                if (date == null) {
                    drawCentered(canvas, "周$day", centerX, headerHeight / 2, headerPaint)
                } else {
                    drawCentered(canvas, "周$day", centerX, headerHeight * 0.34f, headerPaint)
                    if (index + 1 in destinationDays) {
                        destinationPaint.color = headerPaint.color
                        destinationPaint.alpha = (56f * kotlin.math.sin(detailsProgress * Math.PI)).toInt()
                        canvas.drawRoundRect(centerX - dayWidth * 0.4f, headerHeight * 0.57f,
                            centerX + dayWidth * 0.4f, headerHeight * 0.91f,
                            7f * density, 7f * density, destinationPaint)
                    }
                    drawCentered(canvas, dateLabels.getValue(index + 1), centerX, headerHeight * 0.74f, datePaint)
                    drawDateMarkers(canvas, date, centerX)
                }
            }
            headerPaint.textSize = titleSize
            datePaint.textSize = dateSize
        }
        if (headerOnly) {
            for (day in 0..7) {
                val x = labelWidth + day * dayWidth
                canvas.drawLine(x, 0f, x, height.toFloat(), gridPaint)
            }
            val dividerY = height - gridPaint.strokeWidth / 2f
            canvas.drawLine(0f, dividerY, width.toFloat(), dividerY, gridPaint)
            return
        }
        for (section in 1..SECTION_COUNT) {
            val top = headerHeight + (section - 1) * rowHeight
            val centerY = top + rowHeight / 2
            // 节次和完整时间显示在当前行内。
            drawCentered(canvas, sectionLabels[section - 1], labelWidth / 2, centerY - 13 * density * textLayoutScale, slotPaint)
            drawCentered(canvas, startLabels[section - 1], labelWidth / 2, centerY + 1 * density * textLayoutScale, slotTimePaint)
            drawCentered(canvas, endLabels[section - 1], labelWidth / 2, centerY + 13 * density * textLayoutScale, slotTimePaint)
            if (section == 5 || section == 9) {
                drawCentered(canvas, if (section == 5) "午间" else "晚间",
                    labelWidth / 2, top, sessionLabelPaint)
                canvas.drawLine(labelWidth, top, width.toFloat(), top, sessionBoundaryPaint)
            } else if (section > 1) {
                // 每两节课之间保留原有的节次分组线。
                canvas.drawLine(0f, top, width.toFloat(), top,
                    if (section % 2 == 1 && section > 1) pairPaint else gridPaint)
            }
        }
        for (day in 0..7) {
            val x = labelWidth + day * dayWidth
            canvas.drawLine(x, 0f, x, height.toFloat(), gridPaint)
        }
        if (showWeekHeader) canvas.drawLine(0f, headerHeight, width.toFloat(), headerHeight, gridPaint)
        val lastSectionBottom = headerHeight + SECTION_COUNT * rowHeight
        canvas.drawLine(0f, lastSectionBottom, width.toFloat(), lastSectionBottom, gridPaint)
        if (cardProgress < 0.5f) {
            val outgoingRotation = (cardProgress * 180f).coerceAtMost(89.5f)
            outgoingHits.forEach { drawCard(canvas, it, rotationY = outgoingRotation) }
        }
        leavingHits.forEach { drawCard(canvas, it, opacity = 1f - detailsProgress) }
        cardHits.forEach { hit ->
            val changing = ALL_CARDS_GROUP in fadingGroups || hit.course.conflictGroup in fadingGroups
            if (!changing) {
                drawCard(canvas, hit, opacity = if (hit in enteringHits) detailsProgress else 1f)
            } else if (cardProgress >= 0.5f) {
                val incomingRotation = ((cardProgress - 0.5f) * 180f - 90f).coerceAtLeast(-89.5f)
                drawCard(canvas, hit, rotationY = incomingRotation)
            }
        }
    }

    private fun drawDateMarkers(canvas: Canvas, date: String, centerX: Float) {
        val colors = agendaMarkerColors[date].orEmpty()
        val old = if (markerAnimator == null) colors else oldMarkerColors[date].orEmpty()
        val slots = maxOf(old.size, colors.size)
        if (slots == 0) return
        val spacing = minOf(6f * density, (dayWidth - 6f * density) / maxOf(1, slots - 1)).coerceAtLeast(0f)
        val radius = minOf(2f * density, spacing / 2.6f)
        fun draw(color: Int, from: Float, to: Float, alpha: Float) {
            agendaMarkerPaint.color = color
            agendaMarkerPaint.alpha = (agendaMarkerPaint.alpha * alpha).toInt()
            canvas.drawCircle(centerX + (from + (to - from) * markerProgress) * spacing,
                headerHeight - 3f * density, radius * alpha, agendaMarkerPaint)
        }
        for ((index, color) in colors.withIndex()) {
            val at = index - (colors.size - 1) / 2f
            val oldIndex = old.indexOf(color)
            if (oldIndex >= 0) draw(color, oldIndex - (old.size - 1) / 2f, at, 1f)
            else draw(color, at, at, markerProgress)
        }
        if (markerAnimator != null) old.forEachIndexed { index, color ->
            val at = index - (old.size - 1) / 2f
            if (color !in colors) draw(color, at, at, 1f - markerProgress)
        }
    }

    private fun rebuildCardHits() {
        cardHits.clear()
        courses.mapNotNullTo(cardHits) { cardHit(it) }
    }

    private fun cardHit(course: Course): CardHit? {
        val sections = sectionsOf(course)
        val first = sections.minOrNull() ?: return null
        val last = sections.maxOrNull() ?: return null
        if (course.dayOfWeek !in 1..7) return null
        val inset = 3f * density
        val verticalInset = inset * CARD_HEIGHT_SCALE
        val left = labelWidth + (course.dayOfWeek - 1) * dayWidth + inset
        val top = headerHeight + (first - 1) * rowHeight + verticalInset
        val right = left + dayWidth - inset * 2f
        val bottom = headerHeight + last * rowHeight - verticalInset
        val rect = RectF(left, top, right, bottom)
        val switchRect = if (course.conflictGroup.isNotEmpty() && course.conflictCount > 1) {
            RectF(maxOf(left, right - 34f * density), maxOf(top, bottom - 30f * density), right, bottom)
        } else null
        return CardHit(course, rect, switchRect)
    }

    @Suppress("DEPRECATION") // 课表仍支持 Android 8，旧重载沿用 Canvas 当前裁切区域。
    private fun drawCard(canvas: Canvas, hit: CardHit, opacity: Float = 1f, rotationY: Float = 0f) {
        if (opacity <= 0f) return
        val course = hit.course
        val rect = cardBounds(hit)
        if (canvas.quickReject(rect, Canvas.EdgeType.AA)) return
        val switchRect = conflictBounds(hit)
        val layer = if (opacity < 1f) canvas.saveLayerAlpha(rect, (opacity * 255).toInt()) else canvas.save()
        canvas.clipRect(rect)
        val flipped = kotlin.math.abs(rotationY) > 0.01f
        if (flipped) {
            canvas.save()
            flipMatrix.reset()
            flipCamera.save()
            flipCamera.rotateY(rotationY)
            flipCamera.getMatrix(flipMatrix)
            flipCamera.restore()
            flipMatrix.preTranslate(-rect.centerX(), -rect.centerY())
            flipMatrix.postTranslate(rect.centerX(), rect.centerY())
            canvas.concat(flipMatrix)
        }
        val slot = colorSlots[course.name] ?: Math.floorMod(course.name.hashCode(), palette.size)
        blockPaint.color = if (slot < palette.size) palette[slot] else generatedColor(slot)
        canvas.drawRoundRect(rect, CARD_RADIUS_DP * density, CARD_RADIUS_DP * density, blockPaint)
        classHighlight.draw(canvas, course, rect, courseCardCornerRadius)
        drawCardText(canvas, hit, rect, switchRect)
        if (course.isRetake) drawRetakeBadge(canvas, rect)
        if (switchRect != null) {
            badgeRect.set(switchRect.left + 2f * density, switchRect.top + 4f * density,
                switchRect.right - 2f * density, switchRect.bottom - 2f * density)
            canvas.drawRoundRect(badgeRect, 6f * density, 6f * density, switchPaint)
            drawCentered(canvas, hit.conflictLabel, badgeRect.centerX(), badgeRect.centerY(), switchTextPaint)
        }
        if (flipped) canvas.restore()
        canvas.restoreToCount(layer)
    }

    private fun generatedColor(slot: Int): Int {
        val cached = generatedColors.get(slot)
        if (cached != 0) return cached
        // 超出预设调色盘后沿用原色相规则，首次使用时计算。
        val color = android.graphics.Color.HSVToColor(floatArrayOf((slot * 137.508f) % 360f, 0.65f, 0.65f))
        generatedColors.put(slot, color)
        return color
    }

    private fun drawRetakeBadge(canvas: Canvas, rect: RectF) {
        // 冲突按钮位于右下角，不参与右上角重修标签的定位。
        val inset = 4f * density
        val right = rect.right - inset
        val top = rect.top + inset
        badgeRect.set(right - 28f * density, top, right, top + 16f * density)
        val oldColor = blockPaint.color
        blockPaint.color = android.graphics.Color.argb(150, 180, 35, 35)
        canvas.drawRoundRect(badgeRect, 8f * density, 8f * density, blockPaint)
        drawCentered(canvas, "重修", badgeRect.centerX(), badgeRect.centerY(), retakePaint)
        blockPaint.color = oldColor
    }

    private fun cardBounds(hit: CardHit): RectF = interpolateRect(previousDetails[hit]?.rect, hit.rect, movingRect)

    private fun conflictBounds(hit: CardHit): RectF? = hit.switchRect?.let {
        interpolateRect(previousDetails[hit]?.switchRect, it, movingSwitchRect)
    }

    private fun interpolateRect(old: RectF?, current: RectF, out: RectF): RectF {
        if (old == null || old == current) return current
        fun mix(a: Float, b: Float) = a + (b - a) * detailsProgress
        out.set(mix(old.left, current.left), mix(old.top, current.top),
            mix(old.right, current.right), mix(old.bottom, current.bottom))
        return out
    }

    /** 绘制课程名称和地点，文字过长时自动缩小。 */
    private fun drawCardText(canvas: Canvas, hit: CardHit, rect: RectF, switchRect: RectF?) {
        val course = hit.course
        val textWidth = (rect.width() - 10f * density).toInt()
        if (textWidth <= 0) return
        val text = hit.text ?: buildCardText(course, textWidth).also { hit.text = it }
        val save = canvas.save()
        canvas.clipRect(rect.left, rect.top, rect.right, switchRect?.top ?: rect.bottom)
        val textTop = rect.top + (if (course.isRetake) 24f else 6f) * density
        canvas.translate(rect.left + 5f * density, textTop)
        text.name.draw(canvas)
        val old = previousDetails[hit]
        val oldText = old?.let { it.text ?: buildCardText(it.course, textWidth).also { cache -> it.text = cache } }
        val teacherY = text.name.height + 1.5f * density
        drawDetail(canvas, oldText?.teacher, text.teacher, teacherY, teacherY,
            old != null && old.course.teacher != course.teacher)
        val placeY = text.name.height + (text.teacher?.let { it.height + 1.5f * density } ?: 0f) + 2f * density
        val oldPlaceY = text.name.height + (oldText?.teacher?.let { it.height + 1.5f * density } ?: 0f) + 2f * density
        drawDetail(canvas, oldText?.place, text.place, oldPlaceY, placeY,
            old != null && old.course.location != course.location)
        canvas.restoreToCount(save)
    }

    private fun drawDetail(
        canvas: Canvas, old: StaticLayout?, current: StaticLayout?,
        oldY: Float, newY: Float, changed: Boolean
    ) {
        fun draw(layout: StaticLayout?, y: Float, opacity: Float) {
            if (layout == null || opacity <= 0f) return
            val saved = canvas.save()
            canvas.translate(0f, y)
            val alpha = layout.paint.alpha
            layout.paint.alpha = (alpha * opacity).toInt()
            layout.draw(canvas)
            layout.paint.alpha = alpha
            canvas.restoreToCount(saved)
        }
        if (changed) draw(old, oldY, 1f - detailsProgress)
        val y = if (old == null && !changed) newY else oldY + (newY - oldY) * detailsProgress
        draw(current, y, if (changed) detailsProgress else 1f)
    }

    /** 文字排版随卡片数据和宽度缓存，绘制与玻璃采样复用；每份排版持有独立画笔。 */
    private fun buildCardText(course: Course, width: Int): CardText {
        fun layout(value: String, template: TextPaint, max: Float, min: Float, name: Boolean = false): StaticLayout {
            val size = fitTextSize(value, width, max, min)
            val paint = TextPaint(template).apply { textSize = textPx(size) }
            return StaticLayout.Builder.obtain(value, 0, value.length, paint, width)
                .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                .setIncludePad(false)
                .apply { if (name) setLineSpacing(density, 1f) }
                .build()
        }
        val teacher = course.teacher.trim()
        val place = course.location.trim()
        return CardText(
            layout(course.name, namePaint, 12.5f, 9.5f, name = true),
            teacher.takeIf(String::isNotEmpty)?.let { layout(it, placePaint, 9.5f, 7.5f) },
            place.takeIf(String::isNotEmpty)?.let { layout(it, placePaint, 10.5f, 8.5f) }
        )
    }

    /** 计算最长单词能放下的最大字号。 */
    private fun fitTextSize(text: String, widthPx: Int, max: Float, min: Float): Float {
        if (text.isBlank()) return min
        val longest = WORD_PATTERN.findAll(text)
            .map { it.value }.maxByOrNull { it.length } ?: return max
        var size = max
        while (size > min) {
            namePaint.textSize = textPx(size)
            if (namePaint.measureText(longest) <= widthPx) break
            size -= 0.5f
        }
        return size
    }

    /** 日期格式转为 M/d。 */
    private fun shortDate(value: String): String {
        val parts = value.split('-')
        if (parts.size != 3) return value
        val month = parts[1].toIntOrNull() ?: return value
        val day = parts[2].toIntOrNull() ?: return value
        return "$month/$day"
    }

    /** 获取节次开始时间。 */
    private fun drawCentered(canvas: Canvas, value: String, x: Float, y: Float, paint: TextPaint) {
        val old = paint.textAlign
        paint.textAlign = Paint.Align.CENTER
        canvas.drawText(value, x, y - (paint.ascent() + paint.descent()) / 2f, paint)
        paint.textAlign = old
    }

    companion object {
        private val WORD_PATTERN = Regex("[A-Za-z0-9_]+(?:[-'’][A-Za-z0-9_]+)*")
        private const val ALL_CARDS_GROUP = "__transition_all__"

        /** 课表单行自然高度。 */
        private const val ROW_HEIGHT_DP = 86f
        private const val CARD_HEIGHT_SCALE = 0.875f

        /** 每天课程序号。 */
        const val SECTION_COUNT = 10

        /** 课表卡片圆角。 */
        private const val CARD_RADIUS_DP = 10f

        private fun formatMinutes(minutes: Int?): String = minutes?.let {
            "%02d:%02d".format(it / 60, it % 60)
        }.orEmpty()

        private fun sectionTime(section: Int): String =
            formatMinutes(TimetableParser.sectionStartMinutes.getOrNull(section - 1))

        private fun sectionEndTime(section: Int): String = formatMinutes(TimetableParser.sectionEndMinutes(section))

        private fun sectionsOf(course: Course): Set<Int> =
            course.periods.ifEmpty { (course.periodStart..course.periodEnd).toSet() }
                .filter { it in 1..SECTION_COUNT }
                .toSortedSet()

        /** 拆分稀疏节次，保留原始行号。 */
        private fun merge(input: List<Course>): List<Course> {
            return input.flatMap { first ->
                val sections = sectionsOf(first)
                val output = mutableListOf<Course>()
                var run = mutableListOf<Int>()
                var last = -2
                sections.forEach { section ->
                    if (section != last + 1 && run.isNotEmpty()) {
                        output += card(first, run)
                        run = mutableListOf()
                    }
                    run += section
                    last = section
                }
                if (run.isNotEmpty()) output += card(first, run)
                output
            }
        }

        /** 连续节次对应的一张卡片。 */
        private fun card(source: Course, sections: List<Int>): Course {
            val start = sections.first()
            val end = sections.last()
            return source.copy(periodStart = start, periodEnd = end, periods = sections.toSet(),
                startTime = if (start == source.periodStart) source.startTime else sectionTime(start),
                endTime = if (end == source.periodEnd) source.endTime else sectionEndTime(end))
        }
    }
}
