package cn.wyu.timetable.ui

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.RectF
import android.graphics.Typeface
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.dynamicanimation.animation.SpringAnimation
import androidx.dynamicanimation.animation.SpringForce
import cn.wyu.timetable.R

internal enum class MoreTab(val label: String) { AGENDA("日程"), EXAMS("考试"), GRADES("成绩"), FITNESS("体测"), CALENDAR("校历") }

/** 顶部紧凑 dock：36dp 底座、40dp 液滴，保持 48dp 的触摸高度。 */
internal class MoreTabDock(context: Context) : FrameLayout(context) {
    var onTab: ((MoreTab) -> Unit)? = null
    private val surface = Glass.surface(context, 18)
    private val bead = Glass.droplet(context, 56, 40)
    private val row = LinearLayout(context)
    private val labels = MoreTab.entries.map { tab -> TextView(context).apply {
        text = tab.label; textSize = 14f; gravity = Gravity.CENTER
        setAutoSizeTextTypeUniformWithConfiguration(10, 14, 1, TextView.AUTO_SIZE_TEXT_TYPE_UNIFORM)
        isFocusable = true; contentDescription = "更多：${tab.label}"
        setOnClickListener { choose(tab) }
    } }
    private var selected = MoreTab.AGENDA
    private var spring: SpringAnimation? = null
    private var downX = 0f
    private var downY = 0f
    private var dragging = false
    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private var toneFraction = 1f
    private var toneFrom = Glass.isNight(context)
    private var toneTo = toneFrom
    private val palette = ThemePalette(context)

    init {
        clipChildren = false; clipToPadding = false
        addView(surface, LayoutParams(-1, Glass.dp(context, 36), Gravity.CENTER))
        addView(bead, LayoutParams(Glass.dp(context, 56), Glass.dp(context, 40), Gravity.CENTER_VERTICAL or Gravity.LEFT))
        labels.forEach { row.addView(it, LinearLayout.LayoutParams(0, -1, 1f)) }
        addView(row, LayoutParams(-1, -1))
        retheme(1f, toneFrom, toneTo)
    }

    fun bind(source: android.view.ViewGroup) { Glass.bind(surface, source); Glass.bind(bead, source) }

    fun select(tab: MoreTab, animate: Boolean = true) {
        selected = tab
        labels.forEachIndexed { i, label ->
            label.isSelected = i == tab.ordinal
            label.setTypeface(null, if (label.isSelected) Typeface.BOLD else Typeface.NORMAL)
        }
        recolor()
        settle(animate)
    }

    private fun choose(tab: MoreTab) {
        if (tab == selected) { settle(true); return }
        performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
        select(tab)
        onTab?.invoke(tab)
    }

    private fun settle(animate: Boolean) {
        val target = width.toFloat() / MoreTab.entries.size * selected.ordinal
        if (!animate || !ValueAnimator.areAnimatorsEnabled() || !isShown) {
            spring?.cancel(); bead.translationX = target
        } else {
            val motion = spring ?: SpringAnimation(bead, SpringAnimation.TRANSLATION_X).apply {
                spring = SpringForce(target).apply { stiffness = 650f; dampingRatio = .78f }
            }.also { spring = it }
            motion.animateToFinalPosition(target)
        }
    }

    fun originFor(tab: MoreTab) = DialogOrigin(this) {
        val cell = width.toFloat() / MoreTab.entries.size
        val top = (height - bead.height) / 2f
        if (cell <= 0) null else RectF(cell * tab.ordinal, top, cell * (tab.ordinal + 1), top + bead.height)
    }.withRoundness(1f)

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        bead.layoutParams = (bead.layoutParams as LayoutParams).apply { width = w / MoreTab.entries.size }
        settle(false)
    }

    override fun onInterceptTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> { downX = event.x; downY = event.y; dragging = false }
            MotionEvent.ACTION_MOVE -> if (kotlin.math.abs(event.x - downX) > slop &&
                kotlin.math.abs(event.x - downX) > kotlin.math.abs(event.y - downY)) {
                dragging = true; spring?.cancel(); parent.requestDisallowInterceptTouchEvent(true); return true
            }
        }
        return false
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!dragging) return super.onTouchEvent(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_MOVE -> bead.translationX = (event.x - bead.width / 2f).coerceIn(0f, (width - bead.width).toFloat())
            MotionEvent.ACTION_UP -> {
                val index = (event.x / (width.toFloat() / MoreTab.entries.size)).toInt().coerceIn(0, MoreTab.entries.lastIndex)
                dragging = false; parent.requestDisallowInterceptTouchEvent(false); choose(MoreTab.entries[index])
            }
            MotionEvent.ACTION_CANCEL -> { dragging = false; parent.requestDisallowInterceptTouchEvent(false); settle(true) }
        }
        return true
    }

    fun retheme(fraction: Float, fromNight: Boolean, toNight: Boolean) {
        toneFraction = fraction; toneFrom = fromNight; toneTo = toNight
        recolor()
        (surface as? com.qmdeve.liquidglass.widget.LiquidGlassView)?.let {
            val night = (if (fromNight) 1f - fraction else 0f) + (if (toNight) fraction else 0f)
            it.setTintColorRed(.82f - .20f * night)
            it.setTintColorGreen(.86f - .19f * night)
            it.setTintColorBlue(.92f - .16f * night)
            it.setTintAlpha(.035f + .065f * night)
        }
        GlassMaterial.updateControlContrast(bead, (if (fromNight) 1f - fraction else 0f) + (if (toNight) fraction else 0f))
    }

    private fun recolor() = labels.forEach { label -> label.setTextColor(palette.color(
        if (label.isSelected) R.color.accent else R.color.on_surface_muted, toneFraction, toneFrom, toneTo)) }

    override fun onDetachedFromWindow() { spring?.cancel(); super.onDetachedFromWindow() }
}
