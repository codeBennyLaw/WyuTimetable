package cn.wyu.timetable.ui.updates

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.app.Activity
import android.app.Dialog
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewTreeObserver
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import cn.wyu.timetable.BuildConfig
import cn.wyu.timetable.R
import cn.wyu.timetable.ui.AnchoredTouch
import cn.wyu.timetable.ui.Glass
import cn.wyu.timetable.ui.Widgets
import cn.wyu.timetable.ui.dialog.DialogOrigin
import cn.wyu.timetable.ui.dialog.GlassDialog
import cn.wyu.timetable.ui.dialog.setOnDialogClickListener
import cn.wyu.timetable.update.ReleaseUpdates
import cn.wyu.timetable.ui.setAppTextSize
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicBoolean

/** 目录只展示版本；点开一个版本才创建它的 Markdown 视图。 */
internal object ReleaseNotesDialog {
    private const val MIN_LOADING_MILLIS = 750L

    fun show(activity: Activity, first: ReleaseUpdates.NotesPage, io: Executor,
        origin: DialogOrigin? = DialogOrigin.current,
        loadPage: (Int) -> ReleaseUpdates.NotesPage = { ReleaseUpdates.releaseNotes(it) }): Dialog =
        showInternal(activity, first, io, origin, {}, loadPage)

    fun showLoading(activity: Activity, io: Executor, origin: DialogOrigin? = DialogOrigin.current,
        onDismissed: () -> Unit = {},
        loadPage: (Int) -> ReleaseUpdates.NotesPage = { ReleaseUpdates.releaseNotes(it) }): Dialog =
        showInternal(activity, null, io, origin, onDismissed, loadPage)

    private fun showInternal(activity: Activity, first: ReleaseUpdates.NotesPage?, io: Executor,
        origin: DialogOrigin?, onDismissed: () -> Unit, loadPage: (Int) -> ReleaseUpdates.NotesPage): Dialog {
        val content = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
            minimumWidth = (activity.resources.displayMetrics.widthPixels * .92f).toInt() - Glass.dp(activity, 40)
        }
        val rows = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
        }
        val status = TextView(activity).apply {
            setAppTextSize(13f)
            setTextColor(activity.getColor(R.color.on_surface_muted))
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        val loading = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
            minimumHeight = Glass.dp(activity, 144)
            addView(ProgressBar(activity).apply {
                isIndeterminate = true
                indeterminateTintList = ColorStateList.valueOf(activity.getColor(R.color.accent))
                contentDescription = "正在加载更新日志"
            }, LinearLayout.LayoutParams(Glass.dp(activity, 36), Glass.dp(activity, 36)))
            addView(TextView(activity).apply {
                text = "正在加载更新日志…"; setAppTextSize(13f)
                setTextColor(activity.getColor(R.color.on_surface_muted))
                accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
            }, LinearLayout.LayoutParams(-2, -2).apply { topMargin = Glass.dp(activity, 14) })
            visibility = if (first == null) View.VISIBLE else View.GONE
        }
        val directory = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL; clipChildren = false; clipToPadding = false
            visibility = if (first == null) View.GONE else View.VISIBLE
            addView(status)
        }
        content.addView(loading, LinearLayout.LayoutParams(-1, -2))
        content.addView(directory, LinearLayout.LayoutParams(-1, -2))
        val retry = Button(activity).apply {
            Widgets.styleButton(this)
            minHeight = Glass.dp(activity, 48)
            text = "重试加载"
            visibility = View.GONE
        }
        directory.addView(retry, LinearLayout.LayoutParams(-2, -2).apply { topMargin = Glass.dp(activity, 8) })
        directory.addView(rows)
        val seen = mutableSetOf<String>()
        var nextPage = first?.nextPage
        var showingOfflineNotes = false
        var busy = false
        val closed = AtomicBoolean(false)
        var details: Dialog? = null
        val handler = Handler(Looper.getMainLooper())
        var pendingFirst: Runnable? = null
        var loadingDraw: ViewTreeObserver.OnPreDrawListener? = null
        var transition: ValueAnimator? = null
        lateinit var dialog: Dialog
        fun alive() = !closed.get() && dialog.isShowing && !activity.isFinishing && !activity.isDestroyed
        fun stopLoadingDraw() {
            loadingDraw?.let { if (loading.viewTreeObserver.isAlive) loading.viewTreeObserver.removeOnPreDrawListener(it) }
            loadingDraw = null
        }

        fun append(page: ReleaseUpdates.NotesPage) {
            showingOfflineNotes = page.offline
            page.notes.forEach { release ->
                val key = if (release.id > 0) "id:${release.id}" else "tag:${release.version}"
                if (!seen.add(key)) return@forEach
                val row = LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(Glass.dp(activity, 14), Glass.dp(activity, 6), Glass.dp(activity, 14), Glass.dp(activity, 6))
                    setBackgroundResource(R.drawable.glass_row)
                    minimumHeight = Glass.dp(activity, 48)
                    isClickable = true
                    isFocusable = true
                    contentDescription = "查看 ${release.version} 更新日志"
                }
                row.addView(TextView(activity).apply {
                    val badge = when {
                        release.version.removePrefix("v") == BuildConfig.VERSION_NAME -> " · 当前版本"
                        seen.size == 1 && !page.offline -> " · 最新发布"
                        else -> ""
                    }
                    text = release.version + badge + " ›"
                    setAppTextSize(15f)
                    setTypeface(typeface, Typeface.BOLD)
                    setTextColor(activity.getColor(R.color.on_surface))
                })
                row.addView(TextView(activity).apply {
                    text = ReleaseTime.format(release.publishedAt)
                    setAppTextSize(12f)
                    setTextColor(activity.getColor(R.color.on_surface_muted))
                })
                row.setOnDialogClickListener {
                    if (details?.isShowing == true) return@setOnDialogClickListener
                    it.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                    details = GlassDialog.show(activity, "${release.version} 更新日志",
                        message = "发布时间：${ReleaseTime.format(release.publishedAt)}",
                        content = ReleaseMarkdown.create(activity, release.notes).apply {
                            minimumWidth = content.minimumWidth
                        }, negative = null, maxHeightRatio = .248f, fixedHeight = true)
                }
                AnchoredTouch.install(row, cornerDp = 14)
                rows.addView(row, LinearLayout.LayoutParams(-1, -2).apply { topMargin = Glass.dp(activity, 8) })
            }
            nextPage = page.nextPage
            status.text = when {
                page.offline -> "暂未刷新 · 显示已有日志"
                nextPage != null -> "正在加载全部版本…（已加载 ${seen.size} 个）"
                seen.isEmpty() -> "暂无更新日志"
                else -> "共 ${seen.size} 个版本 · 点选查看更新说明"
            }
            status.setTextColor(activity.getColor(R.color.on_surface_muted))
            retry.visibility = if (page.offline) View.VISIBLE else View.GONE
        }

        fun loadRemaining(refreshFirstPage: Boolean = false) {
            val page = if (refreshFirstPage) 1 else nextPage ?: return
            if (busy || closed.get()) return
            busy = true
            retry.visibility = View.GONE
            status.text = if (refreshFirstPage) "正在刷新更新日志…" else "正在加载全部版本…（已加载 ${seen.size} 个）"
            status.setTextColor(activity.getColor(R.color.on_surface_muted))
            io.execute {
                if (closed.get()) return@execute
                val result = runCatching { loadPage(page) }
                activity.runOnUiThread {
                    busy = false
                    if (!alive()) return@runOnUiThread
                    result.onSuccess {
                        if (refreshFirstPage && !it.offline) {
                            seen.clear()
                            rows.removeAllViews()
                        }
                        append(it)
                        if (!it.offline) loadRemaining()
                    }.onFailure {
                        status.text = "加载失败，已加载的版本仍可查看"
                        status.setTextColor(activity.getColor(R.color.countdown_next))
                        retry.visibility = View.VISIBLE
                    }
                }
            }
        }
        fun loadFirst() {
            if (busy || !alive()) return
            busy = true
            var started: Long? = null
            directory.visibility = View.GONE; loading.visibility = View.VISIBLE; loading.alpha = 1f
            stopLoadingDraw()
            loadingDraw = ViewTreeObserver.OnPreDrawListener {
                if (alive() && loading.isShown && generateSequence<View>(loading) { it.parent as? View }.all { it.alpha > 0f }) {
                    started = SystemClock.uptimeMillis()
                    stopLoadingDraw()
                    pendingFirst?.let { handler.postDelayed(it, MIN_LOADING_MILLIS) }
                }
                true
            }.also { loading.viewTreeObserver.addOnPreDrawListener(it) }
            io.execute {
                if (closed.get()) return@execute
                val result = runCatching { loadPage(1) }
                activity.runOnUiThread {
                    if (!alive()) return@runOnUiThread
                    val delivery = Runnable {
                        pendingFirst = null
                        if (!alive() || !GlassDialog.canInteract(content)) return@Runnable
                        busy = false
                        result.onSuccess(::append).onFailure {
                            status.text = "暂时无法获取更新日志，请重试"
                            status.setTextColor(activity.getColor(R.color.countdown_next))
                            retry.visibility = View.VISIBLE
                        }
                        var swapped = false
                        fun swap() {
                            if (swapped) return
                            swapped = true
                            loading.visibility = View.GONE
                            directory.visibility = View.VISIBLE
                        }
                        fun finishReveal() {
                            swap(); directory.alpha = 1f
                            if (result.isSuccess) loadRemaining()
                        }
                        if (!ValueAnimator.areAnimatorsEnabled()) finishReveal() else {
                            transition = ValueAnimator.ofFloat(0f, 1f).apply {
                                duration = 240L
                                addUpdateListener { animation ->
                                    if (!alive()) return@addUpdateListener
                                    val fraction = animation.animatedValue as Float
                                    if (fraction < .35f) loading.alpha = 1f - fraction / .35f
                                    else {
                                        directory.alpha = (fraction - .35f) / .65f
                                        swap()
                                    }
                                }
                                addListener(object : AnimatorListenerAdapter() {
                                    override fun onAnimationEnd(animation: Animator) {
                                        if (transition === animation) {
                                            transition = null
                                            if (alive()) finishReveal()
                                        }
                                    }
                                })
                                start()
                            }
                        }
                    }
                    pendingFirst = delivery
                    started?.let { handler.postDelayed(delivery,
                        (MIN_LOADING_MILLIS - (SystemClock.uptimeMillis() - it)).coerceAtLeast(0L)) }
                }
            }
        }
        retry.setOnDialogClickListener {
            when {
                showingOfflineNotes -> loadRemaining(refreshFirstPage = true)
                seen.isEmpty() -> loadFirst()
                else -> loadRemaining()
            }
        }
        first?.let(::append)
        dialog = GlassDialog.show(activity, "更新日志", content = content, origin = origin, negative = null,
            fixedHeight = true, onDismissed = {
                closed.set(true)
                stopLoadingDraw()
                pendingFirst?.let(handler::removeCallbacks); pendingFirst = null
                val running = transition; transition = null; running?.cancel()
                loading.visibility = View.GONE
                details?.dismiss(); onDismissed()
            })
        if (!dialog.isShowing) onDismissed()
        else if (first == null) loadFirst() else loadRemaining()
        return dialog
    }
}
