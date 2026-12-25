package cn.wyu.timetable.ui

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Matrix
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.PixelCopy
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.test.platform.app.InstrumentationRegistry
import cn.wyu.timetable.MainActivity
import cn.wyu.timetable.ui.feedback.FeedbackMark
import cn.wyu.timetable.ui.feedback.FeedbackMessage
import cn.wyu.timetable.ui.feedback.RefreshFeedback
import cn.wyu.timetable.ui.updates.UpdateProgressOverlay
import cn.wyu.timetable.update.UpdateDownloads
import com.qmdeve.liquidglass.widget.LiquidGlassView
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** 用真实 GPU 帧检查玻璃采样缓冲、圆角外侧与拖拽形变后的周围像素。 */
@androidx.test.filters.SdkSuppress(minSdkVersion = 33)
class GlassBoundaryTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private fun main(block: () -> Unit) = instrumentation.runOnMainSync(block)

    @Test fun notificationAndSharedGlassLeaveNoMaskOutsideTheirSurface() {
        val activity = instrumentation.startActivitySync(Intent(instrumentation.targetContext, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)) as MainActivity
        val background = Color.rgb(28, 74, 118)
        lateinit var source: FrameLayout
        lateinit var overlay: FrameLayout
        lateinit var feedback: RefreshFeedback
        lateinit var download: UpdateProgressOverlay
        val surfaces = mutableListOf<LiquidGlassView>()
        val owners = mutableListOf<View>()
        fun dp(value: Int) = Glass.dp(activity, value)
        try {
            main {
                source = object : FrameLayout(activity) {
                    private val paint = android.graphics.Paint()
                    override fun onDraw(canvas: android.graphics.Canvas) {
                        val cell = dp(13)
                        for (y in 0 until height step cell) for (x in 0 until width step cell) {
                            paint.color = if ((x / cell + y / cell) % 2 == 0) background else Color.rgb(162, 196, 222)
                            canvas.drawRect(x.toFloat(), y.toFloat(), (x + cell).toFloat(), (y + cell).toFloat(), paint)
                        }
                    }
                }.apply { setWillNotDraw(false) }
                overlay = FrameLayout(activity).apply { clipChildren = false; clipToPadding = false }
                activity.addContentView(source, ViewGroup.LayoutParams(-1, -1))
                activity.addContentView(overlay, ViewGroup.LayoutParams(-1, -1))
                listOf(Glass.surface(activity, 20), Glass.dockButton(activity, 28),
                    Glass.droplet(activity, 20), Glass.notice(activity)).forEachIndexed { index, view ->
                    val glass = view as LiquidGlassView
                    val owner = FrameLayout(activity).apply { clipChildren = false; clipToPadding = false }
                    val small = index == 2
                    owner.addView(glass, FrameLayout.LayoutParams(-1, -1))
                    overlay.addView(owner, FrameLayout.LayoutParams(dp(if (small) 20 else 140), dp(if (small) 20 else 52)).apply {
                        leftMargin = dp(60); topMargin = dp(90 + index * 85)
                    })
                    Glass.bind(glass, source)
                    GlassMaterial.updateControlContrast(glass, 0f)
                    surfaces += glass; owners += owner
                }
                feedback = RefreshFeedback(activity, source)
                overlay.addView(feedback, FrameLayout.LayoutParams(dp(220), -2).apply { leftMargin = dp(60); topMargin = dp(480) })
                feedback.present(FeedbackMessage("正在检查课表、考试、体测和学分", true, FeedbackMark.PROGRESS, null))
                val material = feedback.javaClass.getDeclaredField("material").apply { isAccessible = true }.get(feedback) as LiquidGlassView
                surfaces += material; owners += feedback
                download = activity.javaClass.getDeclaredField("updateProgress").apply { isAccessible = true }.get(activity) as UpdateProgressOverlay
                download.pause()
                (download.parent as ViewGroup).removeView(download)
                overlay.addView(download, FrameLayout.LayoutParams(dp(220), -2).apply { leftMargin = dp(60); topMargin = dp(620) })
                download.bindContent(source)
                download.javaClass.getDeclaredMethod("render", UpdateDownloads.State::class.java).apply { isAccessible = true }
                    .invoke(download, UpdateDownloads.State(UpdateDownloads.Stage.DOWNLOADING, progress = 42))
                val downloadGlass = download.javaClass.getDeclaredField("surface").apply { isAccessible = true }.get(download) as LiquidGlassView
                surfaces += downloadGlass; owners += download
            }
            var settled = false
            val ready = SystemClock.uptimeMillis() + 8_000
            while (SystemClock.uptimeMillis() < ready) {
                main {
                    val envelope = feedback.javaClass.getDeclaredField("appearance").apply { isAccessible = true }.get(feedback) as View
                    settled = surfaces.all { it.width > 0 } && envelope.scaleX == 1f && feedback.alpha == 1f
                }
                if (settled) break
                Thread.sleep(16)
            }
            assertTrue("玻璃尺寸和提示进场必须落稳", settled)
            fun frame(change: () -> Unit) {
                val committed = CountDownLatch(1)
                main {
                    change()
                    overlay.viewTreeObserver.registerFrameCommitCallback { committed.countDown() }
                    overlay.invalidate()
                }
                assertTrue(committed.await(5, TimeUnit.SECONDS))
            }
            fun capture(): Bitmap {
                val bitmap = Bitmap.createBitmap(activity.window.decorView.width, activity.window.decorView.height, Bitmap.Config.ARGB_8888)
                val copied = CountDownLatch(1)
                var result = -1
                main { PixelCopy.request(activity.window, bitmap, { result = it; copied.countDown() }, Handler(Looper.getMainLooper())) }
                assertTrue(copied.await(5, TimeUnit.SECONDS)); assertEquals(PixelCopy.SUCCESS, result)
                return bitmap
            }
            val text = feedback.javaClass.getDeclaredField("label").apply { isAccessible = true }
                .get(feedback) as android.widget.TextView
            val textSize = text.textSize
            val heights = mutableListOf<Int>()
            for ((scale, message) in listOf(1f to "已更新", 1.3f to "检查课表\n考试和体测\n学分")) {
                frame {
                    text.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, textSize * scale)
                    feedback.present(FeedbackMessage(message, true, FeedbackMark.PROGRESS, null))
                }
                main {
                    val notice = surfaces[4]
                    heights += notice.height
                    assertEquals("字号和行数变化后仍为胶囊", notice.height / 2f, notice.cornerRadius, .01f)
                }
            }
            assertTrue("覆盖不同通知高度", heights.last() > heights.first())
            frame {
                text.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, textSize)
                feedback.present(FeedbackMessage("正在检查课表、考试、体测和学分", true, FeedbackMark.PROGRESS, null))
            }
            frame { overlay.visibility = View.INVISIBLE }
            val baseline = capture()
            for (night in listOf(0f, 1f)) for (pulled in listOf(false, true)) for (opacity in listOf(.35f, 1f)) {
                frame {
                    overlay.visibility = View.VISIBLE
                    surfaces.take(4).forEach { GlassMaterial.rethemeDockButton(it, background, night) }
                    feedback.retheme(1f, night == 1f, night == 1f)
                    download.retheme(1f, night == 1f, night == 1f)
                    val notice = surfaces[4]
                    val downloadSurface = surfaces[5]
                    assertEquals("小通知两端保持完整半圆", minOf(notice.width, notice.height) / 2f, notice.cornerRadius, .01f)
                    assertEquals("下载提示两端保持完整半圆", downloadSurface.height / 2f, downloadSurface.cornerRadius, .01f)
                    listOf("surfaceAlpha", "tintAlpha", "tintColorRed", "tintColorGreen", "tintColorBlue",
                        "blurRadius", "dispersion", "refractionHeight", "refractionOffset").forEach { name ->
                        val field = LiquidGlassView::class.java.getDeclaredField(name).apply { isAccessible = true }
                        assertEquals("通知与下载的材质一致：$name / night=$night",
                            field.getFloat(downloadSurface), field.getFloat(notice), .001f)
                    }
                    owners.forEach {
                        it.scaleX = if (pulled) 1.15f else 1f
                        it.scaleY = if (pulled) .9f else 1f
                        it.alpha = opacity
                    }
                }
                val bitmap = capture()
                for (glass in surfaces) {
                    val toWindow = Matrix()
                    val inverse = Matrix()
                    val offset = IntArray(2)
                    main {
                        glass.transformMatrixToGlobal(toWindow)
                        activity.window.decorView.getLocationOnScreen(offset)
                        toWindow.postTranslate(-offset[0].toFloat(), -offset[1].toFloat())
                        assertTrue(toWindow.invert(inverse))
                    }
                    val point = FloatArray(2)
                    val radius = glass.cornerRadius
                    val bounds = android.graphics.RectF(0f, 0f, glass.width.toFloat(), glass.height.toFloat())
                    toWindow.mapRect(bounds)
                    bounds.inset(-dp(28).toFloat(), -dp(28).toFloat())
                    var checked = 0
                    for (y in maxOf(0, bounds.top.toInt()) until minOf(bitmap.height, bounds.bottom.toInt()) step 3)
                        for (x in maxOf(0, bounds.left.toInt()) until minOf(bitmap.width, bounds.right.toInt()) step 3) {
                        point[0] = x + .5f; point[1] = y + .5f; inverse.mapPoints(point)
                        val qx = kotlin.math.abs(point[0] - glass.width / 2f) - (glass.width / 2f - radius)
                        val qy = kotlin.math.abs(point[1] - glass.height / 2f) - (glass.height / 2f - radius)
                        val distance = kotlin.math.hypot(maxOf(qx, 0f), maxOf(qy, 0f)) + minOf(maxOf(qx, qy), 0f) - radius
                        if (distance < dp(3) || distance > dp(25)) continue
                        val pixel = bitmap.getPixel(x, y)
                        val expected = baseline.getPixel(x, y)
                        val delta = maxOf(kotlin.math.abs(Color.red(pixel) - Color.red(expected)),
                            kotlin.math.abs(Color.green(pixel) - Color.green(expected)), kotlin.math.abs(Color.blue(pixel) - Color.blue(expected)))
                        assertTrue("玻璃 ${surfaces.indexOf(glass)} 外不得出现遮罩：night=$night pulled=$pulled opacity=$opacity delta=$delta at=$x,$y", delta <= 2)
                        checked++
                    }
                    assertTrue(checked > 0)
                }
                bitmap.recycle()
            }
            baseline.recycle()
        } finally {
            main { activity.finish() }
        }
    }
}
