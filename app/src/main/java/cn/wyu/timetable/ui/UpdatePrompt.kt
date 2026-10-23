package cn.wyu.timetable.ui

import android.app.Activity
import android.widget.Toast
import cn.wyu.timetable.update.ReleaseUpdates
import cn.wyu.timetable.update.UpdateDownloads

/** 启动检查与手动检查共用同一份更新信息。 */
object UpdatePrompt {
    private var downloadingToast: Toast? = null

    fun show(activity: Activity, update: ReleaseUpdates.Update, origin: DialogOrigin? = DialogOrigin.current, onDownload: () -> Unit) {
        // 检查结果异步返回时，下载可能已经从另一入口开始。
        if (showDownloading(activity)) return
        var downloadRequested = false
        val published = ReleaseTime.format(update.publishedAt)
        // 与更新日志详情使用同一份完整 Markdown，不按版本号裁掉正文开头。
        val notes = ReleaseMarkdown.create(activity, update.notes, "可以下载新版本了。")
        GlassDialog.show(
            activity, "发现新版本", origin = origin,
            message = "最新版本：${update.version}\n发布时间：$published",
            content = notes,
            positive = "下载更新", onPositive = { downloadRequested = true }, negative = "稍后",
            onDismissed = {
                // 弹窗显示期间及退出动画中，仍需以当前任务状态为准。
                if (downloadRequested && !activity.isFinishing && !activity.isDestroyed &&
                    !showDownloading(activity)) onDownload()
            }
        )
    }

    fun showDownloading(activity: Activity): Boolean {
        val state = UpdateDownloads.state
        if (state.stage != UpdateDownloads.Stage.DOWNLOADING) return false
        val version = state.update?.version?.let { " $it" }.orEmpty()
        downloadingToast?.cancel()
        downloadingToast = Toast.makeText(activity.applicationContext,
            "正在下载更新$version（${state.progress}%），可在底部查看进度", Toast.LENGTH_SHORT).apply { show() }
        return true
    }
}
