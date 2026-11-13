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
import androidx.core.widget.doAfterTextChanged
import cn.wyu.timetable.AcademicReadClient
import cn.wyu.timetable.AppCore
import cn.wyu.timetable.R
import cn.wyu.timetable.data.AcademicReadRepository
import cn.wyu.timetable.data.AgendaEvent
import cn.wyu.timetable.data.Exam
import cn.wyu.timetable.data.GradePresentation
import cn.wyu.timetable.data.GradeSort
import cn.wyu.timetable.data.FitnessPresentation
import cn.wyu.timetable.data.FitnessCardContent
import cn.wyu.timetable.net.GradeRecord
import cn.wyu.timetable.data.ExamPresentation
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
    private val onLogin: () -> Unit, private val currentTime: () -> Long = System::currentTimeMillis) : FrameLayout(context) {
    private val opacity = SurfaceOpacity()
    init { setWillNotDraw(false); clipChildren = false; clipToPadding = false }
    override fun onSetAlpha(alpha: Int) = opacity.set(alpha)
    override fun draw(canvas: Canvas) = opacity.draw(this, canvas) { super.draw(it) }

    private data class Row(val title: String, val value: String, val details: String, val semester: String = "",
        val date: LocalDate? = null, val exam: Exam? = null, val examTag: String = "",
        val section: ExamPresentation.Phase? = null, val grade: GradeRecord? = null, val fitness: FitnessCardContent? = null)
    private val palette = ThemePalette(context)
    private var fraction = 1f
    private var fromNight = Glass.isNight(context)
    private var toNight = fromNight
    private var rows = emptyList<Row>()
    private var visibleRows = emptyList<Row>()
    private var semesterOptions = emptyList<String>()
    private var selectedSemester: String? = null
    private var gradeSort = GradeSort.SCORE_DESC
    private val positions = mutableMapOf<String, Parcelable?>()
    private var hostActive = false
    private val timer = android.os.Handler(android.os.Looper.getMainLooper())
    private val examTick = Runnable { if (hostActive && isShown) render(false) }
    private var token = 0
    private var loading = false
    private var reloadAfterLoad = false
    private var loaded = false
    private var owner: String? = null
    private var updated = 0L
    private var examRefreshTimes = emptyMap<String, Long>()
    private var readError: String? = null
    private var readErrorNeedsLogin = false
    private var filterDialog: android.app.Dialog? = null
    private val materialScene = GlassSceneLayout(context).apply { setBackgroundColor(context.getColor(R.color.app_bg)) }
    private val title = label(tab.label, 24, R.color.on_surface).apply { setTypeface(typeface, Typeface.BOLD) }
    private val summary = label("", 12, R.color.on_surface_muted)
    private val refreshedAt = label("", 12, R.color.on_surface_muted).apply {
        setPadding(0, dp(6), 0, dp(6))
    }
    private val filter = AcademicFilterChip(context, materialScene, fixedWidthDp = 216) { chooseSemester() }.apply { text = "全部学期 ▾" }
    private val sort = AcademicFilterChip(context, materialScene, 13, fixedWidthDp = 92) { chooseSort() }.apply {
        text = gradeSort.shortLabel
        contentDescription = "成绩排序"
    }
    private val refresh = DockRefreshButton(context, "刷新${tab.label}") { load(true) }
    private val bodyScene = GlassSceneLayout(context)
    private val status = label("", 13, R.color.on_surface_muted).apply {
        setPadding(0, dp(8), 0, dp(8)); accessibilityLiveRegion = ACCESSIBILITY_LIVE_REGION_POLITE
        visibility = GONE
        doAfterTextChanged { visibility = if (it.isNullOrBlank()) GONE else VISIBLE }
    }
    private val list = ListView(context).apply {
        divider = null; dividerHeight = dp(10); isVerticalScrollBarEnabled = false
        clipToPadding = false; setPadding(dp(20), dp(8), dp(20), dp(112))
        itemsCanFocus = true
        setSelector(android.R.color.transparent)
    }
    private val listViewport = FrameLayout(context).apply {
        // 列表可在自身的内边距中滚动，不能越过正文区覆盖标题与筛选栏。
        clipChildren = true; clipToPadding = true
        addView(list, LayoutParams(-1, -1))
        addOnLayoutChangeListener { view, _, _, _, _, _, _, _, _ ->
            view.clipBounds = android.graphics.Rect(0, 0, view.width, view.height)
        }
    }
    private val initialReveal = InitialContentReveal(list)
    private val contentTransition = ReadingContentTransition(list)
    private val adapter = object : BaseAdapter() {
        override fun getCount() = visibleRows.size
        override fun getItem(position: Int) = visibleRows[position]
        override fun getItemId(position: Int) = position.toLong()
        override fun areAllItemsEnabled() = false
        override fun isEnabled(position: Int) = visibleRows[position].date != null
        override fun getViewTypeCount() = 3
        override fun getItemViewType(position: Int) = when { visibleRows[position].section != null -> 1; visibleRows[position].exam != null || visibleRows[position].grade != null -> 2; else -> 0 }
        override fun getView(position: Int, recycled: View?, parent: ViewGroup): View {
            val row = visibleRows[position]
            return when (getItemViewType(position)) {
                1 -> ((recycled as? TextView) ?: label("", 16, R.color.on_surface).apply {
                    setTypeface(typeface, Typeface.BOLD); setPadding(dp(4), dp(14), dp(4), dp(2))
                    androidx.core.view.ViewCompat.setAccessibilityHeading(this, true)
                }).apply { text = "${row.title} · ${row.value} 场"; setTextColor(palette.color(phaseColor(row.section!!), fraction, fromNight, toNight)) }
                2 -> ((recycled as? AcademicCardView) ?: AcademicCardView(context, materialScene, onDate)).apply {
                    bind(richCard(row), fraction, fromNight, toNight)
                }
                else -> ((recycled as? FitnessCardView) ?: FitnessCardView(context)).apply {
                    bind(requireNotNull(row.fitness), fraction, fromNight, toNight)
                }
            }
        }
    }

    init {
        val column = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        val semesterSlot = filterSlot(filter)
        val heading = object : LinearLayout(context) {
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                if (tab != MoreTab.FITNESS) {
                    val available = MeasureSpec.getSize(widthMeasureSpec) - paddingLeft - paddingRight
                    val target = minOf(dp(232), (available * .64f).toInt())
                    if (semesterSlot.layoutParams.width != target)
                        semesterSlot.layoutParams = semesterSlot.layoutParams.apply { width = target }
                }
                super.onMeasure(widthMeasureSpec, heightMeasureSpec)
            }
        }.apply {
            gravity = Gravity.CENTER_VERTICAL; setPadding(dp(20), dp(12), dp(12), 0)
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                if (tab == MoreTab.FITNESS) addView(title)
                summary.textSize = if (tab == MoreTab.FITNESS) 12f else 13f
                summary.includeFontPadding = false
                addView(summary)
            }, LinearLayout.LayoutParams(0, -2, 1f))
            if (tab != MoreTab.FITNESS) addView(semesterSlot, LinearLayout.LayoutParams(dp(232), -2))
        }
        column.addView(heading)
        column.addView(LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(12), 0, dp(12), 0)
            addView(LinearLayout(context).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(refreshedAt, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(8) })
                if (tab == MoreTab.GRADES) addView(filterSlot(sort), LinearLayout.LayoutParams(-2, -2))
            }, LinearLayout.LayoutParams(-1, -2))
            addView(status, LinearLayout.LayoutParams(-1, -2).apply { marginStart = dp(8); marginEnd = dp(8) })
        })
        list.adapter = adapter
        column.addView(listViewport, LinearLayout.LayoutParams(-1, 0, 1f))
        bodyScene.addView(column, LayoutParams(-1, -1))
        addView(materialScene, LayoutParams(-1, -1))
        addView(bodyScene, LayoutParams(-1, -1))
        addView(refresh, LayoutParams(dp(60), dp(60), Gravity.BOTTOM or Gravity.END).apply { bottomMargin = dp(14); rightMargin = dp(12) })
        refresh.bind(bodyScene)
    }

    private fun label(value: String, size: Int, color: Int) = TextView(context).apply {
        text = value; textSize = size.toFloat(); tag = color
        setTextColor(palette.color(color, fraction, fromNight, toNight))
    }
    private fun dp(value: Int) = Glass.dp(context, value)

    private fun filterSlot(chip: View) = FrameLayout(context).apply {
        // 紧凑按钮的物理反馈在自己的槽位内完成，不向正文或标题借用空间。
        setPadding(dp(8), dp(6), dp(8), dp(6))
        clipChildren = false; clipToPadding = false
        addView(chip, LayoutParams(-2, -2, Gravity.CENTER_VERTICAL or Gravity.END))
    }

    fun resume() { hostActive = true; if (selectedSemester == null || tab == MoreTab.EXAMS) render(false); load(false) }
    fun pause() { hostActive = false; timer.removeCallbacks(examTick); contentTransition.finish() }
    fun invalidateData() {
        if (tab == MoreTab.EXAMS || tab == MoreTab.GRADES) {
            // 系统时间变化也会走这里；即使本地考试记录未变，时间状态仍需重算。
            if (hostActive && isShown) render(false)
            if (loading) reloadAfterLoad = true else load(false)
        }
    }
    fun alignWithDock(placement: DockPlacement) {
        refresh.alignWithDock(placement)
        list.setPadding(dp(20), dp(8), dp(20), placement.contentBottomPadding(1, dp(72), dp(14)))
    }

    fun saveState(state: Bundle) {
        state.putString("moreFilter:${tab.name}", selectedSemester)
        state.putString("moreSort:${tab.name}", gradeSort.name)
    }
    fun restoreState(state: Bundle) {
        selectedSemester = state.getString("moreFilter:${tab.name}")
        gradeSort = GradeSort.entries.firstOrNull { it.name == state.getString("moreSort:${tab.name}") } ?: GradeSort.SCORE_DESC
        render(false)
    }

    private fun chooseSort() {
        if (filterDialog?.isShowing == true) return
        filterDialog = GlassDialog.showList(context as Activity, "成绩排序", GradeSort.entries.map { it.label }) { index ->
            val choice = GradeSort.entries[index]
            if (choice != gradeSort) changeReading {
                gradeSort = choice; render(false); list.setSelection(0)
            }
        }
    }

    private fun chooseSemester() {
        if (filterDialog?.isShowing == true) return
        val options = listOf("") + (semesterOptions + effectiveSemester() + timetableSemester()).filter { it.isNotBlank() }.distinct().sortedDescending()
        filterDialog = GlassDialog.showList(context as Activity, "选择学期", options.map {
            if (it.isEmpty()) "全部学期" else semesterLabel(it)
        }) { index ->
            val choice = options[index].takeUnless { it == timetableSemester() }
            if (choice != selectedSemester) changeReading {
                positions[selectedSemester ?: "follow"] = list.onSaveInstanceState()
                selectedSemester = choice; render(true)
            }
        }
    }

    private fun changeReading(action: () -> Unit) {
        if (loaded) contentTransition.change(action) else action()
    }

    private fun semesterLabel(code: String) = if (code.matches(Regex("20\\d{4}")))
        SemesterDiscovery.synthesizeLabel(code) else code.ifBlank { "学期待定" }

    private fun timetableSemester(): String = AppCore.prefs.selectedSemester.ifBlank {
        WeekMath.defaultSemesterCode(LocalDate.now(ZoneId.of("Asia/Shanghai")))
    }
    private fun effectiveSemester(): String = selectedSemester ?: timetableSemester()

    private fun render(restoreScroll: Boolean) {
        val semester = effectiveSemester()
        val filtered = rows.filter { tab == MoreTab.FITNESS || semester.isEmpty() || it.semester == semester }
        val now = currentTime()
        val groups = if (tab == MoreTab.EXAMS) filtered.groupBy { ExamPresentation.of(it.exam!!, now).phase } else emptyMap()
        visibleRows = if (tab == MoreTab.EXAMS) ExamPresentation.Phase.entries.flatMap { phase ->
            val entries = groups[phase].orEmpty()
            val ordered = entries.sortedWith(compareBy<Row> { it.exam!!.date }.thenBy { it.exam!!.startTime }.thenBy { it.title })
            if (entries.isEmpty()) emptyList() else listOf(Row(phase.label, "${entries.size}", "", section = phase)) +
                if (phase == ExamPresentation.Phase.COMPLETED) ordered.reversed() else ordered
        } else if (tab == MoreTab.GRADES) {
            val order = GradePresentation.sorted(filtered.mapNotNull { it.grade }, gradeSort)
            val records = filtered.associateBy { it.grade }
            order.mapNotNull { records[it] }
        } else filtered
        sort.text = gradeSort.shortLabel
        sort.contentDescription = "成绩排序：${gradeSort.label}"
        filter.text = when (selectedSemester) {
            null -> "${semesterLabel(semester)} ▾"
            "" -> "全部学期 ▾"
            else -> "${semesterLabel(semester)} ▾"
        }
        filter.contentDescription = "${tab.label}学期筛选：${filter.text}"
        summary.text = when (tab) {
            MoreTab.EXAMS -> statistics("共 ${filtered.size} 场", "待考 ${groups[ExamPresentation.Phase.UPCOMING].orEmpty().size} · 已结束 ${groups[ExamPresentation.Phase.COMPLETED].orEmpty().size}")
            MoreTab.GRADES -> statistics("共 ${filtered.size} 门", "已出成绩 ${filtered.count { it.grade?.let { grade -> !grade.pendingEvaluation && grade.score.isNotBlank() } == true }} 门")
            else -> "${filtered.size} 次体测"
        }
        adapter.notifyDataSetChanged()
        scheduleExamTick()
        if (loaded) initialReveal.reveal()
        if (restoreScroll) positions[selectedSemester ?: "follow"]?.let(list::onRestoreInstanceState) ?: list.setSelection(0)
        renderStatus()
    }

    private fun renderStatus() {
        refreshedAt.text = timestamp()
        refreshedAt.visibility = if (refreshedAt.text.isBlank()) INVISIBLE else VISIBLE
        if (loading) return
        status.text = readError ?: when {
            !loaded -> ""
            visibleRows.isEmpty() -> "当前范围暂无${tab.label}记录"
            else -> ""
        }
        status.setOnClickListener(if (readErrorNeedsLogin) OnClickListener { onLogin() } else null)
    }

    private fun statistics(total: String, detail: String): CharSequence = android.text.SpannableString("$total\n$detail").apply {
        setSpan(android.text.style.RelativeSizeSpan(1.45f), 0, total.length, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        setSpan(android.text.style.StyleSpan(Typeface.BOLD), 0, total.length, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    }

    private fun timestamp(): String = RefreshTime.text(if (tab == MoreTab.EXAMS) {
        val semester = effectiveSemester()
        if (semester.isNotBlank()) examRefreshTimes[semester] ?: 0L
        else examRefreshTimes.values.maxOrNull() ?: 0L
    } else updated)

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
            fun deliver(data: List<Row>, options: List<String>, time: Long, error: String? = null,
                fromNetwork: Boolean = false, needsLogin: Boolean = false,
                refreshTimes: Map<String, Long> = emptyMap()) = post {
                if (request != token || !isAttachedToWindow) return@post
                if (AppCore.account.get()?.username != accountOwner) {
                    loading = false; load(false); return@post
                }
                // 保存日程可能发生在本次查询读取快照之后；先补读，不把旧快照回填到界面。
                if (reloadAfterLoad) {
                    reloadAfterLoad = false; loading = false; load(false); return@post
                }
                val changedOwner = loaded && owner != accountOwner
                val unchanged = loaded && !changedOwner && rows == data && semesterOptions == options && updated == time &&
                    examRefreshTimes == refreshTimes && error == null
                loading = false; refresh.setBusy(false)
                if (!loaded || changedOwner || fromNetwork || error != null) {
                    readError = error; readErrorNeedsLogin = error != null && needsLogin
                }
                if (unchanged) { renderStatus(); return@post }
                if (changedOwner) { positions.clear(); selectedSemester = null }
                owner = accountOwner; rows = data; semesterOptions = options; updated = time
                examRefreshTimes = refreshTimes
                loaded = true; loading = false; refresh.setBusy(false)
                render(false)
            }
            if (tab == MoreTab.EXAMS) {
                val result = runCatching {
                    if (force && accountOwner != null) {
                        if (!AppCore.session.ensureSession(silent = true)) throw cn.wyu.timetable.net.HttpEngine.SessionExpired("请到设置中重新登录教务系统")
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
                val classifications = classifyExams(exams)
                val mapped = all.map { exam ->
                    Row(exam.name, "", "", exam.semester, runCatching { LocalDate.parse(exam.date) }.getOrNull(),
                        exam = exam, examTag = classifications[exam.id] ?: exam.intrinsicTag.orEmpty())
                }
                val options = (all.map { it.semester } + AppCore.courses.semesters().map { it.code }).distinct().sortedDescending()
                val refreshTimes = if (accountOwner == null) emptyMap() else
                    (options + effectiveSemester()).filter { it.isNotBlank() }.distinct().associateWith {
                        cache.get(accountOwner, "EXAMS:$it")?.updatedAt ?: 0L
                    }
                deliver(mapped, options, 0L,
                    result.exceptionOrNull()?.message, fromNetwork = force && accountOwner != null,
                    needsLogin = result.exceptionOrNull() is cn.wyu.timetable.net.HttpEngine.SessionExpired, refreshTimes = refreshTimes)
                return@execute
            }
            if (accountOwner == null) {
                deliver(emptyList(), emptyList(), 0L, "请先在设置中登录教务系统，点击前往", needsLogin = true)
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
                if (!AppCore.session.ensureSession(silent = true)) throw cn.wyu.timetable.net.HttpEngine.SessionExpired("请到设置中重新登录教务系统")
                val client = AcademicReadClient(AppCore.engine)
                val body = if (tab == MoreTab.GRADES) client.grades() else client.fitness()
                val decoded = decode(body)
                cache.put(accountOwner, kind, body)
                decoded
            }
            val data = result.getOrNull() ?: previous.orEmpty()
            deliver(data, data.map { it.semester }.filter { it.isNotBlank() }.distinct().sortedDescending(),
                cache.get(accountOwner, kind)?.updatedAt ?: saved?.updatedAt ?: 0L,
                result.exceptionOrNull()?.let { "${it.message ?: "读取失败"}${if (previous != null) "；显示上次结果" else "；点击刷新重试"}" },
                fromNetwork = true, needsLogin = result.exceptionOrNull() is cn.wyu.timetable.net.HttpEngine.SessionExpired)
        }
    }

    private fun classifyExams(exams: List<Exam>): Map<String, String> = ExamClassification.tags(exams,
        AppCore.courses.displayedDatedCourses(includeConflicts = true).groupBy { it.semester }
            .mapValues { (_, courses) -> courses.map { it.name }.toSet() })

    private fun decode(body: String): List<Row> = if (tab == MoreTab.GRADES) {
        val exams = AppCore.exams.all()
        val classifications = classifyExams(exams)
        val tagsByCourse = exams.groupBy { it.semester to ExamClassification.normalizeName(it.name) }.mapValues { (_, sameCourse) ->
            sameCourse.map { classifications[it.id] ?: it.intrinsicTag.orEmpty() }.distinct().singleOrNull().orEmpty()
        }
        AcademicContent.grades(body).map { grade ->
        Row(grade.name, if (grade.pendingEvaluation) "未评教" else grade.score.ifBlank { "待公布" },
            listOfNotNull(semesterLabel(grade.semester), grade.category.takeIf { it.isNotBlank() },
                listOfNotNull(grade.credits.takeIf { it.isNotBlank() }?.let { "$it 学分" },
                    grade.points.takeIf { it.isNotBlank() }?.let { "绩点 $it" }).joinToString(" · ").takeIf { it.isNotBlank() })
                .joinToString("\n"), grade.semester, grade = grade,
            examTag = grade.examTag.ifBlank { tagsByCourse[grade.semester to ExamClassification.normalizeName(grade.name)].orEmpty() })
        }
    } else {
        val columns = JSONObject(body).optJSONObject("columns")
        val names = columns?.keys()?.asSequence()?.associateWith { columns.optString(it) }.orEmpty()
        AcademicContent.fitness(body, names).map { record -> Row(record.title, "", "", fitness = FitnessPresentation.of(record)) }
    }

    private fun phaseColor(phase: ExamPresentation.Phase): Int = when (phase) {
        ExamPresentation.Phase.ACTIVE -> R.color.countdown_live
        ExamPresentation.Phase.UPCOMING -> R.color.accent
        else -> R.color.on_surface_muted
    }

    private fun richCard(row: Row): AcademicCardContent = if (row.grade != null) gradeCard(row) else examCard(row)

    private fun gradeCard(row: Row): AcademicCardContent {
        val grade = requireNotNull(row.grade)
        val score = GradePresentation.score(grade)
        val pending = grade.pendingEvaluation || grade.score.isBlank()
        val color = when { pending -> R.color.on_surface_muted; score != null && score < 60 -> R.color.countdown_next
            score != null -> R.color.countdown_live; else -> R.color.accent }
        val status = when { grade.pendingEvaluation -> "未评教"; grade.score.isBlank() -> "待公布"
            score != null && score < 60 -> "未通过"; else -> grade.category.ifBlank { "已出成绩" } }
        return AcademicCardContent(grade.name, status, if (grade.pendingEvaluation) "未评教" else grade.score.ifBlank { "待公布" },
            "总评成绩", color, listOf("学分" to grade.credits.ifBlank { "—" },
                "绩点" to if (pending) "—" else grade.points.ifBlank { "—" }),
            listOf(semesterLabel(grade.semester), grade.category).filter { it.isNotBlank() }.distinct().joinToString(" · "),
            tags = listOf(row.examTag).filter { it.isNotBlank() })
    }

    private fun examCard(row: Row): AcademicCardContent {
        val exam = requireNotNull(row.exam)
        val state = ExamPresentation.of(exam, currentTime())
        val hero = when (state.phase) {
            ExamPresentation.Phase.UPCOMING -> if (state.remainingDays == 0L) "今天" else "${state.remainingDays} 天"
            ExamPresentation.Phase.ACTIVE -> "进行中"
            ExamPresentation.Phase.COMPLETED -> "已结束"
            ExamPresentation.Phase.UNSCHEDULED -> "待定"
        }
        val date = row.date?.format(java.time.format.DateTimeFormatter.ofPattern("M月d日 E", java.util.Locale.CHINA)) ?: "日期待定"
        val kind = if (exam.id.startsWith("manual:")) "自建考试" else exam.kind.takeIf { it.isNotBlank() && !it.all(Char::isDigit) } ?: "教务考试"
        return AcademicCardContent(exam.name, state.phase.label, hero,
            if (state.phase == ExamPresentation.Phase.UPCOMING) "距离考试" else "考试状态", phaseColor(state.phase),
            listOf("日期" to date, "时间" to "${exam.startTime.ifBlank { "待定" }}–${exam.endTime.ifBlank { "待定" }}",
                "考场" to exam.location.ifBlank { "地点待定" }, "座位" to exam.seat.ifBlank { "未分配" }),
            listOf(semesterLabel(exam.semester), kind.takeUnless { it.contains(row.examTag) && row.examTag.isNotBlank() }.orEmpty())
                .filter { it.isNotBlank() }.distinct().joinToString(" · "),
            muted = state.phase == ExamPresentation.Phase.COMPLETED, agendaDate = row.date,
            tags = listOf(row.examTag).filter { it.isNotBlank() })
    }

    private fun scheduleExamTick() {
        timer.removeCallbacks(examTick)
        if (tab != MoreTab.EXAMS || !hostActive || !isShown) return
        val now = currentTime()
        val zone = ZoneId.of("Asia/Shanghai")
        val tomorrow = java.time.Instant.ofEpochMilli(now).atZone(zone).toLocalDate().plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        val next = rows.mapNotNull { it.exam?.let(AgendaEvent::from) }.flatMap { listOf(it.start, it.end) }
            .filter { it > now }.plus(tomorrow).minOrNull() ?: tomorrow
        timer.postDelayed(examTick, (next - now + 20L).coerceAtLeast(100L))
    }

    fun retheme(t: Float, from: Boolean, to: Boolean) {
        fraction = t; fromNight = from; toNight = to
        materialScene.setBackgroundColor(palette.color(R.color.app_bg, t, from, to))
        refresh.retheme(t, from, to)
        filter.retheme(t, from, to); sort.retheme(t, from, to)
        listOf(title, summary, status, refreshedAt).forEach {
            it.setTextColor(palette.color(it.tag as Int, t, from, to))
        }
        for (i in 0 until list.childCount) {
            val row = visibleRows.getOrNull(list.firstVisiblePosition + i) ?: continue
            when (val view = list.getChildAt(i)) {
                is AcademicCardView -> view.bind(richCard(row), t, from, to)
                is FitnessCardView -> view.bind(requireNotNull(row.fitness), t, from, to)
                is TextView -> row.section?.let { view.setTextColor(palette.color(phaseColor(it), t, from, to)) }
            }
        }
    }

    override fun onDetachedFromWindow() { pause(); token++; loading = false; filterDialog?.dismiss(); super.onDetachedFromWindow() }
}
