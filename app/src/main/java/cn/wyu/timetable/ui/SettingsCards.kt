package cn.wyu.timetable.ui

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import cn.wyu.timetable.R

/** 设置分区共用构建与折叠逻辑；页面负责分区内容和事件。 */
internal object SettingsCards {
    fun create(host: View, title: String, expanded: Boolean? = null,
        fill: (LinearLayout) -> Unit): LinearLayout {
        val context = host.context
        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.glass_fallback)
            setPadding(Glass.dp(context, 16), Glass.dp(context, if (expanded == null) 12 else 8),
                Glass.dp(context, 16), Glass.dp(context, 12))
        }
        val headingTitle = TextView(context).apply {
            text = title; textSize = 16f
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
                    animator = animateContent(host, content, chevron, expandedState, animator)
                    chevron.contentDescription = if (expandedState) "收起" else "展开"
                    contentDescription = "$title，${if (expandedState) "已展开" else "已收起"}"
                }
            }
            heading.addView(headingTitle, LinearLayout.LayoutParams(0, -2, 1f))
            heading.addView(chevron, LinearLayout.LayoutParams(Glass.dp(context, 40), Glass.dp(context, 40)))
            container.addView(heading)
            fill(content)
            spaceOut(content)
            container.addView(content)
            content.visibility = if (expanded) View.VISIBLE else View.GONE
        }
        Widgets.applyTo(container)
        // 折叠标题本身有触摸高度，正文只留紧凑间距；内容项仍沿用原有间隔。
        spaceOut(container, if (expanded == null) 10 else 4)
        return container
    }

    private fun animateContent(host: View, content: View, chevron: ImageView, expanded: Boolean,
        previous: ValueAnimator?): ValueAnimator {
        previous?.cancel()
        chevron.animate().cancel()
        if (expanded) content.visibility = View.VISIBLE
        val currentHeight = if (content.layoutParams.height >= 0) content.height else {
            if (content.visibility == View.VISIBLE) content.height else 0
        }
        val parent = content.parent as? ViewGroup
        val width = (parent?.width ?: host.width) - (parent?.paddingLeft ?: host.paddingLeft) -
            (parent?.paddingRight ?: host.paddingRight)
        content.measure(View.MeasureSpec.makeMeasureSpec(width.coerceAtLeast(0), View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
        val targetHeight = content.measuredHeight
        val startHeight = currentHeight.takeIf { it > 0 } ?: if (expanded) 0 else targetHeight
        content.alpha = if (expanded) 0f else 1f
        content.scaleY = if (expanded) .96f else 1f
        val animator = ValueAnimator.ofInt(startHeight, if (expanded) targetHeight else 0).apply {
            duration = 240L
            interpolator = DecelerateInterpolator(1.35f)
            addUpdateListener {
                val height = it.animatedValue as Int
                content.layoutParams = content.layoutParams.apply { this.height = height }
                val progress = if (targetHeight == 0) 1f else height.toFloat() / targetHeight
                content.alpha = progress
                content.scaleY = .96f + .04f * progress
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    if (!expanded) content.visibility = View.GONE
                    content.layoutParams = content.layoutParams.apply {
                        height = if (expanded) ViewGroup.LayoutParams.WRAP_CONTENT else 0
                    }
                    content.alpha = 1f; content.scaleY = 1f
                }
            })
        }
        animator.start()
        chevron.animate().rotation(if (expanded) 180f else 0f).setDuration(220L)
            .setInterpolator(DecelerateInterpolator(1.2f)).start()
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
