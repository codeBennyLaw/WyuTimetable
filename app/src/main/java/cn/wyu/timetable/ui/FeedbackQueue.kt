package cn.wyu.timetable.ui

/** 同一窗口只有一个普通提示位；退出期间合并新状态，下载浮窗独立。 */
internal class FeedbackQueue {
    private data class Entry(val view: RefreshFeedback, val message: RefreshFeedback.Message)
    private var active: Entry? = null
    private var pending: Entry? = null
    private var leaving = false

    fun show(view: RefreshFeedback, message: RefreshFeedback.Message) {
        val current = active
        if (current == null) { present(Entry(view, message)); return }
        if (!leaving && !current.view.isHiding && current.message.sameDisplay(message)) {
            current.view.contentDescription = message.text
            return
        }
        pending = Entry(view, message)
        if (!leaving) { leaving = true; current.view.dismissForReplacement() }
    }

    private fun present(entry: Entry) {
        active = entry
        entry.view.onHidden = {
            entry.view.onHidden = null
            active = null; leaving = false
            val next = pending
            pending = null
            if (next != null) present(next)
        }
        entry.view.present(entry.message)
    }

    fun clear() {
        val current = active
        active = null; pending = null; leaving = false
        current?.view?.onHidden = null
        current?.view?.hideImmediately()
    }
}
