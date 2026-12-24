package cn.wyu.timetable.ui.settings

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.graphics.drawable.GradientDrawable
import android.graphics.Rect
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.ScrollView
import androidx.core.content.ContextCompat
import cn.wyu.timetable.R
import cn.wyu.timetable.ui.Glass
import cn.wyu.timetable.ui.Widgets
import cn.wyu.timetable.ui.setAppTextSize

/** 设置分区共用构建与折叠逻辑；页面负责分区内容和事件。 */
internal object SettingsCards {
    fun retheme(card: LinearLayout, surfaceColor: Int, borderColor: Int) {
        val drawable = (card.background as? GradientDrawable) ?: GradientDrawable().also {
            card.background = it
        }
        drawable.cornerRadius = Glass.dp(card.context, 28).toFloat()
        drawable.setColor(surfaceColor)
        drawable.setStroke(Glass.dp(card.context, 1), borderColor)
    }

    fun create(host: View, title: String, expanded: Boolean? = null,
        onExpansionChanged: (Boolean) -> Unit = {}, contentGapDp: Int = 10,
        fill: (LinearLayout) -> Unit): LinearLayout {
        val context = host.context
        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = requireNotNull(ContextCompat.getDrawable(context, R.drawable.glass_fallback)).mutate()
            setPadding(Glass.dp(context, 16), Glass.dp(context, if (expanded == null) 12 else 8),
                Glass.dp(context, 16), Glass.dp(context, 12))
        }
        val headingTitle = TextView(context).apply {
            text = title; setAppTextSize(16f)
            setTextColor(ContextCompat.getColor(context, R.color.on_surface))
        }
        if (expanded == null) {
            container.addView(headingTitle)
            fill(container)
        } else {
            val content = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
            var expandedState: Boolean = expanded
            var animator: ValueAnimator? = null
            val chevron = ImageView(context).apply {
                setImageResource(R.drawable.glass_chevron)
                rotation = if (expanded) 180f else 0f
                contentDescription = if (expanded) "收起" else "展开"
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
                scaleType = ImageView.ScaleType.CENTER
            }
            val heading = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                isClickable = true; isFocusable = true
                contentDescription = "$title，${if (expanded) "已展开" else "已收起"}"
                setOnClickListener {
                    expandedState = !expandedState
                    onExpansionChanged(expandedState)
                    animator = animateContent(host, content, chevron, expandedState, animator)
                    chevron.contentDescription = if (expandedState) "收起" else "展开"
                    contentDescription = "$title，${if (expandedState) "已展开" else "已收起"}"
                }
            }
            heading.addView(headingTitle, LinearLayout.LayoutParams(0, -2, 1f))
            heading.addView(chevron, LinearLayout.LayoutParams(Glass.dp(context, 40), Glass.dp(context, 40)))
            container.addView(heading)
            fill(content)
            spaceOut(content, contentGapDp)
            container.addView(content)
            content.visibility = if (expanded) View.VISIBLE else View.GONE
            container.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(v: View) = Unit
                override fun onViewDetachedFromWindow(v: View) {
                    animator?.cancel(); animator = null
                    chevron.animate().cancel()
                    (content.layoutParams as LinearLayout.LayoutParams).apply {
                        height = ViewGroup.LayoutParams.WRAP_CONTENT; topMargin = Glass.dp(context, 4)
                    }
                    content.visibility = if (expandedState) View.VISIBLE else View.GONE
                    content.alpha = 1f
                    chevron.rotation = if (expandedState) 180f else 0f
                }
            })
        }
        Widgets.applyTo(container)
        // 折叠标题本身有触摸高度，正文只留紧凑间距；内容项仍沿用原有间隔。
        spaceOut(container, if (expanded == null) 10 else 4)
        return container
    }

    private fun animateContent(host: View, content: View, chevron: ImageView, expanded: Boolean,
        previous: ValueAnimator?): ValueAnimator? {
        val currentHeight = when {
            content.visibility != View.VISIBLE -> 0
            content.layoutParams.height >= 0 -> content.layoutParams.height
            else -> content.height
        }
        val normalGap = Glass.dp(content.context, 4)
        val currentGap = if (content.visibility == View.VISIBLE)
            (content.layoutParams as LinearLayout.LayoutParams).topMargin else 0
        val startAlpha = if (currentHeight == 0) 0f else content.alpha
        val startRotation = chevron.rotation
        previous?.cancel()
        chevron.animate().cancel()
        fun settle() {
            content.visibility = if (expanded) View.VISIBLE else View.GONE
            content.layoutParams = (content.layoutParams as LinearLayout.LayoutParams).apply {
                height = ViewGroup.LayoutParams.WRAP_CONTENT; topMargin = normalGap
            }
            content.alpha = 1f
        }
        val parent = content.parent as ViewGroup
        val width = parent.width - parent.paddingLeft - parent.paddingRight
        // 收起时让滚动与内容高度使用同一进度，避免 ScrollView 在末尾突然钳制位置。
        val scroll = (host as? ScrollView)?.takeIf { !expanded }
        val startScroll = scroll?.scrollY ?: 0
        val targetScroll = if (scroll != null) {
            val column = scroll.getChildAt(0)
            val cardBounds = Rect()
            scroll.offsetDescendantRectToMyCoords(parent, cardBounds)
            val finalRange = (column.height - currentHeight - currentGap -
                (scroll.height - scroll.paddingTop - scroll.paddingBottom)).coerceAtLeast(0)
            minOf(startScroll, (cardBounds.top - column.paddingTop).coerceAtLeast(0), finalRange)
        } else startScroll
        if (!ValueAnimator.areAnimatorsEnabled() || width <= 0) {
            settle()
            chevron.rotation = if (expanded) 180f else 0f
            scroll?.scrollTo(0, targetScroll)
            return null
        }
        content.visibility = View.VISIBLE
        content.alpha = startAlpha
        val endHeight = if (expanded) {
            content.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
            content.measuredHeight
        } else 0
        val endAlpha = if (expanded) 1f else 0f
        var requestedScroll = startScroll
        val observer = scroll?.viewTreeObserver
        val followScroll = android.view.ViewTreeObserver.OnPreDrawListener {
            scroll?.scrollTo(0, requestedScroll)
            true
        }
        observer?.addOnPreDrawListener(followScroll)
        val duration = cn.wyu.timetable.AppCore.prefs.animationDurationMillis.toLong()
        val animator = ValueAnimator.ofFloat(0f, 1f).apply {
            this.duration = duration
            interpolator = DecelerateInterpolator(1.35f)
            addUpdateListener {
                val progress = it.animatedValue as Float
                val nextHeight = (currentHeight + (endHeight - currentHeight) * progress).toInt()
                val nextGap = (currentGap + ((if (expanded) normalGap else 0) - currentGap) * progress).toInt()
                val params = content.layoutParams as LinearLayout.LayoutParams
                if (params.height != nextHeight || params.topMargin != nextGap) {
                    params.height = nextHeight; params.topMargin = nextGap
                    content.layoutParams = params
                }
                requestedScroll = (startScroll + (targetScroll - startScroll) * progress).toInt()
                content.alpha = startAlpha + (endAlpha - startAlpha) * progress
                chevron.rotation = startRotation + ((if (expanded) 180f else 0f) - startRotation) * progress
            }
            addListener(object : AnimatorListenerAdapter() {
                private var cancelled = false
                override fun onAnimationCancel(animation: Animator) { cancelled = true }
                override fun onAnimationEnd(animation: Animator) {
                    if (observer?.isAlive == true) observer.removeOnPreDrawListener(followScroll)
                    if (!cancelled) {
                        settle()
                        scroll?.scrollTo(0, targetScroll)
                    }
                }
            })
        }
        animator.start()
        return animator
    }

    private fun spaceOut(container: LinearLayout, gapDp: Int = 10) {
        val gap = Glass.dp(container.context, gapDp)
        for (index in 1 until container.childCount) {
            val child = container.getChildAt(index)
            val params = child.layoutParams as? LinearLayout.LayoutParams ?: continue
            if (params.topMargin < gap) {
                params.topMargin = gap
                child.layoutParams = params
            }
        }
    }
}
