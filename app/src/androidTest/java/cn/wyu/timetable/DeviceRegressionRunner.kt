package cn.wyu.timetable

import android.animation.ValueAnimator
import android.app.Activity
import android.app.Application
import android.app.Instrumentation
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.database.DatabaseErrorHandler
import android.database.sqlite.SQLiteDatabase
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.graphics.Rect
import android.graphics.RenderNode
import android.graphics.RuntimeShader
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import android.view.InputDevice
import android.view.MotionEvent
import android.view.PixelCopy
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import cn.wyu.timetable.ui.Widgets
import cn.wyu.timetable.ui.WeekPager
import cn.wyu.timetable.data.PrefsRepository
import cn.wyu.timetable.data.StoredCourse
import cn.wyu.timetable.data.TimetableDb
import cn.wyu.timetable.data.TimetableRepository
import cn.wyu.timetable.reminder.LiveNotificationManager
import cn.wyu.timetable.ui.BottomPillBar
import cn.wyu.timetable.ui.TimetablePage
import com.qmdeve.liquidglass.widget.LiquidGlassView
import java.io.File
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import kotlin.math.abs

/**
 * Framework-only device tests; no androidx.test runner/rules or downloaded test dependency.
 * Run on an unlocked API 33+ device after installing matching debug + androidTest APKs:
 * adb shell am instrument -w cn.wyu.timetable.test/cn.wyu.timetable.DeviceRegressionRunner
 *
 * Both repository fixtures and the real Activity's AppCore use fresh private databases.
 * Never clear package data, seed the user's courses, or restore a whole user prefs snapshot.
 * MainActivity still performs its normal notification/alarm refresh on launch.
 */
class DeviceRegressionRunner : Instrumentation() {
    private lateinit var sandbox: File
    private var isolatedCoreReady = false
    private var setupError: Throwable? = null
    private var activity: MainActivity? = null
    private val output = StringBuilder()

    override fun onCreate(arguments: Bundle?) {
        super.onCreate(arguments)
        start()
    }

    override fun callApplicationOnCreate(app: Application) {
        try {
            check(!AppCore.initialized) { "Refusing to replace an already initialized AppCore" }
            sandbox = File(targetContext.cacheDir, "device-regression-${UUID.randomUUID()}")
            check(sandbox.mkdirs()) { "Cannot create isolated test directory" }
            val isolated = DatabaseContext(targetContext, File(sandbox, "activity"))
            // LegacyMigrator otherwise reads AND clears the real legacy SharedPreferences.
            TimetableDb(isolated).use { PrefsRepository(it).migratedV1 = true }
            AppCore.init(isolated)
            check(File(AppCore.db.readableDatabase.path).canonicalFile ==
                isolated.getDatabasePath(TimetableDb.DATABASE_NAME).canonicalFile)
            isolatedCoreReady = true
            super.callApplicationOnCreate(app)
        } catch (error: Throwable) {
            setupError = error
            // Do not invoke production Application initialization if isolation failed.
        }
    }

    override fun onStart() {
        // start() runs on another thread while ActivityThread still initializes Application.
        waitForIdleSync()
        val tests = listOf<Pair<String, () -> Unit>>(
            "conflictAcrossWeeksAndReadOnlyFallback" to ::conflictAcrossWeeksAndReadOnlyFallback,
            "conflictReopenRebuildAndRawPreservation" to ::conflictReopenRebuildAndRawPreservation,
            "dockSceneCapsuleAndLabelsAreOrderedSiblings" to ::dockHierarchy,
            "dockFixedBeadFollowsFingerCommitsBothWaysAndCancels" to ::dockDrags,
            "fabEightDirectionDragDoesNotMoveOrChangeWeek" to ::fabDrags,
            "styledButtonTapDragCancelGlowAndParentScroll" to ::styledButtonGestures,
            "conflictCardTransitionKeepsSourceIdentity" to ::conflictCardTransition,
            "fabTapStillReturnsToCurrentWeek" to ::fabTap,
            "weekSwipeKeepsVisibleCardAndStickyDates" to ::weekSwipeAndStickyDates,
            "themeChangeKeepsPageIdentityAndScroll" to ::themeKeepsPageIdentity,
            "androidLiveUpdateCapabilityIsSafe" to ::androidLiveUpdateCapability,
            "runtimeShaderSamplesMovingSceneRatherThanFallback" to ::runtimeOpticalShader
        )
        var failures = 0
        try {
            tests.forEachIndexed { index, (name, test) ->
                val status = Bundle().apply {
                    putString("id", javaClass.name)
                    putString("class", DeviceRegressionRunner::class.java.name)
                    putString("test", name)
                    putInt("current", index + 1)
                    putInt("numtests", tests.size)
                }
                sendStatus(1, status)
                try {
                    setupError?.let { throw it }
                    check(isolatedCoreReady) { "Isolated AppCore was not initialized" }
                    check(Build.VERSION.SDK_INT >= 33) { "These regressions require API 33+" }
                    test()
                    output.appendLine("PASS $name")
                    status.putString("stream", ".")
                    sendStatus(0, status)
                } catch (error: Throwable) {
                    failures++
                    val trace = Log.getStackTraceString(error)
                    output.appendLine("FAIL $name\n$trace")
                    status.putString("stack", trace)
                    status.putString("stream", "\nFAIL $name\n$trace\n")
                    sendStatus(-2, status)
                }
            }
        } finally {
            try {
                onMain { activity?.finish() }
                waitForIdleSync()
                if (isolatedCoreReady) AppCore.db.close()
                if (::sandbox.isInitialized) check(sandbox.deleteRecursively()) { "Test directory cleanup failed" }
            } catch (error: Throwable) {
                failures++
                output.appendLine("FAIL cleanup\n${Log.getStackTraceString(error)}")
            }
        }
        finish(if (failures == 0) Activity.RESULT_OK else Activity.RESULT_CANCELED, Bundle().apply {
            putInt("numtests", tests.size)
            putInt("failures", failures)
            putString("stream", "\n$output\n${tests.size} tests, $failures failures\n")
        })
    }

    private fun conflictAcrossWeeksAndReadOnlyFallback() = withDatabase { db, repo ->
        seedConflicts(repo)
        val before = repo.apiRows(TERM).sortedBy { it.id }
        val projection = repo.semesterConflictProjection(TERM)
        val card = projection.week(1).single()
        check(card.candidateCount == 2 && card.groupKey.isNotEmpty())
        check(repo.cycleConflict(TERM, 1, card.course.id, card.groupKey))
        val chosen = repo.displayedWeekCourses(TERM, 1).single().name
        check(chosen != card.course.name)
        check(repo.displayedWeekCourses(TERM, 2).single().name == chosen)
        val saved = PrefsRepository(db).getString(card.groupKey)
        check(saved.isNotEmpty())
        // Week 3 only has the OTHER candidate. Reading it must not replace the preference.
        repo.insert(course(if (chosen == "A") "B" else "A", 3))
        check(repo.displayedWeekCourses(TERM, 3).single().name != chosen)
        check(PrefsRepository(db).getString(card.groupKey) == saved)
        check(repo.displayedWeekCourses(TERM, 2).single().name == chosen)
        check(repo.apiRows(TERM).filter { it.week != 3 }.sortedBy { it.id } == before) {
            "Cycling a conflict modified/deleted raw source rows"
        }
        check(repo.weekCourses(TERM, 1).size == 2)
        check(repo.weekCourses(TERM, 2).size == 2)
    }

    private fun conflictReopenRebuildAndRawPreservation() {
        val context = DatabaseContext(targetContext, File(sandbox, "repo-${UUID.randomUUID()}"))
        lateinit var group: String
        lateinit var chosen: String
        lateinit var saved: String
        lateinit var originals: List<StoredCourse>
        TimetableDb(context).use { db ->
            val repo = TimetableRepository(db)
            seedConflicts(repo)
            originals = repo.apiRows(TERM)
            val card = repo.semesterConflictProjection(TERM).week(1).single()
            group = card.groupKey
            check(repo.cycleConflict(TERM, 1, card.course.id, group))
            chosen = repo.displayedWeekCourses(TERM, 1).single().name
            saved = PrefsRepository(db).getString(group)
            check(repo.apiRows(TERM) == originals)
        }
        TimetableDb(context).use { db ->
            val repo = TimetableRepository(db)
            check(PrefsRepository(db).getString(group) == saved)
            check(repo.displayedWeekCourses(TERM, 2).single().name == chosen)
            check(repo.apiRows(TERM) == originals)
            // Simulate resync rebuilding row IDs and mutable dates/rooms in this test DB only.
            originals.forEach { repo.deleteById(it.id) }
            originals.forEach { repo.insert(it.copy(id = 0, location = "Rebuilt room",
                date = LocalDate.parse(it.date).plusDays(7).toString())) }
            check(repo.apiRows(TERM).none { row -> originals.any { it.id == row.id } })
            check(repo.semesterConflictProjection(TERM).groups.single().key == group)
            val rebuilt = repo.apiRows(TERM).sortedBy { it.id }
            check(rebuilt.map { it.raw }.sorted() == originals.map { it.raw }.sorted())
            check(repo.displayedWeekCourses(TERM, 1).single().name == chosen)
            check(repo.displayedWeekCourses(TERM, 2).single().name == chosen)
            check(repo.displayedDatedCourses().all { it.name == chosen })
            check(repo.allDatedCourses().size == 4)
            check(repo.apiRows(TERM).sortedBy { it.id } == rebuilt)
            check(PrefsRepository(db).getString(group) == saved)
        }
    }

    private fun seedConflicts(repo: TimetableRepository) {
        for (week in 1..2) for (name in listOf("A", "B")) repo.insert(course(name, week))
    }

    private fun course(name: String, week: Int) = StoredCourse(
        semester = TERM, week = week, dayOfWeek = 1, periodStart = 1, periodEnd = 2,
        periods = setOf(1, 2), name = name, teacher = "Teacher $name", location = "Room $week",
        date = LocalDate.of(2030, 1, 7).plusWeeks((week - 1).toLong()).toString(),
        startTime = "08:00", endTime = "09:40",
        raw = """{"kcrwdm":"task-$name","jxbdm":"group-$name","week":$week,"payload":"preserve me"}"""
    )

    private fun withDatabase(block: (TimetableDb, TimetableRepository) -> Unit) {
        val context = DatabaseContext(targetContext, File(sandbox, "repo-${UUID.randomUUID()}"))
        TimetableDb(context).use { block(it, TimetableRepository(it)) }
    }

    private fun ensureActivity(): MainActivity {
        activity?.let { return it }
        // Everything here writes only the isolated AppCore database established before Application.
        val monday = LocalDate.now(ZoneId.of("Asia/Shanghai")).let { it.minusDays((it.dayOfWeek.value - 1).toLong()) }
        AppCore.courses.saveWeekDates(UI_TERM, CURRENT_WEEK,
            (1..7).map { it to monday.plusDays((it - 1).toLong()).toString() })
        for (name in listOf("A", "B")) {
            AppCore.courses.insert(course(name, OTHER_WEEK).copy(semester = UI_TERM))
        }
        AppCore.prefs.selectedSemester = UI_TERM
        AppCore.prefs.setLastWeek(UI_TERM, OTHER_WEEK)
        val launched = startActivitySync(Intent(targetContext, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        activity = launched
        await("MainActivity layout") {
            val pill: BottomPillBar = field(launched, "pill")
            pill.isAttachedToWindow && pill.width > 0 && pill.capsule.width > 0
        }
        await("initial capsule spring") { neutral(field<BottomPillBar>(launched, "pill").capsule) }
        SystemClock.sleep(500)
        return launched
    }

    private fun dockHierarchy() {
        val host = ensureActivity()
        onMain {
            val dock: BottomPillBar = field(host, "pill")
            val scene: ViewGroup = field(host, "scene")
            val labels: View = field(dock, "row")
            val dockScene = dock.parent as ViewGroup
            val root = dockScene.parent as ViewGroup
            check(scene.parent === root)
            check(dockScene.parent === root && dock.capsule.parent === root && labels.parent === root)
            check(scene !== dockScene && field<ViewGroup>(dock, "contentTarget") === scene)
            check(field<ViewGroup>(dock.capsule, "customSource") === dockScene)
            check(scene.z < dock.z && dockScene.z < dock.capsule.z && dock.capsule.z < labels.z)
            check(dock.capsule.height > dock.height) { "Capsule lost its overhang" }
            near(dock.capsule.y + dock.capsule.height / 2f, dock.y + dock.height / 2f, 1.5f)
        }
    }

    private fun dockDrags() {
        val host = ensureActivity()
        val dock = onMain { field<BottomPillBar>(host, "pill") }
        val bead = dock.capsule
        val density = bead.resources.displayMetrics.density
        val labels = onMain { field<ViewGroup>(dock, "row") }
        val anchors = onMain { listOf(Anchor(dock), Anchor(bead, horizontalTravel = true)) }
        val centers = onMain {
            BottomPillBar.Tab.values().map { tab ->
                val label = labels.getChildAt(tab.ordinal)
                labels.x + label.left + label.width / 2f
            }
        }
        val left = BottomPillBar.Tab.TIMETABLE
        val right = BottomPillBar.Tab.SETTINGS
        fun checkSelected(expected: BottomPillBar.Tab) {
            check(field<Int>(dock, "selectedIndex") == expected.ordinal) { "Wrong dock selection: expected $expected" }
            check(field<BottomPillBar.Tab>(host, "tab") == expected) { "Wrong Activity page: expected $expected" }
        }
        fun settle(expected: BottomPillBar.Tab) {
            await("bead snaps back/to $expected") {
                neutral(dock) && neutral(bead) &&
                    abs(bead.x + bead.width / 2f - centers[expected.ordinal]) <= 1.5f * density &&
                    field<Int>(dock, "selectedIndex") == expected.ordinal &&
                    field<BottomPillBar.Tab>(host, "tab") == expected
            }
            onMain {
                anchors.forEach { it.checkPosition() }
                checkSelected(expected)
            }
        }
        fun horizontalDrag(destination: BottomPillBar.Tab, fraction: Float = 1f, cancel: Boolean = false) {
            val source = onMain { field<BottomPillBar.Tab>(host, "tab") }
            check(source != destination)
            settle(source)
            val startX = onMain { bead.x }
            val travel = centers[destination.ordinal] - centers[source.ordinal]
            // Start off-centre on the visible label over the bead. Activity -> decor ->
            // siblings must deliver this DOWN: direct bead.dispatchTouchEvent would hide
            // a label/row consuming the gesture. The offset must survive the whole drag.
            val start = onMain {
                val center = screenCenter(labels.getChildAt(source.ordinal))
                center.first + bead.width * 0.15f to center.second
            }
            val down = SystemClock.uptimeMillis()
            var released = false
            var fingerX = start.first
            touchActivity(host, MotionEvent.ACTION_DOWN, fingerX, start.second, down)
            try {
                onMain { near(bead.x, startX, 1.5f * density) }
                SystemClock.sleep(550)
                onMain {
                    near(bead.x, startX, 1.5f * density)
                    anchors.forEach { it.checkPosition() }
                    near(globalCenter(bead).first, globalCenter(labels.getChildAt(source.ordinal)).first,
                        1.5f * density)
                    check(visualHeight(bead) >= dock.height * 1.20f) {
                        "Held bead visual height ${visualHeight(bead)} is below 1.2 * dock ${dock.height}"
                    }
                    checkSelected(source)
                }
                for (step in 1..4) {
                    val progress = fraction * step / 4f
                    fingerX = start.first + travel * progress
                    touchActivity(host, MotionEvent.ACTION_MOVE, fingerX, start.second, down)
                    if (abs(fingerX - start.first) <= android.view.ViewConfiguration.get(host).scaledTouchSlop) {
                        // A short first step is still a press, not a drag. Check the
                        // original anchor until slop is crossed; later steps keep the
                        // exact finger-follow targets and tolerances below.
                        repeat(3) {
                            SystemClock.sleep(35)
                            onMain {
                                anchors.forEach { it.checkPosition() }
                                near(bead.x, startX, 1.5f * density)
                                checkSelected(source)
                                check(!neutral(bead)) { "Bead lost held-pull deformation" }
                            }
                        }
                        continue
                    }
                    val targetX = startX + travel * progress
                    // Give the spring time to follow each held intermediate target. A
                    // stationary bead or one snapping directly to the other tab fails.
                    await("held bead follows $source -> $destination at $progress") {
                        anchors.forEach { it.checkPosition() }
                        checkSelected(source) // Selection must wait for UP, even past halfway.
                        abs(bead.x - targetX) <= abs(travel) * 0.05f
                    }
                    repeat(3) {
                        SystemClock.sleep(35)
                        onMain {
                            anchors.forEach { it.checkPosition() }
                            near(bead.x, targetX, abs(travel) * 0.07f)
                            val origin = globalCenter(labels.getChildAt(source.ordinal)).first
                            near(globalCenter(bead).first, origin + travel * progress, abs(travel) * 0.07f)
                            if (progress in 0.20f..0.80f) {
                                val actualProgress = (bead.x - startX) / travel
                                check(actualProgress in 0.10f..0.90f) { "Held bead jumped to a tab edge" }
                            }
                            checkSelected(source)
                            check(!neutral(bead)) { "Bead lost held-pull deformation" }
                        }
                    }
                }
                touchActivity(host, if (cancel) MotionEvent.ACTION_CANCEL else MotionEvent.ACTION_UP,
                    fingerX, start.second, down)
                released = true
            } finally {
                if (!released) touchActivity(host, MotionEvent.ACTION_CANCEL, fingerX, start.second, down)
            }
            settle(if (!cancel && fraction > 0.5f) destination else source)
        }
        settle(left)
        try {
            // Keep the old eight-direction deformation/anchor coverage. Horizontal UP
            // now has commit semantics, so cancel those pulls; vertical/equal-axis UP
            // must still restore the original selection and bead position.
            directions.forEachIndexed { index, (dx, dy) ->
                val target = if (index % 2 == 0) dock else bead
                drag(target, dx, dy, cancel = abs(dx) > abs(dy), during = {
                    anchors.forEach { it.checkPosition() }
                    check(!neutral(bead)) { "Bead did not deform during held pull" }
                    checkSelected(left)
                })
                settle(left)
            }
            horizontalDrag(right, fraction = 0.35f) // Nearest remains the starting tab.
            horizontalDrag(right, cancel = true) // CANCEL after crossing the other tab.
            horizontalDrag(right) // Real Activity route commits Settings on UP.
            horizontalDrag(left, cancel = true) // CANCEL also restores Settings on reverse.
            val travelDp = (centers[right.ordinal] - centers[left.ordinal]) / density
            drag(bead, -travelDp, travelDp * 1.5f, cancel = false, during = {
                anchors.forEach { it.checkPosition() }
                checkSelected(right)
            })
            settle(right) // Vertical dominates, even with enough X travel to reach left.
            horizontalDrag(left) // Commit back, not a programmatic select/reset.
        } finally {
            // Do not leave Settings selected for the existing FAB tests, including when
            // an assertion after a successful rightward commit fails.
            if (onMain { field<BottomPillBar.Tab>(host, "tab") } == right) horizontalDrag(left)
        }
        settle(left)
        onMain {
            val page: TimetablePage = field(host, "timetablePage")
            check(field<Int>(page, "viewedWeek") == OTHER_WEEK) { "Dock drag changed viewed week" }
            check(AppCore.prefs.lastWeek(UI_TERM) == OTHER_WEEK)
            check(field<View>(page, "fabHolder").visibility == View.VISIBLE)
        }
    }

    private fun fabDrags() {
        val host = ensureActivity()
        val page = onMain { field<TimetablePage>(host, "timetablePage") }
        val fab = onMain { field<View>(page, "fab") }
        val holder = onMain { field<View>(page, "fabHolder") }
        val anchors = onMain {
            check(holder.visibility == View.VISIBLE)
            check(field<Int>(page, "viewedWeek") == OTHER_WEEK)
            listOf(Anchor(holder), Anchor(fab))
        }
        directions.forEachIndexed { index, (dx, dy) ->
            drag(fab, dx, dy, cancel = index == directions.lastIndex, during = {
                anchors.forEach { it.checkPosition() }
                check(!neutral(holder) || !neutral(fab)) { "FAB did not deform during held pull" }
            })
            await("FAB rebound direction $index") { neutral(holder) && neutral(fab) }
            onMain {
                anchors.forEach { it.checkPosition() }
                check(field<Int>(page, "viewedWeek") == OTHER_WEEK) { "FAB drag jumped to current week" }
                check(AppCore.prefs.lastWeek(UI_TERM) == OTHER_WEEK)
            }
        }
    }

    private fun styledButtonGestures() {
        val host = ensureActivity()
        val density = host.resources.displayMetrics.density
        val root = onMain { host.findViewById<ViewGroup>(android.R.id.content) }
        var clicks = 0
        val scroll = onMain { ScrollView(host) }
        val button = onMain { Button(host).apply {
            text = "Fixture"
            setOnClickListener { clicks++ }
            Widgets.styleButton(this)
            Widgets.styleButton(this) // Re-styling must not install duplicate click handlers.
        } }
        onMain {
            val column = LinearLayout(host).apply { orientation = LinearLayout.VERTICAL }
            column.addView(button, LinearLayout.LayoutParams(-1, (64 * density).toInt()))
            column.addView(View(host), LinearLayout.LayoutParams(-1, (1200 * density).toInt()))
            scroll.addView(column)
            root.addView(scroll, FrameLayout.LayoutParams((280 * density).toInt(), (320 * density).toInt()))
        }
        try {
            await("button fixture layout") { button.isShown && button.width > 0 }
            val controller = onMain {
                val type = Class.forName("cn.wyu.timetable.ui.AnchoredTouch")
                val installed = type.getDeclaredField("installed").apply { isAccessible = true }.get(null)
                    as Map<*, *>
                (installed[button] as java.lang.ref.WeakReference<*>).get() ?: error("No touch helper")
            }
            val glow: Any = onMain { field(controller, "glow") }
            val anchor = onMain { Anchor(button) }
            fun quiet() = await("button matrix and glow reset") {
                neutral(button) && field<Float>(glow, "strength") < 0.001f && !button.isPressed
            }
            fun point(x: Float, y: Float) = onMain { localToScreen(button, x, y) }
            val start = point(button.width * 0.25f, button.height * 0.5f)
            var down = SystemClock.uptimeMillis()
            touch(button, MotionEvent.ACTION_DOWN, start.first, start.second, down)
            SystemClock.sleep(110)
            onMain {
                check(field<Float>(glow, "strength") > 0.5f)
                near(field(glow, "x"), button.width * 0.25f, 1f)
                near(field(glow, "y"), button.height * 0.5f, 1f)
                anchor.checkPosition()
                check(!neutral(button))
            }
            touch(button, MotionEvent.ACTION_UP, start.first, start.second, down)
            onMain { check(clicks == 1) { "Button tap must click exactly once" } }
            quiet()
            for (cancel in listOf(false, true)) {
                val origin = point(button.width * 0.25f, button.height * 0.5f)
                down = SystemClock.uptimeMillis()
                touch(button, MotionEvent.ACTION_DOWN, origin.first, origin.second, down)
                try {
                    SystemClock.sleep(110)
                    val destination = point(button.width * 0.7f, button.height * 0.5f)
                    touch(button, MotionEvent.ACTION_MOVE, destination.first, destination.second, down)
                    onMain {
                        near(field(glow, "x"), button.width * 0.7f, 1f)
                        near(field(glow, "y"), button.height * 0.5f, 1f)
                        // Draw just the overlay so theme/button text cannot masquerade as a local glow.
                        val bitmap = Bitmap.createBitmap(button.width, button.height, Bitmap.Config.ARGB_8888)
                        try {
                            (glow as Drawable).draw(Canvas(bitmap))
                            val x = field<Float>(glow, "x").toInt()
                            val y = field<Float>(glow, "y").toInt()
                            check(Color.alpha(bitmap.getPixel(x, y)) > 0)
                            check(Color.alpha(bitmap.getPixel(button.width / 10, y)) == 0)
                            check(field<Float>(glow, "radius") < button.width / 2f)
                        } finally { bitmap.recycle() }
                    }
                    SystemClock.sleep(200)
                    onMain { anchor.checkPosition(); check(!neutral(button)) }
                    // Returning inside the button after exceeding slop must not turn a drag into a tap.
                    val end = point(button.width * 0.25f, button.height * 0.5f)
                    touch(button, MotionEvent.ACTION_MOVE, end.first, end.second, down)
                    touch(button, if (cancel) MotionEvent.ACTION_CANCEL else MotionEvent.ACTION_UP,
                        end.first, end.second, down)
                    onMain {
                        check(clicks == 1) { "Button drag/CANCEL clicked" }
                        check(field<Float>(glow, "strength") > 0f) { "Glow disappeared instead of fading" }
                    }
                } finally {
                    if (onMain { button.isPressed }) touch(button, MotionEvent.ACTION_CANCEL,
                        origin.first, origin.second, down)
                }
                quiet()
                onMain { anchor.checkPosition() }
            }
            // Route an ordinary swipe through the parent before long-press capture can fire.
            val swipe = point(button.width * 0.5f, button.height * 0.8f)
            down = SystemClock.uptimeMillis()
            touch(scroll, MotionEvent.ACTION_DOWN, swipe.first, swipe.second, down)
            try {
                for (step in 1..6) {
                    touch(scroll, MotionEvent.ACTION_MOVE, swipe.first, swipe.second - step * 20f * density, down)
                    SystemClock.sleep(16)
                }
            } finally {
                touch(scroll, MotionEvent.ACTION_UP, swipe.first, swipe.second - 120f * density, down)
            }
            await("ScrollView intercepts button swipe") { scroll.scrollY > 30 * density }
            quiet()
            onMain { check(clicks == 1) { "Scrolling over button clicked it" } }
        } finally {
            onMain { root.removeView(scroll) }
        }
    }

    private fun conflictCardTransition() {
        val host = ensureActivity()
        val page = onMain { field<TimetablePage>(host, "timetablePage") }
        val grid = onMain { field<WeekPager>(page, "pager").currentGrid }
        val originals = AppCore.courses.apiRows(UI_TERM).sortedBy { it.id }
        val old = onMain { field<List<Course>>(grid, "courses").single() }
        val switch = onMain {
            val hit = field<List<Any>>(grid, "cardHits").single()
            RectF(field<RectF>(hit, "switchRect"))
        }
        // Exercise the production grid transition directly with the other persisted
        // candidate. Gesture routing and preference persistence are covered by the
        // conflict repository tests; this isolates the visible handoff itself.
        val other = originals.first { it.id != old.sourceId }.toCourse().copy(
            conflictGroup = old.conflictGroup, conflictCount = old.conflictCount
        )
        onMain { grid.setCourses(listOf(other), animateConflict = true) }
        var selectedId = 0L
        await("conflict transition intermediate frame") {
            val progress = field<Float>(grid, "cardProgress")
            if (field<ValueAnimator?>(grid, "cardAnimator")?.isRunning != true || progress !in 0.05f..0.95f) {
                false
            } else {
                val incoming = field<List<Course>>(grid, "courses").single()
                check(incoming.sourceId != old.sourceId)
                check(field<List<Course>>(grid, "outgoingCards").single().sourceId == old.sourceId)
                check(incoming.conflictGroup == old.conflictGroup)
                selectedId = incoming.sourceId
                // Hit targets are already the new card even while the old card fades out.
                val hit = field<List<Any>>(grid, "cardHits").single()
                check(field<Course>(hit, "course").sourceId == selectedId)
                true
            }
        }
        await("conflict transition ends") {
            field<ValueAnimator?>(grid, "cardAnimator") == null && field<Float>(grid, "cardProgress") == 1f
        }
        onMain {
            val shown = field<List<Course>>(grid, "courses").single()
            check(shown.sourceId == selectedId)
            check(shown.rawText == originals.single { it.id == selectedId }.raw)
            check(field<List<Course>>(grid, "outgoingCards").isEmpty())
            // This direct visual fixture intentionally does not write the preference;
            // repository-level tests above cover persistence. The raw database must
            // remain untouched while the rendered source changes.
            check(AppCore.courses.displayedWeekCourses(UI_TERM, OTHER_WEEK).single().id == old.sourceId)
            check(AppCore.courses.apiRows(UI_TERM).sortedBy { it.id } == originals)
        }
    }

    private fun fabTap() {
        val host = ensureActivity()
        val page = onMain { field<TimetablePage>(host, "timetablePage") }
        val fab = onMain { field<View>(page, "fab") }
        val start = onMain {
            check(field<Int>(page, "viewedWeek") == OTHER_WEEK)
            screenCenter(fab)
        }
        val down = SystemClock.uptimeMillis()
        touch(fab, MotionEvent.ACTION_DOWN, start.first, start.second, down)
        SystemClock.sleep(70)
        touch(fab, MotionEvent.ACTION_UP, start.first, start.second, down)
        await("FAB tap returns to current week") {
            field<Int>(page, "viewedWeek") == CURRENT_WEEK && AppCore.prefs.lastWeek(UI_TERM) == CURRENT_WEEK
        }
    }

    private fun weekSwipeAndStickyDates() {
        AppCore.courses.insert(course("Next", CURRENT_WEEK + 1).copy(semester = UI_TERM))
        val host = ensureActivity()
        val page = onMain { field<TimetablePage>(host, "timetablePage") }
        val pager = onMain { field<WeekPager>(page, "pager") }
        val header = onMain { field<ViewGroup>(page, "weekdayHost") }
        val scroll = onMain { field<ScrollView>(page, "gridScroll") }
        onMain { page.refresh() }
        await("current week ready before swipe") {
            field<Int>(page, "viewedWeek") == CURRENT_WEEK && !pager.isMoving &&
                field<Boolean>(pager, "awaitingNeighbours") == false &&
                field<List<Course>>(pager.nextGrid, "courses").singleOrNull()?.week == CURRENT_WEEK + 1
        }
        val dateY = onMain { screenCenter(header).second }
        onMain { scroll.scrollTo(0, 75) }
        await("vertical grid scroll moves") { scroll.scrollY > 0 }
        onMain {
            near(screenCenter(header).second, dateY, 1f)
            check(pager.currentGrid.showWeekHeader == false)
            check(pager.currentGrid.headerOnly == false)
        }
        val start = onMain { screenCenter(header) }
        val down = SystemClock.uptimeMillis()
        touch(header, MotionEvent.ACTION_DOWN, start.first + header.width * 0.30f, start.second, down)
        touch(header, MotionEvent.ACTION_MOVE, start.first - header.width * 0.12f, start.second, down)
        onMain {
            check(pager.nextGrid.translationX < pager.width.toFloat())
            check(field<Array<cn.wyu.timetable.TimetableGridView>>(page, "weekdayHeaders")[2].translationX < header.width)
        }
        touch(header, MotionEvent.ACTION_UP, start.first - header.width * 0.12f, start.second, down)
        await("week swipe commits target") { field<Int>(page, "viewedWeek") == CURRENT_WEEK + 1 }
        onMain {
            check(field<List<Course>>(pager.currentGrid, "courses").single().week == CURRENT_WEEK + 1)
            check(field<Array<cn.wyu.timetable.TimetableGridView>>(page, "weekdayHeaders")[1]
                .translationX == 0f)
        }
        await("week neighbours ready") { field<Boolean>(pager, "awaitingNeighbours") == false }
        onMain { near(screenCenter(header).second, dateY, 1f) }
        val reverseDown = SystemClock.uptimeMillis()
        touch(header, MotionEvent.ACTION_DOWN, start.first - header.width * 0.30f, start.second, reverseDown)
        touch(header, MotionEvent.ACTION_MOVE, start.first + header.width * 0.12f, start.second, reverseDown)
        touch(header, MotionEvent.ACTION_UP, start.first + header.width * 0.12f, start.second, reverseDown)
        await("reverse swipe commits previous week") { field<Int>(page, "viewedWeek") == CURRENT_WEEK }
        onMain {
            check(field<List<Course>>(pager.currentGrid, "courses").isEmpty())
            check(field<Array<cn.wyu.timetable.TimetableGridView>>(page, "weekdayHeaders")[1].translationX == 0f)
        }
    }

    private fun themeKeepsPageIdentity() {
        val host = ensureActivity()
        val page = onMain { field<TimetablePage>(host, "timetablePage") }
        val scroll = onMain { field<ScrollView>(page, "gridScroll") }
        val week = onMain { field<Int>(page, "viewedWeek") }
        val beforeScroll = onMain { scroll.scrollY }
        val startingNight = onMain { field<Boolean>(host, "displayedNight") }
        val settings = onMain { field<cn.wyu.timetable.ui.SettingsPage?>(host, "settingsPage") }
        val weekLine = onMain { field<android.widget.TextView>(page, "weekLine") }
        val initialTextColor = onMain { weekLine.currentTextColor }
        onMain { host.applyThemeInPlace(!startingNight) }
        await("theme has intermediate text color") {
            val animation = field<ValueAnimator?>(host, "themeAnimator")
            animation?.isRunning == true && weekLine.currentTextColor != initialTextColor
        }
        await("theme reaches target") { field<Boolean>(host, "displayedNight") != startingNight }
        onMain {
            check(field<TimetablePage>(host, "timetablePage") === page)
            check(field<cn.wyu.timetable.ui.SettingsPage?>(host, "settingsPage") === settings)
            check(weekLine.currentTextColor != initialTextColor)
            check(field<Int>(page, "viewedWeek") == week)
            check(field<ScrollView>(page, "gridScroll") === scroll)
            check(scroll.scrollY == beforeScroll) {
                "Theme changed grid scroll from $beforeScroll to ${scroll.scrollY}; range=${scroll.getChildAt(0).height - scroll.height}; pager=${field<WeekPager>(page, "pager").height}; padding=${field<ViewGroup>(page, "gridContent").paddingBottom}; scroll=${scroll.height}"
            }
        }
        onMain { host.applyThemeInPlace(startingNight) }
        await("theme returns to original") { field<Boolean>(host, "displayedNight") == startingNight }
    }

    private fun androidLiveUpdateCapability() {
        val supported = LiveNotificationManager.canPostPromotedNotifications(targetContext)
        val hasSettings = LiveNotificationManager.canOpenPromotedNotificationSettings(targetContext)
        if (Build.VERSION.SDK_INT < 36) {
            check(!supported && !hasSettings)
        }
        // API 36 devices may legitimately return false for both: the system and
        // user control promotion. The regression is that capability probing never
        // throws and never disables the standard notification path.
    }

    private fun runtimeOpticalShader() {
        val host = ensureActivity()
        val dock = onMain { field<BottomPillBar>(host, "pill") }
        val scene = onMain { field<ViewGroup>(host, "scene") }
        val bead = dock.capsule
        val pattern = onMain { OpticalPattern(host) }
        val captures = mutableListOf<Bitmap>()
        var beadRenderer: View? = null
        var oldVisibility = View.VISIBLE
        try {
            val active = onMain { LiquidGlassView.activeGlassSurfaces() }
            opticalLog("initialActiveGlassSurfaces=$active, api=${Build.VERSION.SDK_INT}")
            onMain {
                check(host.window.decorView.isHardwareAccelerated) { "Optical test requires hardware rendering" }
                check(active > 0) { "No active AGSL surfaces; fallback is not glass" }
                scene.addView(pattern, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT))
            }
            await("optical test pattern layout") { pattern.width == scene.width && pattern.height == scene.height }
            SystemClock.sleep(300)
            val renderers = onMain {
                listOf(dock, bead).map { surface ->
                    // The diagnostic counter alone can be positive because of an unrelated surface.
                    val renderer = LiquidGlassView::class.java.getDeclaredField("glass")
                        .apply { isAccessible = true }.get(surface) as? View
                        ?: error("Surface has no renderer: ${surface.javaClass.simpleName}")
                    val implementation = field<Any?>(renderer, "impl")
                        ?: error("Surface renderer failed soft to its fallback")
                    // The dock samples page content; the bead samples page + dock,
                    // without itself or labels, so an opaque shader cannot erase the dock.
                    val expectedTarget = if (surface === dock) scene else dock.parent as ViewGroup
                    check(field<ViewGroup>(renderer, "target") === expectedTarget)
                    check(field<View>(implementation, "target") === expectedTarget) { "Renderer samples the wrong scene" }
                    check(field<Any>(implementation, "liquidShader") is RuntimeShader)
                    check(field<RenderNode>(implementation, "node").hasDisplayList()) {
                        "AGSL render node never recorded the source scene"
                    }
                    check(renderer.isShown && renderer.width > 0 && renderer.height > 0)
                    renderer
                }
            }
            beadRenderer = renderers[1]
            oldVisibility = onMain { renderers[1].visibility }
            fun capturePhase(shift: Float): Bitmap {
                onMain {
                    pattern.shift = shift
                    pattern.invalidate()
                    scene.invalidate()
                    renderers.forEach { it.invalidate() }
                }
                waitForIdleSync()
                SystemClock.sleep(250)
                return copySurface(host, bead).also { captures += it }
            }
            val first = capturePhase(0f)
            val shifted = capturePhase(pattern.tile)
            val movement = opticalDifference(first, shifted)
            opticalLog("active=${onMain { LiquidGlassView.activeGlassSurfaces() }}, " +
                "movingSceneMeanRgbDelta=${movement.first}, changedFraction=${movement.second}")
            check(movement.first > 5.0 && movement.second > 0.20) {
                "Bead pixels do not respond to moving source checker: $movement"
            }
            // A transparent/tinted fallback would also show changing background pixels. Hide
            // ONLY this bead's renderer, retaining dock, bead background, labels and shadows,
            // then demand a measurable difference from that otherwise identical fallback.
            onMain { renderers[1].visibility = View.INVISIBLE }
            val fallback = capturePhase(pattern.tile)
            val shaderEffect = opticalDifference(shifted, fallback)
            opticalLog("shaderVsFallbackMeanRgbDelta=${shaderEffect.first}, changedFraction=${shaderEffect.second}")
            check(shaderEffect.first > 2.0 && shaderEffect.second > 0.10) {
                "Active renderer has no measurable optical contribution versus fallback: $shaderEffect"
            }
            onMain { renderers[1].visibility = oldVisibility }
            val restored = capturePhase(pattern.tile)
            val restoredEffect = opticalDifference(restored, fallback)
            check(restoredEffect.first > 2.0 && restoredEffect.second > 0.10) {
                "Shader output did not return after restoring renderer visibility: $restoredEffect"
            }
            onMain {
                check(LiquidGlassView.activeGlassSurfaces() > 0)
                check(field<Any?>(renderers[1], "impl") != null) { "Renderer degraded during optical test" }
            }
            opticalLog("PASS runtime optical source, motion response and renderer/fallback control")
        } finally {
            onMain {
                beadRenderer?.visibility = oldVisibility
                scene.removeView(pattern)
                scene.invalidate()
                dock.invalidate()
                bead.invalidate()
            }
            captures.forEach { it.recycle() }
        }
    }

    private fun copySurface(host: MainActivity, surface: View): Bitmap {
        val bounds = onMain {
            val location = IntArray(2)
            surface.getLocationInWindow(location)
            Rect(location[0], location[1], location[0] + surface.width, location[1] + surface.height)
        }
        val bitmap = Bitmap.createBitmap(bounds.width(), bounds.height(), Bitmap.Config.ARGB_8888)
        val completed = CompletableFuture<Int>()
        try {
            onMain {
                PixelCopy.request(host.window, bounds, bitmap, { completed.complete(it) }, Handler(Looper.getMainLooper()))
            }
            val result = completed.get(5, TimeUnit.SECONDS)
            check(result == PixelCopy.SUCCESS) { "Window PixelCopy failed with code $result" }
            return bitmap
        } catch (error: Throwable) {
            bitmap.recycle()
            throw error
        }
    }

    /** Sample inside the capsule, excluding its edge/shadow and the central text-label band. */
    private fun opticalDifference(a: Bitmap, b: Bitmap): Pair<Double, Double> {
        check(a.width == b.width && a.height == b.height)
        var total = 0L
        var changed = 0
        var samples = 0
        for (y in (a.height * 0.18f).toInt() until (a.height * 0.82f).toInt()) {
            if (y >= a.height * 0.38f && y <= a.height * 0.62f) continue
            for (x in (a.width * 0.22f).toInt() until (a.width * 0.78f).toInt()) {
                val first = a.getPixel(x, y)
                val second = b.getPixel(x, y)
                val difference = abs(Color.red(first) - Color.red(second)) +
                    abs(Color.green(first) - Color.green(second)) + abs(Color.blue(first) - Color.blue(second))
                total += difference
                if (difference > 18) changed++
                samples++
            }
        }
        check(samples > 0)
        return total.toDouble() / (samples * 3) to changed.toDouble() / samples
    }

    private fun opticalLog(message: String) {
        output.appendLine("OPTICAL $message")
        Log.i("DeviceRegression", "OPTICAL $message")
        sendStatus(2, Bundle().apply { putString("stream", "\nOPTICAL $message\n") })
    }

    private class OpticalPattern(context: Context) : View(context) {
        val tile = 11f * resources.displayMetrics.density
        var shift = 0f
        private val paint = Paint()
        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            for (row in 0..(height / tile).toInt()) {
                for (column in -1..(width / tile).toInt() + 1) {
                    paint.color = if (((row + column) and 1) == 0) Color.rgb(245, 35, 70) else Color.rgb(15, 215, 235)
                    canvas.drawRect(column * tile - shift, row * tile,
                        (column + 1) * tile - shift, (row + 1) * tile, paint)
                }
            }
        }
    }

    private fun drag(view: View, dx: Float, dy: Float, cancel: Boolean, during: () -> Unit) {
        val start = onMain { screenCenter(view) }
        val density = view.resources.displayMetrics.density
        val down = SystemClock.uptimeMillis()
        touch(view, MotionEvent.ACTION_DOWN, start.first, start.second, down)
        try {
            // A true hold followed by a multi-frame drag, not an artificial single MOVE.
            SystemClock.sleep(550)
            for (step in 1..5) {
                touch(view, MotionEvent.ACTION_MOVE, start.first + dx * density * step / 5,
                    start.second + dy * density * step / 5, down)
                SystemClock.sleep(35)
            }
            SystemClock.sleep(250)
            onMain(during)
        } finally {
            touch(view, if (cancel) MotionEvent.ACTION_CANCEL else MotionEvent.ACTION_UP,
                start.first + dx * density, start.second + dy * density, down)
        }
    }

    private fun touch(view: View, action: Int, rawX: Float, rawY: Float, down: Long) = onMain {
        val transform = Matrix()
        view.transformMatrixToGlobal(transform)
        val inverse = Matrix()
        check(transform.invert(inverse)) { "Touch target has a singular transform" }
        val point = floatArrayOf(rawX, rawY)
        inverse.mapPoints(point)
        val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, rawX, rawY, 0)
        event.source = InputDevice.SOURCE_TOUCHSCREEN
        // Match dispatch's inverse transform while retaining raw coordinates for pull deltas.
        event.offsetLocation(point[0] - rawX, point[1] - rawY)
        try { check(view.dispatchTouchEvent(event)) { "View rejected action $action" } }
        finally { event.recycle() }
    }

    private fun touchActivity(host: MainActivity, action: Int, rawX: Float, rawY: Float, down: Long) = onMain {
        val location = IntArray(2)
        host.window.decorView.getLocationOnScreen(location)
        val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, rawX, rawY, 0)
        event.source = InputDevice.SOURCE_TOUCHSCREEN
        // Activity expects window-local coordinates; retain screen rawX/rawY for the
        // dock's gesture math, just as a real event traversing decor would do.
        event.offsetLocation(-location[0].toFloat(), -location[1].toFloat())
        try { check(host.dispatchTouchEvent(event)) { "Activity rejected dock action $action" } }
        finally { event.recycle() }
    }

    private fun screenCenter(view: View): Pair<Float, Float> {
        val location = IntArray(2)
        view.getLocationOnScreen(location)
        return location[0] + view.width / 2f to location[1] + view.height / 2f
    }

    // Input dispatch follows View's property matrices; animationMatrix affects rendering only.
    // Keep fixture event coordinates separate from rendered geometry assertions below.
    private fun localToScreen(view: View, x: Float, y: Float): Pair<Float, Float> {
        val matrix = Matrix()
        view.transformMatrixToGlobal(matrix)
        val point = floatArrayOf(x, y)
        matrix.mapPoints(point)
        return point[0] to point[1]
    }

    private fun renderedToScreen(view: View): Matrix {
        val parent = view.parent as? View
        val matrix = if (parent != null) {
            renderedToScreen(parent).apply {
                preTranslate(-parent.scrollX.toFloat(), -parent.scrollY.toFloat())
                preTranslate(view.left.toFloat(), view.top.toFloat())
            }
        } else {
            // Preserve ViewRoot's window/screen offset, stripping only this root's P.
            Matrix().apply {
                view.transformMatrixToGlobal(this)
                val inverse = Matrix()
                check(view.matrix.invert(inverse)) { "Root has a singular property matrix" }
                preConcat(inverse)
            }
        }
        // RenderNode draws layout * A * P. transformMatrixToGlobal includes P only;
        // read A from RenderNode, not the pull helper's intended deformation.
        view.animationMatrix?.let { matrix.preConcat(it) }
        matrix.preConcat(view.matrix)
        return matrix
    }

    private fun globalCenter(view: View): Pair<Float, Float> {
        val point = floatArrayOf(view.width / 2f, view.height / 2f)
        renderedToScreen(view).mapPoints(point)
        return point[0] to point[1]
    }

    private fun visualHeight(view: View): Float {
        val bounds = RectF(0f, 0f, view.width.toFloat(), view.height.toFloat())
        renderedToScreen(view).mapRect(bounds)
        return bounds.height()
    }

    private fun neutral(view: View): Boolean {
        // API29+ deformation lives on RenderNode, leaving scaleX/scaleY at one.
        val matrix = view.animationMatrix
        return (matrix == null || matrix.isIdentity) &&
            abs(view.scaleX - 1f) < 0.006f && abs(view.scaleY - 1f) < 0.006f &&
            abs(view.rotationX) < 0.05f && abs(view.rotationY) < 0.05f
    }

    private fun await(label: String, condition: () -> Boolean) {
        val deadline = SystemClock.uptimeMillis() + 6000
        while (SystemClock.uptimeMillis() < deadline) {
            if (onMain(condition)) return
            SystemClock.sleep(35)
        }
        error("Timed out waiting for $label")
    }

    private fun <T> onMain(block: () -> T): T {
        val task = FutureTask<T> { block() }
        runOnMainSync(task)
        return task.get()
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T> field(owner: Any, name: String): T = owner.javaClass.getDeclaredField(name)
        .apply { isAccessible = true }.get(owner) as T

    private inner class Anchor(private val view: View, private val horizontalTravel: Boolean = false) {
        private val center = globalCenter(view)
        private val tx = view.translationX
        private val ty = view.translationY
        private val left = view.left
        private val top = view.top
        fun checkPosition() {
            // Only the bead may travel in X; dock/FAB keep both original translations.
            val actualCenter = globalCenter(view)
            if (!horizontalTravel) {
                near(view.translationX, tx)
                near(actualCenter.first, center.first, 1.5f)
            }
            near(actualCenter.second, center.second, 1.5f)
            near(view.translationY, ty)
            check(view.left == left && view.top == top) { "Gesture relocated a layout anchor" }
        }
    }

    /** Both SQLiteOpenHelper paths (old openOrCreateDatabase and API 28+ getDatabasePath) are isolated. */
    private class DatabaseContext(base: Context, private val directory: File) : ContextWrapper(base) {
        init { check(directory.mkdirs() || directory.isDirectory) }
        override fun getApplicationContext(): Context = this
        override fun getDatabasePath(name: String): File {
            require(name == File(name).name) { "Database name must not escape the test directory" }
            return File(directory, name)
        }
        override fun openOrCreateDatabase(name: String, mode: Int, factory: SQLiteDatabase.CursorFactory?): SQLiteDatabase =
            openOrCreateDatabase(name, mode, factory, null)
        override fun openOrCreateDatabase(name: String, mode: Int, factory: SQLiteDatabase.CursorFactory?,
            errorHandler: DatabaseErrorHandler?): SQLiteDatabase = SQLiteDatabase.openDatabase(
            getDatabasePath(name).path, factory, SQLiteDatabase.CREATE_IF_NECESSARY, errorHandler)
        override fun deleteDatabase(name: String): Boolean = SQLiteDatabase.deleteDatabase(getDatabasePath(name))
        override fun databaseList(): Array<String> = directory.list() ?: emptyArray()
        // Migration is pre-disabled, but make accidental access fail rather than touching user prefs.
        override fun getSharedPreferences(name: String, mode: Int): android.content.SharedPreferences =
            error("SharedPreferences are forbidden in the database-isolated test context")
    }

    private companion object {
        const val TERM = "device-conflict-fixture"
        const val UI_TERM = "device-ui-fixture"
        const val CURRENT_WEEK = 4
        const val OTHER_WEEK = 7
        val directions = listOf(100f to 0f, -100f to 0f, 0f to 100f, 0f to -100f,
            80f to 80f, -80f to 80f, 80f to -80f, -80f to -80f)
        fun near(actual: Float, expected: Float, tolerance: Float = 0.5f) {
            check(abs(actual - expected) <= tolerance) { "Expected $expected ± $tolerance, got $actual" }
        }
    }
}
