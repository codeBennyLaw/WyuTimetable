package cn.wyu.timetable.ui.agenda

import android.app.Activity
import android.app.Dialog
import android.animation.ValueAnimator
import android.transition.ChangeBounds
import android.transition.Fade
import android.transition.TransitionManager
import android.transition.TransitionSet
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.TimePicker
import android.widget.Toast
import cn.wyu.timetable.AppCore
import cn.wyu.timetable.R
import cn.wyu.timetable.data.ManualAgenda
import cn.wyu.timetable.ui.AgendaBadge
import cn.wyu.timetable.ui.AnchoredTouch
import cn.wyu.timetable.ui.dialog.CalendarDatePicker
import cn.wyu.timetable.ui.dialog.DialogOrigin
import cn.wyu.timetable.ui.Glass
import cn.wyu.timetable.ui.dialog.GlassDialog
import cn.wyu.timetable.ui.WrappingRow
import cn.wyu.timetable.ui.Widgets
import cn.wyu.timetable.ui.dialog.setOnDialogClickListener
import cn.wyu.timetable.ui.setAppTextSize
import cn.wyu.timetable.ui.feedback.localWriteFailure
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import cn.wyu.timetable.concurrent.AppExecutors

/** 自建日程表单：日期、名称、时间段、地点和标签。 */
object AgendaEditDialog {
    private val io = AppExecutors.single("agenda-write")
    private val timeFormat = DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT)

    fun show(activity: Activity, selectedDate: LocalDate, existing: ManualAgenda? = null,
        origin: DialogOrigin? = DialogOrigin.current, onSaved: (ManualAgenda?) -> Unit): Dialog {
        val form = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
        }
        fun label(value: String, host: LinearLayout = form) = TextView(activity).apply {
            text = value; setAppTextSize(13f)
            setTextColor(activity.getColor(R.color.on_surface_muted))
            setPadding(0, Glass.dp(activity, 8), 0, Glass.dp(activity, 4))
        }.also(host::addView)
        fun field(caption: String, value: String, host: LinearLayout = form): EditText {
            label(caption, host)
            return EditText(activity).apply {
                setSingleLine(true); setText(value); Widgets.styleField(this)
                contentDescription = caption
            }.also(host::addView)
        }
        var date = existing?.date?.let(LocalDate::parse) ?: selectedDate
        label("日期")
        val dateButton = TextView(activity).apply {
            minHeight = Glass.dp(activity, 48); gravity = Gravity.CENTER_VERTICAL
            setAppTextSize(15f); setTextColor(activity.getColor(R.color.accent))
            setPadding(Glass.dp(activity, 14), Glass.dp(activity, 10), Glass.dp(activity, 14), Glass.dp(activity, 10))
            setBackgroundResource(R.drawable.glass_button)
            text = date.toString()
            contentDescription = "选择日期"
            AnchoredTouch.install(this, cornerDp = 24)
        }
        form.addView(dateButton)
        dateButton.setOnDialogClickListener {
            val picker = CalendarDatePicker(activity, date)
            GlassDialog.show(activity, "选择日期", content = picker, positive = "确定", onPositive = {
                date = picker.selectedDate
                dateButton.text = date.toString()
            }, maxHeightRatio = 0.92f)
        }
        val name = field("日程名称", existing?.title.orEmpty())
        var selectedTags = cn.wyu.timetable.data.AgendaTags.initialSelection(existing)
        val times = LinearLayout(activity).apply {
            isBaselineAligned = false
            clipChildren = false
            clipToPadding = false
        }
        var timeDialog: Dialog? = null
        fun timeField(caption: String, value: String): Button {
            val column = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                clipChildren = false
                clipToPadding = false
            }
            label(caption, column)
            val input = Button(activity).apply {
                Widgets.styleButton(this)
                minHeight = Glass.dp(activity, 48)
                setAppTextSize(17f)
                setSingleLine()
                text = LocalTime.parse(value).format(timeFormat)
                contentDescription = caption
                androidx.core.view.ViewCompat.setStateDescription(this, text)
                setOnDialogClickListener {
                    if (timeDialog?.isShowing == true) return@setOnDialogClickListener
                    performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY)
                    activity.getSystemService(InputMethodManager::class.java)
                        .hideSoftInputFromWindow(windowToken, 0)
                    val initial = LocalTime.parse(text.toString())
                    val pickerContext = ContextThemeWrapper(activity, R.style.AgendaTimePickerTheme)
                    val picker = TimePicker(pickerContext, null, 0, R.style.AgendaTimePicker).apply {
                        setIs24HourView(true)
                        hour = initial.hour
                        minute = initial.minute
                        // 初始化完成后再监听；只在实际切换刻度时反馈，滑动惯性也保持逐格轻触感。
                        setOnTimeChangedListener { view, _, _ ->
                            view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        }
                        // 首次打开不唤起键盘；仍可点数字直接输入。
                        isFocusableInTouchMode = true
                        requestFocus()
                    }
                    timeDialog = GlassDialog.show(activity, "选择$caption",
                        message = "上下滑动选择小时和分钟", content = picker,
                        positive = "确定", onPositive = {
                            // 提交滚轮中尚未失焦的数字输入，再读取最终值。
                            picker.clearFocus()
                            text = LocalTime.of(picker.hour, picker.minute).format(timeFormat)
                            androidx.core.view.ViewCompat.setStateDescription(this, text)
                        }, maxHeightRatio = 0.92f,
                        onDismissed = { timeDialog = null })
                }
            }
            column.addView(input, LinearLayout.LayoutParams(-1, -2))
            times.addView(column, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                if (times.childCount > 0) marginStart = Glass.dp(activity, 8)
            })
            return input
        }
        val startInput = timeField("开始时间", existing?.startTime ?: "09:00")
        val endInput = timeField("结束时间", existing?.endTime ?: "10:00")
        form.addView(times)
        val place = field("地点（可选）", existing?.location.orEmpty())
        label("标签")
        val tagChips = WrappingRow(activity).apply { clipChildren = false; clipToPadding = false }
        form.addView(tagChips)
        lateinit var openTags: () -> Unit
        fun refreshTags() {
            if (tagChips.isLaidOut && tagChips.isShown && ValueAnimator.areAnimatorsEnabled()) {
                TransitionManager.beginDelayedTransition(tagChips, TransitionSet()
                    .addTransition(ChangeBounds())
                    .addTransition(Fade())
                    .setDuration(cn.wyu.timetable.ui.MotionTiming.duration(180)))
            }
            tagChips.removeAllViews()
            val tones = AgendaBadge.colors(activity, selectedTags)
            selectedTags.forEach { tag ->
                tagChips.addView(AgendaTagChip(activity, tag, tones.getValue(tag),
                    checkable = false, onSelect = { openTags() }))
            }
            if (selectedTags.isEmpty()) {
                tagChips.addView(AgendaTagChip(activity, "＋", activity.getColor(R.color.accent),
                    checkable = false, textSizeSp = 18f, onSelect = { openTags() }).apply {
                    contentDescription = "添加日程标签"
                })
            }
        }
        val error = TextView(activity).apply {
            setAppTextSize(13f)
            setTextColor(activity.getColor(R.color.countdown_next))
            visibility = View.GONE
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        form.addView(error)
        openTags = {
            AgendaTagPicker.show(activity, io, { selectedTags }) { tags ->
                val previousConflict = cn.wyu.timetable.data.AgendaTags.validationError(selectedTags)
                selectedTags = tags
                refreshTags()
                if (previousConflict != null && error.text.toString() == previousConflict) {
                    updateInlineFeedback(form, error, "")
                }
            }
        }
        refreshTags()
        var dialog: Dialog? = null
        var saving = false
        fun submit(task: ManualAgenda?, deleteId: Long? = null) {
            if (saving) return; saving = true
            io.execute {
                val result = runCatching {
                    if (deleteId != null) {
                        AppCore.agendaTasks.delete(deleteId)
                        null
                    } else {
                        checkNotNull(task).let { it.copy(id = AppCore.agendaTasks.save(it)) }
                    }
                }
                activity.runOnUiThread {
                    saving = false
                    if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                    if (result.isSuccess) { dialog?.let(GlassDialog::dismiss); onSaved(result.getOrThrow()) }
                    else {
                        val fallback = if (deleteId == null) "日程保存失败" else "日程删除失败"
                        Toast.makeText(activity, localWriteFailure(result.exceptionOrNull(), fallback), Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }
        dialog = GlassDialog.show(activity, if (existing == null) "新增日程" else "编辑日程",
            content = form, origin = origin, dismissOnOutside = false,
            positive = "保存", dismissOnPositive = false, onPositive = {
                val task = ManualAgenda(existing?.id ?: 0, name.text.toString().trim(), date.toString(),
                    startInput.text.toString(), endInput.text.toString(), place.text.toString().trim(),
                    notes = existing?.notes.orEmpty(), tags = selectedTags)
                (task.validationError() ?: cn.wyu.timetable.data.AgendaTags.validationError(selectedTags))?.let {
                    updateInlineFeedback(form, error, it)
                    error.post { error.requestRectangleOnScreen(android.graphics.Rect(0, 0, error.width, error.height)) }
                }
                    ?: submit(task)
            }, neutral = if (existing == null) null else "删除日程",
            neutralColor = R.color.countdown_next, dismissOnNeutral = false, onNeutral = {
                GlassDialog.show(activity, "删除日程？", message = "确认删除“${existing?.title}”？删除后无法恢复。", positive = "删除日程",
                    positiveColor = R.color.countdown_next, dismissOnOutside = false,
                    onPositive = { submit(null, existing!!.id) })
            })
        return requireNotNull(dialog)
    }
}
