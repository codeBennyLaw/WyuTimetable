package cn.wyu.timetable.ui

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.os.ParcelFileDescriptor
import android.view.View
import android.widget.TextView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cn.wyu.timetable.AppCore
import cn.wyu.timetable.MainActivity
import cn.wyu.timetable.R
import cn.wyu.timetable.TimetableApplication
import com.qmdeve.liquidglass.widget.LiquidGlassView
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.time.LocalDate
import java.time.ZoneId
import cn.wyu.timetable.ui.timetable.TimetablePage

@RunWith(AndroidJUnit4::class)
class LightControlsTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    @Test fun reflectionFollowsTheActualGlassCornerWithoutAnInsetHalo() = main {
        val context = instrumentation.targetContext
        val density = context.resources.displayMetrics.density
        for (heightDp in listOf(36, 46, 92)) {
            val glass = Glass.surface(context, 20) as LiquidGlassView
            val width = Glass.dp(context, 180)
            val height = Glass.dp(context, heightDp)
            glass.layout(0, 0, width, height)
            for (night in listOf(0f, 1f)) {
                GlassMaterial.updateControlContrast(glass, night)
                val reflection = glass.foreground
                reflection.setBounds(0, 0, width, height)
                for (corner in listOf(20f * density, height / 2f)) {
                    glass.setCornerRadius(corner)
                    val image = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                    reflection.draw(Canvas(image))
                    val radius = glass.cornerRadius
                    var edgePixels = 0
                    for (y in 0 until height) for (x in 0 until width) {
                        val qx = kotlin.math.abs(x + .5f - width / 2f) - (width / 2f - radius)
                        val qy = kotlin.math.abs(y + .5f - height / 2f) - (height / 2f - radius)
                        val distance = kotlin.math.hypot(maxOf(qx, 0f), maxOf(qy, 0f)) + minOf(maxOf(qx, qy), 0f) - radius
                        val alpha = Color.alpha(image.getPixel(x, y))
                        if (distance < -2 * density || distance > 1f) {
                            assertEquals("反光只能贴合实际边缘：height=$heightDp corner=$radius at=$x,$y", 0, alpha)
                        } else if (alpha > 0) edgePixels++
                    }
                    assertTrue("清除多余轮廓后仍保留边缘反光", edgePixels > 0)
                    image.recycle()
                }
            }
        }
    }
    private fun main(work: () -> Unit) = instrumentation.runOnMainSync(work)
    private fun field(instance: Any, name: String) = instance.javaClass.getDeclaredField(name)
        .apply { isAccessible = true }.get(instance)!!

    private fun text(view: View, value: String): TextView? {
        if (view is TextView && view.text.toString() == value) return view
        if (view is android.view.ViewGroup) for (i in 0 until view.childCount) {
            text(view.getChildAt(i), value)?.let { return it }
        }
        return null
    }

    @Test fun settingsCardDoesNotShareItsMutableBackgroundWithOtherSurfaces() = main {
        val host = View(instrumentation.targetContext)
        val card = cn.wyu.timetable.ui.settings.SettingsCards.create(host, "背景隔离测试") {}
        val color = android.graphics.Color.rgb(20, 30, 40)
        cn.wyu.timetable.ui.settings.SettingsCards.retheme(card, color, color)
        val other = androidx.core.content.ContextCompat.getDrawable(host.context, cn.wyu.timetable.R.drawable.glass_fallback)
            as android.graphics.drawable.GradientDrawable
        other.setColor(android.graphics.Color.WHITE)
        assertEquals(color, (card.background as android.graphics.drawable.GradientDrawable).color!!.defaultColor)
    }

    @Test fun customBadgeKeepsItsColorAndReadableTextWhenThemeChanges() = main {
        val context = instrumentation.targetContext
        val palette = ThemePalette(context)
        val color = 0xff5066a0.toInt()
        val chip = AgendaBadge.create(context, "自建标签", color)
        val shape = chip.background as android.graphics.drawable.GradientDrawable
        val fill = requireNotNull(shape.color).defaultColor
        for (night in listOf(false, true, false)) {
            val base = palette.color(R.color.app_bg, 1f, night, night)
            AgendaBadge.retheme(chip, color, base)
            val background = androidx.core.graphics.ColorUtils.compositeColors(fill, base)
            assertTrue(androidx.core.graphics.ColorUtils.calculateContrast(chip.currentTextColor, background) >= 4.5)
            assertSame(shape, chip.background)
            assertEquals(fill, requireNotNull(shape.color).defaultColor)
        }
    }

    @Test fun editingSelectionUsesTheCurrentPaletteWithoutResettingTheTextSelection() = main {
        val context = instrumentation.targetContext
        val palette = ThemePalette(context)
        val input = android.widget.EditText(context)
        val root = android.widget.FrameLayout(context).apply { addView(input) }
        Widgets.styleField(input)
        input.setText("搜索课程")
        input.setSelection(1, 3)
        for (night in listOf(false, true, false)) {
            Widgets.retheme(root, palette, 1f, night, night)
            val accent = palette.color(R.color.accent, 1f, night, night)
            assertEquals(androidx.core.graphics.ColorUtils.setAlphaComponent(accent, 66), input.highlightColor)
            assertEquals(1, input.selectionStart)
            assertEquals(3, input.selectionEnd)
        }
    }

    @Test fun actionButtonReflectionStaysOnOneEdgeInBothThemes() {
        val density = 3f
        for (night in listOf(0f, 1f)) {
            val image = Bitmap.createBitmap(180, 90, Bitmap.Config.ARGB_8888)
            val rim = LensReflection(density, night, singleRim = true)
            rim.setBounds(0, 0, image.width, image.height)
            rim.draw(Canvas(image))
            val area = (image.width / 4)..(image.width * 3 / 4)
            val edge = (density * 2).toInt()
            for (x in area) {
                for (y in edge until image.height - edge) {
                    assertEquals("反光不应在胶囊内部另画一圈", 0, Color.alpha(image.getPixel(x, y)))
                }
            }
            assertTrue((0 until edge).any { y -> area.any { x -> Color.alpha(image.getPixel(x, y)) > 0 } })
            assertTrue((image.height - edge until image.height).any { y ->
                area.any { x -> Color.alpha(image.getPixel(x, y)) > 0 }
            })
            image.recycle()
        }
    }

    @Test fun lightControlsHaveVisibleEdgesAndReadableLabelsWithoutChangingTheirOptics() {
        val saved = mutableMapOf<String, String>()
        main {
            listOf("themeMode", "appFontPercent", "examCheckedDate", "scheduleCheckedDate").forEach {
                saved[it] = AppCore.prefs.getString(it)
            }
            AppCore.prefs.themeMode = "light"
            TimetableApplication.applyTheme("light")
            AppCore.prefs.appFontPercent = 100
            listOf("examCheckedDate", "scheduleCheckedDate").forEach {
                AppCore.prefs.putString(it, LocalDate.now(ZoneId.of("Asia/Shanghai")).toString())
            }
        }
        val activity = instrumentation.startActivitySync(Intent(instrumentation.targetContext, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)) as MainActivity
        fun show(tab: BottomPillBar.Tab, date: LocalDate? = null) = main {
            MainActivity::class.java.getDeclaredMethod("show", BottomPillBar.Tab::class.java, LocalDate::class.java)
                .apply { isAccessible = true }.invoke(activity, tab, date)
        }
        fun luminance(color: Int) = .2126f * Color.red(color) + .7152f * Color.green(color) + .0722f * Color.blue(color)
        fun capture(name: String, slider: GlassSeekBar? = null) {
            Thread.sleep(900)
            val bitmap = ParcelFileDescriptor.AutoCloseInputStream(
                instrumentation.uiAutomation.executeShellCommand("screencap -p")
            ).use { requireNotNull(BitmapFactory.decodeStream(it)) }
            File(activity.getExternalFilesDir(null), "$name.png").outputStream().use {
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
            }
            if (slider != null) {
                val position = IntArray(2)
                var width = 0
                var height = 0
                main {
                    val thumb = field(slider, "droplet") as View
                    thumb.getLocationOnScreen(position)
                    width = thumb.width
                    height = thumb.height
                }
                val density = activity.resources.displayMetrics.density
                val x = position[0] + width / 2
                val backdrop = luminance(bitmap.getPixel(x, position[1] - (4 * density).toInt()))
                listOf("上缘" to position[1], "下缘" to position[1] + height - (4 * density).toInt()).forEach { (edge, start) ->
                    val darkest = (start until start + (4 * density).toInt()).minOf { luminance(bitmap.getPixel(x, it)) }
                    assertTrue("$name 的$edge 应在实际画面及灰度下清楚可见：背景 $backdrop，边缘 $darkest", backdrop - darkest >= 30f)
                }
            }
            bitmap.recycle()
        }
        fun checkGlass(view: View, thumb: Boolean) {
            assertTrue(view is LiquidGlassView)
            val density = activity.resources.displayMetrics.density
            val expected = mapOf("blurRadius" to 0f,
                "refractionHeight" to Glass.dp(activity, if (thumb) 6 else 12).toFloat(),
                "refractionOffset" to -Glass.dp(activity, if (thumb) 4 else 42).toFloat())
            expected.forEach { (name, value) -> assertEquals("原有光学参数 $name", value, field(view, name) as Float, .01f) }
            assertTrue((field(view, "surfaceAlpha") as Float) in if (thumb) listOf(.68f, .72f) else listOf(.86f))
            assertTrue((field(view, "tintAlpha") as Float) in if (thumb) listOf(.10f, .14f) else listOf(.035f, .1f))
            val reflection = view.foreground as LensReflection
            val optics = expected.keys + listOf("surfaceAlpha", "tintAlpha", "dispersion")
            val before = optics.associateWith { field(view, it) }
            // 单独检查边缘：浅色轮廓要能在白底识别，玻璃中间不能被前景涂色。
            val image = Bitmap.createBitmap(180, 120, Bitmap.Config.ARGB_8888)
            reflection.setBounds(0, 0, image.width, image.height)
            reflection.setNightFraction(0f)
            reflection.draw(Canvas(image))
            assertEquals(0, Color.alpha(image.getPixel(image.width / 2, image.height / 2)))
            val top = (1..(4 * density).toInt()).flatMap { y ->
                (image.width / 4..image.width / 2).map { x -> image.getPixel(x, y) }
            }
            assertTrue("浅色玻璃应有柔白细边", top.any { Color.alpha(it) > 100 &&
                Color.red(it) > 230 && Color.green(it) > 230 && Color.blue(it) > 230 })
            assertTrue("浅色轮廓不叠加黑边", top.none { Color.alpha(it) > 20 && Color.red(it) < 100 })
            reflection.setInteraction(.8f, -.4f, .08f)
            val moving = Bitmap.createBitmap(image.width, image.height, Bitmap.Config.ARGB_8888)
            reflection.draw(Canvas(moving))
            assertEquals("受力反光不能覆盖玻璃中心", 0, Color.alpha(moving.getPixel(image.width / 2, image.height / 2)))
            assertTrue("反光应随曲面受力变化", (0 until image.width).any {
                image.getPixel(it, (2 * density).toInt()) != moving.getPixel(it, (2 * density).toInt())
            })
            moving.recycle()
            reflection.setInteraction(0f, 0f, 0f)
            if (thumb) {
                // 用实际滑块尺寸合成到白底，避免只在透明画布上检查到“有白边”。
                val compact = Bitmap.createBitmap((24 * density).toInt(), (18 * density).toInt(), Bitmap.Config.ARGB_8888)
                reflection.setBounds(0, 0, compact.width, compact.height)
                compact.eraseColor(Color.WHITE)
                reflection.draw(Canvas(compact))
                val lowerRim = ((compact.height - 4 * density).toInt() until compact.height).map {
                    compact.getPixel(compact.width / 2, it)
                }
                val reach = (4 * density).toInt()
                val rims = listOf(
                    (0 until reach).map { compact.getPixel(compact.width / 2, it) },
                    lowerRim,
                    (0 until reach).map { compact.getPixel(it, compact.height / 2) },
                    (compact.width - reach until compact.width).map { compact.getPixel(it, compact.height / 2) }
                )
                rims.forEach { pixels ->
                    assertTrue("四周轮廓都应在白底和灰度下可见", pixels.minOf(::luminance) <= 215f)
                    assertTrue("银灰轮廓不能变成黑边", pixels.all { Color.red(it) > 120 })
                }
                assertEquals("滑块中心保持通透", Color.WHITE, compact.getPixel(compact.width / 2, compact.height / 2))
                reflection.setNightFraction(1f)
                compact.eraseColor(Color.WHITE)
                reflection.draw(Canvas(compact))
                val darkRim = ((compact.height - 4 * density).toInt() until compact.height).map {
                    compact.getPixel(compact.width / 2, it)
                }
                assertTrue("银蓝轮廓只用于浅色主题", darkRim.all { Color.red(it) > 235 })
                compact.recycle()
                reflection.setBounds(0, 0, image.width, image.height)
            }
            reflection.setNightFraction(1f)
            image.eraseColor(Color.TRANSPARENT)
            reflection.draw(Canvas(image))
            assertTrue("深色主题保持原来的反光", (1..(4 * density).toInt()).none {
                val pixel = image.getPixel(image.width / 2, it)
                Color.alpha(pixel) > 65 && Color.red(pixel) < 100
            })
            assertEquals(before, optics.associateWith { field(view, it) })
            image.recycle()
            reflection.setBounds(0, 0, view.width, view.height)
            reflection.setNightFraction(0f)
        }
        try {
            Thread.sleep(700)
            main { AppCore.prefs.themeMode = "light"; activity.applyThemeInPlace(false) }
            Thread.sleep(600)
            show(BottomPillBar.Tab.TIMETABLE)
            main {
                val page = field(activity, "timetablePage") as TimetablePage
                page.retheme(1f, false, false)
                (field(page, "fabHolder") as View).apply { visibility = View.VISIBLE; alpha = 1f }
                checkGlass(field(page, "fab") as View, false)
                val label = field(page, "fabLabel") as TextView
                assertEquals(Color.rgb(18, 85, 110), label.currentTextColor)
                assertTrue(label.typeface.isBold)
            }
            capture("light-timetable-controls")
            show(BottomPillBar.Tab.AGENDA, LocalDate.now().plusDays(2))
            Thread.sleep(700)
            main {
                val page = (field(activity, "morePage") as MorePage).agenda
                listOf("fab", "addButton").forEach { checkGlass(field(page, it) as View, false) }
                listOf("today", "addLabel").forEach {
                    val label = field(page, it) as TextView
                    assertEquals(Color.rgb(18, 85, 110), label.currentTextColor)
                    assertTrue(label.typeface.isBold)
                }
            }
            capture("light-agenda-controls")
            show(BottomPillBar.Tab.SETTINGS)
            main {
                val settings = field(activity, "settingsPage") as SettingsPage
                val slider = field(field(settings, "appearance")!!, "fontSizeSlider") as GlassSeekBar
                (requireNotNull(text(settings, "个性化")).parent as View).performClick()
            }
            Thread.sleep(400)
            main {
                val settings = field(activity, "settingsPage") as SettingsPage
                val slider = field(field(settings, "appearance")!!, "fontSizeSlider") as GlassSeekBar
                slider.requestRectangleOnScreen(android.graphics.Rect(0, 0, slider.width, slider.height), true)
                checkGlass(field(slider, "droplet") as View, true)
                listOf(0f, .5f, 1f, .5f, 0f, 1f).forEach { fraction ->
                    Widgets.retheme(settings, ThemePalette(activity), fraction, true, false)
                    assertEquals(4, slider.progress)
                }
            }
            capture("light-settings-slider")
            val slider = field(field(field(activity, "settingsPage"), "appearance")!!, "fontSizeSlider") as GlassSeekBar
            listOf("start" to 0, "middle" to slider.max / 2, "end" to slider.max).forEach { (name, progress) ->
                main { slider.progress = progress }
                capture("light-settings-slider-$name", slider)
            }
        } finally {
            main {
                activity.finish()
                saved.forEach { (key, value) -> AppCore.prefs.putString(key, value) }
                TimetableApplication.applyTheme(AppCore.prefs.themeMode)
            }
        }
    }
}
