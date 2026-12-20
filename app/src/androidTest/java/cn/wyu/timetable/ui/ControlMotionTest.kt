package cn.wyu.timetable.ui

import android.app.Dialog
import android.content.Intent
import android.graphics.Matrix
import android.graphics.Color
import android.os.SystemClock
import android.view.Gravity
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.FrameLayout
import android.widget.SeekBar
import android.widget.TextView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cn.wyu.timetable.AppCore
import cn.wyu.timetable.MainActivity
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDate
import java.time.ZoneId
import cn.wyu.timetable.ui.agenda.AgendaEditDialog
import cn.wyu.timetable.ui.dialog.GlassActionFrame
import cn.wyu.timetable.ui.dialog.GlassDialog
import cn.wyu.timetable.ui.settings.SemesterTimetableList

/** 从实际窗口输入验证按钮和数值控件的平面反馈与点击语义。 */
@RunWith(AndroidJUnit4::class)
class ControlMotionTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext
    private lateinit var activity: MainActivity
    private val saved = mutableMapOf<String, String>()
    private var dialog: Dialog? = null
    private var host: FrameLayout? = null
    private var downAt = 0L
    private var startX = 0f
    private var startY = 0f

    @Before fun setUp() {
        main {
            listOf("appFontPercent", "examCheckedDate", "scheduleCheckedDate").forEach {
                saved[it] = AppCore.prefs.getString(it)
            }
            AppCore.prefs.appFontPercent = 100
            listOf("examCheckedDate", "scheduleCheckedDate").forEach {
                AppCore.prefs.putString(it, LocalDate.now(ZoneId.of("Asia/Shanghai")).toString())
            }
        }
        activity = instrumentation.startActivitySync(Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)) as MainActivity
        Thread.sleep(650L)
    }

    @After fun tearDown() = main {
        dialog?.dismiss()
        host?.let { (it.parent as ViewGroup).removeView(it) }
        saved.forEach { (key, value) -> AppCore.prefs.putString(key, value) }
        activity.finish()
    }

    @Test @androidx.test.filters.SdkSuppress(minSdkVersion = 33)
    fun notificationTogglesKeepDeniedGrantedAndDisabledCallbacks() {
        main {
            val bindings = listOf("reminderEnabled" to "reminderEnabled", "examReminderEnabled" to "examReminderEnabled",
                "liveEnabled" to "liveNotifEnabled", "liveEndEnabled" to "liveEndNotifEnabled", "examEnabled" to "liveExamNotifEnabled")
            bindings.forEach { (_, key) -> saved[key] = AppCore.prefs.getString(key); AppCore.prefs.putBool(key, false) }
            var allowed = false
            val permissionContext = object : android.content.ContextWrapper(activity) {
                override fun checkPermission(permission: String, pid: Int, uid: Int): Int =
                    if (permission == android.Manifest.permission.POST_NOTIFICATIONS) {
                        if (allowed) android.content.pm.PackageManager.PERMISSION_GRANTED else android.content.pm.PackageManager.PERMISSION_DENIED
                    } else super.checkPermission(permission, pid, uid)
            }
            val previousListener = AppCore.syncEngine.listener
            val page = SettingsPage(permissionContext)
            try {
                for ((name, key) in bindings) {
                    val toggle = field(page, name) as GlassSwitch
                    var requests = 0; var changes = 0; var granted: (() -> Unit)? = null
                    allowed = false
                    page.onDataChanged = { changes++ }
                    page.requestNotificationPermission = { requests++; granted = it }
                    toggle.isChecked = true
                    assertFalse("$name 拒绝授权时复位", toggle.isChecked)
                    assertFalse(AppCore.prefs.getBool(key, true))
                    assertEquals("$name 只请求一次授权", 1, requests)
                    assertEquals("原生开关复位期间不重复广播回调", 0, changes)
                    allowed = true
                    requireNotNull(granted).invoke()
                    assertTrue("$name 授权后打开原开关", toggle.isChecked)
                    assertTrue(AppCore.prefs.getBool(key, false))
                    assertEquals(1, changes)
                    toggle.isChecked = false
                    assertFalse(AppCore.prefs.getBool(key, true))
                    assertEquals(2, changes)
                }
            } finally {
                page.dispose()
                AppCore.syncEngine.listener = previousListener
            }
        }
    }

    @Test @androidx.test.filters.SdkSuppress(minSdkVersion = 31)
    fun settingsPermissionsHaveActionsInTheirOwnSections() {
        main {
            val launched = mutableListOf<Intent>()
            val intercepted = object : android.content.ContextWrapper(activity) {
                override fun startActivity(intent: Intent) { launched += intent }
            }
            val previousListener = AppCore.syncEngine.listener
            val page = SettingsPage(intercepted)
            try {
                fun section(button: Button) = generateSequence(button as View) { it.parent as? View }
                    .filterIsInstance<ViewGroup>().first { group ->
                        (0 until group.childCount).any { group.getChildAt(it).contentDescription?.endsWith("已收起") == true }
                    }.getChildAt(0).contentDescription.toString()
                val appSettings = field(page, "appNotificationSettings") as Button
                val capsuleSettings = field(page, "notificationSettingsButton") as Button
                val exactSettings = field(page, "reminderExactAlarmButton") as Button
                assertEquals("系统通知，已收起", section(appSettings))
                assertEquals("系统通知，已收起", section(exactSettings))
                assertEquals("胶囊提示，已收起", section(capsuleSettings))
                appSettings.performClick()
                exactSettings.performClick()
                assertEquals(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS, launched[0].action)
                assertEquals(activity.packageName, launched[0].getStringExtra(android.provider.Settings.EXTRA_APP_PACKAGE))
                assertEquals(android.provider.Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, launched[1].action)
                assertEquals("package:${activity.packageName}", launched[1].dataString)
            } finally {
                page.dispose()
                AppCore.syncEngine.listener = previousListener
            }
        }
    }

    @Test fun settingsActionHeightsMatchAndButtonDragDoesNotClick() {
        lateinit var settings: SettingsPage
        main {
            MainActivity::class.java.getDeclaredMethod("show", BottomPillBar.Tab::class.java, LocalDate::class.java)
                .apply { isAccessible = true }.invoke(activity, BottomPillBar.Tab.SETTINGS, null)
            settings = field(activity, "settingsPage") as SettingsPage
            (text(settings, "胶囊提示")!!.parent as View).performClick()
        }
        Thread.sleep(800L)
        lateinit var button: Button
        var clicks = 0
        main {
            val restore = field(settings, "restoreLiveButton") as Button
            val content = ((restore.parent as? GlassActionFrame)?.parent ?: restore.parent) as ViewGroup
            val test = text(content, "测试") as Button
            val login = field(settings, "loginButton") as Button
            assertTrue("常规按钮恢复紧凑高度", test.height < dp(40f))
            assertEquals(login.height, test.height)
            assertEquals(restore.height, test.height)
            button = Button(activity).apply { text = "按钮"; setOnClickListener { clicks++ } }
            Widgets.styleButton(button)
            attach(button)
        }
        Thread.sleep(200L)
        down(button, 0.3f)
        move(-45f, -70f)
        Thread.sleep(300L)
        main {
            assertTrue(button.translationX < 0f)
            assertTrue(button.translationY < -dp(2f))
            assertFlat(button)
        }
        up(-45f, -70f)
        Thread.sleep(1_100L)
        main { assertEquals(0, clicks); assertResting(button) }
        down(button)
        up()
        main { assertEquals(1, clicks) }
    }

    @Test fun dialogActionsFollowFingerAndConfirmOnlyOnTap() {
        var confirmed = 0
        lateinit var button: TextView
        main {
            dialog = GlassDialog.show(activity, "按钮反馈", message = "选择操作", positive = "确定",
                onPositive = { confirmed++ })
        }
        Thread.sleep(500L)
        main { button = text(dialog!!.window!!.decorView, "确定")!! }
        down(button)
        move(-35f, -55f)
        Thread.sleep(300L)
        main { assertTrue(motion(button).translationY < 0f); assertFlat(motion(button)) }
        up(-35f, -55f)
        Thread.sleep(1_100L)
        main { assertTrue(dialog!!.isShowing); assertEquals(0, confirmed); assertResting(motion(button)) }
        down(button)
        up()
        val deadline = SystemClock.uptimeMillis() + 3_000L
        while (dialog!!.isShowing && SystemClock.uptimeMillis() < deadline) Thread.sleep(30L)
        main { assertEquals(1, confirmed); assertFalse(dialog!!.isShowing) }
    }

    @Test fun dragUpdatesInTheInputEventAndSettlesAfterRelease() {
        lateinit var button: Button
        lateinit var pull: GlassMaterial.AnchoredPull
        main {
            button = Button(activity).apply { text = "跟手" }
            attach(button)
            pull = GlassMaterial.dockPull(button)
        }
        Thread.sleep(200)
        main {
            pull.press()
            pull.pull(dp(40f), dp(50f))
            assertTrue("同一输入事件内即更新位置", button.translationX > dp(.5f))
            assertTrue(button.translationY > dp(.5f))
            assertFlat(button)
            pull.release()
        }
        Thread.sleep(1000)
        main { assertResting(button) }
    }

    @Test fun regrabbingKeepsTheCurrentPoseAndReleaseCrossesTheRestingPosition() {
        val compressedAfterCrossing = java.util.concurrent.CountDownLatch(1)
        lateinit var pull: GlassMaterial.AnchoredPull
        var pose = GlassMaterial.PullFrame()
        var released = false
        main {
            val view = Button(activity)
            attach(view)
            pull = GlassMaterial.dockPull(view) { frame ->
                pose = frame
                if (released && frame.offsetX < -dp(1.5f) && frame.scaleX / frame.scaleY < .98f) {
                    compressedAfterCrossing.countDown()
                }
            }
            val start = SystemClock.uptimeMillis()
            pull.press(start)
            pull.pull(dp(18f), 0f, start + 16)
            val shortPull = pose.offsetX
            pull.pull(dp(135f), 0f, start + 116)
            val beforeRegrab = pose
            assertTrue("短拖立即跟手", shortPull > dp(2f))
            assertTrue("长拖能继续拉远", beforeRegrab.offsetX > dp(9f))
            assertTrue("受力轴在拉动时伸长", beforeRegrab.scaleX / beforeRegrab.scaleY > 1.04f)
            pull.release(start + 220)
            pull.press(start + 220)
            pull.pull(0f, 0f, start + 220)
            assertEquals(beforeRegrab, pose)
            released = true
            pull.release(start + 220)
        }
        assertTrue("越过静止点后沿原受力轴压缩",
            compressedAfterCrossing.await(2, java.util.concurrent.TimeUnit.SECONDS))
        Thread.sleep(580L)
        main {
            assertEquals(0f, pose.offsetX, dp(.10f))
            assertEquals(1f, pose.scaleX / pose.scaleY, .002f)
        }
    }

    @Test fun quickReleaseCarriesMomentumButPausedOrCancelledGesturesDoNot() {
        val outward = java.util.concurrent.CountDownLatch(1)
        val maxAdvance = FloatArray(3)
        main {
            for (index in maxAdvance.indices) {
                val view = Button(activity)
                val start = SystemClock.uptimeMillis()
                var releasedFrom: Float? = null
                var offset = 0f
                val pull = GlassMaterial.dockPull(view) { frame ->
                    offset = frame.offsetX
                    releasedFrom?.let {
                        maxAdvance[index] = maxOf(maxAdvance[index], offset - it)
                        if (index == 0 && maxAdvance[index] > dp(.60f)) outward.countDown()
                    }
                }
                pull.press(start)
                pull.pull(dp(26f), 0f, start + 16)
                releasedFrom = offset
                pull.release(start + if (index == 1) 140 else 16, cancelled = index == 2)
            }
        }
        assertTrue("快甩松手后先沿原方向延续运动", outward.await(2, java.util.concurrent.TimeUnit.SECONDS))
        Thread.sleep(580L)
        main {
            assertEquals("停住再松手时直接回位", 0f, maxAdvance[1], dp(.06f))
            assertEquals("取消手势时直接回位", 0f, maxAdvance[2], dp(.06f))
        }
    }

    @Test fun agendaTimeButtonCanBeHeldAndDraggedBeyondItsLayoutInEveryDirection() {
        lateinit var button: TextView
        main {
            dialog = AgendaEditDialog.show(activity, LocalDate.now()) {}
            button = text(dialog!!.window!!.decorView, "09:00")!!
            button.setBackgroundColor(Color.MAGENTA)
        }
        Thread.sleep(600L)
        assertDragVisible(button)
        main { assertTrue(dialog!!.isShowing); assertNotNull(text(dialog!!.window!!.decorView, "新增日程")) }
    }

    @Test fun dynamicSemesterButtonCanBeHeldAndDraggedWithoutRowClipping() {
        lateinit var settings: SettingsPage
        lateinit var button: TextView
        main {
            MainActivity::class.java.getDeclaredMethod("show", BottomPillBar.Tab::class.java, LocalDate::class.java)
                .apply { isAccessible = true }.invoke(activity, BottomPillBar.Tab.SETTINGS, null)
            settings = field(activity, "settingsPage") as SettingsPage
            // 空白测试设备上折叠后的设置可能完全放得下，先用真实展开项形成滚动范围。
            (text(settings, "个性化")!!.parent as View).performClick()
        }
        Thread.sleep(600L)
        main {
            val semesterBox = field(settings, "semesterBox") as SemesterTimetableList
            semesterBox.render(
                listOf(cn.wyu.timetable.data.SemesterInfo("motion-test", "手势测试学期", true, 1, 0)),
                signedIn = true
            )
            button = text(semesterBox, "课表")!!
            button.setBackgroundColor(Color.MAGENTA)
            (field(settings, "completeTimetablesTarget") as View).visibility = View.VISIBLE
            val rect = android.graphics.Rect(0, 0, button.width, button.height)
            button.requestRectangleOnScreen(rect, true)
        }
        Thread.sleep(450L)
        main {
            val action = motion(button)
            val row = action.parent as ViewGroup
            val labels = row.getChildAt(0)
            assertEquals("课表按钮与标题和摘要整体垂直居中",
                labels.top + labels.height / 2f, action.top + action.height / 2f, 1f)
            val summary = text(labels, "共 1 门")!!
            val footer = motion(field(settings, "completeTimetablesButton") as View)
            val summaryY = IntArray(2).also(summary::getLocationOnScreen)[1]
            val footerY = IntArray(2).also(footer::getLocationOnScreen)[1]
            assertTrue("补齐课表紧接学期摘要", (footerY - summaryY - summary.height) in 0..dp(16f).toInt())
        }
        assertDragVisible(button)
        // 松手后仍能从按钮开始正常滚动，长按捕获不能遗留到下一次手势。
        val before = settings.scrollY
        main { assertTrue("滚动衔接检查需要实际可滚动内容", settings.canScrollVertically(1)) }
        down(button)
        move(0f, -40f)
        Thread.sleep(40L)
        move(0f, -80f)
        Thread.sleep(40L)
        move(0f, -130f)
        up(0f, -130f)
        Thread.sleep(250L)
        main { assertTrue("普通滑动仍交给页面：before=$before after=${settings.scrollY} " +
            "content=${settings.getChildAt(0).height} viewport=${settings.height} button=${button.isAttachedToWindow}",
            settings.scrollY > before) }
    }

    private fun assertDragVisible(view: View) {
        val moving = motion(view)
        listOf(-150f to 0f, 150f to 0f, 0f to -90f, 0f to 90f).forEach { (dx, dy) ->
            val original = android.graphics.Rect()
            main {
                val at = IntArray(2)
                view.getLocationOnScreen(at)
                original.set(at[0], at[1], at[0] + view.width, at[1] + view.height)
            }
            down(view)
            // 等实际长按进入捕获阶段；慢帧下单纯 sleep 可能赶在长按回调前注入拖动。
            @Suppress("UNCHECKED_CAST")
            val controllers = AnchoredTouch::class.java.getDeclaredField("installed").apply { isAccessible = true }
                .get(null) as Map<View, java.lang.ref.WeakReference<*>>
            val controller = controllers[view]!!.get()!!
            val holdDeadline = SystemClock.uptimeMillis() + 3000L
            var held = false
            while (!held && SystemClock.uptimeMillis() < holdDeadline) {
                main { held = field(controller, "held") as Boolean }
                if (!held) Thread.sleep(30L)
            }
            assertTrue("长按应取得跟手手势", held)
            move(dx, dy)
            Thread.sleep(280L)
            val sample = FloatArray(2)
            main {
                assertFlat(moving)
                // 在原始布局范围外取样，直接确认绘制越过了原来的裁切边界。
                sample[0] = if (dx < 0f) original.left - dp(1f) else if (dx > 0f) original.right + dp(1f) else original.exactCenterX()
                sample[1] = if (dy < 0f) original.top - dp(1f) else if (dy > 0f) original.bottom + dp(1f) else original.exactCenterY()
            }
            val window = dialog?.window ?: activity.window
            val windowOrigin = IntArray(2)
            val copied = java.util.concurrent.CountDownLatch(1)
            lateinit var screenshot: android.graphics.Bitmap
            var result = android.view.PixelCopy.ERROR_UNKNOWN
            main {
                val decor = window.decorView
                decor.getLocationOnScreen(windowOrigin)
                screenshot = android.graphics.Bitmap.createBitmap(decor.width, decor.height, android.graphics.Bitmap.Config.ARGB_8888)
                android.view.PixelCopy.request(window, screenshot, {
                    result = it
                    copied.countDown()
                }, android.os.Handler(android.os.Looper.getMainLooper()))
            }
            assertTrue(copied.await(2, java.util.concurrent.TimeUnit.SECONDS))
            assertEquals(android.view.PixelCopy.SUCCESS, result)
            java.io.File(context.getExternalFilesDir(null), "control-drag-${dx.toInt()}-${dy.toInt()}.png").outputStream().use {
                screenshot.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
            }
            val color = screenshot.getPixel(sample[0].toInt() - windowOrigin[0], sample[1].toInt() - windowOrigin[1])
            screenshot.recycle()
            assertTrue("拖动 ($dx, $dy) 后边缘应完整显示，实际颜色 ${Integer.toHexString(color)}，位置 ${sample.toList()}，位移 ${moving.translationX},${moving.translationY}",
                Color.red(color) > 190 && Color.blue(color) > 190 && Color.green(color) < 150)
            up(dx, dy)
            Thread.sleep(900L)
            main { assertResting(moving) }
        }
    }


    @Test fun switchTrackAndDropletShareEveryIntermediatePosition() {
        lateinit var toggle: GlassSwitch
        lateinit var input: View
        lateinit var track: View
        lateinit var bead: View
        val fractions = mutableListOf<Float>()
        main {
            toggle = GlassSwitch(activity, "连续过渡")
            attach(toggle)
            input = field(toggle, "input") as View
            track = field(toggle, "track") as View
            bead = field(toggle, "droplet") as View
        }
        Thread.sleep(250)
        val observer = android.view.ViewTreeObserver.OnPreDrawListener {
            val fraction = field(track, "fraction") as Float
            fractions += fraction
            val travel = Glass.dp(activity, 20).toFloat()
            assertEquals("底色进度应与液滴位置一致", track.left + Glass.dp(activity, 2) + travel * fraction, bead.left.toFloat(), 1f)
            true
        }
        try {
            main { toggle.viewTreeObserver.addOnPreDrawListener(observer); toggle.isChecked = true }
            Thread.sleep(650)
            main {
                assertTrue(toggle.isChecked)
                if (android.animation.ValueAnimator.areAnimatorsEnabled()) assertTrue(fractions.any { it > .01f && it < .99f })
                input.performClick(); input.performClick()
            }
            Thread.sleep(650)
            main { assertTrue(toggle.isChecked); assertEquals(1f, field(track, "fraction") as Float, 0f) }
        } finally { main { toggle.viewTreeObserver.removeOnPreDrawListener(observer) } }
    }

    @Test fun actionAvailabilityFadesWhileClicksAndThemeChangesUseTheCurrentState() {
        lateinit var action: DockRefreshButton
        lateinit var button: View
        lateinit var icon: View
        var clicks = 0
        val alphas = mutableListOf<Float>()
        main {
            action = DockRefreshButton(activity, "动作样例", compact = true, floating = false) { clicks++ }
            attach(action)
            button = field(action, "button") as View
            icon = field(action, "icon") as View
        }
        Thread.sleep(250)
        val observer = android.view.ViewTreeObserver.OnPreDrawListener { alphas += icon.alpha; true }
        try {
            main {
                action.viewTreeObserver.addOnPreDrawListener(observer)
                action.setBusy(true)
                assertFalse(button.isEnabled)
                button.performClick()
                assertEquals(0, clicks)
                action.retheme(.5f, false, true)
            }
            Thread.sleep(650)
            main {
                assertEquals(.405f, icon.alpha, .01f)
                if (android.animation.ValueAnimator.areAnimatorsEnabled()) assertTrue(alphas.any { it > .42f && it < .98f })
                action.setBusy(false); action.setBusy(true); action.setBusy(false)
            }
            Thread.sleep(650)
            main {
                assertEquals(1f, icon.alpha, 0f)
                assertTrue(button.isEnabled)
                button.performClick()
                assertEquals(1, clicks)
            }
        } finally { main { action.viewTreeObserver.removeOnPreDrawListener(observer) } }
    }

    @Test fun sliderDropletStaysFlatAndReturnsToTheExactSelectedValue() {
        lateinit var slider: GlassSeekBar
        lateinit var input: SeekBar
        lateinit var bead: View
        main {
            slider = GlassSeekBar(activity).apply { max = 100; progress = 20 }
            Widgets.styleSlider(slider)
            attach(slider)
            input = field(slider, "input") as SeekBar
            bead = field(slider, "droplet") as View
        }
        Thread.sleep(250L)
        down(input, 0.2f)
        var targetDx = 0f
        main { targetDx = input.width * 0.55f / activity.resources.displayMetrics.density }
        move(targetDx, -8f)
        Thread.sleep(300L)
        main {
            assertEquals("width=${input.width}, start=$startX,$startY, delta=$targetDx, position=${IntArray(2).also(input::getLocationOnScreen).toList()}", 75, slider.progress)
            assertTrue(bead.scaleY > 1.04f)
            assertFlat(bead)
            assertTrue(kotlin.math.hypot(bead.translationX, bead.translationY) <= dp(4f))
            assertClearOptics(bead)
            slider.setGlassColors(activity.getColor(cn.wyu.timetable.R.color.accent),
                activity.getColor(cn.wyu.timetable.R.color.grid_line))
            assertEquals(75, slider.progress)
            assertFlat(bead)
            assertClearOptics(bead)
        }
        up(targetDx, -8f)
        Thread.sleep(1_100L)
        main {
            assertEquals(75, slider.progress)
            assertResting(bead)
            val center = dp(12f) + (slider.width - dp(24f)) * 0.75f
            assertEquals(center, bead.left + bead.width / 2f, 1f)
            assertClearOptics(bead)
            slider.setSliderEnabled(false)
        }
        down(input, 0.4f)
        up()
        main { assertEquals("禁用后触摸不应改变数值", 75, slider.progress) }
    }

    @Test fun switchDropletTracksItsValueWithoutTiltAndCancelKeepsSelection() {
        lateinit var toggle: GlassSwitch
        lateinit var bead: View
        lateinit var input: View
        lateinit var track: View
        main {
            toggle = GlassSwitch(activity, "开关")
            Widgets.styleSwitch(toggle)
            attach(toggle)
            bead = field(toggle, "droplet") as View
            input = field(toggle, "input") as View
            track = field(toggle, "track") as View
        }
        Thread.sleep(250L)
        down(bead)
        move(24f, -2f)
        Thread.sleep(300L)
        main {
            assertFlat(bead)
            assertClearOptics(bead)
            assertEquals(track.left + dp(22f), bead.left.toFloat(), 1f)
        }
        up(24f, -2f)
        Thread.sleep(1_100L)
        main { assertTrue(toggle.isChecked); assertResting(bead) }
        down(bead)
        move(-24f, 0f)
        pointer(MotionEvent.ACTION_CANCEL, -24f, 0f)
        Thread.sleep(1_100L)
        main {
            assertTrue(toggle.isChecked)
            assertResting(bead)
            assertEquals(track.left + dp(22f), bead.left.toFloat(), 1f)
            input.performClick(); input.performClick()
        }
        Thread.sleep(500L)
        main { assertTrue(toggle.isChecked); assertEquals(track.left + dp(22f), bead.left.toFloat(), 1f) }
    }

    private fun attach(view: View) {
        host = FrameLayout(activity).apply {
            clipChildren = false; clipToPadding = false
            elevation = dp(40f)
            isClickable = true
            setBackgroundColor(activity.getColor(cn.wyu.timetable.R.color.app_bg))
            addView(view, FrameLayout.LayoutParams(dp(280f).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
        }
        (activity.window.decorView as ViewGroup).addView(host,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(300f).toInt(), Gravity.CENTER))
    }

    private fun assertFlat(view: View) {
        assertEquals(0f, view.rotationX, 0f); assertEquals(0f, view.rotationY, 0f)
        val values = FloatArray(9)
        view.matrix.getValues(values)
        listOf(Matrix.MSKEW_X, Matrix.MSKEW_Y, Matrix.MPERSP_0, Matrix.MPERSP_1).forEach {
            assertEquals(0f, values[it], 0.0001f)
        }
    }

    private fun assertResting(view: View) {
        assertFlat(view)
        assertEquals(0f, view.translationX, 0.25f); assertEquals(0f, view.translationY, 0.25f)
        assertEquals(1f, view.scaleX, 0.002f); assertEquals(1f, view.scaleY, 0.002f)
    }
    private fun motion(view: View): View = view.parent as? GlassActionFrame ?: view

    private fun assertClearOptics(view: View) {
        val renderer = field(view, "glass")!!
        assertNotNull(field(field(renderer, "impl")!!, "liquidShader"))
        val config = field(renderer, "config") as com.qmdeve.liquidglass.Config
        assertEquals(0f, config.BLUR_RADIUS, 0f)
        assertTrue(config.REFRACTION_HEIGHT > 0f)
        assertTrue(config.DISPERSION >= 0.30f)
    }

    private fun down(view: View, fraction: Float = 0.5f) {
        main {
            val at = IntArray(2)
            view.getLocationOnScreen(at)
            startX = at[0] + view.width * fraction
            startY = at[1] + view.height / 2f
        }
        downAt = SystemClock.uptimeMillis()
        pointer(MotionEvent.ACTION_DOWN)
    }
    private fun move(dx: Float, dy: Float) = pointer(MotionEvent.ACTION_MOVE, dx, dy)
    private fun up(dx: Float = 0f, dy: Float = 0f) = pointer(MotionEvent.ACTION_UP, dx, dy)
    private fun pointer(action: Int, dx: Float = 0f, dy: Float = 0f) {
        MotionEvent.obtain(downAt, SystemClock.uptimeMillis(), action, startX + dp(dx), startY + dp(dy), 0).also {
            it.source = InputDevice.SOURCE_TOUCHSCREEN
            instrumentation.sendPointerSync(it); it.recycle()
        }
    }
    private fun text(view: View, value: String): TextView? {
        if (view is TextView && view.text.toString() == value) return view
        if (view is ViewGroup) for (i in 0 until view.childCount) text(view.getChildAt(i), value)?.let { return it }
        return null
    }
    private fun field(instance: Any, name: String): Any? = instance.javaClass.getDeclaredField(name)
        .apply { isAccessible = true }.get(instance)
    private fun dp(value: Float) = value * activity.resources.displayMetrics.density
    private fun main(block: () -> Unit) = instrumentation.runOnMainSync(block)
}
