package cn.wyu.timetable.ui

import android.app.Dialog
import android.animation.ValueAnimator
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Rect
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.TextView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cn.wyu.timetable.AppCore
import cn.wyu.timetable.MainActivity
import cn.wyu.timetable.data.AgendaTags
import cn.wyu.timetable.data.ManualAgenda
import cn.wyu.timetable.data.PrefsRepository
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.lang.ref.WeakReference
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID
import cn.wyu.timetable.ui.agenda.AgendaEditDialog
import cn.wyu.timetable.ui.agenda.AgendaPage
import cn.wyu.timetable.ui.agenda.AgendaTagChip
import cn.wyu.timetable.ui.dialog.DialogFrostedColumn
import cn.wyu.timetable.ui.dialog.GlassDialog
import cn.wyu.timetable.ui.academic.DataValueText

@RunWith(AndroidJUnit4::class)
class AgendaTagPickerTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext
    private lateinit var activity: MainActivity
    private val prefix = "标签-${UUID.randomUUID().toString().take(6)}"
    private val draft = "$prefix-草稿"
    private val unused = "$prefix-未使用"
    private val racing = "$prefix-引用变化"
    private val saved = mutableMapOf<String, String>()
    private val ownedTasks = mutableListOf<Long>()
    private val date = LocalDate.of(2041, 4, 15)

    @Before fun setUp() {
        main {
            listOf("agendaTags", "agendaTagColors", "examCheckedDate", "scheduleCheckedDate", "themeMode", "appFontPercent").forEach {
                saved[it] = AppCore.prefs.getString(it)
            }
            listOf("examCheckedDate", "scheduleCheckedDate").forEach {
                AppCore.prefs.putString(it, LocalDate.now(ZoneId.of("Asia/Shanghai")).toString())
            }
            val tags = AppCore.prefs.getString("agendaTags").split('|').filter { it.isNotBlank() }
            AppCore.prefs.putString("agendaTags", (tags + unused + racing).distinct().joinToString("|"))
        }
        activity = instrumentation.startActivitySync(Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)) as MainActivity
    }

    @After fun tearDown() {
        main { dialogs().forEach { it.dismiss() }; activity.finish(); AgendaPage.discardPrewarm() }
        ownedTasks.forEach { AppCore.agendaTasks.delete(it) }
        main { saved.forEach { (key, value) -> AppCore.prefs.putString(key, value) } }
    }

    @Test fun uncheckingADraftTagThenCancellingCannotDeleteTheTagStillUsedByTheOuterForm() {
        main { AgendaEditDialog.show(activity, date) {} }
        openPicker()
        main {
            click("新建")
            descendants(root()).filterIsInstance<EditText>().single { it.hint == "标签名称" }.setText(draft)
            click("添加")
        }
        await { dialogs().size == 2 && option(draft, checked = true) != null }
        main { click("完成") }
        await { dialogs().size == 1 }
        main { assertNotNull(described(root(), "标签 $draft")) }
        openPicker(); filter(draft)
        main {
            option(draft, checked = true)!!.performClick()
            assertNotNull(option(draft, checked = false))
            assertNull(described(root(), "从标签库删除标签 $draft"))
            option(draft, checked = false)!!.performLongClick()
            assertNotNull(descendants(root()).filterIsInstance<TextView>().firstOrNull { it.text.contains("当前日程在用") })
            click("知道了")
        }
        await { dialogs().size == 2 }
        main { click("取消") }
        await { dialogs().size == 1 }
        main { assertNotNull(described(root(), "标签 $draft")) }
        assertTrue(library().contains(draft))
        assertFalse(AppCore.agendaTasks.all().any { draft in it.tags })
    }

    @Test fun existingAgendaTagsAreImportedIntoTheLibraryAndStayProtectedAfterUnchecking() {
        val tag = "$prefix-已有日程"
        val task = seed("已有日程", listOf(tag))
        assertFalse(library().contains(tag))
        main { AgendaEditDialog.show(activity, date, task) {} }
        openPicker(); filter(tag)
        await { library().contains(tag) && option(tag, true)?.contentDescription?.contains("1 项日程使用") == true }
        main {
            option(tag, checked = true)!!.performClick()
            assertNull(described(root(), "从标签库删除标签 $tag"))
            option(tag, checked = false)!!.performLongClick()
            assertNotNull(descendants(root()).filterIsInstance<TextView>().firstOrNull { it.text.contains("仍有 1 项日程使用") })
            click("知道了")
        }
        await { dialogs().size == 2 }
        main { click("取消") }
        await { dialogs().size == 1 }
        main { assertNotNull(described(root(), "标签 $tag")) }
        assertEquals(task.tags, AppCore.agendaTasks.find(task.id)!!.tags)
    }

    @Test fun onlyUnusedTagsCanBeDeletedAndReferencesAreRecheckedAtConfirmation() {
        main { AgendaEditDialog.show(activity, date) {} }
        openPicker(); filter(unused)
        await { option(unused, false) != null }
        main { option(unused, false)!!.performLongClick(); click("删除标签") }
        await { dialogs().size == 2 && unused !in library() }
        filter(racing)
        await { option(racing, false) != null }
        main { option(racing, false)!!.performLongClick() }
        seed("确认时新增引用", listOf(racing))
        main { click("删除标签") }
        await { dialogs().size == 2 && option(racing, false)?.contentDescription?.contains("1 项日程使用") == true }
        main {
            assertNull(described(root(), "从标签库删除标签 $racing"))
            click("取消")
        }
        await { dialogs().size == 1 }
        assertTrue(racing in library())
        main {
            assertNotNull(described(root(), "标签 日程"))
            assertNull(described(root(), "标签 $unused"))
        }
    }

    @Test fun builtInTagsAreImmutableSearchKeepsSelectionsAndFooterOrderIsPreserved() {
        main { AgendaEditDialog.show(activity, date) {} }
        openPicker()
        await { option(unused, false) != null }
        main {
            assertFalse((described(root(), "搜索标签") as EditText).hasFocus())
            AgendaTags.BUILT_IN.forEach { tag ->
                assertNotNull(AgendaBadge.resource(tag))
                assertNotNull(option(tag, checked = tag == AgendaTags.DEFAULT))
                assertNull(described(root(), "从标签库删除标签 $tag"))
            }
            assertFalse(option("课程", false)!!.isEnabled)
            assertFalse(option("考试", false)!!.isEnabled)
            option("课程", false)!!.performClick()
            assertNotNull(option("日程", true))
            option("日程", true)!!.performClick()
            option("考试", false)!!.performClick()
            assertFalse(option("课程", false)!!.isEnabled)
            option("缓考", false)!!.performClick()
            assertFalse(option("已缓考", false)!!.isEnabled)
            assertFalse(option("补考", false)!!.isEnabled)
            assertTrue(option(unused, false)!!.isEnabled)
            option(unused, false)!!.performClick()
            val summary = descendants(root()).filterIsInstance<DataValueText>()
                .single { it.text.toString() == "已选 3 个 · 点击切换" }
            assertEquals("已选 3 个 · 点击切换", summary.text.toString())
            assertTrue("选择标签时计数摘要有文字过渡", summary.isTransitioning)
            assertTrue(option(unused, true)!!.isSelected)
            assertTrue(descendants(root()).none { it is android.widget.CheckBox || it is android.widget.ImageButton })
            val action = text(root(), "新建")!!
            val row = (action.parent as View).parent as ViewGroup
            assertEquals(listOf("新建", "取消", "完成"), (0 until row.childCount).map { descendants(row.getChildAt(it)).filterIsInstance<TextView>().single().text.toString() })
        }
        capture("tag-picker-improved-library")
        lateinit var originalBounds: Rect
        lateinit var retainedChip: View
        main {
            originalBounds = pickerBounds()
            retainedChip = option(unused, true)!!
        }
        filter(unused)
        main {
            assertNotNull(text(root(), "已选 3 个 · 点击切换"))
            assertSame("筛选时保留仍匹配的标签视图", retainedChip, option(unused, true))
        }
        capture("tag-picker-improved-search")
        main { assertEquals("搜索结果变少也不缩小弹窗", originalBounds, pickerBounds()) }
        filter("不存在的标签-$prefix")
        main { assertNotNull(text(root(), "没有找到标签")) }
        capture("tag-picker-improved-empty")
        main { assertEquals("空结果仍保持弹窗尺寸", originalBounds, pickerBounds()) }
        filter("")
        main {
            assertNotNull(option("考试", true)); assertNotNull(option("缓考", true))
            assertNotNull(option(unused, true))
            click("完成")
        }
        await { dialogs().size == 1 }
        main { listOf("考试", "缓考", unused).forEach { assertNotNull(described(root(), "标签 $it")) } }
    }

    @Test fun formTagsOpenThePickerWithoutAnExtraButtonOrRemoveIconsAndEmptyTagsRemainEditable() {
        main {
            AgendaEditDialog.show(activity, date) {}
            assertNull(text(root(), "＋  选择标签"))
            assertTrue(descendants(root()).none { it.contentDescription?.startsWith("从本次日程移除标签") == true })
        }
        openPicker()
        main { option("日程", true)!!.performClick(); click("完成") }
        await { dialogs().size == 1 }
        main {
            assertNull(text(root(), "未添加标签"))
            val plus = described(root(), "添加日程标签")!!
            assertNotNull(text(plus, "＋"))
            assertFalse((plus.parent as View).isClickable)
            plus.requestRectangleOnScreen(Rect(0, 0, plus.width, plus.height), true)
        }
        Thread.sleep(250)
        var emptyX = 0f; var emptyY = 0f
        main {
            val row = described(root(), "添加日程标签")!!.parent as View
            val location = IntArray(2)
            row.getLocationOnScreen(location)
            emptyX = location[0] + row.width - Glass.dp(activity, 4).toFloat()
            emptyY = location[1] + row.height / 2f
        }
        tapAt(emptyX, emptyY)
        Thread.sleep(250)
        main { assertEquals("标签行空白不打开选择器", 1, dialogs().size) }
        lateinit var plus: View
        main { plus = described(root(), "添加日程标签")!! }
        tap(plus)
        await { dialogs().size == 2 }
        main { click("取消") }
        await { dialogs().size == 1 }
        openPicker(); filter(unused)
        await { option(unused, false) != null }
        main { option(unused, false)!!.performClick(); click("完成") }
        await { dialogs().size == 1 }
        main { assertNotNull(described(root(), "标签 $unused")) }
        openPicker()
        main { assertNotNull(option(unused, true)) }
    }

    @Test fun courseAttributesAndExamStatesStayExclusiveAcrossFilteringAndDifferentSelectionOrders() {
        main { AgendaEditDialog.show(activity, date) {} }
        openPicker()
        await { option(unused, false) != null }
        val courseTags = listOf("免听", "课程", "重修", "调课", "实验")
        val examTags = listOf("考试", "缓考", "已缓考", "补考")
        main {
            AgendaTags.BUILT_IN.filterNot { it == "日程" }.forEach { assertFalse(option(it, false)!!.isEnabled) }
            option("日程", true)!!.performClick()
            option("免听", false)!!.performClick()
            examTags.forEach {
                assertFalse(option(it, false)!!.isEnabled)
                assertTrue(option(it, false)!!.contentDescription?.contains("课程") == true)
            }
            assertNotNull(option("课程", true))
            courseTags.filterNot { it in listOf("课程", "免听") }.forEach { option(it, false)!!.performClick() }
            courseTags.forEach { assertTrue(option(it, true)!!.isSelected) }
            option("线上", false)!!.performClick()
            option(unused, false)!!.performClick()
        }
        filter("补考")
        main {
            assertFalse(option("补考", false)!!.isEnabled)
            option("补考", false)!!.performClick()
            assertNotNull(option("补考", false))
        }
        filter("")
        main {
            option("课程", true)!!.performClick()
            assertTrue(option("补考", false)!!.isEnabled)
            option("补考", false)!!.performClick()
            assertNotNull(option("考试", true))
            courseTags.forEach { assertFalse(option(it, false)!!.isEnabled) }
            assertTrue(option("线上", true)!!.isEnabled)
            option("线上", true)!!.performClick()
            assertTrue(option("线上", false)!!.isEnabled)
            option("线上", false)!!.performClick()
            listOf("日程", "缓考", "已缓考").forEach { assertFalse(option(it, false)!!.isEnabled) }
            assertTrue(option(unused, true)!!.isEnabled)
            click("完成")
        }
        await { dialogs().size == 1 }
        main {
            listOf(unused, "补考", "考试", "线上").forEach { assertNotNull(described(root(), "标签 $it")) }
            courseTags.forEach { assertNull(described(root(), "标签 $it")) }
        }
    }

    @Test fun examStatesSelectTheirParentAndCancelOrSaveKeepsTheExpectedTags() {
        val task = seed("考试联动", listOf("线上", unused))
        var saves = 0
        main { AgendaEditDialog.show(activity, date, task) { saves++ } }
        openPicker()
        await { option(unused, true) != null }
        main {
            listOf("缓考", "已缓考", "补考").forEach { state ->
                option(state, false)!!.performClick()
                assertNotNull(option(state, true))
                assertNotNull(option("考试", true))
                assertNotNull(text(root(), "已选 4 个 · 点击切换"))
                option(state, true)!!.performClick()
                assertNotNull(option("考试", true))
                option(state, false)!!.performClick()
                option("考试", true)!!.performClick()
                assertNotNull(option(state, false))
                assertNotNull(option("考试", false))
                assertNotNull(option("线上", true)); assertNotNull(option(unused, true))
            }
            option("缓考", false)!!.performClick()
            click("取消")
        }
        await { dialogs().size == 1 }
        main { assertNull(described(root(), "标签 考试")); assertNull(described(root(), "标签 缓考")) }
        assertEquals(task.tags, AppCore.agendaTasks.find(task.id)!!.tags)
        openPicker()
        filter("补考")
        main { option("补考", false)!!.performClick() }
        filter("")
        main { assertNotNull(option("考试", true)); assertNotNull(option("补考", true)); click("完成") }
        await { dialogs().size == 1 }
        main {
            listOf("考试", "补考", "线上", unused).forEach { assertNotNull(described(root(), "标签 $it")) }
            click("保存")
        }
        await { saves == 1 && dialogs().isEmpty() }
        assertEquals(listOf("线上", unused, "考试", "补考"), AppCore.agendaTasks.find(task.id)!!.tags)
    }

    @Test fun legacyConflictsRemainEditableButCannotBeConfirmedOrSavedUntilRepaired() {
        val task = seed("旧冲突组合", listOf("课程", "补考", unused))
        var savedCount = 0
        main {
            AgendaEditDialog.show(activity, date, task) { savedCount++ }
            click("保存")
            assertEquals(1, dialogs().size)
            assertNotNull(text(root(), AgendaTags.validationError(task.tags)!!))
        }
        assertEquals(task.tags, AppCore.agendaTasks.find(task.id)!!.tags)
        openPicker()
        main {
            assertNotNull(text(root(), AgendaTags.validationError(task.tags)!!))
            click("完成")
            assertEquals("旧冲突组合不能直接完成", 2, dialogs().size)
            assertTrue(option("课程", true)!!.isEnabled)
            assertTrue(option("补考", true)!!.isEnabled)
            option("课程", true)!!.performClick()
            assertNull(text(root(), AgendaTags.validationError(task.tags)!!))
            click("取消")
        }
        await { dialogs().size == 1 }
        main { assertNotNull(described(root(), "标签 课程")); assertNotNull(described(root(), "标签 补考")) }
        openPicker()
        main { option("课程", true)!!.performClick(); click("完成") }
        await { dialogs().size == 1 }
        main {
            assertNull(described(root(), "标签 课程"))
            assertNull(text(root(), AgendaTags.validationError(task.tags)!!))
            assertNotNull(described(root(), "标签 补考"))
            click("保存")
        }
        await { savedCount == 1 && dialogs().isEmpty() }
        assertEquals(listOf("补考", unused), AppCore.agendaTasks.find(task.id)!!.tags)
    }

    @Test fun reusingBuiltInNamesThroughNewTagCannotBypassExclusionRules() {
        main { AgendaEditDialog.show(activity, date) {} }
        openPicker()
        main {
            click("新建")
            descendants(root()).filterIsInstance<EditText>().single { it.hint == "标签名称" }.setText("缓考")
            click("添加")
            assertEquals(3, dialogs().size)
            assertNotNull(text(root(), "先取消「日程」"))
            click("取消")
        }
        await { dialogs().size == 2 }
        main {
            option("日程", true)!!.performClick()
            option("考试", false)!!.performClick()
            click("新建")
            descendants(root()).filterIsInstance<EditText>().single { it.hint == "标签名称" }.setText("调课")
            click("添加")
            assertEquals(3, dialogs().size)
            assertNotNull(text(root(), "先取消「考试」"))
            click("取消")
        }
        await { dialogs().size == 2 }
        main {
            click("新建")
            descendants(root()).filterIsInstance<EditText>().single { it.hint == "标签名称" }.setText("缓考")
            click("添加")
        }
        await { dialogs().size == 2 && option("缓考", true) != null }
        main {
            assertNotNull(option("考试", true))
            assertFalse(option("课程", false)!!.isEnabled)
            assertFalse(option("补考", false)!!.isEnabled)
            assertFalse(library().contains("缓考"))
        }
    }

    @Test fun fixedTagPickerSupportsBothThemesAndLargeText() {
        main { AppCore.prefs.putString("agendaTags", (library() + listOf("学习", "项目", "运动")).distinct().joinToString("|")) }
        for ((mode, font) in listOf("light" to 100, "dark" to PrefsRepository.MAX_FONT_PERCENT)) {
            main {
                AppCore.prefs.themeMode = mode
                AppCore.prefs.appFontPercent = font
                activity.applyThemeInPlace(mode == "dark")
                AgendaEditDialog.show(activity, date) {}
            }
            openPicker()
            await { option("学习", false) != null }
            main {
                assertEquals("初始正文留在顶部清晰区", 0,
                    descendants(root()).filterIsInstance<android.widget.ScrollView>().single().scrollY)
                assertTrue("标签弹窗打开时即可滚动",
                    descendants(root()).filterIsInstance<android.widget.ScrollView>().single().canScrollVertically(1))
            }
            main { option("学习", false)!!.performClick() }
            capture("tag-picker-fixed-$mode-$font")
            main {
                assertEquals("切换选择不挤掉顶部留白", 0,
                    descendants(root()).filterIsInstance<android.widget.ScrollView>().single().scrollY)
                assertTrue(option("学习", true)!!.isSelected)
                val bounds = pickerBounds()
                assertTrue(bounds.top >= 0)
                assertTrue(bounds.bottom <= activity.resources.displayMetrics.heightPixels)
                assertTrue("初始标签弹窗缩短", bounds.height() < activity.resources.displayMetrics.heightPixels * .6f)
                assertTrue("弹窗底部操作区完整显示", text(root(), "完成")!!.bottom > 0)
            }
            var initialBounds = Rect()
            main { initialBounds = pickerBounds() }
            filter("没有匹配的标签-${UUID.randomUUID()}")
            await { text(root(), "没有找到标签") != null &&
                !descendants(root()).filterIsInstance<android.widget.ScrollView>().single().canScrollVertically(1) }
            main {
                assertEquals("筛选为短内容后弹窗保持固定高度", initialBounds, pickerBounds())
                assertFalse("短结果不制造额外滚动",
                    descendants(root()).filterIsInstance<android.widget.ScrollView>().single().canScrollVertically(1))
                dialogs().forEach { it.dismiss() }
            }
        }
    }

    @Test fun tagTransitionsKeepViewsAndBoundsStableDuringRapidReversalsAndRespectDisabledAnimations() {
        val scale = shell("settings get global animator_duration_scale").trim()
        try {
            shell("settings put global animator_duration_scale 2")
            await { ValueAnimator.areAnimatorsEnabled() }
            main { AgendaEditDialog.show(activity, date) {} }
            openPicker()
            await { option(unused, false) != null && option(unused, false)!!.isLaidOut }
            lateinit var chip: View
            lateinit var course: View
            lateinit var bounds: Rect
            main {
                chip = option("日程", true)!!
                course = option("课程", false)!!
                bounds = Rect(chip.left, chip.top, chip.right, chip.bottom)
                assertNotNull(text(course, "课程"))
                assertNull(text(course, "课程 · 不可选"))
                chip.performClick()
                // 确定性采样动画中点，避免低帧率设备在两次主线程调度间已播放完毕。
                val motion = AgendaTagChip::class.java.getDeclaredField("animator")
                    .apply { isAccessible = true }.get(chip) as ValueAnimator
                assertTrue(motion.isStarted)
                motion.currentPlayTime = motion.duration / 2
                val middle = fraction(chip, "selectedFraction")
                assertTrue("勾号逐渐消退", middle > 0f && middle < 1f)
                assertSame(chip, option("日程", false))
                assertSame(course, option("课程", false))
                assertTrue(course.isEnabled)
                chip.performClick(); chip.performClick(); chip.performClick()
            }
            await { fraction(chip, "selectedFraction") == 1f && fraction(course, "lockedFraction") == 1f }
            main {
                assertTrue(chip.isSelected)
                assertFalse(course.isEnabled)
                assertEquals(bounds, Rect(chip.left, chip.top, chip.right, chip.bottom))
            }
            shell("settings put global animator_duration_scale 0")
            await { !ValueAnimator.areAnimatorsEnabled() }
            main {
                chip.performClick()
                assertEquals(0f, fraction(chip, "selectedFraction"), 0f)
                assertEquals(0f, fraction(course, "lockedFraction"), 0f)
                assertTrue(course.isEnabled)
            }
        } finally {
            // 删除设置可能让 WindowManager 继续使用刚才的 0；空值按系统默认倍率显式恢复。
            shell("settings put global animator_duration_scale ${if (scale == "null") "1" else scale}")
        }
    }

    @Test fun protectedDialogsIgnoreOutsideAndBackClosesOnlyTheFocusedLayer() {
        var cancelled = 0
        var confirmed = 0
        lateinit var parent: Dialog
        main {
            parent = GlassDialog.show(activity, "保留输入", content = EditText(activity).apply {
                setText("尚未保存的内容"); isFocusable = false
            }, positive = "确定", onPositive = { confirmed++ }, onNegative = { cancelled++ })
        }
        Thread.sleep(350)
        tapOutside()
        Thread.sleep(300)
        main {
            assertTrue(parent.isShowing)
            assertNotNull(text(root(), "尚未保存的内容"))
            assertEquals(0, cancelled)
            GlassDialog.show(activity, "二次确认", message = "确认后继续", positive = "继续", onPositive = { confirmed++ })
        }
        Thread.sleep(350)
        tapOutside()
        main { assertEquals("点空白不会关闭子弹窗", 2, dialogs().size) }
        instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
        await { dialogs().size == 1 && root().hasWindowFocus() }
        main {
            assertTrue(parent.isShowing)
            assertNotNull(text(root(), "尚未保存的内容"))
        }
        instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
        await { dialogs().isEmpty() }
        main {
            assertEquals("返回不触发确认", 0, confirmed)
            GlassDialog.show(activity, "主动取消", message = "保留取消入口", positive = "确定", onNegative = { cancelled++ })
            val cancel = text(root(), "取消")!!
            cancel.performClick(); cancel.performClick()
        }
        await { dialogs().isEmpty() }
        assertEquals("取消回调只执行一次", 1, cancelled)
    }

    @Test fun dialogsWithoutCancelKeepTheirConfiguredOutsideAndBackDismissal() {
        for (useBack in listOf(false, true)) {
            main { GlassDialog.show(activity, "普通提示", message = "知道了", positive = "关闭", negative = null) }
            await { root().hasWindowFocus() }
            Thread.sleep(350)
            if (useBack) instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK) else tapOutside()
            await { dialogs().isEmpty() }
        }
    }

    @Test fun agendaBodyTapsDoNotEditButTheEditButtonStillWorks() {
        val task = seed("仅按钮编辑", listOf("日程"))
        main {
            // 夹具在 Activity 启动后直接写入；丢弃写入前预热的旧快照。
            AgendaPage.discardPrewarm()
            MainActivity::class.java.getDeclaredMethod("show", BottomPillBar.Tab::class.java, LocalDate::class.java)
                .apply { isAccessible = true }.invoke(activity, BottomPillBar.Tab.AGENDA, date)
            // 测试直接写入数据库后，主动刷新已预热的页面快照。
            (MainActivity::class.java.getDeclaredField("agendaPage").apply { isAccessible = true }.get(activity) as AgendaPage).refresh()
        }
        await { text(activity.window.decorView, task.title) != null }
        lateinit var title: TextView
        lateinit var button: View
        main {
            title = text(activity.window.decorView, task.title)!!
            val entry = title.parent as View
            assertFalse(entry.isClickable)
            val row = entry.parent as ViewGroup
            button = (0 until row.childCount).map { row.getChildAt(it) }.single { it.contentDescription == "编辑日程" }
        }
        tap(title)
        Thread.sleep(250)
        main { assertTrue(dialogs().isEmpty()) }
        // 等页面收放结束，并重新定位异步刷新后可能已复用的行，避免点击已脱离窗口的旧按钮。
        await {
            val currentTitle = text(activity.window.decorView, task.title) ?: return@await false
            val row = currentTitle.parent.parent as ViewGroup
            val current = (0 until row.childCount).map { row.getChildAt(it) }
                .firstOrNull { it.contentDescription == "编辑日程" } ?: return@await false
            button = current
            generateSequence(current as View?) { it.parent as? View }.all {
                it.isShown && it.alpha >= .999f && kotlin.math.abs(it.scaleX - 1f) < .001f && kotlin.math.abs(it.scaleY - 1f) < .001f
            }
        }
        tap(button)
        await { dialogs().lastOrNull()?.window?.decorView?.let { text(it, "编辑日程") } != null }
    }

    private fun seed(title: String, tags: List<String>): ManualAgenda {
        val row = ManualAgenda(title = "$prefix-$title", date = date.toString(), startTime = "09:00", endTime = "10:00", tags = tags)
        val id = AppCore.agendaTasks.save(row)
        ownedTasks += id
        return row.copy(id = id)
    }
    private fun library() = AppCore.prefs.getString("agendaTags").split('|')
    private fun openPicker() {
        main {
            val chip = descendants(root()).filterIsInstance<AgendaTagChip>().firstOrNull()
            (chip ?: described(root(), "添加日程标签")!!).performClick()
        }
        await { text(root(), "选择标签") != null && described(root(), "搜索标签") != null }
    }
    private fun filter(value: String) = main { (described(root(), "搜索标签") as EditText).setText(value) }
    private fun option(tag: String, checked: Boolean): View? = descendants(root()).firstOrNull {
        it.contentDescription?.toString()?.let { description ->
            val prefix = "${if (checked) "取消选择" else "选择"}标签 $tag"
            description == prefix || description.startsWith("$prefix，") ||
                (!checked && description.startsWith("标签 $tag，不可选，"))
        } == true
    }
    private fun click(value: String) { text(root(), value)!!.performClick() }
    private fun pickerBounds(): Rect {
        val column = descendants(root()).filterIsInstance<DialogFrostedColumn>().single()
        val position = IntArray(2)
        column.getLocationOnScreen(position)
        return Rect(position[0], position[1], position[0] + column.width, position[1] + column.height)
    }
    private fun root() = dialogs().last().window!!.decorView
    private fun text(root: View, value: String) = descendants(root).filterIsInstance<TextView>().firstOrNull { it.text.toString() == value }
    private fun described(root: View, value: String) = descendants(root).firstOrNull { it.contentDescription?.toString() == value }
    private fun descendants(root: View): List<View> = listOf(root) + if (root is ViewGroup)
        (0 until root.childCount).flatMap { descendants(root.getChildAt(it)) } else emptyList()
    private fun dialogs(): List<Dialog> {
        @Suppress("UNCHECKED_CAST") val refs = GlassDialog::class.java.getDeclaredField("openDialogs")
            .apply { isAccessible = true }.get(GlassDialog) as List<WeakReference<Dialog>>
        return refs.mapNotNull { it.get()?.takeIf(Dialog::isShowing) }
    }
    private fun tap(view: View) {
        val position = IntArray(2)
        var x = 0f; var y = 0f
        main { view.getLocationOnScreen(position); x = position[0] + view.width / 2f; y = position[1] + view.height / 2f }
        tapAt(x, y)
    }
    private fun tapAt(x: Float, y: Float) {
        val time = SystemClock.uptimeMillis()
        listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP).forEach { action ->
            val event = MotionEvent.obtain(time, SystemClock.uptimeMillis(), action, x, y, 0).apply { source = InputDevice.SOURCE_TOUCHSCREEN }
            instrumentation.sendPointerSync(event); event.recycle()
        }
    }
    private fun tapOutside() {
        await { root().hasWindowFocus() }
        var y = 0f
        main { y = root().height / 2f }
        tapAt(8f, y)
    }
    private fun fraction(chip: View, name: String) = AgendaTagChip::class.java.getDeclaredField(name)
        .apply { isAccessible = true }.getFloat(chip)
    private fun shell(command: String) = ParcelFileDescriptor.AutoCloseInputStream(
        instrumentation.uiAutomation.executeShellCommand(command)).bufferedReader().use { it.readText() }
    private fun capture(name: String) {
        Thread.sleep(300)
        val bitmap = ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand("screencap -p"))
            .use { requireNotNull(BitmapFactory.decodeStream(it)) }
        File(context.getExternalFilesDir(null), "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bitmap.recycle()
    }
    private fun await(condition: () -> Boolean) {
        val until = SystemClock.uptimeMillis() + 6_000L
        while (SystemClock.uptimeMillis() < until) {
            var ready = false
            main { ready = condition() }
            if (ready) return
            Thread.sleep(40)
        }
        fail("等待标签操作完成超时")
    }
    private fun main(block: () -> Unit) = instrumentation.runOnMainSync(block)
}
