package cn.wyu.timetable.ui

import android.app.Dialog
import android.content.Intent
import android.graphics.Bitmap
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cn.wyu.timetable.AppCore
import cn.wyu.timetable.MainActivity
import cn.wyu.timetable.data.Exam
import cn.wyu.timetable.data.ManualAgenda
import cn.wyu.timetable.data.SemesterExamOverview
import cn.wyu.timetable.net.WeekMath
import cn.wyu.timetable.update.ReleaseUpdates
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.Executor

@RunWith(AndroidJUnit4::class)
class SemesterExamsTest {
    private val instrumentation=InstrumentationRegistry.getInstrumentation()
    private val today=LocalDate.now(ZoneId.of("Asia/Shanghai"))
    private val current=WeekMath.defaultSemesterCode(today)
    private val older="200001"
    private lateinit var activity:MainActivity
    private lateinit var agenda:AgendaPage
    private val saved=mutableMapOf<String,String>()
    private val examBackup=mutableMapOf<String,List<Exam>>()
    private val opened=mutableListOf<Dialog>()
    private val manualIds=mutableListOf<Long>()
    @Before fun setUp() {
        main {
            listOf("examCheckedDate","scheduleCheckedDate","selectedSemester","themeMode").forEach { saved[it]=AppCore.prefs.getString(it) }
            listOf("examCheckedDate","scheduleCheckedDate").forEach { AppCore.prefs.putString(it,today.toString()) }
            AppCore.prefs.selectedSemester=older
            listOf(current,older).forEach { examBackup[it]=AppCore.exams.forSemester(it) }
            AppCore.exams.replace(current,listOf("操作系统","数据库系统原理","软件工程","计算机网络").mapIndexed { i,name ->
                Exam("demo-320-$i",current,name,"期末考试",today.plusDays(listOf(-2L,1L,5L,10L)[i]).toString(),
                    if(i%2==0)"09:00" else "14:30",if(i%2==0)"11:00" else "16:30", "北主楼 ${301+i}","${12+i}")
            })
            AppCore.exams.replace(older,listOf(Exam("demo-320-old",older,"历史学期考试","",today.plusDays(2).toString(),"09:00","11:00")))
            AgendaPage.discardPrewarm()
        }
        activity=instrumentation.startActivitySync(Intent(instrumentation.targetContext,MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)) as MainActivity
        main { (field(activity,"pill") as BottomPillBar).onTab!!(BottomPillBar.Tab.AGENDA);agenda=field(activity,"agendaPage") as AgendaPage }
        await { (field(agenda,"examHolder") as View).visibility==View.VISIBLE }
    }
    @After fun tearDown()=main {
        opened.asReversed().forEach(Dialog::dismiss)
        activity.finish()
        manualIds.forEach(AppCore.agendaTasks::delete)
        examBackup.forEach { (term,exams)->AppCore.exams.replace(term,exams) }
        saved.forEach { (k,v)->AppCore.prefs.putString(k,v) }
        AgendaPage.discardPrewarm()
    }

    @Test fun theButtonSitsBetweenAddAndTodayAndTheDemoShowsOnlyThisSemestersExams() {
        main { agenda.prepareDate(today.plusDays(3));AppCore.prefs.selectedSemester=older }
        await {
            val add=field(agenda,"addHolder") as View;val exam=field(agenda,"examHolder") as View;val back=field(agenda,"fabHolder") as View
            back.visibility==View.VISIBLE && add.y+add.height < exam.y+1 && exam.y+exam.height < back.y+1
        }
        val entryImage=instrumentation.uiAutomation.takeScreenshot()!!
        java.io.File(activity.getExternalFilesDir(null),"exams-demo-entry.png").outputStream().use { entryImage.compress(Bitmap.CompressFormat.PNG,100,it) }
        entryImage.recycle()
        for(mode in listOf("light","dark")) {
            main { AppCore.prefs.themeMode=mode;activity.applyThemeInPlace(mode=="dark");(field(agenda,"examButton") as View).performClick() }
            lateinit var dialog:Dialog
            await { (field(agenda,"examDialog") as? Dialog)?.let { dialog=it;settled(panel(it)) }==true }
            opened+=dialog
            main {
                val texts=descendants(dialog.window!!.decorView).filterIsInstance<TextView>().map{it.text.toString()}
                assertTrue(texts.contains("考试"));assertTrue(texts.contains("数据库系统原理"));assertTrue(texts.contains("软件工程"))
                assertFalse(texts.contains("历史学期考试"));assertFalse(texts.contains("关闭"))
                assertTrue(texts.indexOf("数据库系统原理") < texts.indexOf("操作系统"))
                assertEquals(((panel(dialog).parent as View).height*.62f).toInt(),panel(dialog).height)
            }
            val image=instrumentation.uiAutomation.takeScreenshot()!!
            java.io.File(activity.getExternalFilesDir(null),"exams-demo-$mode.png").outputStream().use { image.compress(Bitmap.CompressFormat.PNG,100,it) }
            image.recycle()
            main { GlassDialog.dismiss(dialog) };await{!dialog.isShowing}
        }
    }

    @Test fun removingOnlyTheCurrentSemestersExamsHidesTheButtonEvenIfHistoricalExamsRemain() {
        main { AppCore.exams.replace(current,emptyList());agenda.refresh() }
        await { (field(agenda,"examHolder") as View).visibility==View.GONE }
        main { assertTrue(AppCore.exams.forSemester(older).isNotEmpty()) }
    }

    @Test fun listUsesTheLogWindowAndClosesBeforeJumpingToTheSelectedDate() {
        lateinit var directory:Dialog
        main { directory=ReleaseNotesDialog.show(activity,ReleaseUpdates.NotesPage(emptyList(),null),Executor{it.run()});opened+=directory }
        await { settled(panel(directory)) }
        lateinit var size:Pair<Int,Int>
        main { size=panel(directory).let { it.width to it.height };GlassDialog.dismiss(directory) }
        await {!directory.isShowing}
        main {(field(agenda,"examButton") as View).performClick()}
        lateinit var list:Dialog
        await { (field(agenda,"examDialog") as? Dialog)?.let { list=it;settled(panel(it)) }==true }
        opened+=list
        main {
            assertEquals(size,panel(list).let{it.width to it.height})
            val row=descendants(list.window!!.decorView).single{it.contentDescription=="查看考试 数据库系统原理"}
            row.performClick();row.performClick()
            assertTrue("收回动画期间列表仍在",list.isShowing)
            assertEquals("先完成收回，再改变背景日期",today,field(agenda,"day"))
        }
        await { !list.isShowing && field(agenda,"day")==today.plusDays(1) }
        main { assertTrue("不再打开考试详情",visibleDialogs().isEmpty()) }
    }

    @Test fun selectingAnExamOnTheShownDateOrInThePastAlsoReturnsDirectlyToThatDate() {
        for ((title,target) in listOf("数据库系统原理" to today.plusDays(1),"操作系统" to today.minusDays(2))) {
            main {
                agenda.prepareDate(if(target>today) target else today)
                (field(agenda,"examButton") as View).performClick()
            }
            lateinit var list:Dialog
            await { (field(agenda,"examDialog") as? Dialog)?.let {list=it;settled(panel(it))}==true }
            opened+=list
            main {descendants(list.window!!.decorView).single{it.contentDescription=="查看考试 $title"}.performClick()}
            await {!list.isShowing && field(agenda,"day")==target}
            main {assertTrue(visibleDialogs().isEmpty())}
        }
    }
    @Test fun manuallyTaggedExamShowsWithoutOfficialExamsAndDisappearsAfterUntagging() {
        val date = today.plusDays(2)
        var id = 0L
        main {
            AppCore.exams.replace(current, emptyList())
            id = AppCore.agendaTasks.save(ManualAgenda(title = "自建考试回归", date = date.toString(),
                startTime = "09:01", endTime = "11:02", location = "手动考场", tags = listOf("考试")))
            manualIds += id
            agenda.refresh()
        }
        await { (field(agenda,"semesterExams") as SemesterExamOverview).exams.any { it.id == "manual:$id" } }
        main { (field(agenda,"examButton") as View).performClick() }
        lateinit var dialog: Dialog
        await { (field(agenda,"examDialog") as? Dialog)?.let { dialog=it;settled(panel(it)) } == true }
        opened += dialog
        main {
            assertNotNull(descendants(dialog.window!!.decorView).filterIsInstance<TextView>().firstOrNull { it.text == "自建考试回归" })
            descendants(dialog.window!!.decorView).single { it.contentDescription == "查看考试 自建考试回归" }.performClick()
        }
        await { !dialog.isShowing && field(agenda,"day") == date }
        main {
            val task = AppCore.agendaTasks.find(id)!!
            AppCore.agendaTasks.save(task.copy(tags = listOf("日程")))
            agenda.refresh()
        }
        await { (field(agenda,"examHolder") as View).visibility == View.GONE }
        main {
            assertNotNull("取消考试标签不删除日程", AppCore.agendaTasks.find(id))
            assertTrue("手动日程不写入教务考试表", AppCore.exams.forSemester(current).isEmpty())
        }
    }

    private fun visibleDialogs():List<Dialog> {
        @Suppress("UNCHECKED_CAST") val refs=field(GlassDialog,"openDialogs") as List<java.lang.ref.WeakReference<Dialog>>
        return refs.mapNotNull {it.get()?.takeIf(Dialog::isShowing)}
    }

    private fun panel(dialog:Dialog)=descendants(dialog.window!!.decorView).filterIsInstance<DialogFrostedColumn>().single().parent as View
    private fun settled(v:View)=v.width>0&&v.alpha==1f&&v.clipBounds==null
    private fun descendants(v:View):List<View> = listOf(v)+if(v is ViewGroup)(0 until v.childCount).flatMap{descendants(v.getChildAt(it))}else emptyList()
    private fun field(v:Any,n:String)=v.javaClass.getDeclaredField(n).apply{isAccessible=true}.get(v)
    private fun main(action:()->Unit)=instrumentation.runOnMainSync(action)
    private fun await(condition:()->Boolean){val end=SystemClock.uptimeMillis()+10000;while(SystemClock.uptimeMillis()<end){var done=false;main{done=condition()};if(done)return;Thread.sleep(20)};fail("等待考试界面超时")}
}
