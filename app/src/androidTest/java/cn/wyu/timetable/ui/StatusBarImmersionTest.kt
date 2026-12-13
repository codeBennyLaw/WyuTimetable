package cn.wyu.timetable.ui

import android.app.Dialog
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Rect
import android.os.ParcelFileDescriptor
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.test.core.app.ActivityScenario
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
import java.io.File
import java.time.LocalDate
import java.time.ZoneId
import cn.wyu.timetable.ui.dialog.GlassDialog

@RunWith(AndroidJUnit4::class)
class StatusBarImmersionTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private lateinit var scenario: ActivityScenario<MainActivity>
    private lateinit var activity: MainActivity
    private val saved = mutableMapOf<String, String>()
    private val root get() = field(activity, "rootView") as View
    private val settings get() = field(activity, "settingsPage") as SettingsPage
    private fun main(work: () -> Unit) = instrumentation.runOnMainSync(work)
    private fun field(target: Any, name: String) = target.javaClass.getDeclaredField(name)
        .apply { isAccessible = true }.get(target)!!
    private fun topInset() = ViewCompat.getRootWindowInsets(root)!!.getInsets(
        WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()).top
    private fun y(view: View): Int = IntArray(2).also(view::getLocationOnScreen)[1]

    @Before fun save() = main {
        listOf("themeMode", "appFontPercent", "examCheckedDate", "scheduleCheckedDate").forEach {
            saved[it] = AppCore.prefs.getString(it)
        }
        AppCore.prefs.appFontPercent = 100
        val today = LocalDate.now(ZoneId.of("Asia/Shanghai")).toString()
        listOf("examCheckedDate", "scheduleCheckedDate").forEach { AppCore.prefs.putString(it, today) }
    }

    @After fun restore() {
        main {
            @Suppress("UNCHECKED_CAST")
            val dialogs = GlassDialog::class.java.getDeclaredField("openDialogs").apply { isAccessible = true }
                .get(GlassDialog) as List<java.lang.ref.WeakReference<Dialog>>
            dialogs.mapNotNull { it.get() }.forEach { it.dismiss() }
        }
        if (::scenario.isInitialized) scenario.close()
        main {
            saved.forEach { (key, value) -> AppCore.prefs.putString(key, value) }
            TimetableApplication.applyTheme(AppCore.prefs.themeMode)
        }
    }

    private fun launch(mode: String) {
        if (::scenario.isInitialized) scenario.close()
        main { AppCore.prefs.themeMode = mode; TimetableApplication.applyTheme(mode) }
        scenario = ActivityScenario.launch(MainActivity::class.java)
        scenario.onActivity { activity = it }
        await { root.hasWindowFocus() && ViewCompat.getRootWindowInsets(root) != null && topInset() > 0 }
        show(BottomPillBar.Tab.SETTINGS)
        await {
            settings.isLaidOut && settings.alpha == 1f && (field(settings, "column") as View).isLaidOut &&
                !(field(activity, "pageTransition") as PageTransitions).isTransitioning
        }
        main {
            val slider = field(field(settings, "appearance")!!, "fontSizeSlider") as View
            ((slider.parent as View).parent as ViewGroup).getChildAt(0).performClick()
        }
        Thread.sleep(350)
    }

    private fun show(tab: BottomPillBar.Tab) = main {
        MainActivity::class.java.getDeclaredMethod("show", BottomPillBar.Tab::class.java, LocalDate::class.java)
            .apply { isAccessible = true }.invoke(activity, tab, null)
    }

    @Test fun realStatusBarPixelsShowScrolledContentInBothThemesIncludingWhenADialogOpens() {
        for (mode in listOf("light", "dark")) {
            launch(mode)
            val cards = field(settings, "cards") as List<*>
            val first = cards.first() as ViewGroup
            main {
                assertEquals("滚动视口必须从窗口顶端开始", 0, y(settings))
                assertTrue("初始第一张卡片应避开状态栏", y(first) >= topInset())
                assertEquals(Color.TRANSPARENT, activity.window.statusBarColor)
                assertEquals(mode == "light", WindowInsetsControllerCompat(activity.window, activity.window.decorView).isAppearanceLightStatusBars)
            }
            capture("statusbar-$mode-top").recycle()
            main { settings.scrollTo(0, Glass.dp(activity, 120)) }
            Thread.sleep(350)
            capture("statusbar-$mode-scrolled").recycle()
            main {
                settings.scrollTo(0, 0)
                first.setBackgroundColor(Color.MAGENTA)
                for (index in 0 until first.childCount) first.getChildAt(index).visibility = View.INVISIBLE
                settings.scrollTo(0, y(first))
            }
            Thread.sleep(350)
            assertMarkerInActualStatusBar(capture("statusbar-$mode-pixel-proof"))
            lateinit var dialog: Dialog
            main { dialog = GlassDialog.show(activity, "透明状态栏检查", message = "检查弹窗打开后状态栏仍透出页面", negative = null) }
            try {
                Thread.sleep(700)
                main {
                    assertEquals(Color.TRANSPARENT, dialog.window!!.statusBarColor)
                    assertFalse(dialog.window!!.isStatusBarContrastEnforced)
                    assertEquals(0f, dialog.window!!.attributes.dimAmount, 0f)
                }
                // 用状态栏下方同一色块作参照，检验遮罩过渡中两处仍透出同一颜色。
                assertMarkerInActualStatusBar(capture("statusbar-$mode-dialog-proof"), compareContent = true)
            } finally {
                main { dialog.dismiss() }
            }
        }
    }

    @Test fun switchingTabsKeepsFixedHeadersSafeAndRetainsSettingsScrollPosition() {
        launch("light")
        val original = settings
        main { settings.scrollTo(0, Glass.dp(activity, 90)) }
        val scroll = settings.scrollY
        assertTrue(scroll > 0)
        for ((tab, name) in listOf(BottomPillBar.Tab.TIMETABLE to "timetablePage", BottomPillBar.Tab.AGENDA to "agendaPage")) {
            show(tab)
            await { (field(activity, name) as View).isLaidOut }
            main { assertTrue("固定标题不能被状态栏遮住", y(field(activity, name) as View) >= topInset()) }
        }
        show(BottomPillBar.Tab.SETTINGS)
        main { assertSame(original, settings); assertEquals(scroll, settings.scrollY); assertEquals(0, y(settings)) }
    }

    @Test fun focusingAScrolledInputKeepsItClearOfTheStatusBarAndKeyboard() {
        launch("light")
        lateinit var username: EditText
        main {
            settings.scrollTo(0, Glass.dp(activity, 150))
            username = field(settings, "username") as EditText
            username.requestFocus()
            activity.getSystemService(InputMethodManager::class.java).showSoftInput(username, InputMethodManager.SHOW_IMPLICIT)
        }
        await { ViewCompat.getRootWindowInsets(root)!!.isVisible(WindowInsetsCompat.Type.ime()) }
        Thread.sleep(600)
        main {
            val bounds = Rect()
            assertTrue(username.getGlobalVisibleRect(bounds))
            val ime = ViewCompat.getRootWindowInsets(root)!!.getInsets(WindowInsetsCompat.Type.ime()).bottom
            assertTrue("输入框不能进入状态栏", bounds.top >= topInset())
            assertTrue("输入框不能被键盘遮住", bounds.bottom <= root.height - ime)
        }
        capture("statusbar-input-keyboard").recycle()
    }

    private fun assertMarkerInActualStatusBar(bitmap: Bitmap, compareContent: Boolean = false) {
        var top = 0
        main { top = topInset() }
        val x = bitmap.width / 2
        val pixel = bitmap.getPixel(x, top / 2)
        val reference = if (compareContent) bitmap.getPixel(x, top * 2) else Color.MAGENTA
        bitmap.recycle()
        assertTrue("下方内容应保留洋红色标记", Color.red(reference) > 150 &&
            Color.blue(reference) > 150 && Color.green(reference) < 40)
        assertTrue("真实状态栏像素应透出下方卡片，实际 ${Integer.toHexString(pixel)}",
            kotlin.math.abs(Color.red(pixel) - Color.red(reference)) <= 15 &&
                kotlin.math.abs(Color.blue(pixel) - Color.blue(reference)) <= 15 && Color.green(pixel) < 40)
    }

    private fun capture(name: String): Bitmap {
        Thread.sleep(200)
        val bitmap = ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand("screencap -p"))
            .use { requireNotNull(BitmapFactory.decodeStream(it)) }
        File(activity.getExternalFilesDir(null), "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return bitmap
    }

    private fun await(condition: () -> Boolean) {
        repeat(150) {
            var ready = false
            main { ready = runCatching(condition).getOrDefault(false) }
            if (ready) return
            Thread.sleep(100)
        }
        main { assertTrue("窗口布局未完成", condition()) }
    }
}
