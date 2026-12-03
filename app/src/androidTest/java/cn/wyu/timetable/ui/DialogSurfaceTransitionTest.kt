package cn.wyu.timetable.ui

import android.app.Dialog
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Outline
import android.graphics.Rect
import android.graphics.drawable.ColorDrawable
import android.graphics.RectF
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.view.PixelCopy
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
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
import java.time.LocalDate
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** 停在真实硬件渲染的中间帧，检查表面覆盖和叠层背景，而非只检查最终位置。 */
@RunWith(AndroidJUnit4::class)
@androidx.test.filters.SdkSuppress(minSdkVersion = 33)
class DialogSurfaceTransitionTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private lateinit var activity: MainActivity
    private lateinit var scene: FrameLayout
    private lateinit var card: View
    private var oldScene: ViewGroup? = null
    private val saved = mutableMapOf<String, String>()
    private val opened = mutableListOf<Dialog>()

    @Test fun childBackdropClearsProgressivelyWithoutClearingThePagesBackdrop() {
        fun stripes() = object : View(activity) {
            val paint = Paint()
            override fun onDraw(canvas: Canvas) {
                val cell = dp(4)
                for (x in 0..width / cell) {
                    paint.color = if (x % 2 == 0) Color.WHITE else Color.BLACK
                    canvas.drawRect((x * cell).toFloat(), 0f, ((x + 1) * cell).toFloat(), height.toFloat(), paint)
                }
            }
        }
        lateinit var parent: Dialog
        main {
            scene.addView(stripes(), 0, FrameLayout.LayoutParams(-1, -1))
            parent = GlassDialog.show(activity, "父层", content = stripes().apply { minimumHeight = dp(450); minimumWidth = dp(320) },
                negative = null, positive = "关闭", origin = DialogOrigin(card))
            opened += parent
        }
        await { resting(panel(parent)) }
        Thread.sleep(100)
        fun spread(frame: Bitmap, x: Int, y: Int): Int {
            val colors = (0..dp(20)).map { Color.red(frame.getPixel(x + it, y)) }
            return colors.max() - colors.min()
        }
        val referenceFrame = screenshot()
        val pageBaseline = spread(referenceFrame, dp(2), dp(180))
        referenceFrame.recycle()
        assertTrue("页面基准已模糊：$pageBaseline", pageBaseline < 60)
        val button = descendants(parent.window!!.decorView).filterIsInstance<TextView>().single { it.text == "关闭" }
        val child = show(DialogOrigin(button))
        val location = IntArray(2)
        main { panel(parent).getLocationOnScreen(location) }
        lateinit var lease: DialogBackdrop
        main { lease = DialogBackdropProbe.lease(activity, child) }
        val spreads = mutableListOf<Int>()
        for (progress in listOf(1f, .5f, .12f, 0f)) {
            main { lease.follow(progress) }
            Thread.sleep(160)
            val frame = screenshot()
            val page = spread(frame, dp(2), dp(180))
            val background = spread(frame, location[0]+dp(30), location[1]+dp(95))
            spreads += background
            instrumentation.sendStatus(2, Bundle().apply { putString("backdrop-$progress", "page=$page parent=$background") })
            frame.recycle()
            assertTrue("子层收回时页面仍保留父层模糊：$pageBaseline -> $page", page <= pageBaseline + 5)
        }
        assertTrue("关闭开始时父窗口确实被模糊：$spreads", spreads.first() < 35)
        assertTrue("离场中间帧逐渐变清晰：$spreads", spreads[2] > spreads[1] + 20)
        assertTrue("窗口尚未移除时背景已恢复清晰：$spreads", spreads.last() > 200)
        main { assertTrue(child.isShowing); child.dismiss() }
    }

    @Test fun actualChildAndRootDismissalsFadeTheirOwnBackdropBeforeRemoval() {
        val parent = show(DialogOrigin(card))
        val button = descendants(parent.window!!.decorView).filterIsInstance<TextView>().single { it.text == "关闭" }
        val child = show(DialogOrigin(button))
        val sequence = mutableListOf(child, parent)
        for (index in 0..2) {
            if (index == 2) {
                main { sequence += GlassDialog.show(activity, "无可见来源", message = "普通退场", positive = "关闭", negative = null, origin = null).also(opened::add) }
                await { resting(panel(sequence.last())) }
            }
            val dialog = sequence[index]
            val target = if (dialog === child) panel(parent).parent as View else activity.window.decorView
            val values = mutableListOf<Float>()
            val listener = ViewTreeObserver.OnPreDrawListener {
                if (dialog.isShowing) values += DialogBackdropProbe.alpha(activity, dialog)
                true
            }
            main { target.viewTreeObserver.addOnPreDrawListener(listener); GlassDialog.dismiss(dialog) }
            await { !dialog.isShowing }
            main {
                target.viewTreeObserver.removeOnPreDrawListener(listener)
                assertTrue("收回过程中背景逐渐变亮：$values", values.any { it > .02f && it < .28f })
                assertTrue("移除窗口之前遮罩已经接近透明：$values", values.last() < .03f)
                if (dialog === child) assertTrue("父层页面遮罩继续保留", DialogBackdropProbe.alpha(activity, parent) > .3f)
            }
        }
    }

    @Before fun setUp() {
        main {
            for (key in listOf("examCheckedDate", "scheduleCheckedDate", "themeMode")) saved[key] = AppCore.prefs.getString(key)
            for (key in listOf("examCheckedDate", "scheduleCheckedDate")) AppCore.prefs.putString(key, LocalDate.now().toString())
            AppCore.prefs.themeMode = "light"
            cn.wyu.timetable.TimetableApplication.applyTheme("light")
        }
        activity = instrumentation.startActivitySync(Intent(instrumentation.targetContext, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)) as MainActivity
        main {
            oldScene = Glass.scene()
            scene = FrameLayout(activity).apply { setBackgroundColor(Color.rgb(30, 65, 100)) }
            card = View(activity)
            scene.addView(card, FrameLayout.LayoutParams(dp(65), dp(150)).apply { leftMargin = dp(24); topMargin = dp(80) })
            activity.addContentView(scene, ViewGroup.LayoutParams(-1, -1))
            Glass.setScene(scene)
        }
        await { card.width > 0 }
    }

    @After fun tearDown() = main {
        opened.asReversed().forEach(Dialog::dismiss)
        oldScene?.let(Glass::setScene)
        if (::activity.isInitialized) activity.finish()
        saved.forEach { (key, value) -> AppCore.prefs.putString(key, value) }
        cn.wyu.timetable.TimetableApplication.applyTheme(AppCore.prefs.themeMode)
    }

    @Test fun narrowCardMorphKeepsTheMaterialAcrossBothSideEdges() {
        val dialog = show(DialogOrigin(card))
        assertMaterialDuringReturn(dialog, card, "card")
    }

    @Test fun liquidConnectionSamplesGlassPastThePanelsLayoutEdge() {
        lateinit var panel: LiquidGlassView
        lateinit var contour: DialogLiquidContour
        main {
            val layer = FrameLayout(activity).apply { clipChildren = false }
            activity.addContentView(layer, FrameLayout.LayoutParams(-1, -1))
            val tint = DialogSurfaceTint(Color.TRANSPARENT, 36f, 1f)
            panel = LiquidGlassView(activity).apply {
                GlassMaterial.applyDialog(this, activity)
                // A pure tint makes any pixel drawn by the glass shader identifiable.
                setTintAlpha(1f)
                setTintColorRed(1f); setTintColorGreen(0f); setTintColorBlue(1f)
                setSurfaceAlpha(1f)
                clipToOutline = false
                Glass.bind(this, scene)
            }
            panel.addView(View(activity).apply { background = tint }, FrameLayout.LayoutParams(-1, -1))
            layer.addView(panel, FrameLayout.LayoutParams(320, 300).apply { leftMargin = 70; topMargin = 130 })
            contour = DialogLiquidContour(panel, tint)
        }
        await { panel.width == 320 }
        val location = IntArray(2)
        val bounds = Rect(20, 60, 300, 300)
        fun render(progress: Float) = main {
            panel.getLocationInWindow(location)
            val cx = panel.left + 160f
            val cy = panel.top + 150f
            val source = RectF(cx - 86f, cy + 274f, cx + 86f, cy + 446f)
            val active = contour.apply(bounds, 36f, progress, source, cx, cy, 1f)
            panel.clipBounds = if (active) contour.clip else null
        }
        fun samples(): List<Int> {
            val frame = Bitmap.createBitmap(84, 266, Bitmap.Config.ARGB_8888)
            val area = Rect(location[0] + 140, location[1] + 178, location[0] + 224, location[1] + 444)
            val done = CountDownLatch(1)
            var result = -1
            main { PixelCopy.request(activity.window, area, frame, { result = it; done.countDown() }, Handler(Looper.getMainLooper())) }
            assertTrue(done.await(5, TimeUnit.SECONDS))
            assertEquals(PixelCopy.SUCCESS, result)
            return try { listOf(frame.getPixel(20, 2), frame.getPixel(20, 262), frame.getPixel(75, 262)) }
            finally { frame.recycle() }
        }
        render(.42f)
        instrumentation.waitForIdleSync()
        val joined = samples()
        val colors = joined.map { Integer.toHexString(it) }
        assertTrue("面板内绘制玻璃采样 $colors", Color.red(joined[0]) > 170)
        assertTrue("超出面板布局尺寸的连接也绘制玻璃采样 $colors", Color.red(joined[1]) > 170)
        assertTrue("连接两侧保持透明 $colors", Color.red(joined[2]) < 100)
        render(.79f)
        instrumentation.waitForIdleSync()
        assertTrue("脱离后间隙恢复", Color.red(samples()[1]) < 100)
    }

    @Test fun roundEndpointFramesKeepTheMaterialInsideTheirActualCurvedOutline() {
        val dialog = show(DialogOrigin(card))
        val surface = panel(dialog)
        lateinit var viewport: SurfaceViewport
        var expandedWidth = 0f
        var expandedHeight = 0f
        var centerX = 0f
        var centerY = 0f
        main {
            column(dialog).setBackgroundColor(Color.rgb(210, 30, 30))
            expandedWidth = surface.width.toFloat()
            expandedHeight = surface.height.toFloat()
            centerX = (surface.left + surface.right) / 2f
            centerY = (surface.top + surface.bottom) / 2f
            viewport = SurfaceViewport(surface, dp(28).toFloat(), dp(28).toFloat())
        }
        for ((label, size) in listOf("circle" to (60 to 60), "capsule" to (140 to 50))) {
            val sourceWidth = dp(size.first).toFloat()
            val sourceHeight = dp(size.second).toFloat()
            main { viewport.originRoundness = 1f }
            for (progress in listOf(.02f, .08f, .5f, .98f)) {
                val committed = CountDownLatch(1)
                val bounds = RectF()
                var radius = 0f
                main {
                    surface.viewTreeObserver.registerFrameCommitCallback { committed.countDown() }
                    viewport.render(centerX, centerY,
                        sourceWidth + (expandedWidth - sourceWidth) * progress,
                        sourceHeight + (expandedHeight - sourceHeight) * progress, progress)
                    val outline = Outline()
                    surface.outlineProvider.getOutline(surface, outline)
                    radius = outline.radius * surface.scaleX
                    bounds.set(surface.surfaceBounds())
                    val offset = IntArray(2)
                    (surface.parent as View).getLocationInWindow(offset)
                    bounds.offset(offset[0].toFloat(), offset[1].toFloat())
                }
                assertTrue("端点附近的轮廓提交至 GPU", committed.await(3, TimeUnit.SECONDS))
                val frame = windowFrame(dialog)
                fun pixel(fraction: Float) = frame.getPixel((bounds.left + radius * fraction).toInt(),
                    (bounds.top + radius * fraction).toInt())
                val inside = pixel(.5f)
                val outside = pixel(.05f)
                // 圆角内也可能刚好是黑色标题或半透明的标题遮罩，检查实际覆盖而非正文颜色。
                assertTrue("$label @$progress：圆角内没有透明缺口", Color.alpha(inside) >= 245)
                assertTrue("$label @$progress：圆角外没有矩形材质残留",
                    Color.alpha(outside) <= 10)
                if (progress == .02f || progress == .98f) {
                    java.io.File(activity.getExternalFilesDir(null), "endpoint-$label-$progress.png").outputStream().use {
                        frame.compress(Bitmap.CompressFormat.PNG, 100, it)
                    }
                }
                frame.recycle()
            }
        }
        main { viewport.reset() }
    }

    @Test fun aPausedPreviewStillDrawsTheChangedLiveContent() {
        val dialog = show(DialogOrigin(card))
        lateinit var motion: DialogOriginMotion
        main { motion = DialogOriginMotion(panel(dialog), DialogOrigin(card)); motion.showImmediately(); motion.beginBack(); motion.updateBack(.55f) }
        for (color in listOf(Color.RED, Color.BLUE)) {
            val commit = CountDownLatch(1)
            lateinit var point: RectF
            main {
                val view = panel(dialog)
                view.viewTreeObserver.registerFrameCommitCallback { commit.countDown() }
                column(dialog).setBackgroundColor(color)
                point = view.surfaceBounds()
                val offset = IntArray(2); (view.parent as View).getLocationInWindow(offset)
                point.offset(offset[0].toFloat(), offset[1].toFloat())
            }
            assertTrue(commit.await(3, TimeUnit.SECONDS))
            val frame = windowFrame(dialog)
            val pixel = frame.getPixel(point.centerX().toInt(), point.centerY().toInt())
            frame.recycle()
            if (color == Color.RED) assertTrue(Color.red(pixel) > Color.blue(pixel) + 100)
            else assertTrue("手势停在同一姿态也显示最新内容，不能使用截图替身", Color.blue(pixel) > Color.red(pixel) + 100)
        }
        main { motion.cancelBack() }
        await { resting(panel(dialog)) }
    }

    @Test fun clippedAwayActionsCannotBeTappedThroughTheFullLayoutRectangle() {
        var clicks = 0
        lateinit var dialog: Dialog
        lateinit var motion: DialogOriginMotion
        main { card.layoutParams = (card.layoutParams as FrameLayout.LayoutParams).apply { width = dp(8) } }
        await { card.width == dp(8) }
        main {
            dialog = GlassDialog.show(activity, "裁切命中", content = FrameLayout(activity).apply { minimumHeight = dp(240) },
                positive = "触发", onPositive = { clicks++ }, dismissOnPositive = false,
                negative = null, dismissOnOutside = false, origin = DialogOrigin(card)).also(opened::add)
        }
        await { resting(panel(dialog)) }
        main {
            motion = DialogOriginMotion(panel(dialog), DialogOrigin(card))
            motion.showImmediately(); motion.beginBack(); motion.updateBack(1f)
        }
        fun tapAction(outside: Boolean) = main {
            val button = descendants(dialog.window!!.decorView).filterIsInstance<TextView>().single { it.text == "触发" }
            val host = panel(dialog).parent as View
            val matrix = Matrix(); button.transformMatrixToGlobal(matrix)
            val point = floatArrayOf(button.width / 2f, button.height / 2f); matrix.mapPoints(point)
            val inverse = Matrix(); val global = Matrix(); host.transformMatrixToGlobal(global)
            assertTrue(global.invert(inverse)); inverse.mapPoints(point)
            assertEquals("点击点=${point.toList()} 可见窗口=${panel(dialog).surfaceBounds()}", outside,
                !panel(dialog).surfaceBounds().contains(point[0], point[1]))
            val down = SystemClock.uptimeMillis()
            for (action in listOf(android.view.MotionEvent.ACTION_DOWN, android.view.MotionEvent.ACTION_UP)) {
                android.view.MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, point[0], point[1], 0).also {
                    host.dispatchTouchEvent(it); it.recycle()
                }
            }
        }
        tapAction(true)
        main { assertEquals("裁切外的按钮不接收点击", 0, clicks); motion.cancelBack() }
        await { resting(panel(dialog)) }
        tapAction(false)
        main { assertEquals("展开后相同按钮可正常点击", 1, clicks) }
    }

    @Test fun nestedReturnToWideButtonDoesNotBecomeAClearRectangle() {
        val parent = show(DialogOrigin(card))
        val button = descendants(parent.window!!.decorView).filterIsInstance<TextView>().single { it.text == "关闭" }
        val child = show(DialogOrigin(button))
        assertMaterialDuringReturn(child, button, "nested")
    }

    @Test fun nestedGlassSamplesItsParentInsteadOfCuttingThroughToThePage() {
        val parent = show(DialogOrigin(card))
        main { column(parent).setBackgroundColor(Color.rgb(210, 30, 30)) }
        val button = descendants(parent.window!!.decorView).filterIsInstance<TextView>().single { it.text == "关闭" }
        val child = show(DialogOrigin(button))
        main { column(child).visibility = View.INVISIBLE; panel(child).invalidate() }
        Thread.sleep(120)
        val bounds = RectF()
        main {
            val surface = panel(child)
            bounds.set(RectF(surface.clipBounds ?: android.graphics.Rect(0, 0, surface.width, surface.height)))
            val matrix = Matrix(); surface.transformMatrixToGlobal(matrix); matrix.mapRect(bounds)
        }
        val frame = screenshot()
        val pixel = frame.getPixel(bounds.centerX().toInt(), bounds.centerY().toInt())
        frame.recycle()
        assertTrue("子层玻璃应折射红色父面板，不能透到蓝色页面：${Integer.toHexString(pixel)}",
            Color.red(pixel) > Color.blue(pixel) + 60)
    }

    @Test fun samplingAScrollingParentDoesNotKeepEitherWindowRedrawing() {
        lateinit var parent: Dialog
        main {
            val body = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                repeat(30) { index -> addView(TextView(activity).apply { text = "可滚动的内容 $index"; textSize = 18f }) }
            }
            parent = GlassDialog.show(activity, "可滚动父层", content = body, negative = null, positive = "关闭")
            opened += parent
            // 此处只测采样是否自发循环；滚动条的正常延时渐隐不应被计为采样触发的绘制。
            descendants(parent.window!!.decorView).filterIsInstance<ScrollView>().single().isScrollbarFadingEnabled = false
        }
        await { resting(panel(parent)) }
        val button = descendants(parent.window!!.decorView).filterIsInstance<TextView>().single { it.text == "关闭" }
        val child = show(DialogOrigin(button))
        Thread.sleep(350)
        var parentFrames = 0; var childFrames = 0
        val parentObserver = ViewTreeObserver.OnPreDrawListener { parentFrames++; true }
        val childObserver = ViewTreeObserver.OnPreDrawListener { childFrames++; true }
        main {
            parent.window!!.decorView.viewTreeObserver.addOnPreDrawListener(parentObserver)
            child.window!!.decorView.viewTreeObserver.addOnPreDrawListener(childObserver)
            panel(child).invalidate()
        }
        Thread.sleep(800)
        main {
            parent.window!!.decorView.viewTreeObserver.removeOnPreDrawListener(parentObserver)
            child.window!!.decorView.viewTreeObserver.removeOnPreDrawListener(childObserver)
            instrumentation.sendStatus(2, Bundle().apply { putString("nestedIdleFrames", "$parentFrames/$childFrames") })
            assertTrue("采样父层不能互相触发连续绘制：$parentFrames/$childFrames", parentFrames <= 4 && childFrames <= 4)
        }
    }

    @Test fun scrolledBodyKeepsItsContentCoordinatesDuringANarrowCardMorph() {
        main {
            card.layoutParams = (card.layoutParams as FrameLayout.LayoutParams).apply { width = dp(24); height = dp(240) }
        }
        await { card.width == dp(24) }
        lateinit var marker: View
        lateinit var dialog: Dialog
        main {
            val body = FrameLayout(activity).apply {
                minimumHeight = dp(1200)
                marker = View(activity).apply { setBackgroundColor(Color.MAGENTA) }
                addView(marker, FrameLayout.LayoutParams(dp(90), dp(24)).apply { leftMargin = dp(20); topMargin = dp(600) })
            }
            dialog = GlassDialog.show(activity, "滚动后收回", content = body, positive = "关闭", negative = null,
                origin = DialogOrigin(card))
            opened += dialog
        }
        await { resting(panel(dialog)) }
        lateinit var motion: DialogOriginMotion
        main {
            descendants(dialog.window!!.decorView).filterIsInstance<ScrollView>().single().scrollTo(0, dp(450))
            motion = DialogOriginMotion(panel(dialog), DialogOrigin(card))
            assertTrue(motion.enter())
        }
        await { resting(panel(dialog)) }
        main { motion.beginBack() }
        val committed = CountDownLatch(1)
        main {
            panel(dialog).viewTreeObserver.registerFrameCommitCallback { committed.countDown() }
            motion.updateBack(.5f)
        }
        assertTrue(committed.await(3, TimeUnit.SECONDS))
        Thread.sleep(40)
        val bounds = RectF()
        main {
            bounds.set(0f, 0f, marker.width.toFloat(), marker.height.toFloat())
            val matrix = Matrix(); marker.transformMatrixToGlobal(matrix); matrix.mapRect(bounds)
        }
        val frame = screenshot()
        val pixel = frame.getPixel(bounds.centerX().toInt(), bounds.centerY().toInt())
        java.io.File(activity.getExternalFilesDir(null), "surface-scroll-morph.png").outputStream().use {
            frame.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
        frame.recycle()
        assertTrue("滚动后的正文绘制与控件坐标必须一致：$bounds / ${Integer.toHexString(pixel)}",
            Color.red(pixel) > Color.green(pixel) + 45 && Color.blue(pixel) > Color.green(pixel) + 45)
    }

    @Test fun parentBackdropStaysPresentForTheWholeChildLifecycle() {
        val parent = show(DialogOrigin(card))
        Thread.sleep(120) // 等窗口属性提交至合成器后再取背景基准。
        val before = screenshot()
        val x = dp(8); val y = dp(180)
        val reference = before.getPixel(x, y)
        before.recycle()
        lateinit var child: Dialog
        main {
            child = GlassDialog.show(activity, "第二层", message = "正文", negative = null,
                positive = "关闭", origin = DialogOrigin(descendants(parent.window!!.decorView)
                    .filterIsInstance<TextView>().single { it.text == "关闭" }))
            opened += child
            assertTrue("父层背景不在子窗口挂载时被撤掉", DialogBackdropProbe.alpha(activity, parent) > .25f)
        }
        await { resting(panel(child)) }
        main {
            assertTrue("父层模糊在叠层期间保留", DialogBackdropProbe.radius(activity, parent) > 0)
            GlassDialog.dismiss(child)
            assertTrue("退出第一帧父层仍保留遮罩", DialogBackdropProbe.alpha(activity, parent) > .25f)
        }
        val deadline = SystemClock.uptimeMillis() + 8_000L
        while (child.isShowing && SystemClock.uptimeMillis() < deadline) {
            val frame = screenshot()
            val actual = frame.getPixel(x, y)
            frame.recycle()
            assertTrue("真实合成帧不能露出未遮罩页面：${Integer.toHexString(reference)} -> ${Integer.toHexString(actual)}",
                Color.blue(actual) <= Color.blue(reference) + 5)
            Thread.sleep(12)
        }
        main { assertFalse("子层应完成收回", child.isShowing); assertTrue(DialogBackdropProbe.alpha(activity, parent) > .25f) }
    }

    @Test fun nestedWindowsKeepTheActualBackgroundBlur() {
        main {
            scene.addView(object : View(activity) {
                private val paint = Paint()
                override fun onDraw(canvas: Canvas) {
                    val cell = dp(4)
                    for (x in 0..width / cell) {
                        paint.color = if (x % 2 == 0) Color.WHITE else Color.BLACK
                        canvas.drawRect((x * cell).toFloat(), 0f, ((x + 1) * cell).toFloat(), height.toFloat(), paint)
                    }
                }
            }, 0, FrameLayout.LayoutParams(-1, -1))
        }
        val parent = show(DialogOrigin(card))
        Thread.sleep(150)
        fun spread(): Int {
            val frame = screenshot()
            val values = (dp(2)..dp(12)).map { Color.red(frame.getPixel(it, dp(180))) }
            frame.recycle()
            return values.max() - values.min()
        }
        val before = spread()
        assertTrue("对照背景必须已被真正模糊：$before", before < 25)
        val button = descendants(parent.window!!.decorView).filterIsInstance<TextView>().single { it.text == "关闭" }
        val child = show(DialogOrigin(button))
        val during = spread()
        assertTrue("子层不能使背景条纹重新清晰：$before -> $during", during <= before + 10)
        main { GlassDialog.dismiss(child) }
        val deadline = SystemClock.uptimeMillis() + 8_000L
        while (child.isShowing && SystemClock.uptimeMillis() < deadline) {
            val closing = spread()
            assertTrue("收回子层期间不能丢失模糊：$before -> $closing", closing <= before + 10)
        }
        main { assertFalse(child.isShowing) }
    }

    @Test fun scrollingParentsKeepBothChromeBandsAcrossRepeatedChildTransitions() {
        lateinit var parent: Dialog
        main {
            val body = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                repeat(35) { addView(TextView(activity).apply { text = "滚动正文 $it"; textSize = 18f }) }
            }
            parent = GlassDialog.show(activity, "父层遮罩", content = body, negative = null, positive = "关闭", origin = DialogOrigin(card))
            opened += parent
        }
        await { resting(panel(parent)) }
        main { column(parent).setBackgroundColor(Color.rgb(210, 30, 30)) }
        repeat(6) { iteration ->
            instrumentation.sendStatus(2, Bundle().apply { putInt("nestedChromeIteration", iteration) })
            main {
                val scroll = descendants(parent.window!!.decorView).filterIsInstance<ScrollView>().single()
                scroll.scrollTo(0, if (iteration % 2 == 0) dp(200) else 0)
            }
            val button = descendants(parent.window!!.decorView).filterIsInstance<TextView>().single { it.text == "关闭" }
            lateinit var child: Dialog
            main {
                child = GlassDialog.show(activity, "第二层", message = "测试子层", positive = "关闭", negative = null, origin = DialogOrigin(button))
                opened += child
            }
            await { resting(panel(child)) }
            main { GlassDialog.dismiss(child) }
            await { !child.isShowing }
            val frame = windowFrame(parent)
            val bounds = RectF()
            main {
                val p = panel(parent)
                val location = IntArray(2); p.getLocationInWindow(location)
                bounds.set(location[0].toFloat(), location[1].toFloat(), (location[0] + p.width).toFloat(), (location[1] + p.height).toFloat())
            }
            val x = (bounds.left + bounds.width() * .8f).toInt()
            val top = frame.getPixel(x, (bounds.top + dp(7)).toInt())
            val bottom = frame.getPixel(x, (bounds.bottom - dp(7)).toInt())
            frame.recycle()
            assertTrue("第 $iteration 次子层关闭后顶部遮罩丢失 ${Integer.toHexString(top)}", Color.green(top) > 65)
            assertTrue("第 $iteration 次子层关闭后底部遮罩丢失 ${Integer.toHexString(bottom)}", Color.green(bottom) > 65)
        }
    }

    @Test fun childSamplingDoesNotRedrawOrConsumeTheParentsLiveWindow() {
        val parent = show(DialogOrigin(card))
        var parentDraws = 0
        var parentTraversals = 0
        val observer = ViewTreeObserver.OnDrawListener { parentTraversals++ }
        main {
            // Decor 的背景只应在其自己的窗口绘制周期被绘制。
            parent.window!!.decorView.background = object : ColorDrawable(Color.TRANSPARENT) {
                override fun draw(canvas: Canvas) { parentDraws++; super.draw(canvas) }
            }
            parent.window!!.decorView.viewTreeObserver.addOnDrawListener(observer)
        }
        val button = descendants(parent.window!!.decorView).filterIsInstance<TextView>().single { it.text == "关闭" }
        val child = show(DialogOrigin(button))
        Thread.sleep(150)
        var beforeDraws = 0
        var beforeTraversals = 0
        main { beforeDraws = parentDraws; beforeTraversals = parentTraversals }
        repeat(8) {
            main { panel(child).invalidate() }
            Thread.sleep(35)
        }
        main {
            parent.window!!.decorView.viewTreeObserver.removeOnDrawListener(observer)
            assertEquals("子层不能为采样重新绘制父窗口", parentTraversals - beforeTraversals, parentDraws - beforeDraws)
            GlassDialog.dismiss(child)
        }
        await { !child.isShowing }
    }

    private fun assertMaterialDuringReturn(dialog: Dialog, source: View, label: String) {
        val column = column(dialog)
        val surface = panel(dialog)
        lateinit var motion: DialogOriginMotion
        main {
            // 高对比材料使覆盖缺口可被像素检查识别，不依赖具体主题的明暗。
            column.setBackgroundColor(Color.rgb(210, 30, 30))
            motion = DialogOriginMotion(surface, DialogOrigin(source))
            assertTrue(motion.enter())
        }
        await { resting(surface) }
        main { motion.beginBack() }
        for (gesture in listOf(.25f, .6f, 1f)) {
            val committed = CountDownLatch(1)
            main {
                surface.viewTreeObserver.registerFrameCommitCallback { committed.countDown() }
                motion.updateBack(gesture)
            }
            assertTrue("中间帧必须提交到硬件渲染器", committed.await(3, TimeUnit.SECONDS))
            Thread.sleep(40) // 提交后的合成帧再用于取色，避免把上一帧与新坐标混用。
            val bounds = RectF()
            var materialAlpha = 1f
            main {
                materialAlpha = surface.alpha
                bounds.set(RectF(surface.clipBounds ?: android.graphics.Rect(0, 0, surface.width, surface.height)))
                val transform = Matrix(); surface.transformMatrixToGlobal(transform); transform.mapRect(bounds)
            }
            // 直接读取已提交的窗口缓冲，避免整屏截屏偶尔返回上一合成帧。
            val frame = windowFrame(dialog)
            val offset = IntArray(2)
            main { dialog.window!!.decorView.getLocationOnScreen(offset) }
            bounds.offset(-offset[0].toFloat(), -offset[1].toFloat())
            val pixels = listOf(.07f, .5f, .93f).map { fraction ->
                frame.getPixel((bounds.left + bounds.width() * fraction).toInt(), bounds.centerY().toInt())
            }
            val file = java.io.File(activity.getExternalFilesDir(null), "surface-$label-$gesture.png")
            file.outputStream().use { frame.compress(Bitmap.CompressFormat.PNG, 100, it) }
            frame.recycle()
            instrumentation.sendStatus(2, Bundle().apply { putString("material-$label-$gesture", pixels.map { Integer.toHexString(it) }.toString()) })
            assertTrue("$label p=$gesture：面板中心及两侧必须一直保留材料，$pixels", pixels.all {
                Color.alpha(it) >= (materialAlpha * 255).toInt() - 3 &&
                    Color.red(it) > 160 && Color.red(it) > Color.blue(it) + 55
            })
            main {
                assertEquals("窗口整体等比缩放", surface.scaleX, surface.scaleY, .0001f)
                assertEquals("正文保留自身透明度", 1f, column.alpha, 0f)
                assertTrue("正文不再提前淡出", (0 until column.childCount).all { column.getChildAt(it).alpha == 1f })
            }
        }
        main { motion.cancelBack() }
        await { resting(surface) }
    }

    private fun show(origin: DialogOrigin): Dialog {
        lateinit var dialog: Dialog
        main {
            dialog = GlassDialog.show(activity, "过渡表面", content = FrameLayout(activity).apply { minimumHeight = dp(240) },
                positive = "关闭", negative = null, origin = origin)
            opened += dialog
        }
        await { resting(panel(dialog)) }
        return dialog
    }
    private fun screenshot(): Bitmap = instrumentation.uiAutomation.takeScreenshot()!!
    private fun windowFrame(dialog: Dialog): Bitmap {
        lateinit var bitmap: Bitmap
        val copied = CountDownLatch(1)
        var status = -1
        main {
            val decor = dialog.window!!.decorView
            bitmap = Bitmap.createBitmap(decor.width, decor.height, Bitmap.Config.ARGB_8888)
            PixelCopy.request(dialog.window!!, bitmap, { result -> status = result; copied.countDown() }, Handler(Looper.getMainLooper()))
        }
        assertTrue("等待窗口 GPU 缓冲完成复制", copied.await(5, TimeUnit.SECONDS))
        assertEquals(PixelCopy.SUCCESS, status)
        return bitmap
    }
    private fun dp(value: Int) = Glass.dp(activity, value)
    private fun column(dialog: Dialog) = descendants(dialog.window!!.decorView).filterIsInstance<DialogFrostedColumn>().single()
    private fun panel(dialog: Dialog) = column(dialog).parent as View
    private fun resting(view: View) = view.width > 0 && view.alpha == 1f && view.scaleX == 1f && view.scaleY == 1f
    private fun descendants(view: View): List<View> = listOf(view) + if (view is ViewGroup)
        (0 until view.childCount).flatMap { descendants(view.getChildAt(it)) } else emptyList()
    private fun main(block: () -> Unit) = instrumentation.runOnMainSync(block)
    private fun await(condition: () -> Boolean) {
        val until = SystemClock.uptimeMillis() + 8_000L
        while (SystemClock.uptimeMillis() < until) {
            var done = false; main { done = condition() }; if (done) return
            Thread.sleep(12)
        }
        var state = ""
        main { state = opened.joinToString { dialog ->
            val p = panel(dialog)
            "showing=${dialog.isShowing}, attached=${p.isAttachedToWindow}, size=${p.width}x${p.height}, alpha=${p.alpha}, scale=${p.scaleX}/${p.scaleY}"
        } }
        fail("等待过渡帧超时: $state")
    }
}
