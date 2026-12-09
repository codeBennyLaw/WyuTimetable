package cn.wyu.timetable.ui

import android.animation.ValueAnimator
import android.app.Activity
import android.app.AlarmManager
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.net.Uri
import android.provider.Settings
import android.view.Gravity
import android.widget.Toast
import cn.wyu.timetable.update.ReleaseUpdates
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.text.Layout
import android.transition.ChangeBounds
import android.transition.Fade
import android.transition.TransitionManager
import android.transition.TransitionSet
import android.view.TouchDelegate
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import androidx.core.view.doOnLayout
import androidx.core.view.doOnPreDraw
import androidx.core.widget.doAfterTextChanged
import cn.wyu.timetable.AppCore
import cn.wyu.timetable.BuildConfig
import cn.wyu.timetable.CourseReminderReceiver
import cn.wyu.timetable.ExamReminderReceiver
import cn.wyu.timetable.R
import cn.wyu.timetable.auth.CaptchaState
import cn.wyu.timetable.auth.LoginOutcome
import cn.wyu.timetable.auth.LoginStatusMonitor
import cn.wyu.timetable.data.AccountRow
import cn.wyu.timetable.data.AcademicReadRepository
import cn.wyu.timetable.data.PrefsRepository
import cn.wyu.timetable.data.SemesterInfo
import cn.wyu.timetable.net.AcademicReadClient
import cn.wyu.timetable.net.HttpEngine
import cn.wyu.timetable.net.PortalIssue
import cn.wyu.timetable.net.StudentProfile
import cn.wyu.timetable.reminder.LiveNotificationManager
import cn.wyu.timetable.sync.SyncEngine
import cn.wyu.timetable.sync.SemesterSyncSummary
import java.text.DateFormat
import java.util.Date
import java.util.concurrent.Executors
import cn.wyu.timetable.ui.dialog.DialogOrigin
import cn.wyu.timetable.ui.dialog.GlassActionFrame
import cn.wyu.timetable.ui.academic.DataValueText
import cn.wyu.timetable.ui.dialog.GlassDialog
import cn.wyu.timetable.ui.dialog.setOnDialogClickListener
import cn.wyu.timetable.ui.feedback.RefreshFeedback
import cn.wyu.timetable.ui.feedback.shortFailureMessage
import cn.wyu.timetable.ui.updates.SettingsUpdateActions

/** 设置页：登录、课表、提醒和个性化。 */
class SettingsPage internal constructor(context: Context,
    private val login: (String, String, String?, CaptchaState?) -> LoginOutcome = AppCore.session::login,
    restoredState: android.os.Bundle? = null,
    private val sessionStatus: LoginStatusMonitor = AppCore.loginStatus,
    private val readStudentProfile: (HttpEngine) -> StudentProfile = { AcademicReadClient(it).studentProfile() },
    readReleaseNotes: (Int) -> ReleaseUpdates.NotesPage = { ReleaseUpdates.releaseNotes(it) }) : AppScrollView(context) {
    private val surfaceOpacity = SurfaceOpacity()
    init { setWillNotDraw(false) }
    override fun onSetAlpha(alpha: Int): Boolean = surfaceOpacity.set(alpha)
    override fun draw(canvas: Canvas) = surfaceOpacity.draw(this, canvas) { super.draw(it) }

    var onSwitchToTimetable: (() -> Unit)? = null
    var onDataChanged: (() -> Unit)? = null
    internal var onAccountChanged: (() -> Unit)? = null
    var requestNotificationPermission: ((onGranted: () -> Unit) -> Unit)? = null
    var onNotificationTest: ((live: Boolean) -> Unit)? = null

/** 配置切换和过渡动画由 MainActivity 统一处理。 */
    var onThemeChanged: ((String) -> Unit)? = null
    var onFontSizeChanged: (() -> Unit)? = null
    @Volatile private var syncDialogOrigin: DialogOrigin? = null
    private var pendingLoginSync: Pair<String, DialogOrigin?>? = null

    internal fun takeSyncDialogOrigin(): DialogOrigin? = syncDialogOrigin.also { syncDialogOrigin = null }

    private fun startSync(origin: DialogOrigin?, action: () -> Boolean): Boolean {
        val previous = syncDialogOrigin
        syncDialogOrigin = origin
        if (action()) return true
        syncDialogOrigin = previous
        return false
    }
    private val themePalette = ThemePalette(context)
    private val themeButtons = linkedMapOf<String, Button>()
    private val cards = mutableListOf<LinearLayout>()
    private val expandedSections = restoredState?.getBundle("sections") ?: android.os.Bundle()
    private var pendingScrollAnchor = restoredState?.takeIf { it.containsKey("anchor") }
        ?.let { it.getInt("anchor") to it.getInt("offset") }
    private var themeFrame: Triple<Float, Boolean, Boolean>? = null
    private val fontSizeLabel = TextView(context).apply { setAppTextSize(13f) }
    private val fontSizePreview = TextView(context).apply {
        text = "课表与日程，按自己的习惯阅读"
        setAppTextSize(16f)
        breakStrategy = Layout.BREAK_STRATEGY_BALANCED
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
    private val animationSpeedLabel = TextView(context).apply { setAppTextSize(13f) }
    private val animationSpeedSlider = GlassSeekBar(context).apply {
        max = (PrefsRepository.MAX_ANIMATION_DURATION_MILLIS - PrefsRepository.MIN_ANIMATION_DURATION_MILLIS) /
            PrefsRepository.ANIMATION_DURATION_STEP_MILLIS
        progress = (AppCore.prefs.animationDurationMillis - PrefsRepository.MIN_ANIMATION_DURATION_MILLIS) /
            PrefsRepository.ANIMATION_DURATION_STEP_MILLIS
        showSteps = true
        minimumHeight = Glass.dp(context, 48)
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    private val authIo = Executors.newSingleThreadExecutor()
    private val localIo = Executors.newSingleThreadExecutor()
    private val profileIo = Executors.newSingleThreadExecutor()
    private val main = android.os.Handler(android.os.Looper.getMainLooper())
    private val releaseIo = Executors.newFixedThreadPool(2)
    private val updateActions by lazy { SettingsUpdateActions(this, releaseIo, { updateFeedback }, readReleaseNotes) }
    private val versionFooter = TextView(context).apply {
        text = "版本 ${BuildConfig.VERSION_NAME}"
        setAppTextSize(13f)
        gravity = Gravity.CENTER
        setTextColor(ContextCompat.getColor(context, R.color.on_surface_muted))
    }
    private val checkUpdatesButton = footerAction("检查更新") { updateActions.checkUpdates(it) }
    private val releaseNotesButton = footerAction("更新日志") { updateActions.showReleaseNotes(it) }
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
    private val loginFeedback by lazy { RefreshFeedback(context, column) }
    private val syncFeedback by lazy { RefreshFeedback(context, column) }
    private val updateFeedback by lazy { RefreshFeedback(context, column) }
    private enum class LoginState(val label: String, val color: Int, val canLogout: Boolean = false) {
        SIGNED_OUT("未登录", R.color.on_surface_muted),
        CHECKING("正在校验", R.color.accent, canLogout = true),
        SIGNING_IN("登录中", R.color.countdown_holiday),
        VALID("登录有效", R.color.countdown_live, canLogout = true),
        EXPIRED("登录失效", R.color.countdown_next),
        UNAVAILABLE("暂无法校验", R.color.on_surface_muted, canLogout = true)
    }
    private data class ProfileSession(val username: String, val engine: HttpEngine)
    private var loginState = LoginState.SIGNED_OUT
    private var accountUsername = ""
    private var accountName = ""
    private val profileCache = AcademicReadRepository(AppCore.db)
    private var cachedProfile: StudentProfile? = null
    private var refreshedProfile: ProfileSession? = null
    private var loadingProfile: ProfileSession? = null
    private var savedPasswordOwner = AppCore.account.savedUsername()
    private var rejectedSavedOwner: String? = null
    private var loginInProgress = false
    private val sessionStatusListener = ::showSessionStatus
    private val loginForm = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    private val statusLight = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        gradientType = GradientDrawable.RADIAL_GRADIENT
        val size = Glass.dp(context, 16)
        gradientRadius = size / 2f
    }
    private var displayedStatusLightColor = Color.TRANSPARENT
    private val statusLightView = ImageView(context).apply {
        setImageDrawable(statusLight)
        scaleType = ImageView.ScaleType.FIT_XY
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }
    private val status = DataValueText(context).apply {
        setAppTextSize(13f)
        gravity = Gravity.CENTER_VERTICAL
        accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
    }
    private val studentProfile = StudentProfileView(context)
    private val loginHint = TextView(context).apply {
        text = "请使用“统一认证登录”的账号与密码"
        setAppTextSize(13f)
        setTextColor(ContextCompat.getColor(context, R.color.on_surface_muted))
    }
    private val username = EditText(context).apply {
        hint = "学号"; setAppTextSize(15f)
        setAutofillHints(View.AUTOFILL_HINT_USERNAME)
    }
    private val password = EditText(context).apply {
        hint = "密码"; setAppTextSize(15f); inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        setAutofillHints(View.AUTOFILL_HINT_PASSWORD)
        isSaveEnabled = false
    }
    private val captchaRow = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL; visibility = View.GONE
    }
    private val captchaImage = ImageView(context).apply {
        layoutParams = LinearLayout.LayoutParams(Glass.dp(context, 110), Glass.dp(context, 44))
    }
    private val captchaInput = EditText(context).apply { hint = "验证码"; setAppTextSize(15f); isSaveEnabled = false }
    private val loginButton = Button(context).apply { text = "登录" }
    private val checkSessionButton = Button(context).apply { text = "重新检查"; visibility = View.GONE }
    private val logoutButton = Button(context).apply { text = "退出登录"; visibility = View.GONE }
    private val accountActions = WrappingRow(context, gapDp = 8, alignment = Gravity.END, fillWidth = false)
    private val accountFooter = LinearLayout(context).apply {
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = Glass.dp(context, 44)
        val indicator = LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(statusLightView, LinearLayout.LayoutParams(Glass.dp(context, 16), Glass.dp(context, 16)).apply {
                marginEnd = Glass.dp(context, 4)
            })
            addView(status, LinearLayout.LayoutParams(0, -2, 1f))
        }
        addView(indicator, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = Glass.dp(context, 8) })
        addView(accountActions, LinearLayout.LayoutParams(-2, -2))
    }
    private val semesterBox = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    private val semesterReveal = InitialContentReveal(semesterBox)
    private val completeTimetablesButton = Button(context).apply { text = "补齐课表" }
    private val completeTimetablesTarget = FrameLayout(context).apply {
        minimumHeight = Glass.dp(context, 48)
        visibility = View.GONE
        addView(completeTimetablesButton, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER_VERTICAL))
        addOnLayoutChangeListener { view, left, top, right, bottom, _, _, _, _ ->
            view.touchDelegate = TouchDelegate(Rect(0, 0, right - left, bottom - top), completeTimetablesButton)
        }
    }
    private data class SemesterRow(val row: LinearLayout, val divider: View, val title: TextView, val action: Button,
        val summary: TextView, var info: SemesterInfo? = null)
    private val semesterRows = mutableMapOf<String, SemesterRow>()
    private val emptySemesters = TextView(context).apply { setAppTextSize(13f) }
    private var semesterOwner: String? = null
    private val reminderEnabled = GlassSwitch(context, "上课提醒")
    private val reminderSlider = GlassSeekBar(context).apply { max = 50 }
    private val reminderLabel = TextView(context).apply { setAppTextSize(13f) }
    private val examReminderEnabled = GlassSwitch(context, "考试提醒")
    private val examReminderSlider = GlassSeekBar(context).apply { max = PrefsRepository.MAX_LEAD - PrefsRepository.MIN_LEAD }
    private val examReminderLabel = TextView(context).apply { setAppTextSize(13f) }
    private val liveEnabled = GlassSwitch(context, "上课提醒")
    private val liveEndEnabled = GlassSwitch(context, "下课提醒")
    private val examEnabled = GlassSwitch(context, "考试提醒")
    private val examLeadLabel = TextView(context).apply { setAppTextSize(13f) }
    private val examLeadSlider = GlassSeekBar(context).apply {
        max = PrefsRepository.MAX_LEAD - PrefsRepository.MIN_LEAD
    }
    private val examDurationLabel = TextView(context).apply { setAppTextSize(13f) }
    private val examDurationSlider = GlassSeekBar(context).apply { max = 1 }
    private val liveLeadLabel = TextView(context).apply { setAppTextSize(13f) }
    private val liveLeadSlider = GlassSeekBar(context).apply {
        max = PrefsRepository.MAX_LEAD - PrefsRepository.MIN_LEAD
    }
    private val liveDurationLabel = TextView(context).apply { setAppTextSize(13f) }
    private val liveDurationSlider = GlassSeekBar(context).apply { max = 1 }
    private val liveCapability = TextView(context).apply {
        setAppTextSize(13f)
        setTextColor(ContextCompat.getColor(context, R.color.on_surface_muted))
    }
    private val exactAlarmButton = Button(context).apply {
        text = "开启准点提醒权限"
        setAppTextSize(13f)
        visibility = View.GONE
    }
    private val restoreLiveButton = Button(context).apply {
        text = "恢复本节课胶囊"
        setAppTextSize(13f)
    }
    private val promotedSettingsButton = Button(context).apply {
        text = "开启状态栏胶囊权限"
        setAppTextSize(13f)
        visibility = View.GONE
    }
    private val notificationSettingsButton = Button(context).apply {
        text = "打开胶囊通知设置"
        setAppTextSize(13f)
        visibility = View.GONE
    }
    private val appNotificationSettings = permissionButton("打开系统通知设置") { openNotificationSettings() }
    private val courseNotificationSettings = permissionButton("开启上课通知") { openNotificationSettings(CourseReminderReceiver.CHANNEL) }
    private val examNotificationSettings = permissionButton("开启考试通知") { openNotificationSettings(ExamReminderReceiver.CHANNEL) }
    private val reminderExactAlarmButton = permissionButton("开启准点提醒权限", ::openExactAlarmSettings)
    private var pendingCaptcha: Pair<String, CaptchaState>? = null
    private var loginGeneration = 0
    private lateinit var syncListener: SyncEngine.Listener

    init {
        background = null
        foreground = null
        isFocusableInTouchMode = true
        descendantFocusability = ViewGroup.FOCUS_BEFORE_DESCENDANTS
        addView(column)
        card("个人信息") { card ->
            card.addView(studentProfile)
            card.addView(loginForm)
            loginForm.addView(loginHint)
            fun addField(view: View) {
                loginForm.addView(view, LinearLayout.LayoutParams(-1, -2).apply { topMargin = Glass.dp(context, 8) })
            }
            addField(username)
            addField(password)
            captchaRow.addView(captchaImage)
            captchaRow.addView(captchaInput, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = Glass.dp(context, 8)
            })
            addField(captchaRow)
            accountActions.addView(loginButton)
            accountActions.addView(checkSessionButton)
            accountActions.addView(logoutButton)
            card.addView(accountFooter, LinearLayout.LayoutParams(-1, -2).apply { topMargin = Glass.dp(context, 8) })
        }
        collapsibleCard("semesters", "学期课表", expandedByDefault = true) { content ->
            content.addView(semesterBox)
            content.addView(completeTimetablesTarget, LinearLayout.LayoutParams(-2, -2).apply {
                gravity = Gravity.END
            })
        }
        collapsibleCard("notifications", "系统通知", expandedByDefault = false) { content ->
            content.addView(appNotificationSettings)
            content.addView(reminderExactAlarmButton)
            content.addView(reminderEnabled)
            content.addView(courseNotificationSettings)
            content.addView(reminderLabel)
            content.addView(reminderSlider)
            content.addView(examReminderEnabled)
            content.addView(examNotificationSettings)
            content.addView(examReminderLabel)
            content.addView(examReminderSlider)
            debugTestButton("测试") { onNotificationTest?.invoke(false) }?.let(content::addView)
        }
        collapsibleCard("capsules", "胶囊提示", expandedByDefault = false) { content ->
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
        collapsibleCard("appearance", "个性化", expandedByDefault = false) { card ->
            card.addView(fontSizeLabel)
            card.addView(fontSizeSlider)
            card.addView(fontSizePreview)
            card.addView(appearanceDivider, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Glass.dp(context, 1)).apply {
                topMargin = Glass.dp(context, 16)
                bottomMargin = Glass.dp(context, 6)
            })
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                isBaselineAligned = false
                clipChildren = false
                clipToPadding = false
            }
            listOf("浅色" to PrefsRepository.THEME_LIGHT, "深色" to PrefsRepository.THEME_DARK,
                "跟随系统" to PrefsRepository.THEME_SYSTEM).forEachIndexed { index, (label, mode) ->
                row.addView(Button(context).apply {
                    text = label
                    breakStrategy = Layout.BREAK_STRATEGY_BALANCED
                    themeButtons[mode] = this
                    compoundDrawablePadding = Glass.dp(context, 3)
                    setOnClickListener {
                        if (AppCore.prefs.themeMode != mode) {
                            AppCore.prefs.themeMode = mode
                            updateThemeSelection(mode)
                            onThemeChanged?.invoke(mode)
                        }
                    }
                }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f).apply {
                    if (index > 0) marginStart = Glass.dp(context, 8)
                })
            }
            updateThemeSelection(AppCore.prefs.themeMode)
            card.addView(row, LinearLayout.LayoutParams(-1, -2))
            card.addView(animationSpeedLabel, LinearLayout.LayoutParams(-1, -2).apply {
                topMargin = Glass.dp(context, 16)
            })
            card.addView(animationSpeedSlider)
        }
        val themePadding = Glass.dp(context, 6)
        themeButtons.values.forEach { button ->
            button.setPaddingRelative(themePadding, button.paddingTop, themePadding, button.paddingBottom)
        }
        updateAnimationSpeedLabel()
        bindSlider(animationSpeedSlider, preview = { updateAnimationSpeedLabel() }) {
            AppCore.prefs.animationDurationMillis = selectedAnimationDuration()
        }
        updateFontSizePreview()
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
        checkSessionButton.setOnClickListener { refreshLoginStatus() }
        username.doAfterTextChanged {
            updatePasswordHint()
            if (pendingCaptcha?.first != username.text.toString().trim()) clearCaptcha()
        }
        completeTimetablesButton.setOnClickListener {
            val owner = AppCore.account.get()?.username ?: return@setOnClickListener
            val today = java.time.LocalDate.now(java.time.ZoneId.of("Asia/Shanghai"))
            if (AppCore.syncEngine.syncInitialTimetables(owner, today, manual = true)) {
                showSyncFeedback("正在补齐课表", true)
            }
        }
        logoutButton.setOnDialogClickListener { confirmLogout() }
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
            openNotificationSettings(LiveNotificationManager.CHANNEL)
        }
        exactAlarmButton.setOnClickListener { openExactAlarmSettings() }
        restoreLiveButton.setOnClickListener {
            cn.wyu.timetable.reminder.LiveDismissReceiver.restore(context)
            onDataChanged?.invoke()
        }
        bindSlider(reminderSlider, preview = { updateReminderLabel() }) {
            AppCore.prefs.reminderMinutes = reminderSlider.progress + PrefsRepository.MIN_LEAD
            onDataChanged?.invoke()
        }
        bindSlider(examReminderSlider, preview = { updateExamReminderLabel() }) {
            AppCore.prefs.examReminderMinutes = examReminderSlider.progress + PrefsRepository.MIN_LEAD
            onDataChanged?.invoke()
        }
        bindLiveSliders(liveLeadSlider, liveDurationSlider, ::updateLiveLabels, exam = false)
        bindLiveSliders(examLeadSlider, examDurationSlider, ::updateExamLabels, exam = true)
        updateSliderAvailability()
        bindNotificationToggle(reminderEnabled) { AppCore.prefs.reminderEnabled = it }
        bindNotificationToggle(examReminderEnabled) { AppCore.prefs.examReminderEnabled = it }
        bindNotificationToggle(liveEnabled) { AppCore.prefs.liveNotificationEnabled = it }
        bindNotificationToggle(liveEndEnabled, refreshSliders = false) { AppCore.prefs.liveEndNotificationEnabled = it }
        bindNotificationToggle(examEnabled) { AppCore.prefs.liveExamNotificationEnabled = it }
        syncListener = object : SyncEngine.Listener {
            override fun onProgress(stage: String) {
                showSyncFeedback(stage, true, shortMessage = "正在同步教务")
            }
            override fun onDone(semester: String, message: String) {
                val partial = message.startsWith("部分信息已更新")
                showSyncFeedback(message, false, success = !partial, shortMessage = when {
                    partial -> "部分同步失败"
                    semester.isNotEmpty() -> "同步完成"
                    else -> null
                })
                rebuildSemesters()
            }
            override fun onFailed(message: String) {
                showSyncFailure(message)
                rebuildSemesters()
            }
            override fun onReLoginNeeded(username: String) {
                markLoginExpired(username)
                showSyncFeedback("请重新登录", false, false)
            }
            override fun onRunningChanged(running: Boolean) {
                updateTimetableImportButton(running)
                if (running) return
                syncDialogOrigin = null
                val (user, origin) = pendingLoginSync ?: return
                if (AppCore.account.get()?.username == user) startLoginSync(user, origin)
                else pendingLoginSync = null
            }
            override fun onBatchDone(summary: SemesterSyncSummary) {
                when {
                    summary.sessionExpired -> showSyncFeedback(summary.message(), false, false, shortMessage = "请重新登录")
                    summary.failures.isEmpty() -> showSyncFeedback(summary.message(), false, shortMessage = "同步完成")
                    summary.succeeded.isNotEmpty() -> showSyncFeedback(summary.message(), false, false, shortMessage = "部分同步失败")
                    else -> showSyncFailure(summary.message())
                }
                rebuildSemesters()
            }
        }
        AppCore.syncEngine.listener = syncListener
        showSessionStatus()
        Widgets.glassButtons(column)
    }

    fun prefill(name: String) {
        markLoginExpired(name)
        showSyncFeedback("请重新登录", false, false)
    }

    private fun selectedAnimationDuration(): Int = PrefsRepository.MIN_ANIMATION_DURATION_MILLIS +
        animationSpeedSlider.progress * PrefsRepository.ANIMATION_DURATION_STEP_MILLIS

    private fun updateThemeSelection(mode: String) {
        val selectedMode = mode.takeIf(themeButtons::containsKey) ?: PrefsRepository.THEME_SYSTEM
        val size = Glass.dp(context, 12)
        themeButtons.forEach { (key, button) ->
            val selected = key == selectedMode
            button.isSelected = selected
            androidx.core.view.ViewCompat.setStateDescription(button, if (selected) "当前主题" else null)
            val indicator = if (selected) requireNotNull(ContextCompat.getDrawable(context, R.drawable.ic_theme_selected))
                else android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT)
            indicator.setBounds(0, 0, size, size)
            button.setCompoundDrawablesRelative(indicator, null, null, null)
        }
    }

    private fun updateAnimationSpeedLabel() {
        val description = "动画速度：${selectedAnimationDuration()}ms"
        animationSpeedLabel.text = description
        animationSpeedSlider.setValueDescription(description)
    }

    private fun selectedFontPercent() = PrefsRepository.MIN_FONT_PERCENT +
        fontSizeSlider.progress * PrefsRepository.FONT_PERCENT_STEP

    private fun updateFontSizePreview(animate: Boolean = false) {
        val percent = selectedFontPercent()
        fontSizeLabel.text = "应用字号：$percent%" + if (percent == 100) "（默认）" else ""
        val target = AppFontScale.textSizePx(context, 16f, percent)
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
        sessionStatus.listeners.remove(sessionStatusListener)
        applyStatusLightColor(status.currentTextColor)
        fontPreviewAnimator?.cancel()
        fontPreviewAnimator = null
        if (AppCore.syncEngine.listener === syncListener) AppCore.syncEngine.listener = null
        super.onDetachedFromWindow()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        AppCore.syncEngine.listener = syncListener
        sessionStatus.listeners.add(sessionStatusListener)
        showSessionStatus()
    }

    internal fun dispose() {
        sessionStatus.listeners.remove(sessionStatusListener)
        if (AppCore.syncEngine.listener === syncListener) AppCore.syncEngine.listener = null
        TransitionManager.endTransitions(column)
        main.removeCallbacksAndMessages(null)
        cachedProfile = null
        refreshedProfile = null
        loadingProfile = null
        authIo.shutdown()
        localIo.shutdown()
        profileIo.shutdown()
        releaseIo.shutdownNow()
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

    internal fun saveState() = android.os.Bundle().apply {
        putBundle("sections", android.os.Bundle(expandedSections))
        val (index, offset) = pendingScrollAnchor ?: run {
            val index = cards.indexOfLast { it.top <= scrollY }.coerceAtLeast(0)
            index to (scrollY - cards[index].top)
        }
        putInt("anchor", index)
        putInt("offset", offset)
    }

    private fun restoreScrollAnchor() {
        val anchor = pendingScrollAnchor ?: return
        column.doOnLayout {
            // 等父滚动容器完成布局及焦点定位后，再恢复原卡片的位置。
            post {
                if (pendingScrollAnchor != anchor) return@post
                pendingScrollAnchor = null
                cards.getOrNull(anchor.first)?.let { scrollTo(0, it.top + anchor.second) }
            }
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
        themeButtons.values.forEach { it.compoundDrawableTintList = ColorStateList.valueOf(color(R.color.accent)) }
        appearanceDivider.setBackgroundColor(color(R.color.grid_line))
        fun colorText(view: View) {
            if (view is TextView && view !is Button && view !is EditText) {
                view.setTextColor(color(if (view === loginHint || view === status ||
                    view === liveCapability || view.textSize <= 13.5f) R.color.on_surface_muted
                else R.color.on_surface))
            }
            if (view is ViewGroup) for (i in 0 until view.childCount) colorText(view.getChildAt(i))
        }
        colorText(column)
        colorLoginStatus(animate = false)
        checkUpdatesButton.setTextColor(color(R.color.accent))
        releaseNotesButton.setTextColor(color(R.color.accent))
        githubMark.imageTintList = ColorStateList.valueOf(color(R.color.on_surface_muted))
        emptySemesters.setTextColor(color(R.color.on_surface_muted))
        semesterRows.values.forEach { row ->
            row.divider.setBackgroundColor(color(R.color.grid_line))
            row.title.setTextColor(color(R.color.on_surface))
            row.summary.setTextColor(color(R.color.on_surface_muted))
        }
    }

    private fun footerAction(label: String, action: (View) -> Unit) = TextView(context).apply {
        text = label; setAppTextSize(13f); gravity = Gravity.CENTER
        setTextColor(ContextCompat.getColor(context, R.color.accent))
        isClickable = true; isFocusable = true
        contentDescription = label
        setOnDialogClickListener(action)
    }

    private fun addFooter() {
        val box = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
        }
        val versionRow = WrappingRow(context, gapDp = 8, alignment = Gravity.CENTER_HORIZONTAL)
        val itemPadding = Glass.dp(context, 4)
        val itemHeight = Glass.dp(context, 48)
        listOf(versionFooter, checkUpdatesButton, releaseNotesButton).forEach { item ->
            item.minHeight = itemHeight
            item.setPadding(itemPadding, 0, itemPadding, 0)
            versionRow.addView(item)
        }
        box.addView(versionRow, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        val link = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            isClickable = true
            isFocusable = true
            contentDescription = "GitHub 仓库"
            setPadding(Glass.dp(context, 8), 0, Glass.dp(context, 8), 0)
            setOnClickListener {
                runCatching { context.startActivity(Intent(Intent.ACTION_VIEW,
                    Uri.parse(ReleaseUpdates.REPOSITORY))) }.onFailure { toast("无法打开仓库") }
            }
        }
        link.addView(githubMark, LinearLayout.LayoutParams(Glass.dp(context, 20), Glass.dp(context, 20)))
        link.addView(TextView(context).apply {
            text = "GitHub 仓库 ↗"
            setAppTextSize(13f)
            setTextColor(ContextCompat.getColor(context, R.color.on_surface_muted))
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginStart = Glass.dp(context, 8) })
        box.addView(link, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT,
            Glass.dp(context, 48)))
        column.addView(box, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = Glass.dp(context, 8) })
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

    private fun card(title: String, fill: (LinearLayout) -> Unit): LinearLayout =
        addCard(SettingsCards.create(this, title, fill = fill))

    private fun collapsibleCard(key: String, title: String, expandedByDefault: Boolean,
        fill: (LinearLayout) -> Unit): LinearLayout =
        addCard(SettingsCards.create(this, title, expandedSections.getBoolean(key, expandedByDefault),
            onExpansionChanged = { expandedSections.putBoolean(key, it) }, fill = fill))

    private fun addCard(container: LinearLayout): LinearLayout {
        cards += container
        column.addView(container, LinearLayout.LayoutParams(-1, -2).apply {
            bottomMargin = Glass.dp(context, 12)
        })
        return container
    }

    /** 统一设置卡片子项间距。 */
    private fun debugTestButton(label: String, action: () -> Unit): Button? {
        if (!BuildConfig.DEBUG) return null
        return Button(context).apply {
            text = label
            setAppTextSize(13f)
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

    private fun updateReminderLabel() {
        val minutes = reminderSlider.progress + PrefsRepository.MIN_LEAD
        reminderLabel.text = "上课前 $minutes 分钟提醒"
    }

    private fun updateExamReminderLabel() {
        val minutes = examReminderSlider.progress + PrefsRepository.MIN_LEAD
        examReminderLabel.text = "考试前 $minutes 分钟提醒"
    }

    fun refreshLiveCapability() = updateLiveCapability()

    private fun updateLiveCapability() {
        val appAllowed = context.getSystemService(NotificationManager::class.java).areNotificationsEnabled()
        val exactAllowed = android.os.Build.VERSION.SDK_INT < 31 ||
            context.getSystemService(AlarmManager::class.java).canScheduleExactAlarms()
        appNotificationSettings.visibility = if (appAllowed) View.GONE else View.VISIBLE
        courseNotificationSettings.visibility = if (appAllowed && LiveNotificationManager.notificationsBlocked(context, CourseReminderReceiver.CHANNEL)) View.VISIBLE else View.GONE
        examNotificationSettings.visibility = if (appAllowed && LiveNotificationManager.notificationsBlocked(context, ExamReminderReceiver.CHANNEL)) View.VISIBLE else View.GONE
        reminderExactAlarmButton.visibility = if (exactAllowed) View.GONE else View.VISIBLE
        liveCapability.text = LiveNotificationManager.liveUpdateStatus(context) +
            if (exactAllowed) "" else "\n准点提醒未开启，通知可能延迟。"
        exactAlarmButton.visibility = if (exactAllowed) View.GONE else View.VISIBLE
        notificationSettingsButton.visibility = if (LiveNotificationManager.notificationsBlocked(context))
            View.VISIBLE else View.GONE
        promotedSettingsButton.visibility = if (
            LiveNotificationManager.supportsLiveUpdates() &&
            !LiveNotificationManager.canPostPromotedNotifications(context) &&
            LiveNotificationManager.canOpenPromotedNotificationSettings(context)
        ) View.VISIBLE else View.GONE
    }

    private fun permissionButton(label: String, action: () -> Unit) = Button(context).apply {
        text = label
        visibility = View.GONE
        setOnClickListener { action() }
    }

    private fun openNotificationSettings(channel: String? = null) {
        val manager = context.getSystemService(NotificationManager::class.java)
        if (channel != null && manager.areNotificationsEnabled() && manager.getNotificationChannel(channel) != null) {
            val intent = Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName).putExtra(Settings.EXTRA_CHANNEL_ID, channel)
            if (runCatching { context.startActivity(intent) }.isSuccess) return
        }
        runCatching {
            context.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName))
        }.onFailure { toast("请开启应用通知") }
    }

    private fun openExactAlarmSettings() {
        if (android.os.Build.VERSION.SDK_INT < 31) return
        runCatching {
            context.startActivity(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:${context.packageName}")))
        }.onFailure { toast("请开启准点提醒") }
    }

    /** 持续时长从打开提醒开始计算，不能超过上课时间。 */
    private fun updateLiveLabels(preferredDuration: Int = liveDurationSlider.progress + 1) {
        val lead = liveLeadSlider.progress + PrefsRepository.MIN_LEAD
        liveLeadLabel.text = "上课前 $lead 分钟开始显示"

        // 滑条从零开始，显示范围为 1 到提前分钟数。
        liveDurationSlider.max = lead - 1
        val duration = preferredDuration.coerceIn(1, lead)
        liveDurationSlider.progress = duration - 1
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

    private fun updateExamLabels(preferredDuration: Int = examDurationSlider.progress + 1) {
        val lead = examLeadSlider.progress + PrefsRepository.MIN_LEAD
        examLeadLabel.text = "考试前 $lead 分钟开始显示"
        examDurationSlider.max = lead - 1
        val duration = preferredDuration.coerceIn(1, lead)
        examDurationSlider.progress = duration - 1
        examDurationLabel.text = "显示 $duration 分钟后关闭" +
            if (duration == lead) "（考试时自动关闭）" else "（最长 $lead 分钟）"
    }

    private fun bindNotificationToggle(toggle: GlassSwitch, refreshSliders: Boolean = true,
        save: (Boolean) -> Unit) {
        toggle.setOnCheckedChangeListener { button, checked ->
            if (checked && !notificationsAllowed()) {
                button.isChecked = false
                requestNotificationPermission?.invoke { toggle.isChecked = true }
            } else {
                save(checked)
                if (refreshSliders) updateSliderAvailability()
                onDataChanged?.invoke()
            }
        }
    }

    private fun notificationsAllowed(): Boolean = android.os.Build.VERSION.SDK_INT < 33 ||
        ContextCompat.checkSelfPermission(context, android.Manifest.permission.POST_NOTIFICATIONS) ==
        android.content.pm.PackageManager.PERMISSION_GRANTED

    private fun bindLiveSliders(lead: GlassSeekBar, duration: GlassSeekBar, preview: (Int) -> Unit, exam: Boolean) {
        var durationAtStart = 0
        fun save() {
            AppCore.prefs.saveLiveTiming(lead.progress + PrefsRepository.MIN_LEAD, duration.progress + 1, exam)
            onDataChanged?.invoke()
        }
        bindSlider(lead, onStart = { durationAtStart = duration.progress + 1 },
            preview = { preview(if (it) durationAtStart else duration.progress + 1) }, save = ::save)
        bindSlider(duration, preview = { preview(duration.progress + 1) }, save = ::save)
    }

    private fun bindSlider(slider: GlassSeekBar, onStart: () -> Unit = {}, preview: (Boolean) -> Unit, save: () -> Unit) {
        slider.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            private var start: Int? = null
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (!fromUser) return
                preview(start != null)
                if (start == null) save()
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) {
                start = slider.progress
                onStart()
            }
            override fun onStopTrackingTouch(seekBar: SeekBar?) {
                val changed = start?.let { it != slider.progress } == true
                start = null
                if (changed) save()
            }
        })
    }

    private fun canUseSavedPassword(owner: String) = savedPasswordOwner == owner && rejectedSavedOwner != owner

    private fun updatePasswordHint() {
        password.hint = if (canUseSavedPassword(username.text.toString().trim())) "留空使用已保存的密码" else "密码"
    }

    private fun setLoginAccount(row: AccountRow) {
        savedPasswordOwner = row.username.takeIf { row.hasPassword }
        if (username.text.isBlank()) username.setText(row.username) else updatePasswordHint()
        val changedOwner = accountUsername != row.username
        accountUsername = row.username
        accountName = row.displayName.takeUnless { it == row.username }.orEmpty()
        if (!changedOwner) return
        cachedProfile = null
        refreshedProfile = null
        loadingProfile = null
        val owner = row.username
        localIo.execute {
            val profile = runCatching { profileCache.studentProfile(owner) }.getOrNull() ?: return@execute
            main.post {
                if (localIo.isShutdown || accountUsername != owner || refreshedProfile?.username == owner ||
                    AppCore.account.get()?.username != owner) return@post
                cachedProfile = profile
                bindStudentProfile(profile)
            }
        }
    }

    private fun clearCaptcha() {
        pendingCaptcha = null
        captchaRow.visibility = View.GONE
        captchaInput.text.clear()
        captchaImage.setImageDrawable(null)
    }

    private var loginCheckIssue: PortalIssue? = null

    private fun renderLoginState(state: LoginState, issue: PortalIssue? = null) {
        val previous = loginState
        loginState = state
        loginCheckIssue = issue
        val canLogin = state == LoginState.SIGNED_OUT || state == LoginState.EXPIRED
        val showForm = state == LoginState.SIGNED_OUT || (state == LoginState.EXPIRED &&
            (!canUseSavedPassword(accountUsername) || pendingCaptcha != null))
        val showProfile = accountUsername.isNotEmpty() && state != LoginState.SIGNED_OUT
        if (state == LoginState.VALID && (loginForm.visibility == View.VISIBLE || studentProfile.visibility != View.VISIBLE)) {
            animateSettingsContent(listOf(studentProfile, completeTimetablesTarget, accountActionView(logoutButton)))
        } else if (state == LoginState.EXPIRED && previous.canLogout) {
            animateSettingsContent(listOf(accountActionView(loginButton), loginForm))
        }
        loginForm.visibility = if (showForm) View.VISIBLE else View.GONE
        studentProfile.visibility = if (showProfile) View.VISIBLE else View.GONE
        if (showProfile) bindStudentProfile(cachedProfile)
        accountActions.visibility = if (canLogin || state.canLogout) View.VISIBLE else View.GONE
        showAccountAction(loginButton, canLogin)
        loginButton.text = if (state == LoginState.EXPIRED) "重新登录" else "登录"
        showAccountAction(logoutButton, state.canLogout)
        showAccountAction(checkSessionButton, state == LoginState.UNAVAILABLE)
        if (state == LoginState.VALID) {
            password.text.clear()
            clearCaptcha()
            refreshStudentProfile()
        }
        colorLoginStatus()
    }

    private fun accountActionView(button: Button): View = (button.parent as? GlassActionFrame) ?: button

    private fun showAccountAction(button: Button, shown: Boolean) {
        val visibility = if (shown) View.VISIBLE else View.GONE
        button.visibility = visibility
        accountActionView(button).visibility = visibility
    }

    private fun bindStudentProfile(profile: StudentProfile?, failure: String? = null) {
        if (profile != null && studentProfile.isShown && studentProfile.details.visibility != View.VISIBLE) {
            animateSettingsContent(listOf(studentProfile.details))
        }
        studentProfile.bind(accountUsername, accountName, profile, failure)
    }

    private fun animateSettingsContent(appearing: List<View>) {
        if (!isShown || alpha != 1f || !column.isLaidOut || !ValueAnimator.areAnimatorsEnabled()) return
        val fade = Fade(Fade.IN).apply { appearing.forEach { addTarget(it) } }
        val bounds = ChangeBounds().apply {
            cards.forEach { addTarget(it) }
            addTarget(accountFooter)
        }
        TransitionManager.beginDelayedTransition(column, TransitionSet()
            .addTransition(bounds)
            .addTransition(fade)
            .setDuration(220L)
            .setInterpolator(android.view.animation.DecelerateInterpolator(1.4f)))
    }

    private fun colorLoginStatus(animate: Boolean = true) {
        val indicator = if (loginInProgress) LoginState.SIGNING_IN else loginState
        val color = semesterColor(indicator.color)
        val label = if (indicator == LoginState.UNAVAILABLE) loginCheckIssue?.label ?: "校验失败" else indicator.label
        if (status.text.toString() != label) {
            val previous = status.text.takeIf { animate && isShown && it.isNotEmpty() }
            val from = displayedStatusLightColor
            status.show(label, previous, duration = 240L) { progress ->
                applyStatusLightColor(ColorUtils.blendARGB(from, color, progress))
            }
        } else if (!animate || !status.isTransitioning) {
            if (!animate && status.isTransitioning) status.finish()
            applyStatusLightColor(color)
        }
        status.setTextColor(color)
        studentProfile.retheme(::semesterColor)
    }

    private fun applyStatusLightColor(color: Int) {
        if (displayedStatusLightColor == color) return
        displayedStatusLightColor = color
        statusLight.colors = intArrayOf(ColorUtils.blendARGB(color, Color.WHITE, .3f), color,
            ColorUtils.setAlphaComponent(color, 0))
    }

    private fun refreshStudentProfile() {
        val owner = accountUsername
        val session = ProfileSession(owner, AppCore.session.engine)
        if (refreshedProfile == session || loadingProfile == session || AppCore.account.get()?.username != owner) return
        loadingProfile = session
        profileIo.execute {
            val result = runCatching {
                HttpEngine.withRequestDeadline(System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(8)) {
                    readStudentProfile(session.engine).takeIf { it.studentNumber.isBlank() || it.studentNumber == owner }
                }
            }
            val profile = result.getOrNull()
            if (profile != null && AppCore.session.engine === session.engine) {
                runCatching { profileCache.putStudentProfile(owner, profile) }
            }
            main.post {
                if (loadingProfile != session) return@post
                loadingProfile = null
                if (isFinishingContext() || AppCore.account.get()?.username != owner) return@post
                if (AppCore.session.engine !== session.engine) {
                    if (loginState == LoginState.VALID) refreshLoginStatus()
                    return@post
                }
                if (profile != null) {
                    refreshedProfile = session
                    cachedProfile = profile
                }
                val failure = if (loginState == LoginState.VALID && cachedProfile == null) {
                    result.exceptionOrNull()?.let(PortalIssue::from)?.label
                        ?: if (result.isSuccess) "学籍账号不符" else "学籍读取失败"
                } else null
                bindStudentProfile(cachedProfile, failure)
            }
        }
    }

    internal fun refreshLoginStatus() {
        if (loginInProgress) return
        showSessionStatus()
        sessionStatus.refresh()
    }

    private fun showSessionStatus() {
        if (loginInProgress) return
        val row = AppCore.account.get()
        if (row == null) {
            if (loginState != LoginState.SIGNED_OUT || status.text.isBlank()) renderLoginState(LoginState.SIGNED_OUT)
            return
        }
        val ownerChanged = row.username != accountUsername
        setLoginAccount(row)
        val result = sessionStatus.stateFor(row.username)
        val state = when (result.status) {
            LoginStatusMonitor.Status.CHECKING -> LoginState.CHECKING
            LoginStatusMonitor.Status.VALID -> LoginState.VALID
            LoginStatusMonitor.Status.EXPIRED -> LoginState.EXPIRED
            LoginStatusMonitor.Status.UNAVAILABLE -> LoginState.UNAVAILABLE
        }
        if (ownerChanged || state != loginState || result.issue != loginCheckIssue) renderLoginState(state, result.issue)
        else if (state == LoginState.VALID) refreshStudentProfile()
    }

    internal fun markLoginExpired(name: String) {
        if (loginInProgress) return
        sessionStatus.record(name, valid = false)
    }

    private fun confirmLogout() {
        if (!loginState.canLogout) return
        val host = context as? Activity ?: return
        val account = AppCore.account.get() ?: return
        val owner = account.username
        GlassDialog.show(host, "退出登录？", positive = "确认", negative = null, positiveColor = R.color.countdown_next,
            onPositive = { if (AppCore.account.get()?.username == owner) logout() })
    }

    private fun logout() {
        AppCore.session.logout()
        loginGeneration++
        sessionStatus.clear()
        rejectedSavedOwner = null
        accountUsername = ""
        accountName = ""
        cachedProfile = null
        refreshedProfile = null
        loadingProfile = null
        studentProfile.bind("", "")
        pendingLoginSync = null
        username.text.clear()
        password.text.clear()
        clearCaptcha()
        renderLoginState(LoginState.SIGNED_OUT)
        loginFeedback.show("已退出登录", false)
        onAccountChanged?.invoke()
        rebuildSemesters()
        onDataChanged?.invoke()
    }

    private fun setLoginBusy(busy: Boolean) {
        loginInProgress = busy
        listOf(username, password, captchaInput, loginButton).forEach { it.isEnabled = !busy }
        colorLoginStatus()
    }

    private fun startLogin() {
        if (loginInProgress || (loginState != LoginState.SIGNED_OUT && loginState != LoginState.EXPIRED)) return
        val origin = DialogOrigin.current
        val showForm = loginForm.visibility == View.VISIBLE
        val user = if (showForm) username.text.toString().trim() else accountUsername
        val pass = if (showForm) password.text.toString() else ""
        androidx.core.view.ViewCompat.getWindowInsetsController(this)?.hide(
            androidx.core.view.WindowInsetsCompat.Type.ime())
        val useSaved = pass.isEmpty() && canUseSavedPassword(user)
        if (user.isEmpty() || (pass.isEmpty() && !useSaved)) {
            val missing = when {
                user.isEmpty() && pass.isEmpty() -> "请输入学号密码"
                user.isEmpty() -> "请输入学号"
                else -> "请输入密码"
            }
            loginFeedback.show(missing, busy = false, warning = true)
            return
        }
        val captcha = captchaInput.text.toString().trim().takeIf { captchaRow.visibility == View.VISIBLE }
        val state = pendingCaptcha?.second
        val generation = ++loginGeneration
        setLoginBusy(true)
        authIo.execute {
            val outcome = runCatching { login(user, pass, captcha, state) }.getOrElse { LoginOutcome.failure(it) }
            main.post {
                if (isFinishingContext() || generation != loginGeneration) return@post
                setLoginBusy(false)
                when (outcome) {
                    is LoginOutcome.Success -> {
                        rejectedSavedOwner = null
                        val row = AppCore.account.get()
                        if (row != null) {
                            sessionStatus.record(row.username, valid = true)
                        } else {
                            accountUsername = user
                            accountName = outcome.displayName
                            renderLoginState(LoginState.VALID)
                        }
                        if (row?.hasPassword == false) {
                            loginFeedback.show("登录成功，密码未保存", busy = false, warning = true, shortMessage = "密码未保存")
                        } else {
                            loginFeedback.show("登录成功", busy = false)
                        }
                        onAccountChanged?.invoke()
                        rebuildSemesters()
                        startLoginSync(user, origin)
                        onDataChanged?.invoke()
                    }
                    is LoginOutcome.NeedCaptcha -> {
                        if (!showForm) username.setText(user)
                        pendingCaptcha = user to outcome.state
                        captchaInput.text.clear()
                        captchaImage.setImageBitmap(BitmapFactory.decodeByteArray(
                            outcome.image, 0, outcome.image.size))
                        captchaRow.visibility = View.VISIBLE
                        renderLoginState(loginState)
                        loginFeedback.show("请输入验证码", busy = false, warning = true)
                    }
                    is LoginOutcome.Failed -> {
                        clearCaptcha()
                        if (useSaved && outcome.cause == null && "验证码" !in outcome.message) {
                            rejectedSavedOwner = user
                            if (!showForm) username.setText(user)
                            updatePasswordHint()
                        }
                        renderLoginState(loginState)
                        showLoginFailure(outcome)
                    }
                }
            }
        }
    }

    private fun showLoginFailure(outcome: LoginOutcome.Failed) {
        val message = outcome.message
        val issue = outcome.cause?.let(PortalIssue::from) ?: PortalIssue.fromMessage(message)
        val (label, warning) = when {
            "验证码必须" in message -> "验证码需四位" to true
            "验证码" in message -> "验证码有误" to true
            "已保存的密码不可用" in message -> "请重输密码" to true
            "临时冻结" in message -> "账号已冻结" to true
            "账号已锁定" in message -> "账号已锁定" to true
            "密码" in message && ("错误" in message || "不正确" in message) -> "密码错误" to false
            "登录会话未建立" in message -> "会话建立失败" to false
            "登录请求已失效" in message -> "登录请求失效" to true
            "登录页" in message -> "登录页异常" to false
            issue != null -> issue.label to issue.isWarning
            else -> "登录失败" to false
        }
        loginFeedback.show(message, busy = false, success = false, shortMessage = label, warning = warning)
    }

    private fun startLoginSync(user: String, origin: DialogOrigin?) {
        val today = java.time.LocalDate.now(java.time.ZoneId.of("Asia/Shanghai")).toString()
        if (AppCore.syncEngine.hasCompletedDailyScan(today, user)) {
            if (pendingLoginSync != null) syncFeedback.dismissProgress {}
            pendingLoginSync = null
            return
        }
        if (startSync(origin) { AppCore.syncEngine.syncLoginInformation(user) }) {
            pendingLoginSync = null
            showSyncFeedback("正在同步教务", true)
        } else {
            pendingLoginSync = user to origin
            showSyncFeedback("同步进行中", true)
        }
    }

    private fun showSyncFeedback(message: String, busy: Boolean, success: Boolean = true, shortMessage: String? = null) {
        if (!isFinishingContext() && (context as? cn.wyu.timetable.MainActivity)?.hasOwnedSyncFeedback != true)
            syncFeedback.show(message, busy, success, shortMessage,
                warning = !busy && !success && cn.wyu.timetable.ui.feedback.isRefreshWarning(shortMessage ?: message))
    }

    private fun showSyncFailure(message: String) {
        showSyncFeedback(message, false, false, shortMessage = shortFailureMessage(message, "同步失败"))
    }

    /** 后台查询学期信息，主线程只负责构建界面。 */
    fun rebuildSemesters() {
        updateLiveCapability()
        val owner = AppCore.db.currentOwner()
        completeTimetablesTarget.visibility = if (owner.isBlank()) View.GONE else View.VISIBLE
        updateTimetableImportButton(AppCore.syncEngine.isRunning)
        if (semesterOwner != null && semesterOwner != owner) renderSemesters(emptyList(), owner.isNotBlank())
        semesterOwner = owner
        val generation = rebuildGeneration.incrementAndGet()
        localIo.execute {
            val list = runCatching { AppCore.courses.semestersWithData() }.getOrNull()
            post {
                if (generation != rebuildGeneration.get() || isFinishingContext()) return@post
                if (owner != AppCore.db.currentOwner()) { rebuildSemesters(); return@post }
                if (list != null || semesterBox.childCount == 0) renderSemesters(list.orEmpty(), owner.isNotBlank())
                restoreScrollAnchor()
                semesterReveal.reveal()
            }
        }
    }

    private fun updateTimetableImportButton(running: Boolean) {
        completeTimetablesButton.isEnabled = !running
        completeTimetablesButton.alpha = if (running) 0.45f else 1f
    }

    private fun isFinishingContext(): Boolean = (context as? android.app.Activity)?.let {
        it.isFinishing || it.isDestroyed
    } ?: false

    private fun renderSemesters(list: List<SemesterInfo>, signedIn: Boolean) {
        semesterRows.keys.retainAll(list.mapTo(mutableSetOf()) { it.code })
        val children: List<View> = if (list.isEmpty()) {
            val message = if (signedIn) "暂无课表" else "请先登录再展示课表"
            if (emptySemesters.text != message) emptySemesters.text = message
            emptySemesters.setTextColor(semesterColor(R.color.on_surface_muted))
            listOf(emptySemesters)
        } else buildList {
            list.forEachIndexed { index, info ->
                val entry = semesterRows.getOrPut(info.code) { createSemesterRow(info.code) }
                if (entry.info != info) {
                    val label = info.label.ifBlank { info.code }
                    entry.title.text = label
                    entry.action.contentDescription = "课表：$label"
                    entry.summary.text = buildString {
                        if (info.courseCount > 0 || info.lastSyncAt > 0) append("共 ${info.courseCount} 门") else append("未同步")
                        if (info.lastSyncAt > 0) append(" · ${RefreshTime.text(info.lastSyncAt)}")
                    }
                    entry.info = info
                }
                val top = Glass.dp(context, if (index == 0) 0 else 10)
                if (entry.row.paddingTop != top) entry.row.setPadding(0, top, 0, entry.row.paddingBottom)
                if (index > 0) add(entry.divider)
                add(entry.row)
            }
        }
        val retained = children.toSet()
        if (list.isNotEmpty() && semesterBox.isShown && semesterBox.alpha == 1f) {
            val newRows = children.filter { it.parent !== semesterBox }
            if (newRows.isNotEmpty()) animateSettingsContent(newRows)
        }
        for (i in semesterBox.childCount - 1 downTo 0) {
            if (semesterBox.getChildAt(i) !in retained) semesterBox.removeViewAt(i)
        }
        children.forEachIndexed { index, child ->
            if (semesterBox.getChildAt(index) !== child) {
                if (child.parent === semesterBox) semesterBox.removeView(child)
                semesterBox.addView(child, index)
            }
        }
    }

    private fun createSemesterRow(code: String): SemesterRow {
        val title = TextView(context).apply { setAppTextSize(15f); setTextColor(semesterColor(R.color.on_surface)) }
        val action = Button(context).apply {
            text = "课表"
            setOnClickListener {
                AppCore.prefs.selectedSemester = code
                onSwitchToTimetable?.invoke()
            }
        }
        val summary = TextView(context).apply { setAppTextSize(12f); setTextColor(semesterColor(R.color.on_surface_muted)) }
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 0, 0, Glass.dp(context, 10))
            addView(LinearLayout(context).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(title, LinearLayout.LayoutParams(0, -2, 1f))
                addView(action, LinearLayout.LayoutParams(-2, -2).apply { marginStart = Glass.dp(context, 10) })
            }, LinearLayout.LayoutParams(-1, -2))
            addView(summary)
        }
        Widgets.applyTo(row)
        Widgets.glassButtons(row)
        themeFrame?.let { (fraction, start, end) -> Widgets.retheme(row, themePalette, fraction, start, end) }
        val divider = View(context).apply {
            setBackgroundColor(semesterColor(R.color.grid_line))
            layoutParams = LinearLayout.LayoutParams(-1, 1)
        }
        return SemesterRow(row, divider, title, action, summary)
    }

    private fun semesterColor(id: Int): Int = themeFrame?.let { (fraction, start, end) ->
        themePalette.color(id, fraction, start, end)
    } ?: ContextCompat.getColor(context, id)

}
