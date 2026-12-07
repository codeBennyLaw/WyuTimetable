package cn.wyu.timetable.ui.timetable

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import androidx.core.view.updatePadding
import cn.wyu.timetable.ui.dialog.DialogOrigin
import java.time.ZonedDateTime
import kotlin.math.abs

/** 三页课表横向分页，中心页始终保持当前周。 */
class WeekPager(context: Context) : ViewGroup(context) {

    /** 周偏移：-1 上周，+1 下周，0 不变。 */
    var onWeekSettled: ((Int) -> Unit)? = null
    var onJumpCancelled: (() -> Unit)? = null
    private var pendingJumpDelta: Int? = null
    val isJumping: Boolean get() = pendingJumpDelta != null

    /** 页面移动时降低底栏玻璃强度。 */
    var onDragging: ((Boolean) -> Unit)? = null
    var onOffsetChanged: ((Float) -> Unit)? = null
    var onPagesReordered: ((Int) -> Unit)? = null
    var onSettledWithoutChange: (() -> Unit)? = null
    val isMoving: Boolean get() = dragging || animator?.isRunning == true
    private var awaitingNeighbours = false
    private var gestureBlocked = false
    private var headerGestureVertical = false

    /** 当前方向是否存在相邻周。 */
    var canGoPrevious = true
    var canGoNext = true

    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private val pages = arrayOf(
        TimetableGridView(context),
        TimetableGridView(context),
        TimetableGridView(context)
    )
    private var dragging = false
    private var downRawX = 0f
    private var downRawY = 0f
    private var downAt = 0L
    /** 横向拖动距离，负值表示下一周。 */
    private var offset = 0f
    val currentOffset: Float get() = offset
    private var animator: ValueAnimator? = null

    val previousGrid: TimetableGridView get() = pages[0]
    val currentGrid: TimetableGridView get() = pages[1]
    val nextGrid: TimetableGridView get() = pages[2]

    init {
        pages.forEachIndexed { index, page ->
            page.setAccessibilityCurrent(index == 1)
            addView(page)
        }
    }

    /** 将底栏避让空间并入每周网格，让列线随分页一起移动。 */
    internal fun setVerticalSpace(minimumHeight: Int, bottomSpace: Int) {
        pages.forEach { page ->
            if (page.minimumHeight != minimumHeight) page.minimumHeight = minimumHeight
            if (page.paddingBottom != bottomSpace) page.updatePadding(bottom = bottomSpace)
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = MeasureSpec.getSize(widthMeasureSpec)
        val heightMode = MeasureSpec.getMode(heightMeasureSpec)
        val heightSize = MeasureSpec.getSize(heightMeasureSpec)
        // 使用父容器高度，让整周课表完整显示。
        val bounded = heightMode == MeasureSpec.EXACTLY ||
            (heightMode == MeasureSpec.AT_MOST && heightSize > 0)
        var height = 0
        pages.forEach { page ->
            page.measure(
                MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY),
                if (bounded) MeasureSpec.makeMeasureSpec(heightSize, MeasureSpec.EXACTLY)
                else MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
            )
            height = maxOf(height, page.measuredHeight)
        }
        setMeasuredDimension(width, height)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        // 三页共用视口，由 applyOffset 设置位置。
        pages.forEach { it.layout(0, 0, width, it.measuredHeight) }
        applyOffset()
    }

    /** 设置当前周及相邻周的位置。 */
    private fun applyOffset() {
        val w = width.toFloat()
        pages.forEachIndexed { index, page ->
            page.translationX = (index - 1) * w + offset
        }
        onOffsetChanged?.invoke(offset)
    }

    private fun promoteVisibleNeighbour(delta: Int) {
        val previous = pages[0]
        val current = pages[1]
        val next = pages[2]
        if (delta > 0) {
            pages[0] = current
            pages[1] = next
            pages[2] = previous
        } else {
            pages[0] = next
            pages[1] = previous
            pages[2] = current
        }
        pages[1].visibility = View.VISIBLE
        pages[0].visibility = View.INVISIBLE
        pages[2].visibility = View.INVISIBLE
        pages.forEachIndexed { index, page -> page.setAccessibilityCurrent(index == 1) }
        awaitingNeighbours = true
        onPagesReordered?.invoke(delta)
    }

    fun neighboursReady() {
        awaitingNeighbours = false
    }

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                gestureBlocked = isMoving || awaitingNeighbours
                if (gestureBlocked) return true
                downRawX = ev.rawX
                downRawY = ev.rawY
                downAt = System.currentTimeMillis()
                dragging = false
            }
            MotionEvent.ACTION_MOVE -> {
                if (gestureBlocked) return true
                val dx = ev.rawX - downRawX
                val dy = ev.rawY - downRawY
                if (!dragging && abs(dx) > slop && abs(dx) > abs(dy) * 1.2f) {
                    dragging = true
                    parent?.requestDisallowInterceptTouchEvent(true)
                    onDragging?.invoke(true)
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (gestureBlocked) {
                    gestureBlocked = false
                    return true
                }
                dragging = false
            }
        }
        return dragging
    }

    fun handleHeaderTouch(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            if (isMoving || awaitingNeighbours) return true
            downRawX = event.rawX
            downRawY = event.rawY
            downAt = System.currentTimeMillis()
            dragging = false
            headerGestureVertical = false
        }
        when (event.actionMasked) {
            MotionEvent.ACTION_MOVE -> {
                if (headerGestureVertical) return true
                val dx = event.rawX - downRawX
                val dy = event.rawY - downRawY
                if (!dragging) {
                    if (abs(dy) > slop && abs(dy) >= abs(dx)) {
                        headerGestureVertical = true
                        return true
                    }
                    if (abs(dx) <= slop || abs(dx) <= abs(dy) * 1.2f) return true
                    dragging = true
                    onDragging?.invoke(true)
                }
                offset = clampDrag(dx)
                applyOffset()
            }
            MotionEvent.ACTION_UP -> {
                if (dragging) {
                    val dx = event.rawX - downRawX
                    val elapsed = (System.currentTimeMillis() - downAt).coerceAtLeast(1)
                    settle(dx, dx / elapsed * 1000f)
                }
                dragging = false
            }
            MotionEvent.ACTION_CANCEL -> {
                if (dragging) settle(0f, 0f)
                dragging = false
            }
        }
        return true
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (gestureBlocked) {
            if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) {
                gestureBlocked = false
            }
            return true
        }
        when (event.actionMasked) {
            MotionEvent.ACTION_MOVE -> {
                // 相邻周位置与手指移动保持一致。
                offset = clampDrag(event.rawX - downRawX)
                applyOffset()
            }
            MotionEvent.ACTION_UP -> {
                val dx = event.rawX - downRawX
                val elapsed = (System.currentTimeMillis() - downAt).coerceAtLeast(1)
                settle(dx, dx / elapsed * 1000f)
            }
            MotionEvent.ACTION_CANCEL -> settle(0f, 0f)
        }
        return true
    }

    /** 将拖动限制在存在相邻周的范围内。 */
    private fun clampDrag(dx: Float): Float = when {
        dx < 0 && !canGoNext -> dx / 3f
        dx > 0 && !canGoPrevious -> dx / 3f
        else -> dx
    }

    /**
     * 完成整段滑动后再交换课表数据。
     */
    private fun settle(dx: Float, velocity: Float) {
        dragging = false
        val w = width.toFloat().coerceAtLeast(1f)
        // 放慢过渡，避免轻微滑动误切周。
        val threshold = w * 0.30f
        val delta = when {
            (dx <= -threshold || velocity <= -1400f) && canGoNext -> 1
            (dx >= threshold || velocity >= 1400f) && canGoPrevious -> -1
            else -> 0
        }
        animator?.cancel()
        animator = ValueAnimator.ofFloat(offset, -delta * w).apply {
            duration = if (delta == 0) 280L else 320L
            interpolator = android.view.animation.DecelerateInterpolator(1.5f)
            addUpdateListener {
                offset = it.animatedValue as Float
                applyOffset()
            }
            addListener(object : AnimatorListenerAdapter() {
                private var cancelled = false
                override fun onAnimationCancel(animation: Animator) {
                    cancelled = true
                }
                override fun onAnimationEnd(animation: Animator) {
                    if (cancelled || animator !== animation) return
                    if (delta != 0) {
                        promoteVisibleNeighbour(delta)
                        onWeekSettled?.invoke(delta)
                    }
                    offset = 0f
                    animator = null
                    applyOffset()
                    onDragging?.invoke(false)
                    if (delta == 0) onSettledWithoutChange?.invoke()
                }
            })
        }
        animator?.start()
    }

    /**
     * 将预加载的目标周滑入视口。
     */
    fun animateJump(delta: Int, prepare: () -> Unit) {
        val direction = delta.coerceIn(-1, 1)
        if (direction == 0) return
        reset()
        prepare()
        pendingJumpDelta = delta
        pages[if (direction < 0) 0 else 2].visibility = View.VISIBLE
        dragging = false
        onDragging?.invoke(true)
        val w = width.toFloat().coerceAtLeast(1f)
        animator = ValueAnimator.ofFloat(0f, -direction * w).apply {
            duration = 330L
            interpolator = android.view.animation.DecelerateInterpolator(1.5f)
            addUpdateListener {
                offset = it.animatedValue as Float
                applyOffset()
            }
            addListener(object : AnimatorListenerAdapter() {
                private var cancelled = false
                override fun onAnimationCancel(animation: Animator) { cancelled = true }
                override fun onAnimationEnd(animation: Animator) {
                    if (cancelled || animator !== animation) return
                    pendingJumpDelta = null
                    animator = null
                    promoteVisibleNeighbour(direction)
                    onWeekSettled?.invoke(delta)
                    offset = 0f
                    applyOffset()
                    onDragging?.invoke(false)
                }
            })
        }
        animator?.start()
    }

    /** 回到中间页，仅用于非滑动切换。 */
    fun reset() {
        val wasJumping = isJumping
        pendingJumpDelta = null
        val running = animator
        animator = null
        running?.cancel()
        dragging = false
        offset = 0f
        pages.forEach { it.alpha = 1f; it.translationY = 0f }
        applyOffset()
        onDragging?.invoke(false)
        if (wasJumping) onJumpCancelled?.invoke()
    }

    override fun onDetachedFromWindow() {
        reset()
        super.onDetachedFromWindow()
    }

    /** 为三页课表绑定相同回调。 */
    fun setOnGridCallbacks(
        onCourse: (cn.wyu.timetable.Course, DialogOrigin) -> Unit,
        onEmpty: (Int, Int, DialogOrigin) -> Unit,
        onConflict: (cn.wyu.timetable.Course) -> Unit = {}
    ) {
        pages.forEach { page ->
            page.onCourseClick = { course ->
                onCourse(course, DialogOrigin(page) { page.courseCardBounds(course) }
                    .withCornerRadius(page.courseCardCornerRadius))
            }
            page.onConflictClick = onConflict
            page.onEmptyCellClick = { day, period ->
                onEmpty(day, period, DialogOrigin(page) { page.emptyCellBounds(day, period) }.withRoundness(0f))
            }
        }
    }

    /** 设置各页星期标题下的日期。 */
    fun setWeekDates(previous: Map<Int, String>, current: Map<Int, String>, next: Map<Int, String>) {
        pages[0].setWeekDates(previous)
        pages[1].setWeekDates(current)
        pages[2].setWeekDates(next)
    }

    internal fun updateClassHighlight(now: ZonedDateTime, animate: Boolean) =
        pages.forEach { it.updateClassHighlight(now, animate) }

    fun setTodayHighlight(centerWeek: Int, currentWeek: Int?, day: Int, animate: Boolean = false) {
        pages.forEachIndexed { index, page ->
            val pageWeek = centerWeek + index - 1
            page.setTodayHighlight(if (pageWeek == currentWeek) day else 0, animate && index == 1)
        }
    }

    fun setNeighbourTodayHighlight(day: Int, direction: Int) {
        pages[if (direction < 0) 0 else 2].setTodayHighlight(day)
    }

    fun reloadColors() = pages.forEach { it.reloadColors() }

    fun retheme(color: (Int) -> Int) = pages.forEach { it.retheme(color) }

    fun visibilityOfNeighbours(previous: Boolean, next: Boolean) {
        canGoPrevious = previous
        canGoNext = next
        pages[0].visibility = if (previous) View.VISIBLE else View.INVISIBLE
        pages[2].visibility = if (next) View.VISIBLE else View.INVISIBLE
    }
}
