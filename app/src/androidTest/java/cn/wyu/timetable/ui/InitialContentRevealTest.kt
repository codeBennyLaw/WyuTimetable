package cn.wyu.timetable.ui

import android.content.Intent
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.widget.FrameLayout
import android.widget.TextView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cn.wyu.timetable.AppCore
import cn.wyu.timetable.MainActivity
import cn.wyu.timetable.data.AcademicReadRepository
import cn.wyu.timetable.net.StudentProfile
import org.junit.After
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import cn.wyu.timetable.ui.timetable.TimetablePage
import cn.wyu.timetable.ui.agenda.AgendaPage

/** 使用独立测试模拟器；读取真实 SQLite 页面，检查透明度中间帧，不访问教务网络。 */
@RunWith(AndroidJUnit4::class)
class InitialContentRevealTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private lateinit var activity: MainActivity
    private lateinit var host: FrameLayout
    private lateinit var oldScale: String
    private val saved = mutableMapOf<String, String>()

    @Before fun setUp() {
        oldScale = shell("settings get global animator_duration_scale").trim()
        shell("settings put global animator_duration_scale 2")
        main {
            for (key in listOf("examCheckedDate", "scheduleCheckedDate")) {
                saved[key] = AppCore.prefs.getString(key)
                AppCore.prefs.putString(key, LocalDate.now(ZoneId.of("Asia/Shanghai")).toString())
            }
        }
        activity = instrumentation.startActivitySync(Intent(instrumentation.targetContext, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)) as MainActivity
        main { host = FrameLayout(activity); activity.addContentView(host, ViewGroup.LayoutParams(-1, -1)) }
        await { host.width > 0 && android.animation.ValueAnimator.areAnimatorsEnabled() }
    }

    @After fun tearDown() {
        main { host.removeAllViews(); activity.finish(); saved.forEach { (key, value) -> AppCore.prefs.putString(key, value) } }
        shell(if (oldScale == "null") "settings delete global animator_duration_scale" else "settings put global animator_duration_scale $oldScale")
    }

    @Test fun allThreePagesFadeTheirFirstSqliteResultWithoutReplayingOnCachedReturn() {
        for (kind in listOf("timetable", "agenda", "settings")) {
            lateinit var page: View
            lateinit var content: View
            val frames = mutableListOf<Float>()
            lateinit var observer: ViewTreeObserver.OnPreDrawListener
            main {
                page = when (kind) {
                    "timetable" -> TimetablePage(activity)
                    "agenda" -> AgendaPage(activity)
                    else -> SettingsPage(activity)
                }
                val fieldName = when (kind) {
                    "agenda" -> "content"
                    "settings" -> "semesterBox"
                    else -> "column"
                }
                content = page.javaClass.getDeclaredField(fieldName)
                    .apply { isAccessible = true }.get(page) as View
                assertEquals("$kind 数据到达前不显示初始占位内容", 0f, content.alpha, 0f)
                observer = ViewTreeObserver.OnPreDrawListener { frames += content.alpha; true }
                host.addView(page, FrameLayout.LayoutParams(-1, -1))
                content.viewTreeObserver.addOnPreDrawListener(observer)
                when (page) {
                    is TimetablePage -> (page as TimetablePage).enter()
                    is SettingsPage -> (page as SettingsPage).rebuildSemesters()
                }
            }
            await { content.alpha >= .999f }
            main {
                assertTrue("$kind 应出现透明度中间帧：$frames", frames.any { it > .01f && it < .98f })
                assertTrue("$kind 淡入保持单调：$frames", frames.zipWithNext().all { (a,b) -> b + .001f >= a })
                content.viewTreeObserver.removeOnPreDrawListener(observer)
                host.removeView(page)
                host.addView(page, FrameLayout.LayoutParams(-1, -1))
                assertEquals("$kind 已加载页面返回不重播", 1f, content.alpha, 0f)
                host.removeView(page)
                (page as? SettingsPage)?.dispose()
            }
        }
    }

    @Test fun settingsAndTheLocalSemesterListAppearWhileTheSessionCheckIsStillBlocked() {
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val owner = "first-frame-fixture"
        val profile = StudentProfile(owner, "测试用户", "缓存院系", "缓存专业", "缓存班级")
        lateinit var page: SettingsPage
        lateinit var column: View
        lateinit var status: TextView
        lateinit var semesterBox: ViewGroup
        var fixtureCreated = false
        fun view(name: String): View = SettingsPage::class.java.getDeclaredField(name).apply { isAccessible = true }
            .get(page) as View
        try {
            main {
                assumeTrue("使用没有真实账号的独立模拟器", AppCore.account.get() == null)
                AppCore.account.save(owner, profile.name, null, null)
                AcademicReadRepository(AppCore.db).putStudentProfile(owner, profile)
                fixtureCreated = true
                page = SettingsPage(activity, sessionStatus = cn.wyu.timetable.auth.LoginStatusMonitor {
                    started.countDown()
                    check(release.await(12, TimeUnit.SECONDS))
                    true
                }, readStudentProfile = { profile })
                host.addView(page, FrameLayout.LayoutParams(-1, -1))
                column = view("column")
                status = view("status") as TextView
                semesterBox = view("semesterBox") as ViewGroup
                page.refreshLoginStatus()
                page.rebuildSemesters()
            }
            assertTrue(started.await(3, TimeUnit.SECONDS))
            await {
                column.isShown && column.alpha == 1f && status.text == "正在校验" &&
                    status.compoundDrawablesRelative[0] != null &&
                    view("studentProfile").isShown && textLabels(view("studentProfile"))
                        .containsAll(listOf(profile.name, "学号 $owner", profile.department, profile.major, profile.className)) &&
                    semesterBox.alpha == 1f && (semesterBox.getChildAt(0) as? TextView)?.text == "暂无课表"
            }
            release.countDown()
            await { status.text == "登录有效" }
        } finally {
            release.countDown()
            main {
                if (fixtureCreated) {
                    (host.getChildAt(0) as? SettingsPage)?.dispose()
                    host.removeAllViews()
                    AppCore.session.logout()
                    AppCore.db.writableDatabase.delete("academic_read_cache", "owner = ?", arrayOf(owner))
                }
            }
        }
    }

    private fun textLabels(view: View): List<String> = when (view) {
        is TextView -> listOf(view.text.toString())
        is ViewGroup -> (0 until view.childCount).flatMap { textLabels(view.getChildAt(it)) }
        else -> emptyList()
    }

    @Test fun repeatedDataCallbacksDoNotRestartTheReveal() {
        lateinit var text: TextView
        lateinit var reveal: InitialContentReveal
        main {
            text = TextView(activity).apply { this.text = "本地信息" }
            reveal = InitialContentReveal(text)
            host.addView(text, FrameLayout.LayoutParams(-1, 200))
            reveal.reveal()
        }
        await { text.alpha > .05f && text.alpha < .95f }
        main { val before = text.alpha; reveal.reveal(); assertEquals(before, text.alpha, 0f) }
        await { text.alpha == 1f }
        main { reveal.reveal(); assertEquals(1f, text.alpha, 0f) }
    }

    @Test fun detachingDuringRevealFinishesAndRestoresOpacity() {
        lateinit var text: TextView
        main {
            text = TextView(activity)
            val reveal = InitialContentReveal(text)
            host.addView(text, FrameLayout.LayoutParams(-1, 200))
            reveal.reveal()
        }
        await { text.alpha > .05f && text.alpha < .95f }
        main { host.removeView(text); assertEquals(1f, text.alpha, 0f); host.addView(text) }
        main { assertEquals(1f, text.alpha, 0f) }
    }

    @Test fun disablingSystemAnimationsShowsContentImmediately() {
        shell("settings put global animator_duration_scale 0")
        await { !android.animation.ValueAnimator.areAnimatorsEnabled() }
        main {
            val text = TextView(activity)
            val reveal = InitialContentReveal(text)
            host.addView(text)
            reveal.reveal()
            assertEquals(1f, text.alpha, 0f)
        }
    }

    private fun await(condition: () -> Boolean) {
        val end = SystemClock.uptimeMillis() + 8_000
        while (SystemClock.uptimeMillis() < end) {
            var done = false
            main { done = condition() }
            if (done) return
            Thread.sleep(20)
        }
        fail("等待首批内容过渡超时")
    }
    private fun main(block: () -> Unit) = instrumentation.runOnMainSync(block)
    private fun shell(command: String) = instrumentation.uiAutomation.executeShellCommand(command).use {
        android.os.ParcelFileDescriptor.AutoCloseInputStream(it).bufferedReader().readText()
    }
}
