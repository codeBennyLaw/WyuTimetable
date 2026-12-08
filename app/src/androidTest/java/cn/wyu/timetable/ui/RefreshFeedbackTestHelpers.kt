package cn.wyu.timetable.ui

import cn.wyu.timetable.ui.feedback.RefreshFeedback
import cn.wyu.timetable.ui.feedback.FeedbackIndicator

/** 提示显示后由全局窗口持有，仍通过任务来源取得同一个实例。 */
internal fun refreshFeedbackOf(owner: Any): RefreshFeedback =
    (owner.javaClass.getDeclaredField("refreshFeedback\$delegate").apply { isAccessible = true }.get(owner) as Lazy<*>)
        .value as RefreshFeedback

internal fun feedbackIndicatorOf(owner: Any): FeedbackIndicator =
    owner.javaClass.getDeclaredField("indicator").apply { isAccessible = true }.get(owner) as FeedbackIndicator
