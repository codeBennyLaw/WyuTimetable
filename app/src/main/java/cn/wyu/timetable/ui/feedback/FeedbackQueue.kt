package cn.wyu.timetable.ui.feedback

/** 普通提示按到达顺序展示；只合并同一来源尚未展示的进度，下载浮窗独立。 */
internal class FeedbackQueue {
    private data class Entry(val view: RefreshFeedback, val message: RefreshFeedback.Message)
    private var active: Entry? = null
    private val pending = mutableListOf<Entry>()
    private var leaving = false

    fun show(view: RefreshFeedback, message: RefreshFeedback.Message) {
        val current = active
        if (current == null) { present(Entry(view, message)); return }
        val progress = pending.indexOfFirst { it.view === view && it.message.busy }
        if (!leaving && !view.isHiding && current.view === view && current.message.busy &&
            current.message.updateInPlace && message.updateInPlace) {
            if (progress >= 0) pending.removeAt(progress)
            active = Entry(view, message)
            view.present(message)
            return
        }
        if (!leaving && !current.view.isHiding && current.message.sameDisplay(message)) {
            if (progress >= 0) pending.removeAt(progress)
            current.view.contentDescription = message.text
            return
        }
        val duplicate = pending.indexOfFirst { it.message.sameDisplay(message) }
        when {
            duplicate >= 0 -> {
                pending[duplicate] = pending[duplicate].copy(message = message)
                if (progress >= 0 && progress != duplicate) pending.removeAt(progress)
            }
            progress >= 0 -> pending[progress] = Entry(view, message)
            else -> pending.add(Entry(view, message))
        }
        advanceWhenReady()
    }

    private fun advanceWhenReady() {
        val current = active ?: return
        if (leaving || pending.isEmpty()) return
        if (current.message.busy && pending.any { it.view === current.view }) {
            leaving = true
            current.view.dismissForReplacement()
        } else if (current.message.cancelRefresh == null && !current.message.updateInPlace) {
            current.view.yieldToNext()
        }
    }

    private fun present(entry: Entry, fromProgress: Boolean = false) {
        active = entry
        entry.view.onHidden = {
            val completed = active
            entry.view.onHidden = null
            active = null; leaving = false
            val next = if (pending.isEmpty()) null else pending.removeAt(0)
            if (next != null) {
                val fromProgress = completed != null && completed.view === next.view && completed.message.busy && !next.message.busy
                present(next, fromProgress)
            }
            completed?.message?.afterHidden?.invoke()
        }
        entry.view.present(entry.message, fromProgress)
        advanceWhenReady()
    }

    fun discard(view: RefreshFeedback) {
        pending.removeAll { it.view === view }
        if (active?.view !== view) return
        view.onHidden = null
        view.hideImmediately()
        active = null
        leaving = false
        if (pending.isNotEmpty()) present(pending.removeAt(0))
    }

    fun dismissProgress(view: RefreshFeedback, after: () -> Unit) {
        pending.removeAll { it.view === view && it.message.busy }
        val current = active
        if (current == null || current.view !== view || !current.message.busy) { after(); return }
        val finish = view.onHidden
        view.onHidden = {
            finish?.invoke()
            after()
        }
        if (leaving) return
        leaving = true
        view.dismissForReplacement()
    }

    fun clear() {
        val current = active
        active = null; pending.clear(); leaving = false
        current?.view?.onHidden = null
        current?.view?.hideImmediately()
    }
}
