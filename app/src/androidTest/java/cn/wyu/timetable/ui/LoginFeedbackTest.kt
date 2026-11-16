package cn.wyu.timetable.ui

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.SystemClock
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.ProgressBar
import android.widget.TextView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cn.wyu.timetable.AppCore
import cn.wyu.timetable.MainActivity
import cn.wyu.timetable.auth.LoginOutcome
import cn.wyu.timetable.net.HttpEngine
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** 登录结果由测试提供，不连接教务、不使用或保存真实账号。 */
@RunWith(AndroidJUnit4::class)
class LoginFeedbackTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private lateinit var activity: MainActivity
    private lateinit var settings: SettingsPage
    private val requests = AtomicInteger()
    private val saved = mutableMapOf<String, String>()
    private val gates = mutableListOf<CountDownLatch>()
    private var outcome: () -> LoginOutcome = { LoginOutcome.Failed("密码错误") }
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
            settings = SettingsPage(activity, login = { _, _, _, _ -> requests.incrementAndGet(); outcome() })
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
            saved.forEach { (key, value) -> AppCore.prefs.putString(key, value) }
        }
    }

    @Test fun emptyInputUsesBottomFeedbackWithoutChangingTheCard() {
        var original = ""
        main { original = status.text.toString(); button.performClick() }
        await { feedback.isShown && !feedback.isLayoutRequested && feedback.height > 0 }
        main {
            assertEquals("请填写学号密码", feedback.contentDescription)
            assertEquals(original, status.text.toString())
            assertEquals(0, requests.get())
            assertBottomFeedback()
        }
    }

    @Test fun progressAndFailureStayGlobalWhenLeavingSettings() {
        val gate = CountDownLatch(1).also { gates += it }
        outcome = { check(gate.await(10, TimeUnit.SECONDS)); LoginOutcome.failure(HttpEngine.ConnectionUnavailable()) }
        var original = ""
        main { fill(); original = status.text.toString(); button.performClick(); button.performClick() }
        try {
            await { feedback.isShown && requests.get() == 1 && !feedback.isLayoutRequested }
            main {
                assertEquals("登录中…", feedback.contentDescription)
                assertEquals(original, status.text.toString())
                assertFalse(button.isEnabled)
                assertEquals(View.VISIBLE, (field(feedback, "progress") as ProgressBar).visibility)
                assertBottomFeedback()
            }
            capture("login-progress")
            main { (field(activity, "pill") as BottomPillBar).onTab!!(BottomPillBar.Tab.TIMETABLE) }
            await { !settings.isShown && feedback.isShown }
            gate.countDown()
            await { feedback.contentDescription == "无法连接教务系统" && button.isEnabled }
            main {
                assertEquals(original, status.text.toString())
                assertEquals(View.GONE, (field(feedback, "progress") as ProgressBar).visibility)
                assertEquals(1, requests.get())
                assertBottomFeedback()
            }
            capture("login-failure-outside-settings")
        } finally { gate.countDown() }
    }

    @Test fun unexpectedRequestFailureEndsTheSpinnerAndAllowsRetry() {
        outcome = { throw java.net.SocketTimeoutException("fixture") }
        main { fill(); button.performClick() }
        await { feedback.contentDescription == "无法连接教务系统" && button.isEnabled }
        outcome = { LoginOutcome.Failed("密码错误") }
        main { button.performClick() }
        await { requests.get() == 2 && feedback.contentDescription == "密码错误" && button.isEnabled }
        main { assertFalse(status.text.contains("密码错误")); assertEquals(View.GONE, (field(feedback, "progress") as View).visibility) }
    }

    @Test fun successUsesShortFeedbackAndKeepsOnlyAccountStateInTheCard() {
        outcome = { LoginOutcome.Success("测试用户") }
        main { fill(); button.performClick() }
        await { feedback.contentDescription == "登录成功" && button.isEnabled }
        main {
            assertEquals("已登录：测试用户", status.text.toString())
            assertEquals("", (field(settings, "password") as EditText).text.toString())
            assertEquals(View.GONE, (field(feedback, "progress") as View).visibility)
            assertBottomFeedback()
        }
        capture("login-success")
        await { !AppCore.syncEngine.isRunning }
        await { feedback.visibility == View.GONE }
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
