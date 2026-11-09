package cn.wyu.timetable.ui

import android.animation.ValueAnimator
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.net.Uri
import android.view.Gravity
import android.widget.Toast
import cn.wyu.timetable.update.UpdateDownloads
import cn.wyu.timetable.update.ReleaseUpdates
import java.util.concurrent.atomic.AtomicBoolean
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Typeface
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.view.doOnLayout
import androidx.core.view.doOnPreDraw
import cn.wyu.timetable.AppCore
import cn.wyu.timetable.BuildConfig
import cn.wyu.timetable.R
import cn.wyu.timetable.auth.CaptchaState
import cn.wyu.timetable.auth.LoginOutcome
import cn.wyu.timetable.data.PrefsRepository
import cn.wyu.timetable.reminder.LiveNotificationManager
import cn.wyu.timetable.sync.SyncEngine
import cn.wyu.timetable.sync.SemesterSyncSummary
import java.text.DateFormat
import java.util.Date
import java.util.concurrent.Executors

/** 设置页：登录、课表、提醒、外观和数据。 */
class SettingsPage(context: Context) : AppScrollView(context) {
    private val surfaceOpacity = SurfaceOpacity()
    init { setWillNotDraw(false) }
    override fun onSetAlpha(alpha: Int): Boolean = surfaceOpacity.set(alpha)
    override fun draw(canvas: Canvas) = surfaceOpacity.draw(this, canvas) { super.draw(it) }

    var onSwitchToTimetable: (() -> Unit)? = null
    var onDataChanged: (() -> Unit)? = null
    var requestNotificationPermission: ((onGranted: () -> Unit) -> Unit)? = null
    var onNotificationTest: ((live: Boolean) -> Unit)? = null

/** 配置切换和过渡动画由 MainActivity 统一处理。 */
    var onThemeChanged: ((String) -> Unit)? = null
    var onFontSizeChanged: (() -> Unit)? = null
    var onExportData: (() -> Unit)? = null
    var onImportData: (() -> Unit)? = null
    @Volatile private var syncDialogOrigin: DialogOrigin? = null

    internal fun takeSyncDialogOrigin(): DialogOrigin? = syncDialogOrigin.also { syncDialogOrigin = null }

    private fun startSync(origin: DialogOrigin?, action: () -> Boolean): Boolean {
        val previous = syncDialogOrigin
        syncDialogOrigin = origin
        if (action()) return true
        syncDialogOrigin = previous
        return false
    }
    private val themePalette = ThemePalette(context)
    private val cards = mutableListOf<LinearLayout>()
    private var themeFrame: Triple<Float, Boolean, Boolean>? = null
    private val fontSizeLabel = TextView(context).apply { textSize = 13f }
    private val fontSizePreview = TextView(context).apply {
        text = "课表与日程，按自己的习惯阅读"
        textSize = 16f
    }
    private var fontPreviewAnimator: ValueAnimator? = null
    private var fontResizeAnchor: Int? = null
    private var fontResizeGeneration = 0
    private var systemTopInset = 0
    private val fontSliderLocation = IntArray(2)
    private val appearanceDivider = View(context).apply {
        setBackgroundColor(ContextCompat.getColor(context, R.color.grid_line))
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }
    private val fontSizeSlider = GlassSeekBar(context).apply {
        max = (PrefsRepository.MAX_FONT_PERCENT - PrefsRepository.MIN_FONT_PERCENT) / PrefsRepository.FONT_PERCENT_STEP
        contentDescription = "应用字号"
        progress = (AppCore.prefs.appFontPercent - PrefsRepository.MIN_FONT_PERCENT) / PrefsRepository.FONT_PERCENT_STEP
    }

    private val io = Executors.newSingleThreadExecutor()
    private val releaseIo = Executors.newFixedThreadPool(2)
    private val checkingUpdate = AtomicBoolean(false)
    private val loadingReleaseNotes = AtomicBoolean(false)
    private val versionFooter = TextView(context).apply {
        text = "版本 ${BuildConfig.VERSION_NAME}"
        textSize = 13f
        gravity = Gravity.CENTER
        setTextColor(ContextCompat.getColor(context, R.color.on_surface_muted))
    }
    private val checkUpdatesButton = TextView(context).apply {
        text = "检查更新"
        textSize = 13f
        gravity = Gravity.CENTER
        setTextColor(ContextCompat.getColor(context, R.color.accent))
        isClickable = true
        isFocusable = true
        contentDescription = "检查更新"
        setOnDialogClickListener { checkUpdates() }
    }
    private val releaseNotesButton = TextView(context).apply {
        text = "更新日志"
        textSize = 13f
        gravity = Gravity.CENTER
        setTextColor(ContextCompat.getColor(context, R.color.accent))
        isClickable = true
        isFocusable = true
        contentDescription = "更新日志"
        setOnDialogClickListener { showReleaseNotes() }
    }
    private val githubMark = ImageView(context).apply {
        setImageResource(R.drawable.ic_github_mark)
        imageTintList = ColorStateList.valueOf(ContextCompat.getColor(context, R.color.on_surface_muted))
        contentDescription = null
    }

    private val rebuildGeneration = java.util.concurrent.atomic.AtomicInteger()
    private val column = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(Glass.dp(context, 16), Glass.dp(context, 12), Glass.dp(context, 16), Glass.dp(context, 96))
    }
    private val initialReveal = InitialContentReveal(column)
    private val status = TextView(context).apply {
        textSize = 13f
        setTextColor(ContextCompat.getColor(context, R.color.on_surface_muted))
    }
    private val loginHint = TextView(context).apply {
        text = "请使用“统一认证登录”的账号与密码"
        textSize = 13f
        setTextColor(ContextCompat.getColor(context, R.color.on_surface_muted))
    }
    private val username = EditText(context).apply { hint = "学号"; textSize = 15f }
    private val password = EditText(context).apply {
        hint = "密码"; textSize = 15f; inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
    }
    private val captchaRow = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL; visibility = View.GONE
    }
    private val captchaImage = ImageView(context).apply {
        layoutParams = LinearLayout.LayoutParams(Glass.dp(context, 110), Glass.dp(context, 44))
    }
    private val captchaInput = EditText(context).apply { hint = "验证码"; textSize = 15f }
    private val loginButton = Button(context).apply { text = "登录" }
    private val logoutButton = Button(context).apply { text = "退出登录"; visibility = View.GONE }
    private val semesterBox = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    private val refreshAllButton = Button(context).apply { text = "全部刷新"; textSize = 13f }
    private val semesterStatus = TextView(context).apply {
        textSize = 13f
        visibility = View.GONE
        setTextColor(ContextCompat.getColor(context, R.color.on_surface_muted))
        accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
    }
    private val semesterRefreshButtons = mutableListOf<Button>()
    private var hasListedSemesters = false
    private val reminderEnabled = GlassSwitch(context, "上课提醒")
    private val reminderSlider = GlassSeekBar(context).apply { max = 50 }
    private val reminderLabel = TextView(context).apply { textSize = 13f }
    private val examReminderEnabled = GlassSwitch(context, "考试提醒")
    private val examReminderSlider = GlassSeekBar(context).apply { max = PrefsRepository.MAX_LEAD - PrefsRepository.MIN_LEAD }
    private val examReminderLabel = TextView(context).apply { textSize = 13f }
    private val liveEnabled = GlassSwitch(context, "上课提醒")
    private val liveEndEnabled = GlassSwitch(context, "下课提醒")
    private val examEnabled = GlassSwitch(context, "考试提醒")
    private val examLeadLabel = TextView(context).apply { textSize = 13f }
    private val examLeadSlider = GlassSeekBar(context).apply {
        max = PrefsRepository.MAX_LEAD - PrefsRepository.MIN_LEAD
    }
    private val examDurationLabel = TextView(context).apply { textSize = 13f }
    private val examDurationSlider = GlassSeekBar(context).apply { max = 1 }
    private val liveLeadLabel = TextView(context).apply { textSize = 13f }
    private val liveLeadSlider = GlassSeekBar(context).apply {
        max = PrefsRepository.MAX_LEAD - PrefsRepository.MIN_LEAD
    }
    private val liveDurationLabel = TextView(context).apply { textSize = 13f }
    private val liveDurationSlider = GlassSeekBar(context).apply { max = 1 }
    private val liveCapability = TextView(context).apply {
        textSize = 13f
        setTextColor(ContextCompat.getColor(context, R.color.on_surface_muted))
    }
    private val exactAlarmButton = Button(context).apply {
        text = "开启准点提醒权限"
        textSize = 13f
        visibility = View.GONE
    }
    private val restoreLiveButton = Button(context).apply {
        text = "恢复本节课胶囊"
        textSize = 13f
    }
    private val promotedSettingsButton = Button(context).apply {
        text = "开启状态栏胶囊权限"
        textSize = 13f
        visibility = View.GONE
    }
    private val notificationSettingsButton = Button(context).apply {
        text = "打开系统通知设置"
        textSize = 13f
        visibility = View.GONE
    }
    private var pendingCaptcha: CaptchaState? = null

    init {
        background = null
        foreground = null
        isFocusableInTouchMode = true
        descendantFocusability = ViewGroup.FOCUS_BEFORE_DESCENDANTS
        addView(column)
        card("登录教务系统") { card ->
            card.addView(loginHint)
            card.addView(username)
            card.addView(password)
            captchaRow.addView(captchaImage)
            captchaRow.addView(captchaInput, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = Glass.dp(context, 8)
            })
            card.addView(captchaRow)
        // 两个选项并列显示，避免被误解为流程步骤。
            val actions = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
            actions.addView(loginButton, LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            actions.addView(logoutButton, LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = Glass.dp(context, 8)
            })
            card.addView(actions)
            card.addView(status, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = Glass.dp(context, 6)
            })
        }
        card("学期课表") { card ->
            val title = card.getChildAt(0)
            card.removeView(title)
            val heading = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = android.view.Gravity.CENTER_VERTICAL
            }
            heading.addView(title, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            heading.addView(refreshAllButton, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
            card.addView(heading)
            card.addView(semesterStatus)
            card.addView(semesterBox)
            refreshAllButton.setOnDialogClickListener {
                if (AppCore.syncEngine.isRunning) return@setOnDialogClickListener
                val origin = DialogOrigin.current
                refreshAllButton.isEnabled = false
                showSemesterStatus("正在扫描可用学期…")
                io.execute {
                    val result = runCatching {
                        // 先重新发现学期，避免漏掉本地还没有记录的课表。
                        AppCore.syncEngine.discoverSemesters()
                    }
                    post {
                        if (isFinishingContext()) return@post
                        val semesters = result.getOrNull()?.filter { it.hasData || it.courseCount > 0 }
                            ?: emptyList()
                        if (result.isFailure) {
                            showSemesterStatus("扫描学期失败：${result.exceptionOrNull()?.message ?: "请检查登录状态"}")
                        } else if (startSync(origin) { AppCore.syncEngine.syncAllSemesters(semesters,
                                replaceLocal = true, refreshExams = true) }) {
                            showSemesterStatus("已发现 ${semesters.size} 个学期，准备覆盖刷新…")
                        } else {
                            showSemesterStatus("没有可刷新的学期")
                        }
                        updateSyncControls()
                    }
                }
            }
        }
        collapsibleCard("系统通知", expandedByDefault = false) { content ->
            content.addView(reminderEnabled)
            content.addView(reminderLabel)
            content.addView(reminderSlider)
            content.addView(examReminderEnabled)
            content.addView(examReminderLabel)
            content.addView(examReminderSlider)
            debugTestButton("测试") { onNotificationTest?.invoke(false) }?.let(content::addView)
        }
        collapsibleCard("胶囊提示", expandedByDefault = false) { content ->
            content.addView(liveEnabled)
            content.addView(liveCapability)
            content.addView(promotedSettingsButton)
            content.addView(exactAlarmButton)
            content.addView(liveLeadLabel)
            content.addView(liveLeadSlider)
            content.addView(liveDurationLabel)
            content.addView(liveDurationSlider)
            content.addView(liveEndEnabled)
            content.addView(restoreLiveButton)
            content.addView(examEnabled)
            content.addView(examLeadLabel)
            content.addView(examLeadSlider)
            content.addView(examDurationLabel)
            content.addView(examDurationSlider)
            content.addView(notificationSettingsButton)
            debugTestButton("测试") { onNotificationTest?.invoke(true) }?.let {
                content.addView(it)
                spaceLiveAction(it)
            }
        }
        listOf(promotedSettingsButton, exactAlarmButton, notificationSettingsButton).forEach(::spaceLiveAction)
        (examEnabled.layoutParams as? LinearLayout.LayoutParams)?.let {
            it.topMargin = Glass.dp(context, 20)
            examEnabled.layoutParams = it
        }
        collapsibleCard("外观", expandedByDefault = false) { card ->
            card.addView(fontSizeLabel)
            card.addView(fontSizeSlider)
            card.addView(fontSizePreview)
            card.addView(appearanceDivider, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Glass.dp(context, 1)).apply {
                topMargin = Glass.dp(context, 16)
                bottomMargin = Glass.dp(context, 6)
            })
            val row = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
            listOf("浅色" to PrefsRepository.THEME_LIGHT, "深色" to PrefsRepository.THEME_DARK,
                "跟随系统" to PrefsRepository.THEME_SYSTEM).forEachIndexed { index, (label, mode) ->
                row.addView(Button(context).apply {
                    text = label
                    setOnClickListener {
                        if (AppCore.prefs.themeMode != mode) {
                            AppCore.prefs.themeMode = mode
                            onThemeChanged?.invoke(mode)
                        }
                    }
                }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
        // 三条之间留出间距，避免连成一条。
                    if (index > 0) marginStart = Glass.dp(context, 8)
                })
            }
            card.addView(row)
        }
        updateFontSizePreview()
        card("数据") { card ->
            val actions = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
            listOf("导入数据" to { onImportData?.invoke() }, "导出数据" to { onExportData?.invoke() })
                .forEachIndexed { index, (label, action) ->
                    actions.addView(Button(context).apply { text = label; setOnDialogClickListener {
                        // 登录框即使已滚出屏幕也可能保留焦点。打开新窗口前把焦点
                        // 交给页面，避免窗口/输入法切换重新定位到旧输入框。
                        this@SettingsPage.requestFocus()
                        action()
                    } },
                        LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                            if (index > 0) marginStart = Glass.dp(context, 8)
                        })
                }
            card.addView(actions)
        }
        fontSizeSlider.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            private var tracking = false
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                updateFontSizePreview(animate = fromUser)
                // 键盘和无障碍操作无需等候触摸松手。
                if (fromUser && !tracking) applyFontSize()
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) { tracking = true }
            override fun onStopTrackingTouch(seekBar: SeekBar?) {
                tracking = false
                applyFontSize()
            }
        })
        addFooter()
        loginButton.setOnDialogClickListener { startLogin() }
        logoutButton.setOnClickListener {
            AppCore.session.logout()
            pendingCaptcha = null
            captchaRow.visibility = View.GONE
            logoutButton.visibility = View.GONE
            status.text = "已退出登录"
            rebuildSemesters()
            onDataChanged?.invoke()
        }
        reminderEnabled.isChecked = AppCore.prefs.reminderEnabled
        reminderSlider.progress = AppCore.prefs.reminderMinutes - PrefsRepository.MIN_LEAD
        examReminderEnabled.isChecked = AppCore.prefs.examReminderEnabled
        examReminderSlider.progress = AppCore.prefs.examReminderMinutes - PrefsRepository.MIN_LEAD
        liveEnabled.isChecked = AppCore.prefs.liveNotificationEnabled
        liveEndEnabled.isChecked = AppCore.prefs.liveEndNotificationEnabled
        examEnabled.isChecked = AppCore.prefs.liveExamNotificationEnabled
        examLeadSlider.progress = AppCore.prefs.liveExamLeadMinutes - PrefsRepository.MIN_LEAD
        examDurationSlider.max = AppCore.prefs.liveExamLeadMinutes - 1
        examDurationSlider.progress = AppCore.prefs.liveExamDurationMinutes - 1
        liveLeadSlider.progress = AppCore.prefs.liveLeadMinutes - PrefsRepository.MIN_LEAD
        liveDurationSlider.max = AppCore.prefs.liveLeadMinutes - 1
        liveDurationSlider.progress = AppCore.prefs.liveDurationMinutes - 1
        updateReminderLabel()
        updateExamReminderLabel()
        updateLiveLabels()
        updateExamLabels()
        updateLiveCapability()
        promotedSettingsButton.setOnClickListener {
            LiveNotificationManager.openPromotedNotificationSettings(context)
        }
        notificationSettingsButton.setOnClickListener {
            runCatching {
                context.startActivity(android.content.Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, context.packageName))
            }.onFailure {
                android.widget.Toast.makeText(context, "请在系统应用设置中打开五邑课表的通知", android.widget.Toast.LENGTH_SHORT).show()
            }
        }
        exactAlarmButton.setOnClickListener {
            if (android.os.Build.VERSION.SDK_INT >= 31) {
                val intent = android.content.Intent(android.provider.Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,
                    android.net.Uri.parse("package:${context.packageName}"))
                runCatching { context.startActivity(intent) }
            }
        }
        restoreLiveButton.setOnClickListener {
            cn.wyu.timetable.reminder.LiveDismissReceiver.restore(context)
            onDataChanged?.invoke()
        }
        reminderSlider.setOnSeekBarChangeListener(simpleSlider { updateReminderLabel() })
        examReminderSlider.setOnSeekBarChangeListener(simpleSlider { updateExamReminderLabel() })
        // 修改提前时间时同步限制持续时长。
        liveLeadSlider.setOnSeekBarChangeListener(simpleSlider { updateLiveLabels() })
        liveDurationSlider.setOnSeekBarChangeListener(simpleSlider { updateLiveLabels() })
        examLeadSlider.setOnSeekBarChangeListener(simpleSlider { updateExamLabels() })
        examDurationSlider.setOnSeekBarChangeListener(simpleSlider { updateExamLabels() })
        updateSliderAvailability()
        reminderEnabled.setOnCheckedChangeListener { button, checked ->
            if (checked && !notificationsAllowed()) {
                button.isChecked = false
                requestNotificationPermission?.invoke { reminderEnabled.isChecked = true }
            } else {
                AppCore.prefs.reminderEnabled = checked
                updateSliderAvailability()
                onDataChanged?.invoke()
            }
        }
        examReminderEnabled.setOnCheckedChangeListener { button, checked ->
            if (checked && !notificationsAllowed()) {
                button.isChecked = false
                requestNotificationPermission?.invoke { examReminderEnabled.isChecked = true }
            } else {
                AppCore.prefs.examReminderEnabled = checked
                updateSliderAvailability()
                onDataChanged?.invoke()
            }
        }
        liveEnabled.setOnCheckedChangeListener { button, checked ->
            if (checked && !notificationsAllowed()) {
                button.isChecked = false
                requestNotificationPermission?.invoke { liveEnabled.isChecked = true }
            } else {
                AppCore.prefs.liveNotificationEnabled = checked
                updateSliderAvailability()
                onDataChanged?.invoke()
            }
        }
        liveEndEnabled.setOnCheckedChangeListener { button, checked ->
            if (checked && !notificationsAllowed()) {
                button.isChecked = false
                requestNotificationPermission?.invoke { liveEndEnabled.isChecked = true }
            } else {
                AppCore.prefs.liveEndNotificationEnabled = checked
                onDataChanged?.invoke()
            }
        }
        examEnabled.setOnCheckedChangeListener { button, checked ->
            if (checked && !notificationsAllowed()) {
                button.isChecked = false
                requestNotificationPermission?.invoke { examEnabled.isChecked = true }
            } else {
                AppCore.prefs.liveExamNotificationEnabled = checked
                updateSliderAvailability()
                onDataChanged?.invoke()
            }
        }
        AppCore.syncEngine.listener = object : SyncEngine.Listener {
            override fun onProgress(stage: String) {
                showSemesterStatus(stage)
            }
            override fun onDone(semester: String, message: String) {
                showSemesterStatus(message)
                rebuildSemesters()
                onDataChanged?.invoke()
            }
            override fun onFailed(message: String) {
                showSemesterStatus(message)
                rebuildSemesters()
            }
            override fun onReLoginNeeded(username: String) {
                status.text = "登录已失效，请重新输入密码（账号：$username）"
                showSemesterStatus("登录已失效，请重新登录后刷新")
                this@SettingsPage.username.setText(username)
                captchaRow.visibility = View.GONE
            }
            override fun onRunningChanged(running: Boolean) {
                if (!running) syncDialogOrigin = null
                updateSyncControls()
            }
            override fun onBatchDone(summary: SemesterSyncSummary) {
                showSemesterStatus(summary.message())
                rebuildSemesters()
                if (summary.succeeded.isNotEmpty()) onDataChanged?.invoke()
            }
        }
        refreshAccountState()
    }

    fun prefill(name: String) {
        username.setText(name)
        status.text = "登录已失效，请重新输入密码"
    }

    private fun selectedFontPercent() = PrefsRepository.MIN_FONT_PERCENT +
        fontSizeSlider.progress * PrefsRepository.FONT_PERCENT_STEP

    private fun updateFontSizePreview(animate: Boolean = false) {
        val percent = selectedFontPercent()
        fontSizeLabel.text = "应用字号：$percent%" + if (percent == 100) "（默认）" else ""
        val target = AppFontScale.previewSize(context, 16f, percent)
        fontPreviewAnimator?.cancel()
        fontPreviewAnimator = null
        if (!animate || !ValueAnimator.areAnimatorsEnabled()) {
            fontSizePreview.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, target)
            return
        }
        // 连续拖动从当前显示的字号接续，不回到上一档，也不累积未完成的动画。
        fontPreviewAnimator = ValueAnimator.ofFloat(fontSizePreview.textSize, target).apply {
            duration = 160L
            interpolator = android.view.animation.DecelerateInterpolator(1.4f)
            addUpdateListener {
                fontSizePreview.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, it.animatedValue as Float)
            }
            start()
        }
    }

    override fun onDetachedFromWindow() {
        fontPreviewAnimator?.cancel()
        fontPreviewAnimator = null
        super.onDetachedFromWindow()
    }

    private fun applyFontSize() {
        val percent = selectedFontPercent()
        if (AppCore.prefs.appFontPercent == percent) return
        AppCore.prefs.appFontPercent = percent
        onFontSizeChanged?.invoke()
    }

    fun isFontSizePreview(view: TextView): Boolean = view === fontSizePreview

    fun beginFontResize() {
        fontResizeGeneration++
        if (fontResizeAnchor == null && isShown) {
            fontSizeSlider.getLocationOnScreen(fontSliderLocation)
            fontResizeAnchor = fontSliderLocation[1]
        }
    }

    fun endFontResize() {
        val generation = fontResizeGeneration
        doOnPreDraw { if (fontResizeGeneration == generation) fontResizeAnchor = null }
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        super.onLayout(changed, l, t, r, b)
        fontResizeAnchor?.let { anchor ->
            fontSizeSlider.getLocationOnScreen(fontSliderLocation)
            // 抵消上方文字重排造成的位移，让用户操作的滑条留在屏幕原处。
            scrollBy(0, fontSliderLocation[1] - anchor)
        }
    }

    override fun onInterceptTouchEvent(event: android.view.MotionEvent): Boolean {
        if (event.actionMasked == android.view.MotionEvent.ACTION_DOWN) fontResizeAnchor = null
        return super.onInterceptTouchEvent(event)
    }

    fun scrollAnchor(): Pair<Int, Int> {
        val index = cards.indexOfLast { it.top <= scrollY }.coerceAtLeast(0)
        return index to (scrollY - cards[index].top)
    }

    fun restoreScrollAnchor(index: Int, offset: Int) {
        column.doOnLayout {
            // 等父滚动容器完成布局及焦点定位后，再恢复原卡片的位置。
            post { cards.getOrNull(index)?.let { scrollTo(0, it.top + offset) } }
        }
    }

    /** 重绘卡片和控件，不改变展开状态、焦点和滚动位置。 */
    fun retheme(fraction: Float, startNight: Boolean, endNight: Boolean) {
        rethemeScrollbar(themePalette.color(R.color.scrollbar_thumb, fraction, startNight, endNight))
        themeFrame = Triple(fraction, startNight, endNight)
        fun color(id: Int) = themePalette.color(id, fraction, startNight, endNight)
        cards.forEach { card ->
            val drawable = (card.background as? GradientDrawable) ?: GradientDrawable().also {
                card.background = it
            }
            drawable.cornerRadius = Glass.dp(context, 28).toFloat()
            drawable.setColor(color(R.color.surface))
            drawable.setStroke(Glass.dp(context, 1), color(R.color.grid_line))
        }
        Widgets.retheme(column, themePalette, fraction, startNight, endNight)
        appearanceDivider.setBackgroundColor(color(R.color.grid_line))
        fun colorText(view: View) {
            if (view is TextView && view !is Button && view !is EditText && view !is CheckBox) {
                view.setTextColor(color(if (view === loginHint || view === status || view === semesterStatus ||
                    view === liveCapability || view.textSize <= 13.5f) R.color.on_surface_muted
                else R.color.on_surface))
            }
            if (view is ViewGroup) for (i in 0 until view.childCount) colorText(view.getChildAt(i))
        }
        colorText(column)
        checkUpdatesButton.setTextColor(color(R.color.accent))
        releaseNotesButton.setTextColor(color(R.color.accent))
        githubMark.imageTintList = ColorStateList.valueOf(color(R.color.on_surface_muted))
        for (i in 0 until semesterBox.childCount) {
            val child = semesterBox.getChildAt(i)
            if (child !is ViewGroup) child.setBackgroundColor(color(R.color.grid_line))
        }
    }

    private fun addFooter() {
        val box = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
        }
        val versionRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        versionRow.addView(versionFooter, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, Glass.dp(context, 48)))
        fun separator() = TextView(context).apply {
            text = " · "
            textSize = 13f
            gravity = Gravity.CENTER
            setTextColor(ContextCompat.getColor(context, R.color.on_surface_muted))
            isClickable = false
        }
        versionRow.addView(separator(), LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, Glass.dp(context, 48)))
        versionRow.addView(checkUpdatesButton, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, Glass.dp(context, 48)))
        versionRow.addView(separator(), LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, Glass.dp(context, 48)))
        versionRow.addView(releaseNotesButton, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, Glass.dp(context, 48)))
        box.addView(versionRow, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, Glass.dp(context, 48)))
        val link = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            isClickable = true
            isFocusable = true
            contentDescription = "GitHub 仓库"
            setOnClickListener {
                runCatching { context.startActivity(Intent(Intent.ACTION_VIEW,
                    Uri.parse(ReleaseUpdates.REPOSITORY))) }.onFailure { toast("无法打开仓库链接") }
            }
        }
        link.addView(githubMark, LinearLayout.LayoutParams(Glass.dp(context, 20), Glass.dp(context, 20)))
        link.addView(TextView(context).apply {
            text = "GitHub 仓库 ↗"
            textSize = 13f
            setTextColor(ContextCompat.getColor(context, R.color.on_surface_muted))
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginStart = Glass.dp(context, 8) })
        box.addView(link, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
            Glass.dp(context, 48)))
        column.addView(box, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = Glass.dp(context, 8) })
    }

    /** 只有点击页脚才检查。 */
    private fun checkUpdates() {
        val origin = DialogOrigin.current
        if (UpdatePrompt.showDownloading(context as android.app.Activity)) return
        if (!checkingUpdate.compareAndSet(false, true)) return
        if (BuildConfig.DEBUG) {
            var selected: ReleaseUpdates.Check? = null
            GlassDialog.show(context as android.app.Activity, "检查更新",
                message = "选择要模拟的检查结果",
                positive = "模拟有更新", onPositive = {
                    val next = BuildConfig.VERSION_NAME.split('.').toMutableList().apply {
                        this[lastIndex] = (last().toInt() + 1).toString()
                    }.joinToString(".")
                    selected = ReleaseUpdates.Check.Available(ReleaseUpdates.Update(
                        next, """
                            ## 更新说明

                            - **更新内容**与更新日志使用相同的 Markdown 排版。
                            - 支持标题、列表、`行内代码`和可点击链接。

                            [查看项目说明](${ReleaseUpdates.REPOSITORY})
                        """.trimIndent(), 0L, 0L, "", java.time.Instant.now()
                    ))
                }, negative = "模拟无更新", onNegative = { selected = ReleaseUpdates.Check.Current },
                onDismissed = {
                    checkingUpdate.set(false)
                    if (!isFinishingContext()) selected?.let { showUpdateResult(it, origin) }
                })
            return
        }
        checkUpdatesButton.text = "正在检查…"
        checkUpdatesButton.isEnabled = false
        releaseIo.execute {
            val result = ReleaseUpdates.check()
            post {
                checkingUpdate.set(false)
                checkUpdatesButton.text = "检查更新"
                checkUpdatesButton.isEnabled = true
                if (isFinishingContext()) return@post
                showUpdateResult(result, origin)
            }
        }
    }

    private fun showUpdateResult(result: ReleaseUpdates.Check, origin: DialogOrigin?) {
        when (result) {
            is ReleaseUpdates.Check.Available -> showUpdate(result.update, origin)
            ReleaseUpdates.Check.Current -> toast("当前已是最新版本")
            ReleaseUpdates.Check.Failed -> toast("暂时无法检查更新，请稍后重试")
        }
    }

    private fun showReleaseNotes() {
        val origin = DialogOrigin.current
        if (!loadingReleaseNotes.compareAndSet(false, true)) return
        releaseNotesButton.text = "加载中…"
        releaseNotesButton.isEnabled = false
        releaseIo.execute {
            val result = runCatching { ReleaseUpdates.releaseNotes() }
            post {
                loadingReleaseNotes.set(false)
                releaseNotesButton.text = "更新日志"
                releaseNotesButton.isEnabled = true
                if (isFinishingContext()) return@post
                val releases = result.getOrNull()
                if (releases == null || (releases.notes.isEmpty() && releases.nextPage == null)) {
                    toast(if (releases == null) "暂时无法获取更新日志" else "暂无更新日志")
                    return@post
                }
                ReleaseNotesDialog.show(context as android.app.Activity, releases, releaseIo, origin = origin)
            }
        }
    }

    private fun showUpdate(update: ReleaseUpdates.Update, origin: DialogOrigin?) {
        UpdatePrompt.show(context as android.app.Activity, update, origin = origin) { downloadUpdate(update) }
    }

    fun downloadUpdate(update: ReleaseUpdates.Update) {
        UpdateDownloads.start(context, update)
    }

    private fun toast(message: String) = Toast.makeText(context, message, Toast.LENGTH_SHORT).show()

    /** 安全距离参与滚动，首屏不遮住内容，上滑后卡片可进入透明状态栏区域。 */
    fun applyTopInset(topInset: Int) {
        systemTopInset = topInset
        val top = topInset + Glass.dp(context, 12)
        if (column.paddingTop != top) {
            column.setPadding(column.paddingLeft, top, column.paddingRight, column.paddingBottom)
        }
    }

    override fun computeScrollDeltaToGetChildRectOnScreen(rect: Rect): Int =
        super.computeScrollDeltaToGetChildRectOnScreen(Rect(rect).apply { top -= systemTopInset })

    /** 为底部固定玻璃栏预留空间。 */
    fun alignWithDock(bottomInset: Int) {
        if (paddingBottom != 0) setPadding(paddingLeft, paddingTop, paddingRight, 0)
        val bottom = bottomInset + Glass.dp(context, 96)
        if (column.paddingBottom != bottom) {
            column.setPadding(column.paddingLeft, column.paddingTop, column.paddingRight, bottom)
        }
    }

    private fun card(title: String, fill: (LinearLayout) -> Unit): LinearLayout {
        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.glass_fallback)
            setPadding(Glass.dp(context, 16), Glass.dp(context, 12), Glass.dp(context, 16), Glass.dp(context, 12))
        }
        container.addView(TextView(context).apply {
            text = title; textSize = 16f
            setTextColor(ContextCompat.getColor(context, R.color.on_surface))
        })
        fill(container)
        // 统一设置卡片内控件样式。
        Widgets.applyTo(container)
        spaceOut(container)
        cards += container
        column.addView(container, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = Glass.dp(context, 12)
        })
        return container
    }

    private fun collapsibleCard(
        title: String,
        expandedByDefault: Boolean,
        fill: (LinearLayout) -> Unit
    ): LinearLayout {
        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.glass_fallback)
            setPadding(Glass.dp(context, 16), Glass.dp(context, 8), Glass.dp(context, 16), Glass.dp(context, 12))
        }
        val content = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        var expandedState = expandedByDefault
        var contentAnimator: android.animation.ValueAnimator? = null
        val chevron = ImageView(context).apply {
            setImageResource(R.drawable.glass_chevron)
            rotation = if (expandedByDefault) 180f else 0f
            contentDescription = if (expandedByDefault) "收起" else "展开"
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
            scaleType = ImageView.ScaleType.CENTER
        }
        val heading = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
            isClickable = true
            isFocusable = true
            contentDescription = "$title，${if (expandedByDefault) "已展开" else "已收起"}"
            setOnClickListener {
                expandedState = !expandedState
                contentAnimator = animateCardContent(content, chevron, expandedState, contentAnimator)
                chevron.contentDescription = if (expandedState) "收起" else "展开"
                contentDescription = "$title，${if (expandedState) "已展开" else "已收起"}"
            }
        }
        val headingTitle = TextView(context).apply {
            text = title
            textSize = 16f
            setTextColor(ContextCompat.getColor(context, R.color.on_surface))
        }
        heading.addView(headingTitle, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        heading.addView(chevron, LinearLayout.LayoutParams(Glass.dp(context, 40), Glass.dp(context, 40)))
        container.addView(heading)
        fill(content)
        // 内容区里的控件也要保留统一间距，避免“恢复本节”和“测试”贴在一起。
        spaceOut(content)
        container.addView(content)
        content.visibility = if (expandedByDefault) View.VISIBLE else View.GONE
        Widgets.applyTo(container)
        spaceOut(container)
        cards += container
        column.addView(container, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = Glass.dp(context, 12)
        })
        return container
    }

    private fun animateCardContent(
        content: View,
        chevron: ImageView,
        expanded: Boolean,
        previous: android.animation.ValueAnimator?
    ): android.animation.ValueAnimator? {
        previous?.cancel()
        chevron.animate().cancel()
        if (expanded) content.visibility = View.VISIBLE
        val currentHeight = if (content.layoutParams.height >= 0) content.height else {
            if (content.visibility == View.VISIBLE) content.height else 0
        }
        val contentParent = content.parent as? ViewGroup
        val contentWidth = (contentParent?.width ?: width) -
            (contentParent?.paddingLeft ?: paddingLeft) -
            (contentParent?.paddingRight ?: paddingRight)
        content.measure(
            View.MeasureSpec.makeMeasureSpec(contentWidth.coerceAtLeast(0), View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        )
        val targetHeight = content.measuredHeight
        val startHeight = currentHeight.takeIf { it > 0 } ?: if (expanded) 0 else targetHeight
        val endHeight = if (expanded) targetHeight else 0
        content.alpha = if (expanded) 0f else 1f
        content.scaleY = if (expanded) 0.96f else 1f
        val animator = android.animation.ValueAnimator.ofInt(startHeight, endHeight).apply {
            duration = 240L
            interpolator = android.view.animation.DecelerateInterpolator(1.35f)
            addUpdateListener { valueAnimator ->
                val height = valueAnimator.animatedValue as Int
                content.layoutParams = content.layoutParams.apply { this.height = height }
                val progress = if (targetHeight == 0) 1f else height.toFloat() / targetHeight
                content.alpha = progress
                content.scaleY = 0.96f + 0.04f * progress
            }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: android.animation.Animator) {
                    if (!expanded) content.visibility = View.GONE
                    content.layoutParams = content.layoutParams.apply {
                        height = if (expanded) ViewGroup.LayoutParams.WRAP_CONTENT else 0
                    }
                    content.alpha = 1f
                    content.scaleY = 1f
                }
            })
        }
        animator.start()
        chevron.animate().rotation(if (expanded) 180f else 0f).setDuration(220L)
            .setInterpolator(android.view.animation.DecelerateInterpolator(1.2f)).start()
        return animator
    }

    /** 统一设置卡片子项间距。 */
    private fun debugTestButton(label: String, action: () -> Unit): Button? {
        if (!BuildConfig.DEBUG) return null
        return Button(context).apply {
            text = label
            textSize = 13f
            setOnDialogClickListener { if (BuildConfig.DEBUG) action() }
        }
    }

    /** 胶囊提示里的操作按钮留够点击高度，和开关、滑条拉开间距。 */
    private fun spaceLiveAction(button: Button) {
        (button.layoutParams as? LinearLayout.LayoutParams)?.let { params ->
            params.topMargin = Glass.dp(context, 16)
            params.bottomMargin = Glass.dp(context, 8)
            button.layoutParams = params
        }
    }

    private fun spaceOut(container: LinearLayout) {
        val gap = Glass.dp(context, 10)
        for (i in 1 until container.childCount) {
            val child = container.getChildAt(i)
            val params = child.layoutParams as? LinearLayout.LayoutParams ?: continue
            if (params.topMargin < gap) {
                params.topMargin = gap
                child.layoutParams = params
            }
        }
    }

    private fun updateReminderLabel() {
        val minutes = reminderSlider.progress + PrefsRepository.MIN_LEAD
        reminderLabel.text = "上课前 $minutes 分钟提醒"
        AppCore.prefs.reminderMinutes = minutes
    }

    private fun updateExamReminderLabel() {
        val minutes = examReminderSlider.progress + PrefsRepository.MIN_LEAD
        examReminderLabel.text = "考试前 $minutes 分钟提醒"
        AppCore.prefs.examReminderMinutes = minutes
    }

    fun refreshLiveCapability() = updateLiveCapability()

    private fun updateLiveCapability() {
        val exactAllowed = android.os.Build.VERSION.SDK_INT < 31 ||
            context.getSystemService(android.app.AlarmManager::class.java).canScheduleExactAlarms()
        liveCapability.text = LiveNotificationManager.liveUpdateStatus(context) +
            if (exactAllowed) "" else "\n未开启准点提醒权限，系统可能延迟触发。"
        exactAlarmButton.visibility = if (exactAllowed) View.GONE else View.VISIBLE
        notificationSettingsButton.visibility = if (LiveNotificationManager.notificationsBlocked(context))
            View.VISIBLE else View.GONE
        promotedSettingsButton.visibility = if (
            LiveNotificationManager.supportsLiveUpdates() &&
            !LiveNotificationManager.canPostPromotedNotifications(context) &&
            LiveNotificationManager.canOpenPromotedNotificationSettings(context)
        ) View.VISIBLE else View.GONE
    }

    /** 持续时长从打开提醒开始计算，不能超过上课时间。 */
    private fun updateLiveLabels() {
        val prefs = AppCore.prefs
        val lead = liveLeadSlider.progress + PrefsRepository.MIN_LEAD
        prefs.liveLeadMinutes = lead
        liveLeadLabel.text = "上课前 $lead 分钟开始显示"

        // 滑条从零开始，显示范围为 1 到提前分钟数。
        liveDurationSlider.max = lead - 1
        val duration = (liveDurationSlider.progress + 1).coerceIn(1, lead)
        prefs.liveDurationMinutes = duration
        liveDurationLabel.text = "显示 $duration 分钟后关闭" +
            if (duration == lead) "（上课时自动关闭）" else "（最长 $lead 分钟）"
    }

    private fun updateSliderAvailability() {
        reminderSlider.setSliderEnabled(reminderEnabled.isChecked)
        examReminderSlider.setSliderEnabled(examReminderEnabled.isChecked)
        val liveEnabledState = liveEnabled.isChecked
        liveLeadSlider.setSliderEnabled(liveEnabledState)
        liveDurationSlider.setSliderEnabled(liveEnabledState)
        examLeadSlider.setSliderEnabled(examEnabled.isChecked)
        examDurationSlider.setSliderEnabled(examEnabled.isChecked)
    }

    private fun updateExamLabels() {
        val prefs = AppCore.prefs
        val lead = examLeadSlider.progress + PrefsRepository.MIN_LEAD
        prefs.liveExamLeadMinutes = lead
        examLeadLabel.text = "考试前 $lead 分钟开始显示"
        examDurationSlider.max = lead - 1
        val duration = (examDurationSlider.progress + 1).coerceIn(1, lead)
        prefs.liveExamDurationMinutes = duration
        examDurationLabel.text = "显示 $duration 分钟后关闭" +
            if (duration == lead) "（考试时自动关闭）" else "（最长 $lead 分钟）"
    }

    private fun notificationsAllowed(): Boolean = android.os.Build.VERSION.SDK_INT < 33 ||
        ContextCompat.checkSelfPermission(context, android.Manifest.permission.POST_NOTIFICATIONS) ==
        android.content.pm.PackageManager.PERMISSION_GRANTED

    private fun simpleSlider(onChange: () -> Unit) = object : SeekBar.OnSeekBarChangeListener {
        private var tracking = false
        override fun onProgressChanged(seek: SeekBar?, progress: Int, fromUser: Boolean) {
            onChange()
        // 键盘或无障碍修改不会触发触摸回调。
            if (fromUser && !tracking) onDataChanged?.invoke()
        }
        override fun onStartTrackingTouch(seek: SeekBar?) { tracking = true }
        override fun onStopTrackingTouch(seek: SeekBar?) {
            tracking = false
            onDataChanged?.invoke()
        }
    }

    private fun refreshAccountState() {
        val row = AppCore.account.get()
        if (row != null && row.username.isNotEmpty()) {
            username.setText(row.username)
            logoutButton.visibility = View.VISIBLE
            status.text = if (row.displayName.isNotEmpty()) "已登录：${row.displayName}" else "已登录：${row.username}"
        }
    }

    private fun startLogin() {
        val origin = DialogOrigin.current
        val user = username.text.toString().trim()
        val pass = password.text.toString()
        if (user.isEmpty() || pass.isEmpty()) {
            status.text = "请输入学号和密码"
            return
        }
        val captcha = captchaInput.text.toString().trim().takeIf { captchaRow.visibility == View.VISIBLE }
        val state = pendingCaptcha
        loginButton.isEnabled = false
        status.text = "登录中…"
        io.execute {
            val outcome = AppCore.session.login(user, pass, captcha, state)
            post {
                loginButton.isEnabled = true
                when (outcome) {
                    is LoginOutcome.Success -> {
                        pendingCaptcha = null
                        captchaRow.visibility = View.GONE
                        captchaInput.text.clear()
                        password.text.clear()
                        status.text = "登录成功：${outcome.displayName}"
                        logoutButton.visibility = View.VISIBLE
                        // 首先同步当前学期，使课表尽快可见；历史学期由“全部刷新”扫描。
                        val current = cn.wyu.timetable.net.SemesterDiscovery.candidateCodes(
                            java.time.LocalDate.now(java.time.ZoneId.of("Asia/Shanghai"))
                        ).first()
                        showSemesterStatus("正在同步当前学期…")
                        if (!startSync(origin) { AppCore.syncEngine.syncSemester(
                                current, cn.wyu.timetable.net.SemesterDiscovery.synthesizeLabel(current)
                            ) }) {
                            showSemesterStatus("同步任务正在进行，请稍后刷新")
                        }
                        onDataChanged?.invoke()
                    }
                    is LoginOutcome.NeedCaptcha -> {
                        pendingCaptcha = outcome.state
                        captchaImage.setImageBitmap(BitmapFactory.decodeByteArray(
                            outcome.image, 0, outcome.image.size))
                        captchaRow.visibility = View.VISIBLE
                        status.text = "请输入验证码后再次点击登录"
                    }
                    is LoginOutcome.Failed -> {
                        pendingCaptcha = null
                        captchaRow.visibility = View.GONE
                        status.text = outcome.message
                    }
                }
            }
        }
    }

    private fun showSemesterStatus(message: String) {
        semesterStatus.text = message
        semesterStatus.visibility = View.VISIBLE
    }

    private fun updateSyncControls() {
        val running = AppCore.syncEngine.isRunning
        refreshAllButton.text = if (running) "刷新中…" else "全部刷新"
        refreshAllButton.isEnabled = hasListedSemesters && !running
        semesterRefreshButtons.forEach { it.isEnabled = !running }
    }

    /** 后台查询学期信息，主线程只负责构建界面。 */
    fun rebuildSemesters() {
        updateLiveCapability()
        val generation = rebuildGeneration.incrementAndGet()
        io.execute {
            val list = runCatching { AppCore.courses.semestersWithData() }.getOrDefault(emptyList())
            post {
                if (generation != rebuildGeneration.get() || isFinishingContext()) return@post
                renderSemesters(list)
                initialReveal.reveal()
            }
        }
    }

    private fun isFinishingContext(): Boolean = (context as? android.app.Activity)?.let {
        it.isFinishing || it.isDestroyed
    } ?: false

    private fun renderSemesters(list: List<cn.wyu.timetable.data.SemesterInfo>) {
        semesterBox.removeAllViews()
        semesterRefreshButtons.clear()
        // 动态行需要单独应用相同样式。
        Widgets.applyTo(semesterBox)
        hasListedSemesters = list.isNotEmpty()
        updateSyncControls()
        if (list.isEmpty()) {
            semesterBox.addView(TextView(context).apply {
                text = "登录后自动列出有课表的学期"
                textSize = 13f
                setTextColor(ContextCompat.getColor(context, R.color.on_surface_muted))
            })
            themeFrame?.let { (fraction, start, end) -> retheme(fraction, start, end) }
            return
        }
        list.forEachIndexed { index, info ->
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
        // 学期之间留出间距，避免挤成一块。
                setPadding(0, Glass.dp(context, 10), 0, Glass.dp(context, 10))
            }
            row.addView(TextView(context).apply {
                text = info.label.ifBlank { info.code }
                textSize = 15f
                setTextColor(ContextCompat.getColor(context, R.color.on_surface))
            })
            row.addView(TextView(context).apply {
                text = buildString {
                    if (info.courseCount > 0 || info.lastSyncAt > 0) append("共 ${info.courseCount} 门")
                    else append("未同步")
                    if (info.lastSyncAt > 0) append(" · 最近刷新 ${DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(info.lastSyncAt))}")
                }
                textSize = 12f
                setTextColor(ContextCompat.getColor(context, R.color.on_surface_muted))
            })
            val buttons = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
            buttons.addView(Button(context).apply {
                text = "刷新"
                isEnabled = !AppCore.syncEngine.isRunning
                semesterRefreshButtons += this
                Widgets.styleButton(this)
                setOnDialogClickListener {
                    if (startSync(DialogOrigin.current) { AppCore.syncEngine.syncSemester(info.code, info.label,
                            replaceLocal = true, refreshExams = true) }) {
                        showSemesterStatus("开始同步 ${info.label.ifBlank { info.code }}…")
                        updateSyncControls()
                    }
                }
            }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            buttons.addView(Button(context).apply {
                text = "查看课表"
                Widgets.styleButton(this)
                setOnClickListener {
                    AppCore.prefs.selectedSemester = info.code
                    onSwitchToTimetable?.invoke()
                }
            }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = Glass.dp(context, 8)
            })
            row.addView(buttons, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = Glass.dp(context, 8)
            })
            // 动态行完成后再设置样式，同时释放两层布局对按钮跟手位移的裁切。
            Widgets.applyTo(row)
        // 分隔学期，而不是分隔每一行。
            if (index > 0) {
                semesterBox.addView(View(context).apply {
                    setBackgroundColor(ContextCompat.getColor(context, R.color.grid_line))
                }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1))
            }
            semesterBox.addView(row)
        }
        themeFrame?.let { (fraction, start, end) -> retheme(fraction, start, end) }
    }

}
