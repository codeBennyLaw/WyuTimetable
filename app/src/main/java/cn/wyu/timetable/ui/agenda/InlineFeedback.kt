package cn.wyu.timetable.ui.agenda

import android.animation.ValueAnimator
import android.transition.ChangeBounds
import android.transition.Fade
import android.transition.TransitionManager
import android.transition.TransitionSet
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import cn.wyu.timetable.ui.MotionTiming

internal fun updateInlineFeedback(parent: ViewGroup, view: TextView, message: String) {
    val wasVisible = view.visibility == View.VISIBLE
    val shouldShow = message.isNotEmpty()
    if ((!shouldShow && !wasVisible) || (shouldShow && wasVisible && view.text.toString() == message)) return

    val duration = MotionTiming.duration(170)
    val animate = parent.isLaidOut && parent.isShown && ValueAnimator.areAnimatorsEnabled()
    if (animate) {
        view.animate().cancel()
        if (wasVisible && shouldShow) {
            view.animate().alpha(0f).setDuration(duration / 2).withEndAction {
                TransitionManager.beginDelayedTransition(parent, TransitionSet()
                    .addTransition(ChangeBounds())
                    .setDuration(duration / 2))
                view.text = message
                view.animate().alpha(1f).setDuration(duration / 2).start()
            }.start()
            return
        }
        TransitionManager.beginDelayedTransition(parent, TransitionSet()
            .addTransition(ChangeBounds())
            .addTransition(Fade().addTarget(view))
            .setDuration(duration))
        view.text = message
    } else {
        view.text = message
    }
    view.visibility = if (shouldShow) View.VISIBLE else View.GONE
}
