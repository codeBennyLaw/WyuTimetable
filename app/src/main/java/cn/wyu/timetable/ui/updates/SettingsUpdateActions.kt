package cn.wyu.timetable.ui.updates

import android.app.Activity
import android.content.Context
import android.view.View
import cn.wyu.timetable.BuildConfig
import cn.wyu.timetable.ui.dialog.DialogOrigin
import cn.wyu.timetable.ui.dialog.GlassDialog
import cn.wyu.timetable.ui.feedback.RefreshFeedback
import cn.wyu.timetable.update.ReleaseUpdates
import cn.wyu.timetable.update.UpdateDownloads
import java.time.Instant
import java.util.concurrent.Executor

/** 处理设置页底部的版本检查与更新日志，结果在原窗口展示。 */
internal class SettingsUpdateActions(
    private val host: View,
    private val io: Executor,
    private val feedback: () -> RefreshFeedback,
    private val readReleaseNotes: (Int) -> ReleaseUpdates.NotesPage,
    private val checkRelease: (Context) -> ReleaseUpdates.Check = ReleaseUpdates::check
) {
    private val activity get() = host.context as Activity
    private val closing get() = activity.isFinishing || activity.isDestroyed
    private var checkingUpdate = false
    private var loadingReleaseNotes = false
    private val checkingFeedback = Runnable {
        if (checkingUpdate && !closing) feedback().show("正在检查更新", true)
    }

    fun checkUpdates(button: View) {
        val origin = DialogOrigin.current
        if (UpdatePrompt.showDownloading(activity) || checkingUpdate) return
        if (BuildConfig.DEBUG) {
            checkingUpdate = true
            showSimulation(origin)
            return
        }
        checkRemoteUpdates(button, origin)
    }

    internal fun checkRemoteUpdates(button: View, origin: DialogOrigin? = null) {
        if (checkingUpdate || closing) return
        checkingUpdate = true
        button.isEnabled = false
        host.postDelayed(checkingFeedback, 350L)
        fun finish(result: ReleaseUpdates.Check) {
            host.removeCallbacks(checkingFeedback)
            fun show() {
                checkingUpdate = false
                button.isEnabled = true
                if (!closing) showResult(result, origin)
            }
            if (!closing && result is ReleaseUpdates.Check.Available) feedback().dismissProgress(::show) else show()
        }
        try {
            io.execute {
                val result = runCatching { checkRelease(activity.applicationContext) }
                    .getOrElse { ReleaseUpdates.Check.Failed(ReleaseUpdates.checkFailure(it)) }
                host.post { finish(result) }
            }
        } catch (_: java.util.concurrent.RejectedExecutionException) {
            finish(ReleaseUpdates.Check.Failed(ReleaseUpdates.CheckFailure.OTHER))
        }
    }

    fun showReleaseNotes(button: View) {
        if (closing || loadingReleaseNotes) return
        loadingReleaseNotes = true
        button.isEnabled = false
        ReleaseNotesDialog.showLoading(activity, io, origin = DialogOrigin.current,
            onDismissed = {
                loadingReleaseNotes = false
                button.isEnabled = true
            }, loadPage = readReleaseNotes)
    }

    private fun showSimulation(origin: DialogOrigin?) {
        var selected: ReleaseUpdates.Check? = null
        GlassDialog.show(activity, "检查更新", message = "选择要模拟的检查结果",
            positive = "模拟有更新", onPositive = { selected = ReleaseUpdates.Check.Available(simulatedUpdate()) },
            negative = "模拟无更新", onNegative = { selected = ReleaseUpdates.Check.Current },
            onDismissed = {
                checkingUpdate = false
                if (!closing) selected?.let { showResult(it, origin) }
            })
    }

    private fun simulatedUpdate(): ReleaseUpdates.Update {
        val next = BuildConfig.VERSION_NAME.split('.').toMutableList().apply {
            this[lastIndex] = (last().toInt() + 1).toString()
        }.joinToString(".")
        val notes = """
            ## 更新说明

            - **更新内容**与更新日志使用相同的 Markdown 排版。
            - 支持标题、列表、`行内代码`和可点击链接。

            [查看项目说明](${ReleaseUpdates.REPOSITORY})
        """.trimIndent()
        return ReleaseUpdates.Update(next, notes, 0L, 0L, "", Instant.now())
    }

    private fun showResult(result: ReleaseUpdates.Check, origin: DialogOrigin?) {
        when (result) {
            is ReleaseUpdates.Check.Available -> UpdatePrompt.show(activity, result.update, origin = origin) {
                UpdateDownloads.start(host.context, result.update)
            }
            ReleaseUpdates.Check.Current -> feedback().show("当前已是最新版本", false)
            is ReleaseUpdates.Check.Failed -> feedback().show(result.reason.label, busy = false, success = false,
                warning = result.reason.isWarning)
        }
    }
}
