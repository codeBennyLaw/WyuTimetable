package cn.wyu.timetable.ui

import android.app.Activity
import android.content.Context
import android.graphics.Canvas
import android.graphics.Typeface
import android.os.Bundle
import android.os.Parcelable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import cn.wyu.timetable.AcademicReadClient
import cn.wyu.timetable.AppCore
import cn.wyu.timetable.R
import cn.wyu.timetable.data.AcademicReadRepository
import cn.wyu.timetable.data.AgendaEvent
import cn.wyu.timetable.data.Exam
import cn.wyu.timetable.data.ExamClassification
import cn.wyu.timetable.net.AcademicContent
import cn.wyu.timetable.net.SemesterDiscovery
import cn.wyu.timetable.net.WeekMath
import org.json.JSONObject
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.ExecutorService

/** 考试、成绩和体测共用的原生阅读页；列表复用行视图，筛选在本地完成。 */
internal class AcademicRecordPage(context: Context, val tab: MoreTab, private val executor: ExecutorService,
    private val onDate: (LocalDate) -> Unit, private val onChanged: () -> Unit,
    private val onLogin: () -> Unit) : FrameLayout(context) {
    private val opacity = SurfaceOpacity()
    init { setWillNotDraw(false); clipChildren = false; clipToPadding = false }
    override fun onSetAlpha(alpha: Int) = opacity.set(alpha)
    override fun draw(canvas: Canvas) = opacity.draw(this, canvas) { super.draw(it) }

    private data class Row(val title: String, val value: String, val details: String, val semester: String = "",
        val date: LocalDate? = null)
    private val palette = ThemePalette(context)
    private var fraction = 1f
    private var fromNight = Glass.isNight(context)
    private var toNight = fromNight
    private var rows = emptyList<Row>()
    private var visibleRows = emptyList<Row>()
    private var semesterOptions = emptyList<String>()
    private var selectedSemester: String? = null
    private val positions = mutableMapOf<String, Parcelable?>()
    private var token = 0
    private var loading = false
    private var loaded = false
    private var owner: String? = null
    private var updated = 0L
    private var filterDialog: android.app.Dialog? = null
    private val title = label(tab.label, 24, R.color.on_surface).apply { setTypeface(typeface, Typeface.BOLD) }
    private val summary = label("", 12, R.color.on_surface_muted)
    private val filter = label("全部学期 ▾", 14, R.color.accent).apply {
        gravity = Gravity.CENTER_VERTICAL; minimumHeight = dp(48); isFocusable = true
        setOnDialogClickListener { chooseSemester() }
    }
    private val refresh = DockRefreshButton(context, "刷新${tab.label}") { load(true) }
    private val bodyScene = GlassSceneLayout(context)
    private val status = label("", 13, R.color.on_surface_muted).apply {
        setPadding(0, dp(8), 0, dp(8)); accessibilityLiveRegion = ACCESSIBILITY_LIVE_REGION_POLITE
    }
    private val list = ListView(context).apply {
        divider = null; dividerHeight = dp(10); isVerticalScrollBarEnabled = false
        clipToPadding = false; setPadding(dp(20), dp(8), dp(20), dp(112))
    }
    private val initialReveal = InitialContentReveal(list)
    private val adapter = object : BaseAdapter() {
        override fun getCount() = visibleRows.size
        override fun getItem(position: Int) = visibleRows[position]
        override fun getItemId(position: Int) = position.toLong()
        override fun areAllItemsEnabled() = false
        override fun isEnabled(position: Int) = visibleRows[position].date != null
        override fun getView(position: Int, recycled: View?, parent: ViewGroup): View {
            val card = (recycled as? RecordCard) ?: RecordCard()
            card.bind(visibleRows[position])
            return card
        }
    }

    init {
        val column = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        val heading = LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL; setPadding(dp(20), dp(16), dp(14), 0)
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL; addView(title); addView(summary)
            }, LinearLayout.LayoutParams(0, -2, 1f))
        }
        column.addView(heading)
        column.addView(LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(20), 0, dp(20), 0)
            if (tab != MoreTab.FITNESS) addView(filter, LinearLayout.LayoutParams(-1, -2))
            addView(status, LinearLayout.LayoutParams(-1, -2))
        })
        list.adapter = adapter
        list.setOnItemClickListener { _, _, position, _ -> visibleRows[position].date?.let(onDate) }
        column.addView(list, LinearLayout.LayoutParams(-1, 0, 1f))
        bodyScene.addView(column, LayoutParams(-1, -1))
        addView(bodyScene, LayoutParams(-1, -1))
        addView(refresh, LayoutParams(dp(60), dp(60), Gravity.BOTTOM or Gravity.END).apply { bottomMargin = dp(14); marginEnd = dp(12) })
        refresh.bind(bodyScene)
    }

    private fun label(value: String, size: Int, color: Int) = TextView(context).apply {
        text = value; textSize = size.toFloat(); tag = color
        setTextColor(palette.color(color, fraction, fromNight, toNight))
    }
    private fun dp(value: Int) = Glass.dp(context, value)

    fun resume() { if (selectedSemester == null) render(false); load(false) }
    fun invalidateData() { if (tab == MoreTab.EXAMS) load(false) }
    fun alignWithDock(placement: DockPlacement) {
        refresh.alignWithDock(placement)
        list.setPadding(dp(20), dp(8), dp(20), placement.contentBottomPadding(1, dp(72), dp(14)))
    }

    fun saveState(state: Bundle) { state.putString("moreFilter:${tab.name}", selectedSemester) }
    fun restoreState(state: Bundle) { selectedSemester = state.getString("moreFilter:${tab.name}"); render(false) }

    private fun chooseSemester() {
        if (filterDialog?.isShowing == true) return
        val options = listOf(null, "") + (semesterOptions + effectiveSemester()).filter { it.isNotBlank() }.distinct().sortedDescending()
        filterDialog = GlassDialog.showList(context as Activity, "选择学期", options.map {
            when (it) { null -> "跟随课表 · ${semesterLabel(effectiveSemester())}"; "" -> "全部学期"; else -> semesterLabel(it) }
        }) { index ->
            positions[selectedSemester ?: "follow"] = list.onSaveInstanceState()
            selectedSemester = options[index]
            render(true)
        }
    }

    private fun semesterLabel(code: String) = if (code.matches(Regex("20\\d{4}")))
        SemesterDiscovery.synthesizeLabel(code) else code.ifBlank { "学期待定" }

    private fun effectiveSemester(): String = selectedSemester ?: AppCore.prefs.selectedSemester.ifBlank {
        WeekMath.defaultSemesterCode(LocalDate.now(ZoneId.of("Asia/Shanghai")))
    }

    private fun render(restoreScroll: Boolean) {
        val semester = effectiveSemester()
        visibleRows = rows.filter { tab == MoreTab.FITNESS || semester.isEmpty() || it.semester == semester }
        filter.text = when (selectedSemester) {
            null -> "跟随课表 · ${semesterLabel(semester)} ▾"
            "" -> "全部学期 ▾"
            else -> "${semesterLabel(semester)} ▾"
        }
        filter.contentDescription = "${tab.label}学期筛选：${filter.text}"
        summary.text = when (tab) {
            MoreTab.EXAMS -> "${visibleRows.size} 场考试"
            MoreTab.GRADES -> "${visibleRows.size} 门课程"
            else -> "${visibleRows.size} 次体测"
        }
        adapter.notifyDataSetChanged()
        if (loaded) initialReveal.reveal()
        if (restoreScroll) positions[selectedSemester ?: "follow"]?.let(list::onRestoreInstanceState) ?: list.setSelection(0)
        if (!loading && rows.isNotEmpty()) status.text = timestamp()
        else if (!loading && loaded && status.text.isBlank()) status.text = "当前范围暂无${tab.label}记录"
    }

    private fun timestamp(): String = if (updated == 0L) "" else "最近更新 " +
        java.time.Instant.ofEpochMilli(updated).atZone(ZoneId.of("Asia/Shanghai"))
            .format(java.time.format.DateTimeFormatter.ofPattern("M月d日 HH:mm"))

    private fun load(force: Boolean) {
        if (loading) return
        val request = ++token
        loading = true
        if (force || !loaded) {
            refresh.setBusy(true)
            status.text = if (loaded) "正在刷新…" else "正在读取${tab.label}…"
        }
        executor.execute {
            val accountOwner = AppCore.account.get()?.username
            val cache = AcademicReadRepository(AppCore.db)
            fun deliver(data: List<Row>, options: List<String>, time: Long, error: String? = null) = post {
                if (request != token || !isAttachedToWindow) return@post
                if (AppCore.account.get()?.username != accountOwner) {
                    loading = false; load(false); return@post
                }
                val changedOwner = loaded && owner != accountOwner
                val unchanged = loaded && !changedOwner && rows == data && semesterOptions == options && updated == time && error == null
                loading = false; refresh.setBusy(false)
                if (unchanged) return@post
                if (changedOwner) { positions.clear(); selectedSemester = null }
                owner = accountOwner; rows = data; semesterOptions = options; updated = time
                loaded = true; loading = false; refresh.setBusy(false)
                render(false)
                status.text = error ?: if (visibleRows.isEmpty()) "当前范围暂无${tab.label}记录" else timestamp()
                status.setOnClickListener(if (accountOwner == null && tab != MoreTab.EXAMS) OnClickListener { onLogin() } else null)
            }
            if (tab == MoreTab.EXAMS) {
                val result = runCatching {
                    if (force && accountOwner != null) {
                        check(AppCore.session.ensureSession(silent = true)) { "请到设置中重新登录教务系统" }
                        val codes = if (effectiveSemester().isNotEmpty()) listOf(effectiveSemester()) else
                            (AppCore.courses.semesters().map { it.code } + AppCore.exams.all().map { it.semester } +
                                WeekMath.defaultSemesterCode(LocalDate.now(ZoneId.of("Asia/Shanghai"))))
                                .filter { it.matches(Regex("20\\d{4}")) }.distinct().sortedDescending()
                        val snapshots = codes.associateWith { AppCore.apiClient().fetchExams(it) }
                        AppCore.db.withTransaction { db ->
                            val activeOwner = db.rawQuery("SELECT username FROM account WHERE id = 1", null).use {
                                if (it.moveToFirst()) it.getString(0) else null
                            }
                            check(activeOwner == accountOwner) { "账号已变化，请重新刷新" }
                            snapshots.forEach { (semester, exams) -> AppCore.exams.replace(semester, exams) }
                        }
                        post { onChanged() }
                    }
                }
                val exams = AppCore.exams.all()
                val manual = AppCore.agendaTasks.all().filter { "考试" in it.tags && it.validationError() == null }.map {
                    Exam("manual:${it.id}", WeekMath.defaultSemesterCode(LocalDate.parse(it.date)), it.title,
                        it.tags.firstOrNull { t -> t in listOf("缓考", "已缓考", "补考") }.orEmpty(),
                        it.date, it.startTime, it.endTime, it.location)
                }
                val all = exams + manual
                val classifications = ExamClassification.tags(exams)
                val now = System.currentTimeMillis()
                val mapped = all.sortedWith(compareBy<Exam> { (AgendaEvent.from(it)?.end ?: Long.MAX_VALUE) <= now }
                    .thenBy { it.date }.thenBy { it.startTime }).map { exam ->
                    val event = AgendaEvent.from(exam)
                    val state = when { event == null -> "时间待定"; event.end <= now -> "已结束"
                        event.start <= now -> "正在考试"; else -> "待考" }
                    Row(exam.name, state, listOf("${exam.date}  ${exam.startTime}–${exam.endTime}",
                        exam.location.ifBlank { "地点待定" } + exam.seat.takeIf { it.isNotBlank() }?.let { " · 座位 $it" }.orEmpty(),
                        listOfNotNull(classifications[exam.id] ?: exam.intrinsicTag, semesterLabel(exam.semester)).joinToString(" · "))
                        .joinToString("\n"), exam.semester, runCatching { LocalDate.parse(exam.date) }.getOrNull())
                }
                val options = (all.map { it.semester } + AppCore.courses.semesters().map { it.code }).distinct().sortedDescending()
                deliver(mapped, options, if (force && result.isSuccess) System.currentTimeMillis() else 0L,
                    result.exceptionOrNull()?.message)
                return@execute
            }
            if (accountOwner == null) {
                deliver(emptyList(), emptyList(), 0L, "请先在设置中登录教务系统，点击前往")
                return@execute
            }
            val kind = tab.name
            val saved = cache.get(accountOwner, kind)
            val previous = saved?.let { runCatching { decode(it.body) }.getOrNull() }
            if (!force && previous != null) {
                deliver(previous, previous.map { it.semester }.filter { it.isNotBlank() }.distinct().sortedDescending(), saved.updatedAt)
                return@execute
            }
            val result = runCatching {
                check(AppCore.session.ensureSession(silent = true)) { "请到设置中重新登录教务系统" }
                val client = AcademicReadClient(AppCore.engine)
                val body = if (tab == MoreTab.GRADES) client.grades() else client.fitness()
                val decoded = decode(body)
                cache.put(accountOwner, kind, body)
                decoded
            }
            val data = result.getOrNull() ?: previous.orEmpty()
            deliver(data, data.map { it.semester }.filter { it.isNotBlank() }.distinct().sortedDescending(),
                if (result.isSuccess) System.currentTimeMillis() else saved?.updatedAt ?: 0L,
                result.exceptionOrNull()?.let { "${it.message ?: "读取失败"}${if (previous != null) "；显示上次结果" else "；点击刷新重试"}" })
        }
    }

    private fun decode(body: String): List<Row> = if (tab == MoreTab.GRADES) AcademicContent.grades(body).map { grade ->
        Row(grade.name, if (grade.pendingEvaluation) "未评教" else grade.score.ifBlank { "待公布" },
            listOfNotNull(semesterLabel(grade.semester), grade.category.takeIf { it.isNotBlank() },
                listOfNotNull(grade.credits.takeIf { it.isNotBlank() }?.let { "$it 学分" },
                    grade.points.takeIf { it.isNotBlank() }?.let { "绩点 $it" }).joinToString(" · ").takeIf { it.isNotBlank() })
                .joinToString("\n"), grade.semester)
    } else {
        val columns = JSONObject(body).optJSONObject("columns")
        val names = columns?.keys()?.asSequence()?.associateWith { columns.optString(it) }.orEmpty()
        AcademicContent.fitness(body, names).map { record -> Row(record.title, "",
            record.fields.joinToString("\n") { "${it.first}　${it.second}" }) }
    }

    private inner class RecordCard : LinearLayout(context) {
        private val fill = android.graphics.drawable.GradientDrawable().apply { cornerRadius = dp(18).toFloat() }
        private val heading = label("", 16, R.color.on_surface).apply { setTypeface(typeface, Typeface.BOLD) }
        private val value = label("", 16, R.color.accent).apply { gravity = Gravity.END; setTypeface(typeface, Typeface.BOLD) }
        private val details = label("", 14, R.color.on_surface_muted).apply { setLineSpacing(dp(3).toFloat(), 1f) }
        init {
            orientation = VERTICAL; setPadding(dp(16), dp(14), dp(16), dp(14)); background = fill
            foreground = context.getDrawable(R.drawable.glass_row)
            addView(LinearLayout(context).apply {
                gravity = Gravity.TOP
                addView(heading, LinearLayout.LayoutParams(0, -2, 1f))
                addView(value, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(12) })
            })
            addView(details, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        }
        fun bind(row: Row) {
            heading.text = row.title; value.text = row.value; details.text = row.details
            value.visibility = if (row.value.isEmpty()) GONE else VISIBLE
            fill.setColor(palette.color(R.color.surface, fraction, fromNight, toNight))
            fill.setStroke(dp(1), palette.color(R.color.grid_line, fraction, fromNight, toNight))
            contentDescription = "${row.title}，${row.value}，${row.details}" + if (row.date != null) "，点击查看当日日程" else ""
            listOf(heading, value, details).forEach { it.setTextColor(palette.color(it.tag as Int, fraction, fromNight, toNight)) }
        }
    }

    fun retheme(t: Float, from: Boolean, to: Boolean) {
        fraction = t; fromNight = from; toNight = to
        refresh.retheme(t, from, to)
        listOf(title, summary, filter, status).forEach {
            it.setTextColor(palette.color(it.tag as Int, t, from, to))
        }
        for (i in 0 until list.childCount) (list.getChildAt(i) as? RecordCard)?.let { card ->
            val position = list.firstVisiblePosition + i
            visibleRows.getOrNull(position)?.let(card::bind)
        }
    }

    override fun onDetachedFromWindow() { token++; loading = false; filterDialog?.dismiss(); super.onDetachedFromWindow() }
}
