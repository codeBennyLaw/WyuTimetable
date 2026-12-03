package cn.wyu.timetable.ui

import android.app.Dialog
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.os.Bundle
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cn.wyu.timetable.AppCore
import cn.wyu.timetable.MainActivity
import com.qmdeve.liquidglass.widget.LiquidGlassView
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.lang.ref.WeakReference
import java.time.LocalDate
import java.time.ZoneId
import cn.wyu.timetable.ui.agenda.AgendaEditDialog
import cn.wyu.timetable.ui.dialog.CalendarDatePicker
import cn.wyu.timetable.ui.dialog.DialogFrostedColumn
import cn.wyu.timetable.ui.dialog.GlassActionFrame
import cn.wyu.timetable.ui.dialog.GlassDialog

/** 从实际窗口检查栈的输入、遮罩、生命周期、采样，以及内容测量的开销。 */
@RunWith(AndroidJUnit4::class)
class DialogLayerStateTest {
    @Test fun editorGlassIsReadyBeforeItsFirstDrawInsteadOfBeingInsertedDuringEntry() {
        var firstDraw = false
        var failure: Throwable? = null
        lateinit var dialog: Dialog
        main {
            dialog = AgendaEditDialog.show(activity, LocalDate.of(2041, 4, 15),
                cn.wyu.timetable.data.ManualAgenda(id = 999999, title = "首帧玻璃验收", date = "2041-04-15",
                    startTime = "09:00", endTime = "10:00", tags = listOf("课程"))) {}
            val observer = dialog.window!!.decorView.viewTreeObserver
            observer.addOnPreDrawListener(object : android.view.ViewTreeObserver.OnPreDrawListener {
                override fun onPreDraw(): Boolean {
                    dialog.window!!.decorView.viewTreeObserver.removeOnPreDrawListener(this)
                    try {
                        val materials = descendants(dialog.window!!.decorView).filterIsInstance<LiquidGlassView>()
                        assertEquals("窗口、时间和三个操作按钮均有玻璃", 6, materials.size)
                        materials.forEach { material ->
                            val shader = field(material, "glass")
                            assertNotNull("首帧就已测量和挂载玻璃层", shader)
                            assertTrue((shader as View).width > 0 && shader.height > 0)
                            assertNotNull("首帧已有渲染后端", field(shader, "impl"))
                        }
                    } catch (error: Throwable) { failure = error }
                    finally { firstDraw = true }
                    return true
                }
            })
        }
        await { firstDraw && resting(panel(dialog)) }
        failure?.let { throw it }
    }

    @Test fun wholeWindowTransformsReuseButtonSamplesAndContentInvalidationRefreshesThem() {
        var recordings = 0
        lateinit var dialog: Dialog
        main {
            dialog = AgendaEditDialog.show(activity, LocalDate.of(2041, 4, 15),
                cn.wyu.timetable.data.ManualAgenda(id = 999999, title = "按钮采样复用", date = "2041-04-15",
                    startTime = "09:00", endTime = "10:00", location = "测试地点", tags = listOf("课程", "实验"))) {}
        }
        await { resting(panel(dialog)) }
        main {
            column(dialog).background = object : android.graphics.drawable.Drawable() {
                override fun draw(canvas: Canvas) { recordings++; canvas.drawColor(Color.GREEN) }
                override fun setAlpha(alpha: Int) = Unit
                override fun setColorFilter(filter: android.graphics.ColorFilter?) = Unit
                @Suppress("DEPRECATION") override fun getOpacity() = android.graphics.PixelFormat.OPAQUE
            }
        }
        Thread.sleep(1000)
        var before = 0
        main { before = recordings }
        repeat(10) { step ->
            main { panel(dialog).scaleX = .9f + step * .01f }
            Thread.sleep(35)
        }
        main {
            panel(dialog).scaleX = 1f
            assertTrue("整体缩放不能重新采样静止的按钮内容：${recordings - before}", recordings - before <= 2)
            before = recordings
            column(dialog).invalidate()
        }
        await { recordings > before }
    }

    @Test fun scrollingFormAndThreeFooterActionsShareOneLiveBodyRecordingPerFrame() {
        var bodyDraws = 0
        var drawnText = ""
        lateinit var label: TextView
        lateinit var body: LinearLayout
        lateinit var dialog: Dialog
        main {
            body = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                label = TextView(activity).apply { text = "初始正文" }
                addView(label)
                repeat(24) { addView(TextView(activity).apply { text = "可滚动内容 $it"; minHeight = Glass.dp(activity, 28) }) }
            }
            dialog = GlassDialog.show(activity, "表单实时帧", content = body, positive = "保存", neutral = "删除",
                negative = "取消")
        }
        await { resting(panel(dialog)) }
        main {
            // 原生子项可能直接复用自己的显示列表；在实际正文帧入口观察重录次数。
            (field(column(dialog), "liveBodyFrame") as View).background = object : android.graphics.drawable.Drawable() {
                override fun draw(canvas: Canvas) { bodyDraws++; drawnText = label.text.toString() }
                override fun setAlpha(alpha: Int) = Unit
                override fun setColorFilter(filter: android.graphics.ColorFilter?) = Unit
                @Suppress("DEPRECATION") override fun getOpacity() = android.graphics.PixelFormat.TRANSPARENT
            }
        }
        var frames = 0
        var before = 0
        val listener = android.view.ViewTreeObserver.OnPreDrawListener { frames++; true }
        main { before = bodyDraws; dialog.window!!.decorView.viewTreeObserver.addOnPreDrawListener(listener) }
        try {
            repeat(12) { revision ->
                main {
                    label.text = "实时正文 $revision"
                    descendants(dialog.window!!.decorView).filterIsInstance<android.widget.ScrollView>().single().scrollTo(0, revision * 4)
                }
                Thread.sleep(35)
            }
            instrumentation.waitForIdleSync()
            main {
                assertTrue("正文变化必须持续绘制", bodyDraws - before >= 6)
                assertEquals("实时正文 11", drawnText)
                assertTrue("多个操作按钮不能重复重录正文：${bodyDraws - before} 次 / $frames 帧", bodyDraws - before <= frames + 2)
            }
            Thread.sleep(150)
            main { before = bodyDraws }
            repeat(10) { step ->
                main { panel(dialog).scaleX = .9f + step * .01f }
                Thread.sleep(35)
            }
            main {
                panel(dialog).scaleX = 1f
                assertTrue("整体变换不能反复重录静止的表单：${bodyDraws - before}", bodyDraws - before <= 2)
            }
        } finally { main { dialog.window!!.decorView.viewTreeObserver.removeOnPreDrawListener(listener) } }
    }

    @Test fun actionButtonsRefractTheirDialogsLiveContentInsteadOfThePage() {
        var offset = 0
        lateinit var stripes: android.graphics.drawable.Drawable
        main {
            stripes = object : android.graphics.drawable.Drawable() {
                private val paint = android.graphics.Paint()
                override fun draw(canvas: Canvas) {
                    val step = Glass.dp(activity, 12)
                    for (x in -step..bounds.width() + step step step) {
                        paint.color = if ((x / step) % 2 == 0) Color.rgb(220, 100, 85) else Color.rgb(55, 135, 205)
                        canvas.drawRect((x + offset).toFloat(), 0f, (x + offset + step).toFloat(), bounds.height().toFloat(), paint)
                    }
                }
                override fun setAlpha(alpha: Int) = Unit
                override fun setColorFilter(colorFilter: android.graphics.ColorFilter?) = Unit
                @Suppress("DEPRECATION") override fun getOpacity() = android.graphics.PixelFormat.OPAQUE
            }
        }
        val dialog = show("按钮折射")
        main { scene.setBackgroundColor(Color.BLUE); column(dialog).background = stripes }
        val button = text(dialog, "关闭")!!
        val frame = button.parent as GlassActionFrame
        await { frame.width > 0 && frame.height > 0 }
        val rect = android.graphics.Rect()
        main {
            val material = field(frame, "material") as com.qmdeve.liquidglass.widget.LiquidGlassView
            for (name in listOf("dispersion", "blurRadius")) {
                val value = material.javaClass.getDeclaredField(name).apply { isAccessible = true }.getFloat(material)
                assertTrue("按钮有真实光学参数 $name", value > 0f)
            }
            assertNull("按钮不绑定后面的页面", field(frame, "backdrop"))
            assertSame(panel(dialog), (field(frame, "dialogSurface") as WeakReference<*>).get())
            assertTrue(frame.getGlobalVisibleRect(rect))
        }
        SystemClock.sleep(250)
        val before = instrumentation.uiAutomation.takeScreenshot()!!
        main { offset = Glass.dp(activity, 6); column(dialog).invalidate() }
        SystemClock.sleep(300)
        val after = instrumentation.uiAutomation.takeScreenshot()!!
        try {
            var changed = 0
            for (x in rect.left + rect.width() / 5 until rect.right - rect.width() / 5 step 2) {
                val y = rect.top + rect.height() * 4 / 5
                if (kotlin.math.abs(Color.red(before.getPixel(x, y)) - Color.red(after.getPixel(x, y))) > 5) changed++
            }
            assertTrue("弹窗内容改变后按钮实时更新折射", changed > 5)
            java.io.File(activity.getExternalFilesDir(null), "next-dialog-button-optics.png").outputStream().use {
                after.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
            }
        } finally { before.recycle(); after.recycle() }
    }

    @Test fun bodyAndFooterSamplingExcludeTheButtonAndUseOnlyTheirOwnDialog() {
        lateinit var parent: Dialog
        lateinit var bodyButton: android.widget.Button
        main {
            val body = FrameLayout(activity).apply {
                setBackgroundColor(Color.BLUE)
                bodyButton = android.widget.Button(activity).apply { text = "正文操作"; Widgets.styleButton(this) }
                addView(bodyButton, FrameLayout.LayoutParams(-1, Glass.dp(activity, 70)))
                // 同一位置的上层内容不能倒流进下层按钮的采样。
                addView(View(activity).apply { setBackgroundColor(Color.RED) }, FrameLayout.LayoutParams(-1, Glass.dp(activity, 70)))
            }
            parent = GlassDialog.show(activity, "当前弹窗", content = body, negative = null,
                positive = "完成", dismissOnPositive = false)
            column(parent).setBackgroundColor(Color.GREEN)
            scene.setBackgroundColor(Color.RED)
        }
        await { resting(panel(parent)) }
        val bodyProbe = sampleProbe(parent, bodyButton.parent as GlassActionFrame)
        val footerProbe = sampleProbe(parent, text(parent, "完成")!!.parent as GlassActionFrame, 110)
        assertSampleColor(bodyProbe, Color.BLUE)
        assertSampleColor(footerProbe, Color.GREEN)
        main { scene.setBackgroundColor(Color.MAGENTA); bodyProbe.invalidate(); footerProbe.invalidate() }
        assertSampleColor(bodyProbe, Color.BLUE)
        assertSampleColor(footerProbe, Color.GREEN)
        val child = show("子弹窗")
        main { column(child).setBackgroundColor(Color.MAGENTA) }
        val childProbe = sampleProbe(child, text(child, "关闭")!!.parent as GlassActionFrame)
        assertSampleColor(childProbe, Color.MAGENTA)
        main {
            val material = field(text(parent, "完成")!!.parent as GlassActionFrame, "material") as LiquidGlassView
            assertEquals(false, field(material, "samplingEnabled"))
        }
        close(child)
        main { bodyProbe.invalidate(); footerProbe.invalidate() }
        assertSampleColor(bodyProbe, Color.BLUE)
        assertSampleColor(footerProbe, Color.GREEN)
    }

    private fun sampleProbe(dialog: Dialog, frame: GlassActionFrame, top: Int = 30): View {
        lateinit var probe: View
        main {
            probe = object : View(activity) { override fun onDraw(canvas: Canvas) { frame.drawGlassSource(canvas) } }
            dialog.window!!.decorView.findViewById<ViewGroup>(android.R.id.content).addView(probe,
                FrameLayout.LayoutParams(frame.width, frame.height).apply { leftMargin = Glass.dp(activity, 8); topMargin = Glass.dp(activity, top) })
        }
        await { probe.width > 0 && probe.height > 0 }
        return probe
    }

    private fun assertSampleColor(probe: View, expected: Int) {
        main { probe.invalidate() }; instrumentation.waitForIdleSync(); SystemClock.sleep(150)
        val at = IntArray(2); main { probe.getLocationOnScreen(at) }
        val bitmap = instrumentation.uiAutomation.takeScreenshot()!!
        try {
            val actual = bitmap.getPixel(at[0] + probe.width / 2, at[1] + probe.height / 2)
            val channels: List<(Int) -> Int> = listOf(Color::red, Color::green, Color::blue)
            channels.forEach { channel ->
                if (channel(expected) > 128) assertTrue("采样应来自当前弹窗：${Integer.toHexString(actual)}", channel(actual) > 160)
                else assertTrue("不能采到页面、按钮自身或上层：${Integer.toHexString(actual)}", channel(actual) < 150)
            }
        } finally { bitmap.recycle() }
    }
    @Test fun dialogFooterAndBodyActionsUseGlassWhileKeepingTheirColorsAndCallbacks() {
        lateinit var dialog: Dialog
        lateinit var bodyAction: android.widget.Button
        var confirmations = 0
        var initialNight = false
        var initialColor = 0
        main {
            initialNight = Glass.isNight(activity)
            initialColor = activity.getColor(cn.wyu.timetable.R.color.countdown_next)
            val body = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                bodyAction = android.widget.Button(activity).apply {
                    text = "正文按钮"; Widgets.styleButton(this)
                }
                addView(bodyAction)
            }
            dialog = GlassDialog.show(activity, "操作按钮", content = body, positive = "删除", negative = "取消",
                positiveColor = cn.wyu.timetable.R.color.countdown_next, dismissOnPositive = false,
                onPositive = { confirmations++ })
        }
        await { resting(panel(dialog)) }
        main {
            val positive = text(dialog, "删除")!!
            val negative = text(dialog, "取消")!!
            listOf(positive, negative, bodyAction).forEach { action ->
                assertTrue(action.parent is GlassActionFrame)
                assertEquals(action.width, (action.parent as View).width)
            }
            val expected = activity.getColor(cn.wyu.timetable.R.color.countdown_next)
            val palette = field(positive.parent, "palette") as ThemePalette
            assertEquals("按钮颜色 initialNight=$initialNight initial=$initialColor nowNight=${Glass.isNight(activity)} " +
                "mode=${AppCore.prefs.themeMode} day=${palette.color(cn.wyu.timetable.R.color.countdown_next, 1f, false, false)} " +
                "night=${palette.color(cn.wyu.timetable.R.color.countdown_next, 1f, true, true)}", expected, positive.currentTextColor)
            assertEquals(activity.getColor(cn.wyu.timetable.R.color.on_surface_muted), negative.currentTextColor)
            positive.performClick(); assertEquals(1, confirmations); assertTrue(dialog.isShowing)
        }
        val bitmap = instrumentation.uiAutomation.takeScreenshot()!!
        java.io.File(activity.getExternalFilesDir(null), "review-dialog-actions.png").outputStream().use {
            bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
        }
        bitmap.recycle()
        main { text(dialog, "取消")!!.performClick() }
        await { !dialog.isShowing }
    }
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private lateinit var activity: MainActivity
    private val saved = mutableMapOf<String, String>()
    private var originalScene: ViewGroup? = null
    private lateinit var scene: FrameLayout
    private var captures = 0

    @Before fun setUp() {
        main {
            for (key in listOf("examCheckedDate", "scheduleCheckedDate", "themeMode")) saved[key] = AppCore.prefs.getString(key)
            for (key in listOf("examCheckedDate", "scheduleCheckedDate"))
                AppCore.prefs.putString(key, LocalDate.now(ZoneId.of("Asia/Shanghai")).toString())
            AppCore.prefs.themeMode = "light"
            cn.wyu.timetable.TimetableApplication.applyTheme("light")
        }
        activity = instrumentation.startActivitySync(Intent(instrumentation.targetContext, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)) as MainActivity
        main {
            originalScene = Glass.scene()
            scene = object : FrameLayout(activity) {
                override fun draw(canvas: Canvas) { captures++; super.draw(canvas) }
            }.apply { setBackgroundColor(Color.rgb(70, 110, 140)) }
            activity.addContentView(scene, ViewGroup.LayoutParams(-1, -1))
            Glass.setScene(scene)
        }
        await { scene.width > 0 && !Glass.isNight(activity) &&
            (field(activity, "themeAnimator") as? android.animation.ValueAnimator)?.isRunning != true }
    }

    @After fun tearDown() = main {
        dialogs().asReversed().forEach(Dialog::dismiss)
        originalScene?.let(Glass::setScene)
        activity.finish()
        saved.forEach { (key, value) -> AppCore.prefs.putString(key, value) }
        cn.wyu.timetable.TimetableApplication.applyTheme(AppCore.prefs.themeMode)
    }

    @Test fun backdropRemainsWithItsWindowWhileOnlyTheTopLayerAcceptsInput() {
        var unexpected = 0
        val root = show("第一层", positive = { unexpected++ })
        val child = show("第二层")
        val grandchild = show("第三层")
        main {
            assertEquals(.32f, DialogBackdropProbe.alpha(activity, root), .005f)
            assertEquals(.32f, DialogBackdropProbe.alpha(activity, child), .005f)
            assertEquals(.32f, DialogBackdropProbe.alpha(activity, grandchild), .005f)
            if (android.os.Build.VERSION.SDK_INT >= 31) {
                assertTrue(DialogBackdropProbe.radius(activity, root) > 0)
                assertEquals(DialogBackdropProbe.radius(activity, root), DialogBackdropProbe.radius(activity, child))
                assertEquals(DialogBackdropProbe.radius(activity, root), DialogBackdropProbe.radius(activity, grandchild))
            }
            text(root, "下一步")!!.performClick()
            assertEquals("下层不能被再次激活", 0, unexpected)
            assertFalse(GlassDialog.canInteract(text(root, "下一步")!!))
            assertEquals(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS, column(root).importantForAccessibility)
        }
        close(grandchild)
        main {
            assertEquals(.32f, DialogBackdropProbe.alpha(activity, child), .005f)
            assertEquals(.32f, DialogBackdropProbe.alpha(activity, root), .005f)
            assertTrue(GlassDialog.canInteract(text(child, "关闭")!!))
        }
        close(child)
        main {
            assertEquals(.32f, DialogBackdropProbe.alpha(activity, root), .005f)
            assertTrue(GlassDialog.canInteract(text(root, "下一步")!!))
            text(root, "下一步")!!.performClick()
            assertEquals(1, unexpected)
        }
    }

    @Test fun childOpenedBeforeTheParentsFirstFrameEstablishesTheParentsBackdrop() {
        lateinit var parent: Dialog
        lateinit var child: Dialog
        main {
            parent = GlassDialog.show(activity, "刚打开的父层", message = "正文", negative = null, positive = "关闭")
            child = GlassDialog.show(activity, "立即打开的子层", message = "正文", negative = null, positive = "关闭")
            assertEquals("父层首帧之前也建立暗色遮罩", .32f, DialogBackdropProbe.alpha(activity, parent), .005f)
            if (android.os.Build.VERSION.SDK_INT >= 31)
                assertTrue("父层首帧之前也建立模糊", DialogBackdropProbe.radius(activity, parent) > 0)
            child.dismiss()
            assertEquals("立即关闭子层后保留遮罩", .32f, DialogBackdropProbe.alpha(activity, parent), .005f)
        }
        await { resting(panel(parent)) }
        main { assertEquals(.32f, DialogBackdropProbe.alpha(activity, parent), .005f) }
    }

    @Test fun closingAParentWaitsForItsChildAndLeavesNoOrphanWindow() {
        val events = mutableListOf<String>()
        lateinit var parent: Dialog
        lateinit var child: Dialog
        main {
            parent = GlassDialog.show(activity, "父层", message = "正文", negative = null, positive = "关闭",
                onDismissed = { events += "parent" })
            child = GlassDialog.show(activity, "子层", message = "正文", negative = null, positive = "关闭",
                onDismissed = { events += "child" })
        }
        await { resting(panel(child)) && resting(panel(parent)) }
        main {
            GlassDialog.dismiss(parent)
            assertTrue(parent.isShowing)
            assertTrue(child.isShowing)
            assertTrue(resting(panel(parent)))
        }
        await { !child.isShowing && !parent.isShowing && events.size == 2 }
        main { assertEquals(listOf("child", "parent"), events); assertTrue(dialogs().isEmpty()) }
    }

    @Test fun externalDismissListenerCannotReplaceCleanupAndRawDismissClosesDescendants() {
        var original = 0
        var external = 0
        lateinit var parent: Dialog
        main {
            parent = GlassDialog.show(activity, "关闭回调", message = "正文", onDismissed = { original++ })
            parent.setOnDismissListener { external++ }
        }
        val child = show("随父层关闭")
        main { parent.dismiss(); parent.dismiss() }
        await { !child.isShowing && original == 1 && external == 1 }
        main { assertTrue(dialogs().isEmpty()); assertEquals(1, original) }
    }

    @Test fun replacementFromAClosingActionOutlivesTheOldDialogAndFadesItsOwnBackdrop() {
        lateinit var old: Dialog
        var replacement: Dialog? = null
        main {
            old = GlassDialog.show(activity, "旧窗口", message = "正文", negative = null,
                positive = "下一步", onPositive = {
                    replacement = GlassDialog.show(activity, "新窗口", message = "正文", positive = "关闭", negative = null)
                })
        }
        await { resting(panel(old)) }
        main { text(old, "下一步")!!.performClick() }
        await { !old.isShowing && replacement?.isShowing == true && resting(panel(replacement!!)) }
        main { assertEquals(.32f, DialogBackdropProbe.alpha(activity, replacement!!), .005f); GlassDialog.dismiss(replacement!!) }
        await { DialogBackdropProbe.alpha(activity, replacement!!) < .30f }
        await { !replacement!!.isShowing }
    }

    @Test fun coveredDialogDoesNotRecaptureThePageAndResumesWhenItReturns() {
        val parent = show("采样父层")
        val child = show("采样子层")
        Thread.sleep(120)
        var before = 0
        main { before = captures }
        repeat(5) { main { panel(parent).invalidate() }; Thread.sleep(30) }
        var whileCovered = 0
        main { whileCovered = captures - before }
        instrumentation.sendStatus(2, Bundle().apply { putInt("coveredSourceCapturesFor5Frames", whileCovered) })
        if (!baseline()) assertEquals("被覆盖层重绘不再重复采样页面", 0, whileCovered)
        close(child)
        main { before = captures; panel(parent).invalidate() }
        await { captures > before }
    }

    @Test fun growingBodyReusesTheShaderAndKeepsActionsInsideTheFinalPanel() {
        lateinit var body: LinearLayout
        lateinit var dialog: Dialog
        main {
            body = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                addView(TextView(activity).apply { text = "初始内容"; textSize = 15f })
            }
            dialog = GlassDialog.show(activity, "内容变化", content = body, positive = "关闭", negative = null)
        }
        await { resting(panel(dialog)) && field(panel(dialog), "glass") != null }
        val internalGlass = field(panel(dialog), "glass")!!
        val shader = field(internalGlass, "impl")
        val initialHeight = panel(dialog).height
        main {
            repeat(40) { body.addView(TextView(activity).apply { text = "增加内容 $it"; textSize = 16f }) }
        }
        await { body.height > panel(dialog).height && panel(dialog).height > initialHeight && field(panel(dialog), "glass") != null }
        main {
            val reused = internalGlass === field(panel(dialog), "glass") && shader === field(field(panel(dialog), "glass")!!, "impl")
            instrumentation.sendStatus(2, Bundle().apply { putBoolean("rendererReusedAfterBodyGrowth", reused) })
            if (!baseline()) assertTrue("尺寸变化不重建玻璃和着色器", reused)
            val action = text(dialog, "关闭")!!
            val local = android.graphics.Rect()
            action.getDrawingRect(local)
            (panel(dialog) as ViewGroup).offsetDescendantRectToMyCoords(action, local)
            assertTrue(local.bottom <= panel(dialog).height)
            assertEquals(body.width, body.measuredWidth)
        }
    }

    @Test fun nestedPickerKeepsTheParentsTextSelectionAndFocusAfterClosing() {
        lateinit var input: EditText
        lateinit var parent: Dialog
        main {
            input = EditText(activity).apply { setText("保留正在编辑的文字"); setSingleLine(); Widgets.styleField(this) }
            parent = GlassDialog.show(activity, "编辑中", content = input)
        }
        await { resting(panel(parent)) }
        main { input.requestFocus(); input.setSelection(2, 5) }
        val child = show("选择器")
        close(child)
        main {
            assertTrue(parent.isShowing)
            assertEquals("保留正在编辑的文字", input.text.toString())
            assertEquals(2, input.selectionStart)
            assertEquals(5, input.selectionEnd)
            assertTrue(input.hasFocus())
            assertTrue(GlassDialog.canInteract(input))
        }
    }

    @Test fun openingMeasuresTheBodyWithoutPostedRemeasureLoops() {
        var measures = 0
        val specs = mutableListOf<String>()
        lateinit var body: LinearLayout
        lateinit var dialog: Dialog
        main {
            body = object : LinearLayout(activity) {
                override fun onMeasure(w: Int, h: Int) {
                    measures++
                    specs += "${MeasureSpec.toString(w)}/${MeasureSpec.toString(h)}"
                    super.onMeasure(w, h)
                }
            }.apply {
                orientation = LinearLayout.VERTICAL
                repeat(32) { addView(TextView(activity).apply { text = "正文行 $it"; textSize = 15f }) }
            }
            dialog = GlassDialog.show(activity, "测量开销", content = body, positive = "关闭", negative = null)
        }
        await { resting(panel(dialog)) }
        Thread.sleep(160)
        main {
            instrumentation.sendStatus(2, Bundle().apply { putInt("bodyMeasuresAtOpening", measures); putString("bodyMeasureSpecs", specs.joinToString(";")) })
            if (!baseline()) assertTrue("正文测量不能超过改动前的基线：$measures", measures <= 6)
        }
    }

    @Test fun replacingAListWithADatePickerDoesNotDismissTheReplacementAsAChild() {
        lateinit var menu: Dialog
        var picker: Dialog? = null
        main {
            menu = GlassDialog.showList(activity, "已有调课", listOf("更换调课日期", "取消调课")) {
                picker = GlassDialog.show(activity, "选择新日期", content = CalendarDatePicker(activity, LocalDate.of(2042, 3, 3)),
                    maxHeightRatio = .92f, positive = "确定")
            }
        }
        await { resting(panel(menu)) }
        main { text(menu, "更换调课日期")!!.performClick() }
        await { !menu.isShowing && picker?.isShowing == true && resting(panel(picker!!)) }
        main { assertEquals(1, dialogs().size); assertNotNull(text(picker!!, "选择新日期")) }
        close(picker!!)
    }

    @Test fun automaticPromptsWaitUntilTheUserFinishesTheOpenForm() {
        var shown = 0
        val parent = show("正在编辑")
        main {
            val enqueue = MainActivity::class.java.getDeclaredMethod("enqueueStartupPrompt", Int::class.javaPrimitiveType, Function0::class.java)
                .apply { isAccessible = true }
            enqueue.invoke(activity, 100, {
                shown++
                GlassDialog.show(activity, "后台检查结果", message = "等用户关闭表单后再出现", positive = "知道了", negative = null)
            })
            assertEquals(0, shown)
            assertEquals(1, dialogs().size)
        }
        close(parent)
        await { shown == 1 && dialogs().size == 1 }
        main { assertNotNull(text(dialogs().single(), "后台检查结果")) }
    }

    private fun baseline() = InstrumentationRegistry.getArguments().getString("recordBaseline") == "true"

    private fun show(title: String, positive: (() -> Unit)? = null): Dialog {
        lateinit var dialog: Dialog
        main {
            dialog = GlassDialog.show(activity, title, message = "弹窗正文", negative = null,
                positive = if (positive == null) "关闭" else "下一步", onPositive = positive,
                dismissOnPositive = positive == null)
        }
        await { resting(panel(dialog)) }
        return dialog
    }
    private fun close(dialog: Dialog) { main { GlassDialog.dismiss(dialog) }; await { !dialog.isShowing } }
    private fun column(dialog: Dialog) = descendants(dialog.window!!.decorView).filterIsInstance<DialogFrostedColumn>().single()
    private fun panel(dialog: Dialog) = column(dialog).parent as View
    private fun resting(view: View) = view.width > 0 && view.alpha == 1f && view.scaleX == 1f && view.scaleY == 1f
    private fun text(dialog: Dialog, value: String) = descendants(dialog.window!!.decorView).filterIsInstance<TextView>().firstOrNull { it.text.toString() == value }
    private fun dialogs(): List<Dialog> {
        @Suppress("UNCHECKED_CAST") val refs = field(GlassDialog, "openDialogs") as List<WeakReference<Dialog>>
        return refs.mapNotNull { it.get()?.takeIf(Dialog::isShowing) }
    }
    private fun field(instance: Any, name: String): Any? = instance.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(instance)
    private fun descendants(view: View): List<View> = listOf(view) + if (view is ViewGroup)
        (0 until view.childCount).flatMap { descendants(view.getChildAt(it)) } else emptyList()
    private fun main(block: () -> Unit) = instrumentation.runOnMainSync(block)
    private fun await(condition: () -> Boolean) {
        val until = SystemClock.uptimeMillis() + 8_000L
        while (SystemClock.uptimeMillis() < until) {
            var ready = false
            main { ready = condition() }
            if (ready) return
            Thread.sleep(12)
        }
        var state = ""
        main {
            state = dialogs().joinToString { dialog ->
                val view = panel(dialog)
                "${column(dialog).getChildAt(1)?.javaClass?.simpleName}: ${view.width}x${view.height}, " +
                    "alpha=${view.alpha}, scale=${view.scaleX}/${view.scaleY}, attached=${view.isAttachedToWindow}"
            }
        }
        fail("等待弹窗层级状态超时：$state")
    }
}
