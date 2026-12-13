package cn.wyu.timetable.ui

import android.accessibilityservice.AccessibilityServiceInfo
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.view.PixelCopy
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import android.view.autofill.AutofillManager
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cn.wyu.timetable.AppCore
import cn.wyu.timetable.MainActivity
import cn.wyu.timetable.TimetableApplication
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** 通过系统自动填充服务填入虚拟账号，不点击登录、不保存凭据、不访问教务。 */
@RunWith(AndroidJUnit4::class)
class LoginAutofillTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val automation get() = instrumentation.uiAutomation
    private val saved = mutableMapOf<String, String>()
    private var previousService: String? = null
    private var previousFlags = 0
    private var activity: MainActivity? = null

    @Before fun setup() {
        check(Build.HARDWARE in listOf("ranchu", "goldfish")) { "仅用于独立模拟器" }
        previousService = Settings.Secure.getString(instrumentation.targetContext.contentResolver, "autofill_service")
        previousFlags = automation.serviceInfo.flags
        automation.serviceInfo = automation.serviceInfo.apply {
            flags = flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
        }
        setService("${instrumentation.context.packageName}/${FixtureAutofillService::class.java.name}")
        main {
            for (key in listOf("themeMode", "examCheckedDate", "scheduleCheckedDate")) saved[key] = AppCore.prefs.getString(key)
            val today = java.time.LocalDate.now(java.time.ZoneId.of("Asia/Shanghai")).toString()
            AppCore.prefs.putString("examCheckedDate", today); AppCore.prefs.putString("scheduleCheckedDate", today)
        }
    }

    @After fun cleanup() {
        main {
            activity?.getSystemService(AutofillManager::class.java)?.cancel()
            activity?.finish()
            saved.forEach { (key, value) -> AppCore.prefs.putString(key, value) }
            TimetableApplication.applyTheme(AppCore.prefs.themeMode)
        }
        setService(previousService)
        automation.serviceInfo = automation.serviceInfo.apply { flags = previousFlags }
    }

    @Test fun realAutofillKeepsBothLoginFieldsRoundedAndUnchangedInBothThemes() {
        for (mode in listOf("light", "dark")) {
            main {
                activity?.getSystemService(AutofillManager::class.java)?.cancel(); activity?.finish()
                AppCore.prefs.themeMode = mode; TimetableApplication.applyTheme(mode)
            }
            val host = instrumentation.startActivitySync(Intent(instrumentation.targetContext, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)) as MainActivity
            activity = host
            lateinit var settings: SettingsPage
            lateinit var username: EditText
            lateinit var password: EditText
            main {
                (field(host, "pill") as BottomPillBar).onTab!!(BottomPillBar.Tab.SETTINGS)
                settings = field(host, "settingsPage") as SettingsPage
                username = field(settings, "username") as EditText
                password = field(settings, "password") as EditText
            }
            await {
                host.hasWindowFocus() && settings.isShown && settings.alpha == 1f &&
                    (field(settings, "column") as View).alpha == 1f && username.width > 0 &&
                    (field(host, "pageTransition") as PageTransitions).isTransitioning.not() &&
                    (field(host, "timetablePage") as View?)?.isShown != true
            }
            val manager = host.getSystemService(AutofillManager::class.java)
            await { manager.isEnabled }
            val originalBackgrounds = listOf(username.background, password.background)
            val before = pixels(listOf(username, password))
            main { username.requestFocus(); manager.requestAutofill(username) }
            chooseDataset()
            await { username.text.toString() == FixtureAutofillService.USERNAME && password.text.toString() == FixtureAutofillService.PASSWORD }
            main {
                host.getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(username.windowToken, 0)
                settings.requestFocus()
                assertSame(originalBackgrounds[0], username.background)
                assertSame(originalBackgrounds[1], password.background)
                assertTrue("保留密码遮挡", password.transformationMethod is android.text.method.PasswordTransformationMethod)
            }
            instrumentation.waitForIdleSync(); SystemClock.sleep(200)
            val after = pixels(listOf(username, password))
            before.zip(after).forEachIndexed { index, (old, current) ->
                val difference = maxOf(kotlin.math.abs(Color.red(old) - Color.red(current)),
                    kotlin.math.abs(Color.green(old) - Color.green(current)), kotlin.math.abs(Color.blue(old) - Color.blue(current)))
                assertTrue("$mode 自动填充后第 $index 处圆角或底色改变：$difference", difference <= 8)
            }
            main {
                username.setText("手动修改样例")
                assertEquals("自动填充后仍可手动编辑", "手动修改样例", username.text.toString())
            }
        }
    }

    private fun chooseDataset() {
        val end = SystemClock.uptimeMillis() + 8000
        while (SystemClock.uptimeMillis() < end) {
            val match = automation.windows.asSequence().mapNotNull { it.root }
                .flatMap { it.findAccessibilityNodeInfosByText(FixtureAutofillService.LABEL).asSequence() }.firstOrNull()
            if (match != null) {
                var target: AccessibilityNodeInfo? = match
                while (target != null && !target.isClickable) target = target.parent
                if (target?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true) return
            }
            SystemClock.sleep(50)
        }
        fail("系统自动填充选项未出现")
    }
    private fun pixels(fields: List<EditText>): List<Int> {
        val window = activity!!.window
        val decor = window.decorView
        val bitmap = Bitmap.createBitmap(decor.width, decor.height, Bitmap.Config.ARGB_8888)
        val copied = CountDownLatch(1)
        val handler = Handler(Looper.getMainLooper())
        var status = PixelCopy.ERROR_UNKNOWN
        val copy = Runnable {
            PixelCopy.request(window, bitmap, {
                status = it
                copied.countDown()
            }, handler)
        }
        main {
            // 从设置页已提交的窗口帧取样，避免合成器仍显示退场页。
            if (Build.VERSION.SDK_INT >= 29) {
                decor.viewTreeObserver.registerFrameCommitCallback { handler.post(copy) }
            } else {
                decor.postOnAnimation { handler.post(copy) }
            }
            decor.invalidate()
        }
        assertTrue(copied.await(5, TimeUnit.SECONDS))
        assertEquals(PixelCopy.SUCCESS, status)
        val result = fields.flatMap { view ->
            val position = IntArray(2); main { view.getLocationInWindow(position) }
            listOf(1 to 1, view.width - 2 to 1, 1 to view.height - 2, view.width - 2 to view.height - 2,
                view.width - 12 to view.height / 2, view.width / 2 to view.height - 6).map { (x, y) ->
                bitmap.getPixel(position[0] + x, position[1] + y)
            }
        }
        bitmap.recycle()
        return result
    }
    private fun setService(component: String?) {
        automation.adoptShellPermissionIdentity("android.permission.WRITE_SECURE_SETTINGS")
        try { Settings.Secure.putString(instrumentation.targetContext.contentResolver, "autofill_service", component) }
        finally { automation.dropShellPermissionIdentity() }
    }
    private fun field(target: Any, name: String) = target.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(target)
    private fun main(block: () -> Unit) = instrumentation.runOnMainSync(block)
    private fun await(check: () -> Boolean) {
        val end = SystemClock.uptimeMillis() + 8000
        while (SystemClock.uptimeMillis() < end) {
            var ready = false; main { ready = check() }; if (ready) return
            SystemClock.sleep(25)
        }
        fail("等待自动填充状态超时")
    }
}
