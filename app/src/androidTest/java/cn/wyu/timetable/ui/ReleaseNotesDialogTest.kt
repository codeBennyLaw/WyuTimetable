package cn.wyu.timetable.ui

import android.app.Dialog
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.SystemClock
import android.text.Spanned
import android.text.style.ClickableSpan
import android.view.View
import android.view.ViewGroup
import android.view.InputDevice
import android.view.MotionEvent
import android.view.Window
import android.widget.ScrollView
import android.widget.ProgressBar
import android.widget.FrameLayout
import android.widget.TextView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cn.wyu.timetable.AppCore
import cn.wyu.timetable.MainActivity
import cn.wyu.timetable.update.ReleaseNotesRepository
import cn.wyu.timetable.update.ReleaseUpdates
import cn.wyu.timetable.data.PrefsRepository
import io.noties.markwon.image.AsyncDrawableSpan
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.lang.ref.WeakReference
import java.net.SocketTimeoutException
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import cn.wyu.timetable.ui.agenda.AgendaPage
import cn.wyu.timetable.ui.dialog.DialogFrostedColumn
import cn.wyu.timetable.ui.dialog.GlassDialog
import cn.wyu.timetable.ui.updates.ReleaseMarkdown
import cn.wyu.timetable.ui.updates.ReleaseNotesDialog
import cn.wyu.timetable.ui.updates.ReleaseTime
import cn.wyu.timetable.ui.updates.UpdatePrompt

@RunWith(AndroidJUnit4::class)
class ReleaseNotesDialogTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private lateinit var activity: MainActivity
    private val context get() = instrumentation.targetContext
    private val saved = mutableMapOf<String, String>()
    private val markdown = """
        ## 新增功能

        - **粗体功能**与 *斜体说明*，支持 `HH:mm`。
        - [查看说明](https://example.com/help)

        > 引用说明

        1. 第一步
        2. 第二步

        - [x] 已完成
        - [ ] 待完成

        ~~旧方式~~

        | 功能 | 状态 |
        | --- | --- |
        | 分钟 | 支持 |

        ```text
        示例代码
        ```
    """.trimIndent()

    @Before fun setUp() {
        main {
            listOf("themeMode", "appFontPercent", "examCheckedDate", "scheduleCheckedDate").forEach {
                saved[it] = AppCore.prefs.getString(it)
            }
            listOf("examCheckedDate", "scheduleCheckedDate").forEach {
                AppCore.prefs.putString(it, LocalDate.now(ZoneId.of("Asia/Shanghai")).toString())
            }
        }
        activity = instrumentation.startActivitySync(Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)) as MainActivity
    }

    @After fun tearDown() = main {
        dialogs().forEach { it.dismiss() }
        saved.forEach { (key, value) -> AppCore.prefs.putString(key, value) }
        activity.finish()
        AgendaPage.discardPrewarm()
    }

    private fun note(id: Long, notes: String = markdown) = ReleaseUpdates.ReleaseNote("v2.$id.0", notes, id,
        Instant.parse("2026-10-17T10:13:46Z"))

    @Test fun initialRequestShowsTheWindowImmediatelyAndKeepsLoadingForAtLeast750ms() {
        val pending = mutableListOf<Runnable>()
        lateinit var directory: Dialog
        var started = 0L
        var firstLoadingFrame = 0L
        var firstContentFrame = 0L
        val fading = mutableListOf<Float>()
        lateinit var observer: android.view.ViewTreeObserver.OnPreDrawListener
        main {
            started = SystemClock.uptimeMillis()
            directory = ReleaseNotesDialog.showLoading(activity, Executor { pending += it }) {
                ReleaseUpdates.NotesPage(listOf(note(1)), null)
            }
            assertTrue("网络请求完成前已经打开窗口", directory.isShowing)
            assertEquals(1, pending.size)
            assertTrue(descendants(root()).filterIsInstance<ProgressBar>().single().isShown)
            observer = android.view.ViewTreeObserver.OnPreDrawListener {
                val panel = descendants(root()).filterIsInstance<DialogFrostedColumn>().single().parent as View
                if (firstLoadingFrame == 0L && panel.alpha > 0f && descendants(root()).filterIsInstance<ProgressBar>().single().isShown)
                    firstLoadingFrame = SystemClock.uptimeMillis()
                described(directory, "查看 v2.1.0 更新日志")?.takeIf { it.isShown }?.let { row ->
                    val alpha = (row.parent.parent as View).alpha
                    if (firstContentFrame == 0L && alpha > 0f) firstContentFrame = SystemClock.uptimeMillis()
                    if (alpha in .01f.. .99f) fading += alpha
                }
                true
            }
            root().viewTreeObserver.addOnPreDrawListener(observer)
        }
        pending.removeAt(0).run()
        Thread.sleep(150)
        main {
            assertTrue(descendants(root()).filterIsInstance<ProgressBar>().single().isShown)
            assertNull("快缓存也不能跳过最初加载阶段", described(directory, "查看 v2.1.0 更新日志"))
        }
        await { described(directory, "查看 v2.1.0 更新日志")?.isShown == true }
        assertTrue("至少展示0.75秒加载再过渡内容", SystemClock.uptimeMillis() - started >= 750)
        await { (described(directory, "查看 v2.1.0 更新日志")!!.parent.parent as View).alpha == 1f }
        main {
            assertTrue("目录信息通过多帧透明度变化出现", fading.size >= 2)
            assertTrue("加载动画从真实可见帧起至少保持750ms", firstLoadingFrame > 0L && firstContentFrame - firstLoadingFrame >= 750L)
            assertFalse(descendants(root()).filterIsInstance<ProgressBar>().single().isShown)
            root().viewTreeObserver.removeOnPreDrawListener(observer)
        }
    }

    @Test fun slowFirstRequestKeepsTheLoaderAndThenUsesTheSameWindowBounds() {
        val pending = mutableListOf<Runnable>()
        lateinit var directory: Dialog
        main {
            directory = ReleaseNotesDialog.showLoading(activity, Executor { pending += it }) {
                ReleaseUpdates.NotesPage((1L..8L).map { note(it) }, null)
            }
        }
        Thread.sleep(850)
        lateinit var size: Pair<Int, Int>
        main {
            assertTrue(descendants(root()).filterIsInstance<ProgressBar>().single().isShown)
            val panel = descendants(root()).filterIsInstance<DialogFrostedColumn>().single().parent as View
            size = panel.width to panel.height
        }
        capture("401-release-notes-loading")
        pending.removeAt(0).run()
        await { described(directory, "查看 v2.1.0 更新日志")?.isShown == true }
        await { (described(directory, "查看 v2.1.0 更新日志")!!.parent.parent as View).alpha == 1f }
        main {
            val panel = descendants(root()).filterIsInstance<DialogFrostedColumn>().single().parent as View
            assertEquals("加载切换为长目录不改变外层弹窗大小", size, panel.width to panel.height)
        }
        capture("401-release-notes-loaded")
    }

    @Test fun responseWhileCoveredFinishesLoadingWithoutDismissingTheCover() {
        val pending = mutableListOf<Runnable>()
        lateinit var directory: Dialog
        lateinit var cover: Dialog
        main {
            directory = ReleaseNotesDialog.showLoading(activity, Executor { pending += it }) {
                ReleaseUpdates.NotesPage(listOf(note(1)), null)
            }
        }
        await { directory.window!!.decorView.hasWindowFocus() }
        // 等待加载页首帧，随后让另一个窗口覆盖目录。
        Thread.sleep(800)
        main { cover = GlassDialog.show(activity, "覆盖窗口", message = "确认内容", negative = null) }
        await { cover.window!!.decorView.hasWindowFocus() }
        pending.removeAt(0).run()
        await { described(directory, "查看 v2.1.0 更新日志") != null && refresh(directory).isEnabled }
        main {
            assertTrue(cover.isShowing)
            cover.dismiss()
        }
        await { described(directory, "查看 v2.1.0 更新日志")?.isShown == true }
        main { assertTrue(refresh(directory).isEnabled) }
    }

    @Test fun firstRequestFailureCanBeRefreshedAndLateRequestsCannotReopenTheWindow() {
        val pending = mutableListOf<Runnable>()
        var requests = 0
        lateinit var directory: Dialog
        main {
            directory = ReleaseNotesDialog.showLoading(activity, Executor { pending += it }) {
                if (requests++ == 0) error("模拟首次请求失败")
                ReleaseUpdates.NotesPage(emptyList(), null)
            }
        }
        pending.removeAt(0).run()
        await { refresh(directory).isEnabled }
        main {
            assertNotNull(text(root(), "日志读取失败"))
            refresh(directory).performClick()
            assertFalse(refresh(directory).isEnabled)
            refresh(directory).performClick()
            assertEquals("连续点击只提交一次刷新", 1, pending.size)
        }
        pending.removeAt(0).run()
        await { text(root(), "暂无更新日志")?.isShown == true }
        main { directory.dismiss() }
        await { dialogs().isEmpty() }
        main {
            directory = ReleaseNotesDialog.showLoading(activity, Executor { pending += it }) {
                requests++; ReleaseUpdates.NotesPage(listOf(note(3)), null)
            }
            directory.dismiss()
        }
        await { dialogs().isEmpty() }
        pending.removeAt(0).run()
        Thread.sleep(800)
        main { assertEquals(2, requests); assertTrue(dialogs().isEmpty()) }
    }

    @Test fun settingsOpensTheLoadingWindowWithoutWaitingOrChangingItsButtonText() {
        val release = java.util.concurrent.CountDownLatch(1)
        val requests = java.util.concurrent.atomic.AtomicInteger()
        lateinit var settings: SettingsPage
        lateinit var button: TextView
        main {
            settings = SettingsPage(activity) {
                requests.incrementAndGet()
                check(release.await(5, java.util.concurrent.TimeUnit.SECONDS))
                ReleaseUpdates.NotesPage(listOf(note(1)), null)
            }
            activity.addContentView(settings, FrameLayout.LayoutParams(-1, -1))
        }
        try {
            await { settings.isLaidOut && settings.getChildAt(0).height > 0 }
            main {
                settings.scrollTo(0, settings.getChildAt(0).height)
                button = descendants(settings).filterIsInstance<TextView>().single { it.contentDescription == "更新日志" }
                button.performClick(); button.performClick()
                assertEquals(1, dialogs().size)
                assertEquals("更新日志", button.text.toString())
                assertFalse(button.isEnabled)
                assertTrue(descendants(root()).filterIsInstance<ProgressBar>().single().isShown)
            }
            await { requests.get() == 1 }
            release.countDown()
            await { described(dialogs().single(), "查看 v2.1.0 更新日志")?.isShown == true }
            main { dialogs().single().dismiss() }
            await { dialogs().isEmpty() && button.isEnabled }
        } finally {
            release.countDown()
            main { (settings.parent as? ViewGroup)?.removeView(settings) }
        }
    }

    @Test fun openingFromSettingsAndRefreshingBothReplaceTheOfflineCache() {
        val file = File.createTempFile("release-notes-test", ".json", context.cacheDir)
        val version = "v2.0.1"
        val onlineBody = AtomicReference("打开时读取的正文")
        val requests = AtomicInteger()
        val repository = ReleaseNotesRepository(file) { page ->
            assertEquals(1, page)
            requests.incrementAndGet()
            JSONArray().put(JSONObject().put("id", 1).put("tag_name", version)
                .put("body", onlineBody.get())).toString()
        }
        lateinit var settings: SettingsPage
        lateinit var button: View
        main {
            settings = SettingsPage(activity, readReleaseNotes = repository::load)
            activity.addContentView(settings, FrameLayout.LayoutParams(-1, -1))
        }
        fun cachedBody(): String = ReleaseNotesRepository(file) { throw SocketTimeoutException() }
            .load(1).notes.single().notes
        try {
            await { settings.isLaidOut && settings.getChildAt(0).height > 0 }
            main {
                settings.scrollTo(0, settings.getChildAt(0).height)
                button = descendants(settings).single { it.contentDescription == "更新日志" }
                button.performClick()
            }
            await { dialogs().singleOrNull()?.let { refresh(it).isEnabled && described(it, "查看 $version 更新日志")?.isShown == true } == true }
            assertEquals(1, requests.get())
            assertEquals(onlineBody.get(), cachedBody())
            lateinit var existingRow: View
            main { existingRow = described(dialogs().single(), "查看 $version 更新日志")!! }

            onlineBody.set("同一个版本刷新后的正文")
            main { refresh(dialogs().single()).performClick() }
            await { requests.get() == 2 && refresh(dialogs().single()).isEnabled }
            assertEquals(onlineBody.get(), cachedBody())
            main { assertSame("正文更新不重建目录行", existingRow, described(dialogs().single(), "查看 $version 更新日志")) }

            main { described(dialogs().single(), "查看 $version 更新日志")!!.performClick() }
            await { dialogs().size == 2 && descendants(root()).filterIsInstance<TextView>().any { it.text.toString().contains(onlineBody.get()) } }
        } finally {
            main {
                dialogs().asReversed().forEach { it.dismiss() }
                (settings.parent as? ViewGroup)?.removeView(settings)
            }
            file.delete()
        }
    }

    @Test fun disabledAnimationsKeepTheLoadingStageThenShowTheDirectoryDirectly() {
        fun shell(command: String) = android.os.ParcelFileDescriptor.AutoCloseInputStream(
            instrumentation.uiAutomation.executeShellCommand(command)).bufferedReader().use { it.readText().trim() }
        val previous = shell("settings get global animator_duration_scale")
        try {
            shell("settings put global animator_duration_scale 0")
            await { !android.animation.ValueAnimator.areAnimatorsEnabled() }
            lateinit var directory: Dialog
            var started = 0L
            main {
                started = SystemClock.uptimeMillis()
                directory = ReleaseNotesDialog.showLoading(activity, Executor { it.run() }) {
                    ReleaseUpdates.NotesPage(listOf(note(1)), null)
                }
                assertTrue(directory.isShowing)
                assertNull(described(directory, "查看 v2.1.0 更新日志"))
            }
            await { described(directory, "查看 v2.1.0 更新日志")?.isShown == true }
            assertTrue(SystemClock.uptimeMillis() - started >= 750)
            main {
                assertEquals(1f, (described(directory, "查看 v2.1.0 更新日志")!!.parent.parent as View).alpha, 0f)
                assertFalse(descendants(root()).filterIsInstance<ProgressBar>().single().isShown)
                directory.dismiss()
            }
            await { dialogs().isEmpty() }
        } finally {
            shell(if (previous == "null") "settings delete global animator_duration_scale" else "settings put global animator_duration_scale $previous")
            await { android.animation.ValueAnimator.areAnimatorsEnabled() == (previous != "0" && previous != "0.0") }
        }
    }

    @Test fun compactRowsKeepTheirPressedEndsAndShortDetailsUseAFixedViewport() {
        for ((mode, font) in listOf("light" to 100, "dark" to PrefsRepository.MAX_FONT_PERCENT)) {
            lateinit var directory: Dialog
            lateinit var row: View
            main {
                AppCore.prefs.themeMode = mode
                AppCore.prefs.appFontPercent = font
                activity.applyThemeInPlace(mode == "dark")
                directory = ReleaseNotesDialog.show(activity,
                    ReleaseUpdates.NotesPage((1L..10L).map {
                        note(it, "本次优化弹窗显示。\n\n- 调整版本目录。\n- 修复圆角遮罩。\n- 保留按钮动效。")
                    }, null), Executor { it.run() })
                row = described(directory, "查看 v2.3.0 更新日志")!!
            }
            await { row.height > 0 && (descendants(root()).filterIsInstance<DialogFrostedColumn>().single().parent as View).alpha >= .999f }
            main {
                assertTrue("保留至少48dp触摸区域", row.height >= Glass.dp(activity, 48))
                if (font == 100) assertTrue("普通字号目录行应紧凑", row.height <= Glass.dp(activity, 52))
                descendants(row).filterIsInstance<TextView>().forEach {
                    assertTrue("大字号文字完整布局", it.bottom <= row.height - row.paddingBottom)
                }
            }
            capture("release-directory-compact-$mode-$font")
            // 实际窗口按住并向两边拉动，以高对比圆角底色检查 GPU 帧。
            // 采样点落在原布局边界以外；祖先裁切会令此检查失败。
            main { row.background = GradientDrawable().apply {
                setColor(Color.GREEN)
                cornerRadius = Glass.dp(activity, 14).toFloat()
            } }
            for (direction in listOf(-1, 1)) {
                assertDraggedEndVisible(row, direction, "release-row-$mode-$font-$direction")
            }
            main { row.performClick() }
            await { dialogs().size == 2 && descendants(root()).filterIsInstance<ScrollView>().single().height > 0 }
            main {
                val scroll = descendants(root()).filterIsInstance<ScrollView>().single()
                assertEquals(0, scroll.scrollY)
                val panel = descendants(root()).filterIsInstance<DialogFrostedColumn>().single().parent as View
                assertReadableDetailHeight(panel, scroll)
            }
            capture("release-short-detail-$mode-$font")
            main { dialogs().forEach { it.dismiss() } }
        }
    }

    private fun assertReadableDetailHeight(panel: View, scroll: ScrollView) {
        val windowHeight = (panel.parent as View).height
        val standardHeight = (windowHeight * .248f).toInt()
        val minimumHeight = panel.height - scroll.height + Glass.dp(activity, 104)
        assertEquals(maxOf(standardHeight, minOf(minimumHeight, (windowHeight * .92f).toInt())), panel.height)
    }

    @Test fun detailedVersionsKeepTheSameBoundsForShortLongAndWideMarkdown() {
        for ((mode, font) in listOf("light" to 100, "dark" to PrefsRepository.MAX_FONT_PERCENT)) {
            lateinit var directory: Dialog
            val bodies = listOf("修复已知问题。", markdown + "\n\n- 完整更新内容。".repeat(150),
                "```text\n" + "wide_content_".repeat(50) + "\n```")
            main {
                AppCore.prefs.themeMode = mode
                AppCore.prefs.appFontPercent = font
                activity.applyThemeInPlace(mode == "dark")
                directory = ReleaseNotesDialog.show(activity,
                    ReleaseUpdates.NotesPage(bodies.mapIndexed { index, body -> note((index + 1).toLong(), body) }, null),
                    Executor { it.run() })
            }
            lateinit var expected: Pair<Int, Int>
            for (index in bodies.indices) {
                main { described(directory, "查看 v2.${index + 1}.0 更新日志")!!.performClick() }
                await { dialogs().size == 2 && resting(root()) }
                main {
                    val panel = descendants(root()).filterIsInstance<DialogFrostedColumn>().single().parent as View
                    val available = panel.parent as View
                    val size = panel.width to panel.height
                    if (index == 0) expected = size
                    assertEquals("$mode/$font：各版本详情大小一致", expected, size)
                    assertEquals("详情宽度固定", (available.width * .92f).toInt(), panel.width)
                    val scroll = descendants(root()).filterIsInstance<ScrollView>().single()
                    assertReadableDetailHeight(panel, scroll)
                    assertEquals("新版本从正文顶部打开", 0, scroll.scrollY)
                    if (index < 2) assertEquals("按正文长度决定内部滚动", index == 1, scroll.canScrollVertically(1))
                }
                if (index == 0) {
                    main {
                        val body = descendants(root()).filterIsInstance<TextView>().single { it.text.toString() == bodies[0] }
                        body.text = "后续加载的完整更新说明\n".repeat(120)
                    }
                    await { descendants(root()).filterIsInstance<ScrollView>().single().canScrollVertically(1) }
                    main {
                        val panel = descendants(root()).filterIsInstance<DialogFrostedColumn>().single().parent as View
                        assertEquals("正文后续变化也不改变外框大小", expected, panel.width to panel.height)
                    }
                }
                main { GlassDialog.dismiss(dialogs().last()) }
                await { dialogs().size == 1 }
            }
            main { directory.dismiss() }
        }
    }

    private fun resting(root: View): Boolean {
        val panel = descendants(root).filterIsInstance<DialogFrostedColumn>().single().parent as View
        return panel.width > 0 && panel.alpha == 1f && panel.scaleX == 1f && panel.scaleY == 1f &&
            panel.translationX == 0f && panel.translationY == 0f
    }

    private fun assertDraggedEndVisible(view: View, direction: Int, name: String) {
        val origin = IntArray(2)
        main { view.getLocationOnScreen(origin) }
        val density = context.resources.displayMetrics.density
        val x = origin[0] + view.width / 2f
        val y = origin[1] + view.height / 2f
        val down = SystemClock.uptimeMillis()
        fun event(action: Int, dx: Float = 0f) {
            MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x + dx, y, 0).also {
                it.source = InputDevice.SOURCE_TOUCHSCREEN
                instrumentation.sendPointerSync(it)
                it.recycle()
            }
        }
        event(MotionEvent.ACTION_DOWN)
        Thread.sleep(android.view.ViewConfiguration.getLongPressTimeout().toLong() + 100)
        event(MotionEvent.ACTION_MOVE, direction * 80 * density)
        Thread.sleep(350)
        try {
            val point = floatArrayOf(if (direction < 0) density else view.width - density, view.height / 2f)
            main {
                assertTrue("按钮仍有横向跟手", view.translationX * direction > density)
                view.matrix.mapPoints(point)
                assertTrue("测试点确实越过原布局边界", if (direction < 0) point[0] < 0 else point[0] > view.width)
            }
            val bitmap = instrumentation.uiAutomation.takeScreenshot()!!
            File(context.getExternalFilesDir(null), "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            // 截图合成与弹簧矩阵可能相差一帧，取原边界外2dp的内部像素，
            // 避免把移动中的圆角最外沿抗锯齿当成裁切；旧容器裁切仍无法通过。
            val sampleX = origin[0] + if (direction < 0) -Glass.dp(context, 2) else view.width + Glass.dp(context, 2)
            val color = bitmap.getPixel(sampleX, origin[1] + view.height / 2)
            bitmap.recycle()
            assertTrue("按压拖动时圆角按钮两端应完整可见: $direction/$color",
                Color.green(color) - Color.red(color) > 80 && Color.green(color) - Color.blue(color) > 80)
        } finally {
            event(MotionEvent.ACTION_CANCEL, direction * 80 * density)
            Thread.sleep(900)
        }
    }

    @Test fun versionDirectoryDefersBodiesAndDetailKeepsAllMarkdownAndTheParentsScrollPosition() {
        val tail = "最后一条完整说明"
        val body = markdown + "\n\n" + "- 完整日志内容。\n".repeat(180) + "\n$tail"
        for ((mode, font) in listOf("light" to 100, "dark" to PrefsRepository.MAX_FONT_PERCENT)) {
            lateinit var directory: Dialog
            lateinit var scroll: ScrollView
            lateinit var detailScroll: ScrollView
            var anchor = 0
            main {
                AppCore.prefs.themeMode = mode
                AppCore.prefs.appFontPercent = font
                activity.applyThemeInPlace(mode == "dark")
                directory = ReleaseNotesDialog.show(activity,
                    ReleaseUpdates.NotesPage((1L..10L).map { note(it, body) }, null), Executor { it.run() })
            }
            await { directory.window!!.decorView.height > 0 }
            main {
                val views = descendants(directory.window!!.decorView)
                assertFalse("目录不创建正文", views.filterIsInstance<TextView>().any { it.text.contains(tail) })
                assertTrue("目录视图数量与版本数对应", views.size < 90)
                assertNotNull("目录显示完整发布时间", text(directory.window!!.decorView, ReleaseTime.format(note(10).publishedAt)))
                scroll = views.filterIsInstance<ScrollView>().single()
                scroll.scrollTo(0, scroll.getChildAt(0).height)
                anchor = scroll.scrollY
                described(directory, "查看 v2.10.0 更新日志")!!.performClick()
            }
            await { dialogs().size == 2 && descendants(root()).filterIsInstance<ScrollView>().single().height > 0 }
            main {
                val bodyView = descendants(root()).filterIsInstance<TextView>().single { it.text.contains(tail) }
                assertTrue("超过600字的内容完整保留", bodyView.text.length > 600)
                assertMarkdown(bodyView)
                assertNotNull(text(root(), "发布时间：${ReleaseTime.format(note(10).publishedAt)}"))
                detailScroll = descendants(root()).filterIsInstance<ScrollView>().single()
                assertEquals("详情打开时停留在顶部清晰区", 0, detailScroll.scrollY)
                assertTrue("长版本日志可滚动", detailScroll.canScrollVertically(1))
            }
            capture("release-detail-top-$mode-$font")
            main {
                detailScroll.scrollTo(0, detailScroll.getChildAt(0).height)
                assertTrue(detailScroll.canScrollVertically(-1))
            }
            capture("release-detail-$mode-$font")
            main { GlassDialog.dismiss(dialogs().last()) }
            await { dialogs().size == 1 }
            main {
                assertTrue(directory.isShowing)
                assertEquals("返回版本目录保留滚动位置", anchor, scroll.scrollY)
            }
            capture("release-directory-$mode-$font")
            main { directory.dismiss() }
        }
    }

    @Test fun openingAutomaticallyLoadsEveryPageKeepsBoundsAndDeduplicatesOverlappingVersions() {
        val pending = mutableListOf<Runnable>()
        val calls = mutableListOf<Int>()
        lateinit var directory: Dialog
        lateinit var original: View
        var height = 0
        var anchor = 0
        lateinit var scroll: ScrollView
        main {
            directory = ReleaseNotesDialog.show(activity,
                ReleaseUpdates.NotesPage((1L..10L).map(::note), 2), Executor { pending += it }) { page ->
                calls += page
                if (page == 2) ReleaseUpdates.NotesPage(listOf(note(10), note(11)), 3)
                else ReleaseUpdates.NotesPage(listOf(note(11), note(12)), null)
            }
        }
        await { descendants(directory.window!!.decorView).filterIsInstance<ScrollView>().single().height > 0 }
        main {
            original = described(directory, "查看 v2.1.0 更新日志")!!
            height = descendants(root()).filterIsInstance<DialogFrostedColumn>().single().height
            scroll = descendants(root()).filterIsInstance<ScrollView>().single()
            scroll.scrollTo(0, scroll.getChildAt(0).height)
            anchor = scroll.scrollY
            assertEquals("打开即自动安排加载", 1, pending.size)
            assertNull(text(root(), "加载更早版本"))
            assertTrue(calls.isEmpty())
        }
        pending.removeAt(0).run()
        await { described(directory, "查看 v2.11.0 更新日志") != null }
        assertEquals("无需操作就继续加载下一页", 1, pending.size)
        pending.removeAt(0).run()
        await { described(directory, "查看 v2.12.0 更新日志") != null }
        main {
            assertEquals(listOf(2, 3), calls)
            assertTrue("最后一页后自动停止", pending.isEmpty())
            assertSame(original, described(directory, "查看 v2.1.0 更新日志"))
            assertEquals(1, descendants(root()).count { it.contentDescription == "查看 v2.10.0 更新日志" })
            assertEquals(height, descendants(root()).filterIsInstance<DialogFrostedColumn>().single().height)
            assertEquals("自动追加版本不跳动浏览位置", anchor, scroll.scrollY)
            assertTrue(refresh(directory).isEnabled)
            assertNotNull(text(root(), "12 个版本 · 点击查看"))
        }
    }

    @Test fun refreshReusesUnchangedRowsAndOpensEditedReleaseBody() {
        val first = (1L..40L).map(::note)
        val updated = first.dropLast(1).toMutableList().apply { this[1] = note(2, "修改后的正文") }
        val pending = mutableListOf<Runnable>()
        lateinit var directory: Dialog
        lateinit var previous: List<View>
        main {
            directory = ReleaseNotesDialog.show(activity, ReleaseUpdates.NotesPage(first, null),
                Executor { pending += it }) { ReleaseUpdates.NotesPage(updated, null) }
        }
        await { resting(root()) && refresh(directory).isEnabled }
        main {
            previous = first.map { described(directory, "查看 ${it.version} 更新日志")!! }
            refresh(directory).performClick()
        }
        pending.single().run()
        await { text(root(), "39 个版本 · 点击查看") != null }
        main {
            updated.forEachIndexed { index, release ->
                if (index != 1) assertSame(previous[index], described(directory, "查看 ${release.version} 更新日志"))
            }
            assertNull(described(directory, "查看 v2.40.0 更新日志"))
            described(directory, "查看 v2.2.0 更新日志")!!.performClick()
        }
        await { dialogs().size == 2 && text(root(), "修改后的正文") != null }
    }

    @Test fun failedPageCanBeRefreshedAndClosingWhileLoadingCannotReopenTheDirectory() {
        val pending = mutableListOf<Runnable>()
        val requested = mutableListOf<Int>()
        lateinit var directory: Dialog
        main {
            directory = ReleaseNotesDialog.show(activity, ReleaseUpdates.NotesPage(listOf(note(1)), 2),
                Executor { pending += it }) {
                requested += it
                if (requested.size == 1) error("模拟网络中断")
                ReleaseUpdates.NotesPage(listOf(note(2)), 3)
            }
        }
        pending.removeAt(0).run()
        await { refresh(directory).isEnabled }
        main {
            assertNotNull(described(directory, "查看 v2.1.0 更新日志"))
            refresh(directory).performClick()
            refresh(directory).performClick()
            assertEquals("连续点击只提交一次刷新", 1, pending.size)
        }
        pending.removeAt(0).run()
        await { described(directory, "查看 v2.2.0 更新日志") != null }
        main { directory.dismiss() }
        await { dialogs().isEmpty() }
        pending.removeAt(0).run()
        instrumentation.waitForIdleSync()
        main {
            assertEquals("刷新从首页开始，关闭后停止请求", listOf(2, 1), requested)
            assertTrue("后台结果不能重新打开已关闭目录", dialogs().isEmpty())
        }
    }

    @Test fun footerRefreshStaysAtTheBottomWhileBrowsingOfflineAndReplacesRowsOnSuccess() {
        val pending = mutableListOf<Runnable>()
        val requested = mutableListOf<Int>()
        lateinit var directory: Dialog
        main {
            directory = ReleaseNotesDialog.show(activity,
                ReleaseUpdates.NotesPage((1L..44L).map(::note), null, offline = true,
                    failure = ReleaseUpdates.CheckFailure.TIMEOUT), Executor { pending += it }) { page ->
                requested += page
                ReleaseUpdates.NotesPage(listOf(note(2), note(1, "刷新后的说明")), null)
            }
        }
        await { refresh(directory).isShown && refresh(directory).width > 0 }
        main {
            assertNotNull(text(root(), "日志读取超时 · 旧日志"))
            assertNotNull(described(directory, "查看 v2.1.0 更新日志"))
            val action = refresh(directory)
            val panel = descendants(root()).filterIsInstance<DialogFrostedColumn>().single()
            val scroll = descendants(root()).filterIsInstance<ScrollView>().single()
            val position = IntArray(2).also(action::getLocationOnScreen)
            val panelPosition = IntArray(2).also(panel::getLocationOnScreen)
            assertTrue("刷新入口在面板下方且靠右", position[0] > panelPosition[0] + panel.width / 2 &&
                position[1] > panelPosition[1] + panel.height / 2)
            assertEquals("刷新入口为 48dp 圆形", Glass.dp(activity, 48), action.width)
            assertEquals(action.width, action.height)
            assertFalse(descendants(scroll).any { it === action })
            scroll.scrollTo(0, scroll.getChildAt(0).height)
            assertTrue(scroll.scrollY > 0)
            assertArrayEquals(position, IntArray(2).also(action::getLocationOnScreen))
            action.performClick()
            assertFalse(action.isEnabled)
            assertNotNull(described(directory, "查看 v2.1.0 更新日志"))
            assertTrue(requested.isEmpty())
        }
        pending.single().run()
        await { described(directory, "查看 v2.2.0 更新日志") != null }
        main {
            assertEquals(listOf(1), requested)
            assertEquals(1, descendants(root()).count { it.contentDescription == "查看 v2.1.0 更新日志" })
            assertTrue(refresh(directory).isEnabled)
        }
    }

    @Test fun footerRefreshKeepsItsFullCircleWhenDraggedTowardThePanelCorner() {
        lateinit var directory: Dialog
        val requests = mutableListOf<Int>()
        main {
            directory = ReleaseNotesDialog.show(activity, ReleaseUpdates.NotesPage(listOf(note(1)), null),
                Executor { it.run() }) { page ->
                requests += page
                ReleaseUpdates.NotesPage(listOf(note(1)), null)
            }
        }
        await { resting(root()) && refresh(directory).isEnabled && refresh(directory).width > 0 }
        val action = refresh(directory)
        val window = directory.window!!
        val origin = IntArray(2)
        main {
            action.foreground = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.MAGENTA)
            }
            action.getLocationOnScreen(origin)
        }
        val down = SystemClock.uptimeMillis()
        val x = origin[0] + action.width / 2f
        val y = origin[1] + action.height / 2f
        val dx = Glass.dp(activity, 68)
        val dy = Glass.dp(activity, 124)
        fun send(actionType: Int, deltaX: Int = 0, deltaY: Int = 0) {
            val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), actionType, x + deltaX, y + deltaY, 0)
            event.source = InputDevice.SOURCE_TOUCHSCREEN
            instrumentation.sendPointerSync(event)
            event.recycle()
        }
        send(MotionEvent.ACTION_DOWN)
        try {
            send(MotionEvent.ACTION_MOVE, dx, dy)
            await { action.translationX > Glass.dp(activity, 1) && action.translationY > Glass.dp(activity, 7) }
            val samples = Array(2) { IntArray(2) }
            val bitmap = captureWindow(window) { decor ->
                val panel = descendants(decor).filterIsInstance<DialogFrostedColumn>().single()
                val panelOrigin = IntArray(2).also(panel::getLocationOnScreen)
                val windowOrigin = IntArray(2).also(decor::getLocationOnScreen)
                val moved = IntArray(2).also(action::getLocationOnScreen)
                val right = moved[0] + action.width * action.scaleX
                val bottom = moved[1] + action.height * action.scaleY
                assertTrue("圆形按钮拖动后仍在弹窗以内", right < panelOrigin[0] + panel.width &&
                    bottom < panelOrigin[1] + panel.height)
                val inkInset = Glass.dp(activity, 3)
                samples[0][0] = (right - inkInset - windowOrigin[0]).toInt()
                samples[0][1] = ((moved[1] + bottom) / 2 - windowOrigin[1]).toInt()
                samples[1][0] = ((moved[0] + right) / 2 - windowOrigin[0]).toInt()
                samples[1][1] = (bottom - inkInset - windowOrigin[1]).toInt()
            }
            try {
                for (point in samples) {
                    val color = bitmap.getPixel(point[0], point[1])
                    assertTrue("右缘和底缘都应完整显示", Color.red(color) > 200 &&
                        Color.green(color) < 80 && Color.blue(color) > 200)
                }
            } finally { bitmap.recycle() }
        } finally { send(MotionEvent.ACTION_UP, dx, dy) }
        await { action.translationX == 0f && action.translationY == 0f }
        main { assertTrue("拖动松手不会触发刷新", requests.isEmpty()) }
    }

    @Test fun updatePromptRendersMarkdownBeyond600CharactersAndDownloadsOnlyAfterDismissal() {
        val tail = "新版本日志末尾"
        var downloads = 0
        main {
            UpdatePrompt.show(activity, ReleaseUpdates.Update("9.9.9", "9.9.9 更新说明保留完整开头\n\n" + markdown + "\n\n" +
                "- 更新细节。\n".repeat(150) + tail, 0, 0, "", note(10).publishedAt)) { downloads++ }
            val information = descendants(root()).filterIsInstance<TextView>().single { it.text.startsWith("最新版本：") }
            assertTrue(information.text.contains("发布时间：${ReleaseTime.format(note(10).publishedAt)}"))
            val body = descendants(root()).filterIsInstance<TextView>().single { it.text.contains(tail) }
            assertMarkdown(body)
            assertTrue("与历史日志一样保留完整正文开头", body.text.startsWith("9.9.9 更新说明保留完整开头"))
            assertTrue(body.text.length > 600)
            click("下载更新")
            assertEquals("退出动画结束前不启动下载", 0, downloads)
        }
        await { downloads == 1 && dialogs().isEmpty() }
    }

    @Test fun markdownImagesLoadAsNativeDrawablesWithoutAWebView() {
        val bitmap = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888).apply { eraseColor(android.graphics.Color.CYAN) }
        val bytes = ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
        bitmap.recycle()
        val encoded = android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP)
        lateinit var body: TextView
        main {
            body = ReleaseMarkdown.create(activity, "## 图片\n\n![图示](data:image/png;base64,$encoded)")
            GlassDialog.show(activity, "图片日志", content = body, positive = "关闭", negative = null)
        }
        await {
            (body.text as Spanned).getSpans(0, body.text.length, AsyncDrawableSpan::class.java)
                .singleOrNull()?.drawable?.hasResult() == true
        }
        main { assertTrue(descendants(root()).none { it is android.webkit.WebView }) }
    }

    private fun assertMarkdown(view: TextView) {
        val text = view.text as Spanned
        val names = text.getSpans(0, text.length, Any::class.java).map { it.javaClass.simpleName }
        assertFalse(text.contains("**粗体功能**"))
        assertFalse(text.contains("## 新增功能"))
        for (kind in listOf("Heading", "StrongEmphasis", "Emphasis", "Code", "TaskList", "Strikethrough", "Table")) {
            assertTrue("应渲染 $kind: $names", names.any { it.contains(kind) })
        }
        assertTrue("说明链接可以点击", text.getSpans(0, text.length, ClickableSpan::class.java).isNotEmpty())
    }

    private fun capture(name: String) {
        await { root().hasWindowFocus() &&
            (descendants(root()).filterIsInstance<DialogFrostedColumn>().single().parent as View).alpha >= .999f }
        Thread.sleep(100)
        val bitmap = captureWindow(dialogs().last().window!!)
        File(context.getExternalFilesDir(null), "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bitmap.recycle()
    }

    private fun captureWindow(window: Window, measure: (View) -> Unit = {}): Bitmap {
        val copied = java.util.concurrent.CountDownLatch(1)
        lateinit var bitmap: Bitmap
        var result = android.view.PixelCopy.ERROR_UNKNOWN
        main {
            val decor = window.decorView
            measure(decor)
            bitmap = Bitmap.createBitmap(decor.width, decor.height, Bitmap.Config.ARGB_8888)
            android.view.PixelCopy.request(window, bitmap, {
                result = it
                copied.countDown()
            }, android.os.Handler(android.os.Looper.getMainLooper()))
        }
        assertTrue(copied.await(2, java.util.concurrent.TimeUnit.SECONDS))
        assertEquals(android.view.PixelCopy.SUCCESS, result)
        return bitmap
    }
    private fun root() = dialogs().last().window!!.decorView
    private fun text(root: View, value: String) = descendants(root).filterIsInstance<TextView>().firstOrNull { it.text.toString() == value }
    private fun click(value: String) { text(root(), value)!!.performClick() }
    private fun refresh(dialog: Dialog) = described(dialog, "刷新更新日志")!!
    private fun described(dialog: Dialog, value: String) = descendants(dialog.window!!.decorView).firstOrNull { it.contentDescription == value }
    private fun descendants(root: View): List<View> = listOf(root) + if (root is ViewGroup)
        (0 until root.childCount).flatMap { descendants(root.getChildAt(it)) } else emptyList()
    private fun dialogs(): List<Dialog> {
        @Suppress("UNCHECKED_CAST") val refs = GlassDialog::class.java.getDeclaredField("openDialogs").apply { isAccessible = true }
            .get(GlassDialog) as List<WeakReference<Dialog>>
        return refs.mapNotNull { it.get()?.takeIf(Dialog::isShowing) }
    }
    private fun await(condition: () -> Boolean) {
        val until = SystemClock.uptimeMillis() + 8_000
        while (SystemClock.uptimeMillis() < until) {
            var ready = false
            main { ready = condition() }
            if (ready) return
            Thread.sleep(30)
        }
        fail("等待更新日志操作完成超时")
    }
    private fun main(block: () -> Unit) = instrumentation.runOnMainSync(block)
}
