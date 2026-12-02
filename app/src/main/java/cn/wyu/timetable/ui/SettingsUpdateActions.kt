package cn.wyu.timetable.ui

import android.app.Activity
import android.app.Dialog
import android.text.InputType
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import cn.wyu.timetable.BuildConfig
import cn.wyu.timetable.update.ReleaseUpdates
import cn.wyu.timetable.update.UpdateDownloads
import cn.wyu.timetable.update.UpdateCredentials
import java.time.Instant
import java.util.concurrent.Executor

/** 处理设置页底部的版本检查与更新日志，结果在原窗口展示。 */
internal class SettingsUpdateActions(
    private val host: View,
    private val io: Executor,
    private val feedback: () -> RefreshFeedback,
    private val readReleaseNotes: (Int) -> ReleaseUpdates.NotesPage
) {
    private val activity get() = host.context as Activity
    private val closing get() = activity.isFinishing || activity.isDestroyed
    private var checkingUpdate = false
    private var loadingReleaseNotes = false

    fun showCredentials() {
        if (closing) return
        val fields = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        fun field(name: String): EditText {
            val input = EditText(activity).apply {
                id = View.generateViewId()
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
                isSingleLine = true
                imeOptions = EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
                importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
                isSaveEnabled = false
                textSize = 15f
                minHeight = Glass.dp(context, 48)
                Widgets.styleField(this)
            }
            fields.addView(TextView(activity).apply {
                text = name
                labelFor = input.id
                setPadding(0, Glass.dp(context, 8), 0, Glass.dp(context, 4))
                setTextColor(activity.getColor(cn.wyu.timetable.R.color.on_surface))
            })
            fields.addView(input)
            return input
        }
        val github = field("GitHub 密钥")
        val gitee = field("Gitee 密钥")
        var saving = false
        lateinit var dialog: Dialog
        dialog = GlassDialog.show(activity, "更新源密钥", message = "可配置一个或两个来源。留空保留原有密钥。",
            content = fields, positive = "保存", dismissOnPositive = false, onPositive = save@{
                if (saving) return@save
                val values = mapOf(ReleaseUpdates.Source.GITHUB to github.text.toString(),
                    ReleaseUpdates.Source.GITEE to gitee.text.toString())
                if (values.values.all(String::isBlank)) {
                    github.error = "请填写至少一个更新源的密钥"
                    return@save
                }
                saving = true
                io.execute {
                    val ok = runCatching { UpdateCredentials(activity.applicationContext).save(values) }.getOrDefault(false)
                    if (ok) ReleaseUpdates.credentialsChanged()
                    host.post {
                        saving = false
                        if (!dialog.isShowing || closing) return@post
                        if (ok) {
                            GlassDialog.dismiss(dialog)
                            feedback().show("更新源密钥已保存", false)
                        } else github.error = "保存失败，请检查输入后重试"
                    }
                }
            }, onDismissed = { github.text.clear(); gitee.text.clear() })
    }

    fun checkUpdates(button: View) {
        val origin = DialogOrigin.current
        if (UpdatePrompt.showDownloading(activity) || checkingUpdate) return
        checkingUpdate = true
        if (BuildConfig.DEBUG) {
            showSimulation(origin)
            return
        }

        button.isEnabled = false
        io.execute {
            val result = ReleaseUpdates.check(activity.applicationContext)
            host.post {
                checkingUpdate = false
                button.isEnabled = true
                if (!closing) showResult(result, origin)
            }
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
            ReleaseUpdates.Check.Failed -> feedback().show("暂时无法检查更新，请稍后重试", false, false, "暂时无法检查更新")
        }
    }
}
