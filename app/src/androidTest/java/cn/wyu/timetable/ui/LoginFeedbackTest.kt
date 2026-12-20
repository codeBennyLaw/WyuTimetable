package cn.wyu.timetable.ui

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.SystemClock
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.widget.Button
import android.widget.EditText
import android.widget.ListView
import android.widget.TextView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cn.wyu.timetable.AppCore
import cn.wyu.timetable.MainActivity
import cn.wyu.timetable.R
import cn.wyu.timetable.auth.CaptchaState
import cn.wyu.timetable.auth.LoginOutcome
import cn.wyu.timetable.auth.LoginStatusMonitor
import cn.wyu.timetable.data.AcademicReadRepository
import cn.wyu.timetable.net.HttpEngine
import cn.wyu.timetable.net.StudentProfile
import cn.wyu.timetable.data.SemesterInfo
import cn.wyu.timetable.sync.SemesterSyncSummary
import cn.wyu.timetable.sync.SemesterSyncFailure
import cn.wyu.timetable.sync.SemesterSyncTarget
import org.junit.After
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import cn.wyu.timetable.ui.academic.AcademicRecordPage
import cn.wyu.timetable.ui.academic.DataValueText
import cn.wyu.timetable.ui.dialog.GlassDialog
import cn.wyu.timetable.ui.feedback.FeedbackMark
import cn.wyu.timetable.ui.feedback.RefreshFeedback
import cn.wyu.timetable.ui.settings.StudentProfileView

/** 登录结果由测试提供，不连接教务、不使用或保存真实账号。 */
@RunWith(AndroidJUnit4::class)
class LoginFeedbackTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private lateinit var activity: MainActivity
    private lateinit var settings: SettingsPage
    private val requests = AtomicInteger()
    private val saved = mutableMapOf<String, String>()
    private val gates = mutableListOf<CountDownLatch>()
    private var layoutSemester: String? = null
    private var outcome: () -> LoginOutcome = { LoginOutcome.Failed("密码错误") }
    private var probe: () -> Boolean = { true }
    private var verify: () -> Boolean = { probe() }
    private val sessionStatus = LoginStatusMonitor { verify() }
    private var profile: () -> StudentProfile = {
        StudentProfile("fixture", "学籍样例", "样例学院", "软件工程（工业软件）", "240001")
    }
    private var fixtureAccount = false
    @Volatile private var lastLogin: Pair<String, Boolean>? = null
    private val button get() = field(settings, "loginButton") as Button
    private val status get() = field(settings, "status") as TextView
    private val feedback get() = (field(settings, "loginFeedback\$delegate") as Lazy<*>).value as RefreshFeedback

    @Before fun setup() {
        main {
            assertTrue("仅在无真实账号的独立模拟器运行", AppCore.account.get() == null)
            for (key in listOf("examCheckedDate", "scheduleCheckedDate")) {
                saved[key] = AppCore.prefs.getString(key)
                AppCore.prefs.putString(key, java.time.LocalDate.now(java.time.ZoneId.of("Asia/Shanghai")).toString())
            }
        }
        activity = instrumentation.startActivitySync(Intent(instrumentation.targetContext, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)) as MainActivity
        main {
            settings = SettingsPage(activity, login = { owner, password, _, _ ->
                lastLogin = owner to password.isEmpty()
                requests.incrementAndGet()
                outcome()
            }, sessionStatus = sessionStatus, readStudentProfile = { profile() })
            activity.javaClass.getDeclaredField("settingsPage").apply { isAccessible = true }.set(activity, settings)
            (field(activity, "pill") as BottomPillBar).onTab!!(BottomPillBar.Tab.SETTINGS)
            settings.rebuildSemesters()
        }
        await { activity.hasWindowFocus() && settings.alpha == 1f && (field(settings, "column") as View).alpha == 1f }
    }

    @After fun cleanup() {
        gates.forEach { it.countDown() }
        main {
            if (::activity.isInitialized) activity.finish()
            layoutSemester?.let { AppCore.courses.deleteSemesters(listOf(it)) }
            if (fixtureAccount) {
                AppCore.session.logout()
                AppCore.db.writableDatabase.delete("account", "username = ?", arrayOf("fixture"))
                AppCore.db.writableDatabase.delete("academic_read_cache", "owner = ?", arrayOf("fixture"))
                java.security.KeyStore.getInstance("AndroidKeyStore").apply { load(null); deleteEntry("login-panel-test") }
            }
            saved.forEach { (key, value) -> AppCore.prefs.putString(key, value) }
        }
    }

    @Test fun emptyInputUsesBottomFeedbackWithoutChangingTheCard() {
        var original = ""
        main { original = status.text.toString(); button.performClick() }
        await { feedback.isShown && !feedback.isLayoutRequested && feedback.height > 0 }
        main {
            assertEquals("请输入学号密码", feedback.contentDescription)
            assertEquals(original, status.text.toString())
            assertEquals(0, requests.get())
            assertBottomFeedback()
        }
    }

    @Test fun emptySemesterListAsksToSignIn() {
        val semesterBox = field(settings, "semesterBox") as ViewGroup
        await { (semesterBox.getChildAt(0) as? TextView)?.text == "请先登录再展示课表" }
    }

    @Test fun localLoginIndicatorAndGlobalFailureSurviveLeavingSettings() {
        val gate = CountDownLatch(1).also { gates += it }
        outcome = { check(gate.await(10, TimeUnit.SECONDS)); LoginOutcome.failure(HttpEngine.ConnectionUnavailable()) }
        var original = ""
        main { fill(); original = status.text.toString(); button.performClick(); button.performClick() }
        try {
            await { status.text == "登录中" && requests.get() == 1 && !status.isLayoutRequested &&
                !button.isLayoutRequested && status.currentTextColor == activity.getColor(R.color.countdown_holiday) }
            main {
                assertFalse(button.isEnabled)
                assertFalse(feedback.isShown)
                assertEquals(activity.getColor(R.color.countdown_holiday), status.currentTextColor)
                assertStatusAndActionAligned()
            }
            capture("login-progress")
            main { (field(activity, "pill") as BottomPillBar).onTab!!(BottomPillBar.Tab.TIMETABLE) }
            await { !settings.isShown && status.text == "登录中" }
            gate.countDown()
            await { feedback.contentDescription == "无法连接教务系统" && button.isEnabled }
            main {
                assertEquals(original, status.text.toString())
                assertFalse(feedbackIndicatorOf(feedback).isSpinning)
                assertEquals(FeedbackMark.FAILURE, feedbackIndicatorOf(feedback).mark)
                assertEquals(1, requests.get())
                assertBottomFeedback()
            }
            capture("login-failure-outside-settings")
        } finally { gate.countDown() }
    }

    @Test fun unexpectedRequestFailureEndsTheSpinnerAndAllowsRetry() {
        outcome = { throw java.net.SocketTimeoutException("fixture") }
        main { fill(); button.performClick() }
        await { feedback.contentDescription == "教务请求超时" && button.isEnabled }
        outcome = { LoginOutcome.Failed("密码错误") }
        main { button.performClick() }
        await { requests.get() == 2 && feedback.contentDescription == "密码错误" && button.isEnabled }
        main { assertFalse(status.text.contains("密码错误")); assertFalse(feedbackIndicatorOf(feedback).isSpinning) }
    }

    @Test fun successUsesShortFeedbackAndKeepsOnlyAccountStateInTheCard() {
        outcome = { LoginOutcome.Success("测试用户") }
        main { fill(); button.performClick() }
        await { feedback.contentDescription == "登录成功" && button.isEnabled }
        main {
            assertEquals("登录有效", status.text.toString())
            assertTrue(profileTexts().contains("测试用户"))
            assertFalse(button.isShown)
            assertTrue((field(settings, "logoutButton") as Button).isShown)
            assertEquals("", (field(settings, "password") as EditText).text.toString())
            assertFalse(feedbackIndicatorOf(feedback).isSpinning)
            assertBottomFeedback()
        }
        capture("login-success")
        await { !AppCore.syncEngine.isRunning }
        await { feedback.visibility == View.GONE }
    }

    @Test fun loginProfileAndLateSemesterDataAppearThroughIntermediateFrames() {
        assumeTrue(android.os.Build.VERSION.SDK_INT >= 29 && android.animation.ValueAnimator.areAnimatorsEnabled())
        val identity = field(settings, "studentProfile") as StudentProfileView
        val semesterBox = field(settings, "semesterBox") as ViewGroup
        val card = identity.parent as View
        val identityFrames = mutableListOf<Float>()
        val detailFrames = mutableListOf<Float>()
        val semesterFrames = mutableListOf<Float>()
        val cardHeights = mutableListOf<Int>()
        var originalHeight = 0
        val label = "登录后加载的学期"
        val observer = ViewTreeObserver.OnPreDrawListener {
            if (identity.isShown) identityFrames += identity.transitionAlpha
            if (identity.details.isShown) detailFrames += identity.details.transitionAlpha
            cardHeights += card.height
            val first = semesterBox.getChildAt(0)
            if (first != null && descendants(first).filterIsInstance<TextView>().any { it.text == label }) {
                semesterFrames += first.transitionAlpha
            }
            true
        }
        val releaseProfile = CountDownLatch(1).also { gates += it }
        val profileStarted = CountDownLatch(1)
        profile = {
            profileStarted.countDown()
            check(releaseProfile.await(10, TimeUnit.SECONDS))
            StudentProfile("fixture", "测试用户", "样例院系", "样例专业", "样例班级")
        }
        outcome = { LoginOutcome.Success("测试用户") }
        fun List<Float>.hasFade() = any { it > 0.02f && it < 0.98f }
        try {
            main {
                originalHeight = card.height
                settings.viewTreeObserver.addOnPreDrawListener(observer)
                fill()
                button.performClick()
            }
            await { status.text == "登录有效" && identityFrames.hasFade() && identity.transitionAlpha == 1f }
            main {
                assertTrue("卡片高度经过中间帧", cardHeights.any {
                    it in minOf(card.height, originalHeight) + 1 until maxOf(card.height, originalHeight)
                })
                seedLoginAccount()
                settings.refreshLoginStatus()
            }
            assertTrue(profileStarted.await(3, TimeUnit.SECONDS))
            main { assertFalse(identity.details.isShown) }
            releaseProfile.countDown()
            await { detailFrames.hasFade() && identity.details.transitionAlpha == 1f }
            main {
                val code = "reveal-${java.util.UUID.randomUUID()}"
                layoutSemester = code
                AppCore.courses.upsertSemester(SemesterInfo(code, label, true, 1, 0))
                settings.rebuildSemesters()
            }
            await { semesterFrames.hasFade() && semesterFrames.last() == 1f }
        } finally {
            main { settings.viewTreeObserver.removeOnPreDrawListener(observer) }
        }
    }

    @Test fun expiredAccountRelogsWithSavedPasswordAndOnlyRevealsTheFormOnCredentialFailure() {
        val password = field(settings, "password") as EditText
        val logout = field(settings, "logoutButton") as Button
        val recheck = field(settings, "checkSessionButton") as Button
        main {
            seedLoginAccount()
            probe = { throw HttpEngine.ConnectionUnavailable() }
            settings.refreshLoginStatus()
        }
        await { status.text == "教务连接失败" && recheck.isShown && !password.isShown && !(status as DataValueText).isTransitioning }
        main {
            assertFalse(password.isShown)
            probe = { true }
            recheck.performClick()
        }
        await { status.text == "登录有效" && logout.isShown && !recheck.isShown && !button.isShown && !password.isShown }
        await { profileTexts().containsAll(listOf("学籍样例", "学号 fixture", "样例学院", "软件工程（工业软件）", "240001")) }
        capture("login-panel-valid")
        main {
            assertEquals("样例学院", AcademicReadRepository(AppCore.db).studentProfile("fixture")?.department)
            assertFalse(recheck.isShown)
            assertFalse(button.isShown)
            assertFalse(password.isShown)
            probe = { false }
            settings.refreshLoginStatus()
        }
        await { status.text == "登录失效" && button.isShown && !logout.isShown && !button.isLayoutRequested && button.width > 0 }
        capture("login-panel-expired")
        val release = CountDownLatch(1).also { gates += it }
        outcome = { check(release.await(10, TimeUnit.SECONDS)); LoginOutcome.Failed("密码错误") }
        main {
            assertFalse(logout.isShown)
            assertTrue((field(settings, "studentProfile") as View).isShown)
            assertTrue(profileTexts().contains("样例学院"))
            assertEquals("重新登录", button.text)
            assertFalse(password.isShown)
            assertEquals("", password.text.toString())
            assertStatusAndActionAligned()
            button.performClick()
        }
        await { lastLogin == ("fixture" to true) && status.text == "登录中" && !button.isEnabled }
        release.countDown()
        await { status.text == "登录失效" && password.isShown && button.isEnabled }
        main { assertEquals("密码", password.hint) }
    }

    @Test fun captchaRejectionDoesNotDiscardTheSavedPassword() {
        val password = field(settings, "password") as EditText
        val captcha = field(settings, "captchaInput") as EditText
        main {
            seedLoginAccount()
            probe = { false }
            settings.refreshLoginStatus()
        }
        await { status.text == "登录失效" && button.isShown }
        outcome = { LoginOutcome.NeedCaptcha(byteArrayOf(), CaptchaState(cas = true)) }
        main { button.performClick() }
        await { captcha.isShown && button.isEnabled && feedback.contentDescription == "请输入验证码" }
        main { assertEquals(FeedbackMark.WARNING, feedbackIndicatorOf(feedback).mark) }
        outcome = { LoginOutcome.Failed("验证码错误或不匹配") }
        main { captcha.setText("0000"); button.performClick() }
        await { feedback.contentDescription == "验证码错误或不匹配" && !captcha.isShown }
        main {
            assertFalse(password.isShown)
            assertEquals("重新登录", button.text)
            button.performClick()
        }
        await { requests.get() == 3 && lastLogin == ("fixture" to true) }
    }

    @Test fun coldStartWaitsForRecoveryAndWarmChecksKeepTheValidIndicator() {
        val recoveryStarted = CountDownLatch(1)
        val finishRecovery = CountDownLatch(1).also { gates += it }
        val checks = AtomicInteger()
        main {
            seedLoginAccount()
            verify = {
                if (checks.incrementAndGet() == 1) {
                    recoveryStarted.countDown()
                    check(finishRecovery.await(10, TimeUnit.SECONDS))
                }
                true
            }
            settings.refreshLoginStatus()
        }
        assertTrue(recoveryStarted.await(5, TimeUnit.SECONDS))
        main { assertFalse(button.isShown) }
        finishRecovery.countDown()
        await { status.text == "登录有效" && field(sessionStatus, "pending") == null }
        main { settings.refreshLoginStatus() }
        await { checks.get() == 2 && field(sessionStatus, "pending") == null }
        assertEquals(0, requests.get())
    }

    @Test fun returningToSettingsKeepsTheLastResultUntilTheProbeConfirmsExpiry() {
        val select = (field(activity, "pill") as BottomPillBar).onTab!!
        val started = CountDownLatch(1)
        val finish = CountDownLatch(1).also { gates += it }
        val attempts = AtomicInteger()
        main { seedLoginAccount(); settings.refreshLoginStatus() }
        await { status.text == "登录有效" }
        main {
            probe = {
                attempts.incrementAndGet()
                throw HttpEngine.ConnectionUnavailable()
            }
            select(BottomPillBar.Tab.TIMETABLE)
            select(BottomPillBar.Tab.SETTINGS)
        }
        await { attempts.get() == 1 && field(sessionStatus, "pending") == null }
        main {
            assertEquals("登录有效", status.text.toString())
            probe = {
                attempts.incrementAndGet()
                started.countDown()
                check(finish.await(10, TimeUnit.SECONDS))
                false
            }
            assertTrue(activity.moveTaskToBack(true))
        }
        await { !activity.hasWindowFocus() }
        instrumentation.targetContext.startActivity(Intent(instrumentation.targetContext, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT))
        assertTrue(started.await(5, TimeUnit.SECONDS))
        val animatedColors = mutableSetOf<Int>()
        val light = field(settings, "statusLightView") as android.widget.ImageView
        val drawable = light.drawable as android.graphics.drawable.GradientDrawable
        val initialColor = drawable.colors!![1]
        val sample = ViewTreeObserver.OnPreDrawListener {
            if ((status as DataValueText).isTransitioning && status.text == "登录失效") {
                assertEquals(1f, light.alpha, 0f)
                animatedColors += drawable.colors!![1]
            }
            true
        }
        main {
            assertEquals("登录有效", status.text.toString())
            assertTrue((field(settings, "logoutButton") as Button).isShown)
            assertFalse(button.isShown)
            settings.viewTreeObserver.addOnPreDrawListener(sample)
        }
        try {
            finish.countDown()
            await { status.text == "登录失效" && button.isShown && !(status as DataValueText).isTransitioning }
            main {
                val finalColor = drawable.colors!![1]
                assertEquals(status.currentTextColor, finalColor)
                if (android.animation.ValueAnimator.areAnimatorsEnabled()) {
                    assertTrue(animatedColors.any { it != initialColor && it != finalColor })
                }
            }
        } finally {
            main { settings.viewTreeObserver.removeOnPreDrawListener(sample) }
        }
        main {
            select(BottomPillBar.Tab.TIMETABLE)
            select(BottomPillBar.Tab.SETTINGS)
            settings.refreshLoginStatus()
            assertEquals("登录失效", status.text.toString())
            assertEquals("重新登录", button.text.toString())
            assertNull(field(sessionStatus, "pending"))
            assertEquals(2, attempts.get())
        }
    }

    @Test fun verifiedAcademicSessionRestoresTheValidIndicatorWithoutAnotherProbe() {
        val attempts = AtomicInteger()
        main {
            seedLoginAccount()
            probe = { attempts.incrementAndGet(); false }
            settings.refreshLoginStatus()
        }
        await { status.text == "登录失效" && button.isShown }
        sessionStatus.onVerified("fixture", AppCore.session.engine)
        await { status.text == "登录有效" && !button.isShown }
        sessionStatus.onExpired("fixture", HttpEngine(cn.wyu.timetable.net.CookieJar()))
        instrumentation.waitForIdleSync()
        main { assertEquals("登录有效", status.text.toString()) }
        sessionStatus.onRecoveryFailed("fixture", AppCore.session.engine)
        await { status.text == "登录失效" && button.isShown }
        main { assertEquals(1, attempts.get()) }
    }

    @Test fun automaticRecoveryDisablesReloginAndOnlyExposesItAfterFailure() {
        main { seedLoginAccount(); sessionStatus.record("fixture", valid = true) }
        await { status.text == "登录有效" }
        sessionStatus.onRenewing("fixture", AppCore.session.engine)
        await { status.text == "登录中" && button.isShown }
        main {
            assertFalse(button.isEnabled)
            button.performClick()
            assertEquals(0, requests.get())
        }
        sessionStatus.onRecoveryFailed("fixture", AppCore.session.engine)
        await { status.text == "登录失效" && button.isEnabled }
        sessionStatus.onVerified("fixture", AppCore.session.engine)
        await { status.text == "登录有效" && !button.isShown }
        sessionStatus.onRenewing("fixture", AppCore.session.engine)
        await { status.text == "登录中" }
        sessionStatus.onUnavailable("fixture", AppCore.session.engine, HttpEngine.ConnectionUnavailable())
        await { status.text == "教务连接失败" && (field(settings, "checkSessionButton") as Button).isShown }
    }

    @Test fun confirmedExpiryAttemptsRecoveryBeforeShowingExpired() {
        val started = CountDownLatch(1)
        val finish = CountDownLatch(1).also { gates += it }
        main {
            seedLoginAccount()
            sessionStatus.record("fixture", valid = true)
            probe = { started.countDown(); check(finish.await(10, TimeUnit.SECONDS)); true }
        }
        sessionStatus.onExpired("fixture", AppCore.session.engine)
        assertTrue(started.await(5, TimeUnit.SECONDS))
        main { assertEquals("登录有效", status.text.toString()); assertFalse(button.isShown) }
        finish.countDown()
        await { field(sessionStatus, "pending") == null && status.text == "登录有效" }
    }

    @Test fun reloginAfterTodaysCompleteScanDoesNotStartAnotherAcademicSync() {
        val marker = "dailyScanCompleted:fixture"
        val today = java.time.LocalDate.now(java.time.ZoneId.of("Asia/Shanghai")).toString()
        val starts = AtomicInteger()
        val listener = object : cn.wyu.timetable.sync.SyncEngine.Listener {
            override fun onRunningChanged(running: Boolean) { if (running) starts.incrementAndGet() }
        }
        main {
            seedLoginAccount()
            saved[marker] = AppCore.prefs.getString(marker)
            AppCore.prefs.putString(marker, today)
            probe = { false }
            settings.refreshLoginStatus()
            AppCore.syncEngine.addObserver(listener)
        }
        try {
            await { status.text == "登录失效" && button.isShown }
            outcome = { LoginOutcome.Success("测试用户") }
            main { button.performClick() }
            await { status.text == "登录有效" && feedback.contentDescription == "登录成功" }
            assertEquals(0, starts.get())
        } finally {
            AppCore.syncEngine.removeObserver(listener)
        }
    }

    @Test fun expiredSessionDoesNotStartDailyScanOrShowProgress() {
        val marker = "dailyScanCompleted:fixture"
        val monitor = AppCore.loginStatus
        try {
            main {
                seedLoginAccount()
                saved[marker] = AppCore.prefs.getString(marker)
                AppCore.prefs.putString(marker, "")
                monitor.record("fixture", valid = false)
                activity.javaClass.getDeclaredMethod("requestDailyScan").apply { isAccessible = true }.invoke(activity)
                assertFalse(AppCore.syncEngine.isRunning)
                assertNull(field(activity, "dailyScanFeedback"))
            }
            instrumentation.waitForIdleSync()
            main { assertNull(field(activity, "dailyScanFeedback")) }
        } finally {
            main { monitor.clear() }
        }
    }

    @Test fun wakingOnSettingsKeepsTheValidIndicatorDuringTheProbe() {
        val power = activity.getSystemService(android.os.PowerManager::class.java)
        val started = CountDownLatch(1)
        val finish = CountDownLatch(1).also { gates += it }
        fun shell(command: String) {
            android.os.ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand(command))
                .use { it.readBytes() }
        }
        main { seedLoginAccount(); settings.refreshLoginStatus() }
        await { status.text == "登录有效" }
        main {
            probe = {
                started.countDown()
                check(finish.await(10, TimeUnit.SECONDS))
                true
            }
        }
        try {
            shell("input keyevent KEYCODE_SLEEP")
            await { !power.isInteractive && !activity.hasWindowFocus() }
        } finally {
            shell("input keyevent KEYCODE_WAKEUP")
            shell("wm dismiss-keyguard")
        }
        assertTrue(started.await(8, TimeUnit.SECONDS))
        main { assertEquals("登录有效", status.text.toString()) }
        finish.countDown()
        await { status.text == "登录有效" && field(sessionStatus, "pending") == null }
    }

    @Test fun logoutConfirmsOnceAndAllowsDismissalOutsideOrBack() {
        val logout = field(settings, "logoutButton") as Button
        val profileStarted = CountDownLatch(1)
        val finishProfile = CountDownLatch(1).also { gates += it }
        profile = {
            profileStarted.countDown()
            check(finishProfile.await(15, TimeUnit.SECONDS))
            StudentProfile("fixture", "旧账号资料", "样例学院", "样例专业", "240001")
        }
        main { seedLoginAccount(); settings.refreshLoginStatus() }
        await { status.text == "登录有效" && logout.isShown }
        assertTrue(profileStarted.await(3, TimeUnit.SECONDS))
        val finishCheck = CountDownLatch(1).also { gates += it }
        main {
            probe = { check(finishCheck.await(15, TimeUnit.SECONDS)); false }
            settings.refreshLoginStatus()
        }
        await { status.text == "登录有效" && logout.isShown && !button.isShown && field(sessionStatus, "pending") != null }
        fun open(): android.app.Dialog {
            main { logout.performClick() }
            lateinit var dialog: android.app.Dialog
            await {
                @Suppress("UNCHECKED_CAST")
                val refs = field(GlassDialog, "openDialogs") as List<java.lang.ref.WeakReference<android.app.Dialog>>
                val showing = refs.mapNotNull { it.get() }.lastOrNull { it.isShowing }
                if (showing == null || showing.window?.decorView?.hasWindowFocus() != true) false
                else { dialog = showing; true }
            }
            main {
                assertEquals("fixture", AppCore.account.get()?.username)
                val labels = descendants(dialog.window!!.decorView).filterIsInstance<TextView>().map { it.text.toString() }.toList()
                assertTrue(labels.containsAll(listOf("退出登录？", "确认")))
                assertFalse("取消" in labels)
            }
            return dialog
        }
        val first = open()
        val down = SystemClock.uptimeMillis()
        val location = IntArray(2)
        var outsideY = 0f
        main {
            val decor = first.window!!.decorView
            decor.getLocationOnScreen(location)
            outsideY = location[1] + decor.height / 4f
        }
        for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
            val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action,
                location[0] + 6f, outsideY, 0)
            try { instrumentation.sendPointerSync(event) } finally { event.recycle() }
        }
        await { !GlassDialog.hasOpenDialogs(activity) }
        open()
        instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
        await { !GlassDialog.hasOpenDialogs(activity) }
        val confirmation = open()
        main {
            descendants(confirmation.window!!.decorView).filterIsInstance<TextView>().single { it.text == "确认" }.performClick()
        }
        await { !GlassDialog.hasOpenDialogs(activity) && status.text == "未登录" && button.isShown }
        finishProfile.countDown()
        finishCheck.countDown()
        (field(settings, "profileIo") as java.util.concurrent.ExecutorService).submit {}.get(3, TimeUnit.SECONDS)
        (field(sessionStatus, "io") as java.util.concurrent.ExecutorService).submit {}.get(3, TimeUnit.SECONDS)
        instrumentation.waitForIdleSync()
        main {
            assertNull(AppCore.account.get())
            assertEquals("未登录", status.text)
            assertEquals("fixture", AppCore.account.savedUsername())
            assertEquals("", (field(settings, "username") as EditText).text.toString())
            assertEquals("", (field(settings, "password") as EditText).text.toString())
            assertFalse((field(settings, "studentProfile") as View).isShown)
            assertFalse(profileTexts().contains("旧账号资料"))
        }
    }

    private fun assertStatusAndActionAligned() {
        val statusBounds = Rect()
        val actionBounds = Rect()
        assertTrue(status.getGlobalVisibleRect(statusBounds))
        assertTrue(button.getGlobalVisibleRect(actionBounds))
        assertTrue(statusBounds.left < actionBounds.left)
        assertEquals(statusBounds.centerY().toFloat(), actionBounds.centerY().toFloat(), 1f)
    }

    private fun profileTexts() = descendants(field(settings, "studentProfile") as View)
        .filterIsInstance<TextView>().map { it.text.toString() }.toList()

    private fun seedLoginAccount() {
        val sealed = checkNotNull(cn.wyu.timetable.auth.PasswordVault("login-panel-test").encrypt("fixture-password"))
        AppCore.account.save("fixture", "测试用户", sealed.cipher, sealed.iv)
        fixtureAccount = true
        settings.rebuildSemesters()
    }

    @Test fun syncProgressCompletionAndErrorsNeverMoveTheSettingsCards() {
        val code = "feedback-layout-${java.util.UUID.randomUUID()}"
        main {
            layoutSemester = code
            AppCore.courses.upsertSemester(SemesterInfo(code, "布局验收学期", true, 0, 0))
            settings.rebuildSemesters()
        }
        val box = field(settings, "semesterBox") as View
        val card = box.parent.parent as View
        await {
            !box.isLayoutRequested && !card.isLayoutRequested && descendants(box).filterIsInstance<TextView>()
                .any { it.text == "布局验收学期" && it.isLaidOut && it.width > 0 }
        }
        // 先结束测试学期的入场，再测提示自身是否影响布局。
        main { android.transition.TransitionManager.endTransitions(field(settings, "column") as ViewGroup) }
        await { !box.isLayoutRequested && !card.isLayoutRequested }
        val before = Rect(); var cardHeight = 0; var scroll = 0
        main { box.getGlobalVisibleRect(before); cardHeight = card.height; scroll = settings.scrollY }
        val sync = (field(settings, "syncFeedback\$delegate") as Lazy<*>).value as RefreshFeedback
        val listener = AppCore.syncEngine.listener!!
        val events = listOf<Pair<String, () -> Unit>>(
            "同步教务" to { listener.onProgress("正在刷新 1/20 · 测试学期：正在核对教师、教室与分周安排…") },
            "教务连接失败" to { listener.onFailed("无法连接教务系统；已保留本地数据，请稍后重试") },
            "同步完成" to { listener.onDone(code, "课表、考试、成绩与体测已更新") },
            "部分同步失败" to { listener.onBatchDone(SemesterSyncSummary(2, listOf(code),
                listOf(SemesterSyncFailure(SemesterSyncTarget("fixture", "另一学期"), "读取失败")), false)) },
            "请重新登录" to { listener.onReLoginNeeded("fixture") }
        )
        for ((label, action) in events) {
            main(action)
            await { !box.isLayoutRequested && !card.isLayoutRequested && sync.height > 0 &&
                (field(sync, "label") as TextView).text == label }
            main {
                val after = Rect().also { assertTrue(box.getGlobalVisibleRect(it)) }
                println("提示布局 $label before=$before after=$after statusHeight=${status.height} cardHeight=${card.height} scroll=${settings.scrollY} pageY=${settings.translationY} contentY=${(field(settings, "column") as View).translationY}")
                assertEquals("$label 不能抬高或压低学期列表", before, after)
                assertEquals("卡片高度不随临时状态改变", cardHeight, card.height)
                assertEquals("同步提示不引起页面滚动", scroll, settings.scrollY)
                assertFalse("状态不插回学期内容", descendants(box).filterIsInstance<TextView>().any { label in it.text })
            }
        }
        capture("settings-stable-feedback")
    }

    @Test fun emptyAndErrorMessagesDoNotChangeTheReadingHeaderGeometry() {
        lateinit var more: MorePage
        main { (field(activity, "pill") as BottomPillBar).onTab!!(BottomPillBar.Tab.AGENDA); more = field(activity, "morePage") as MorePage }
        await { more.alpha == 1f && more.clipBounds == null }
        main { descendants(more).single { it.contentDescription == "更多：体测" }.performClick() }
        lateinit var page: AcademicRecordPage
        await { descendants(more).filterIsInstance<AcademicRecordPage>().firstOrNull { it.tab == MoreTab.FITNESS }?.let {
            page = it; field(it, "loading") == false && field(it, "loaded") == true
        } == true }
        val list = field(page, "list") as ListView
        val hint = field(page, "status") as TextView
        val heading = (field(page, "summary") as View).parent.parent as View
        await { page.alpha == 1f && page.clipBounds == null && list.alpha == 1f && !list.isLayoutRequested }
        val before = Rect(); var height = 0
        main { heading.getGlobalVisibleRect(before); height = list.height }
        for (message in listOf("无法连接教务系统", "体测读取失败；本地没有缓存，请稍后重试。\n较长的错误说明也不能改变列表标题的位置。", null)) {
            main {
                page.javaClass.getDeclaredField("readError").apply { isAccessible = true }.set(page, message)
                page.javaClass.getDeclaredMethod("renderStatus").apply { isAccessible = true }.invoke(page)
            }
            await { !hint.isLayoutRequested && !heading.isLayoutRequested }
            main {
                val after = Rect().also { heading.getGlobalVisibleRect(it) }
                assertEquals("空态提示长度变化不改变标题位置", before, after)
                assertEquals("空态提示不挤占列表高度", height, list.height)
                assertTrue("空态完整显示在标题下方的固定区域", hint.top > heading.bottom)
            }
        }
        capture("fixed-reading-empty-state")
    }

    private fun descendants(view: View): Sequence<View> = sequence {
        yield(view)
        if (view is ViewGroup) for (index in 0 until view.childCount) yieldAll(descendants(view.getChildAt(index)))
    }

    private fun fill() {
        (field(settings, "username") as EditText).setText("fixture")
        (field(settings, "password") as EditText).setText("unused")
    }

    private fun assertBottomFeedback() {
        val area = Rect().also { assertTrue(feedback.getGlobalVisibleRect(it)) }
        val root = Rect().also { activity.window.decorView.getGlobalVisibleRect(it) }
        assertTrue("提示挂在页面之外", feedback.parent !== settings && feedback.parent !== field(settings, "column"))
        assertTrue("提示位于下方", area.centerY() > root.top + root.height() * .65f)
        assertTrue("提示完整显示", root.contains(area))
        assertEquals(View.ACCESSIBILITY_LIVE_REGION_POLITE, feedback.accessibilityLiveRegion)
    }

    private fun capture(name: String) {
        instrumentation.uiAutomation.waitForIdle(100, 3_000)
        val bitmap = requireNotNull(instrumentation.uiAutomation.takeScreenshot())
        java.io.File(activity.getExternalFilesDir(null), "411-$name.png").outputStream().use {
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
        bitmap.recycle()
    }

    private fun field(target: Any, name: String): Any? = target.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(target)
    private fun main(action: () -> Unit) = instrumentation.runOnMainSync(action)
    private fun await(check: () -> Boolean) {
        val deadline = SystemClock.uptimeMillis() + 10_000
        while (SystemClock.uptimeMillis() < deadline) {
            var done = false; main { done = check() }; if (done) return; Thread.sleep(25)
        }
        fail("登录提示未进入预期状态")
    }
}
