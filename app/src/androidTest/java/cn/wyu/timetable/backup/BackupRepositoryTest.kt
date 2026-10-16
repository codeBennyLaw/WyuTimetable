package cn.wyu.timetable.backup

import android.content.ContentValues
import android.database.sqlite.SQLiteConstraintException
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cn.wyu.timetable.auth.PasswordVault
import cn.wyu.timetable.data.AccountRepository
import cn.wyu.timetable.data.DaySwapPlan
import cn.wyu.timetable.data.DaySwapStore
import cn.wyu.timetable.data.PrefsRepository
import cn.wyu.timetable.data.TimetableDb
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.security.KeyStore
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class BackupRepositoryTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val id = UUID.randomUUID().toString()
    private val sourceName = "backup-source-$id.db"
    private val targetName = "backup-target-$id.db"
    private val sourceAlias = "backup-source-key-$id"
    private val targetAlias = "backup-target-key-$id"
    private lateinit var source: TimetableDb
    private lateinit var target: TimetableDb
    private lateinit var sourceSwaps: DaySwapStore
    private lateinit var targetSwaps: DaySwapStore
    private lateinit var sourceVault: PasswordVault
    private lateinit var targetVault: PasswordVault
    private lateinit var exporting: BackupRepository
    private lateinit var importing: BackupRepository
    private val all = BackupSection.entries.toSet()

    @Before fun setUp() {
        source = TimetableDb(context, sourceName); target = TimetableDb(context, targetName)
        sourceSwaps = DaySwapStore(context, "backup-source-$id"); targetSwaps = DaySwapStore(context, "backup-target-$id")
        sourceVault = PasswordVault(sourceAlias); targetVault = PasswordVault(targetAlias)
        exporting = BackupRepository(source, sourceSwaps, sourceVault)
        importing = BackupRepository(target, targetSwaps, targetVault)
        seed(source, sourceVault, "source", 7)
        seed(target, targetVault, "target", 99)
        sourceSwaps.save(requireNotNull(DaySwapPlan().add("2026-10-12", "2026-10-15")))
        targetSwaps.save(requireNotNull(DaySwapPlan().add("2026-11-02", "2026-11-03")))
        PrefsRepository(source).apply {
            themeMode = "dark"; appFontPercent = 125; reminderEnabled = true; reminderMinutes = 20
            putString("agendaTags", "复习|工作"); putString("agendaTagColors", "{\"复习\":-65536}")
            selectedSemester = "source"; setLastWeek("source", 2); putString("conflict.v1.fixture", "candidate-b")
            putString("scheduleCheckedDate", "source-runtime-marker")
        }
        PrefsRepository(target).apply {
            themeMode = "light"; appFontPercent = 100; reminderEnabled = false
            putString("agendaTags", "原有标签"); selectedSemester = "target"
            putString("scheduleCheckedDate", "target-runtime-marker")
        }
    }

    @After fun tearDown() {
        source.close(); target.close()
        context.deleteDatabase(sourceName); context.deleteDatabase(targetName)
        context.deleteSharedPreferences("backup-source-$id"); context.deleteSharedPreferences("backup-target-$id")
        KeyStore.getInstance("AndroidKeyStore").apply { load(null); deleteEntry(sourceAlias); deleteEntry(targetAlias) }
    }

    @Test fun fullRestorePreservesEveryRowAndMovesPasswordToAnotherDeviceKey() {
        val snapshot = exporting.capture(all)
        val encoded = BackupCodec.encode(snapshot, "portable-backup-secret")
        val decoded = BackupCodec.decode(BackupCodec.envelope(encoded), "portable-backup-secret")
        importing.restore(decoded, all)
        assertEquals(snapshot.getJSONObject("sections").toString(), importing.capture(all).getJSONObject("sections").toString())
        val account = AccountRepository(target).get()!!
        val sealed = PasswordVault.Sealed(account.passwordCipher!!, account.passwordIv!!)
        assertEquals("source-password", targetVault.decrypt(sealed))
        assertNull("目标设备的新密文不再依赖原设备密钥", sourceVault.decrypt(sealed))
        assertEquals("target-runtime-marker", PrefsRepository(target).getString("scheduleCheckedDate"))
        target.readableDatabase.rawQuery("SELECT COUNT(*) FROM http_cookies", null).use { it.moveToFirst(); assertEquals(0, it.getInt(0)) }
        val rows = snapshot.getJSONObject("sections").getJSONObject("timetable").getJSONObject("tables").getJSONArray("courses")
        assertEquals(setOf("edited", "deleted", "untouched"), (0 until rows.length()).map { rows.getJSONObject(it).getString("user_state") }.toSet())
    }

    @Test fun agendaOnlyRestoreLeavesAccountTimetableAndSettingsAlone() {
        val before = importing.capture(all).getJSONObject("sections")
        val snapshot = exporting.capture(setOf(BackupSection.AGENDA))
        val decoded = BackupCodec.decode(BackupCodec.envelope(BackupCodec.encode(snapshot)))
        importing.restore(decoded, setOf(BackupSection.AGENDA))
        val after = importing.capture(all).getJSONObject("sections")
        listOf("account", "timetable", "settings").forEach { assertEquals(before.getJSONObject(it).toString(), after.getJSONObject(it).toString()) }
        assertEquals(snapshot.getJSONObject("sections").getJSONObject("agenda").toString(), after.getJSONObject("agenda").toString())
    }

    @Test fun settingsRestoreInvalidatesWarmCacheButPreservesUnselectedData() {
        val preferences = PrefsRepository(target)
        assertEquals("light", preferences.themeMode)
        val before = importing.capture(all).getJSONObject("sections")
        importing.restore(exporting.capture(setOf(BackupSection.SETTINGS)), setOf(BackupSection.SETTINGS))
        assertEquals("dark", preferences.themeMode)
        assertEquals(125, preferences.appFontPercent)
        assertEquals("target", preferences.selectedSemester)
        val after = importing.capture(all).getJSONObject("sections")
        listOf("account", "timetable", "agenda").forEach { assertEquals(before.getJSONObject(it).toString(), after.getJSONObject(it).toString()) }
    }

    @Test fun incompleteFileDoesNotChangeAnyData() {
        val before = importing.capture(all).getJSONObject("sections").toString()
        val malformed = exporting.capture(all)
        malformed.getJSONObject("sections").getJSONObject("agenda").getJSONObject("tables")
            .getJSONArray("agenda_tasks").getJSONObject(0).remove("title")
        assertThrows(IllegalArgumentException::class.java) { importing.restore(malformed, all) }
        assertEquals(before, importing.capture(all).getJSONObject("sections").toString())
    }

    @Test fun failedInsertRollsBackCredentialsRowsPreferencesAndDateSwapsTogether() {
        val before = importing.capture(all).getJSONObject("sections").toString()
        val malformed = exporting.capture(all)
        val tasks = malformed.getJSONObject("sections").getJSONObject("agenda").getJSONObject("tables").getJSONArray("agenda_tasks")
        tasks.put(JSONObject(tasks.getJSONObject(0).toString())) // 两行同一主键，在写入阶段触发真实约束。
        assertThrows(SQLiteConstraintException::class.java) { importing.restore(malformed, all) }
        assertEquals(before, importing.capture(all).getJSONObject("sections").toString())
        assertEquals("light", PrefsRepository(target).themeMode)
    }

    @Test fun fileCannotSmuggleRuntimePreferencesOrUnknownTables() {
        val before = importing.capture(all).getJSONObject("sections").toString()
        val malformed = exporting.capture(setOf(BackupSection.SETTINGS))
        malformed.getJSONObject("sections").getJSONObject("settings").getJSONObject("preferences").put("migratedV1", "false")
        assertThrows(IllegalArgumentException::class.java) { importing.restore(malformed, setOf(BackupSection.SETTINGS)) }
        assertEquals(before, importing.capture(all).getJSONObject("sections").toString())
    }

    @Test fun malformedTagColorsAreRejectedBeforeReplacingSchedules() {
        val before = importing.capture(all).getJSONObject("sections").toString()
        val malformed = exporting.capture(setOf(BackupSection.AGENDA))
        malformed.getJSONObject("sections").getJSONObject("agenda").getJSONObject("preferences")
            .put("agendaTagColors", "{\"复习\":\"broken\"}")
        assertThrows(IllegalArgumentException::class.java) { importing.restore(malformed, setOf(BackupSection.AGENDA)) }
        assertEquals(before, importing.capture(all).getJSONObject("sections").toString())
    }

    @Test fun legacyEmptySettingValuesRoundTripAsDefaults() {
        PrefsRepository(source).apply {
            putString("themeMode", ""); putString("appFontPercent", ""); putString("reminderEnabled", "")
        }
        val snapshot = exporting.capture(setOf(BackupSection.SETTINGS))
        importing.restore(snapshot, setOf(BackupSection.SETTINGS))
        assertEquals("", PrefsRepository(target).themeMode)
        assertEquals(100, PrefsRepository(target).appFontPercent)
        assertFalse(PrefsRepository(target).reminderEnabled)
    }

    private fun seed(db: TimetableDb, vault: PasswordVault, prefix: String, agendaId: Int) {
        fun row(vararg pairs: Pair<String, Any>) = ContentValues().apply {
            pairs.forEach { (key, value) -> when (value) {
                is Int -> put(key, value)
                is Long -> put(key, value)
                else -> put(key, value.toString())
            } }
        }
        db.withTransaction { sql ->
            sql.insertOrThrow("semesters", null, row("code" to prefix, "label" to "$prefix 学期", "has_data" to 1))
            sql.insertOrThrow("week_dates", null, row("semester" to prefix, "week" to 1, "day" to 1, "date" to "2026-10-12"))
            listOf("edited", "deleted", "untouched").forEachIndexed { index, state ->
                sql.insertOrThrow("courses", null, row("semester" to prefix, "week" to 1, "day_of_week" to index + 1,
                    "period_start" to 1, "period_end" to 2, "name" to "$prefix 课程$index", "teacher" to "教师", "location" to "新教室",
                    "date" to "2026-10-12", "raw" to "{\"fixture\":true}", "origin" to if (index == 2) "manual" else "api",
                    "user_state" to state, "is_attendance_exempt" to 1, "is_retake" to 1))
            }
            sql.insertOrThrow("exams", null, row("id" to "$prefix-exam", "semester" to prefix, "name" to "考试", "date" to "2026-11-01",
                "start_time" to "09:00", "end_time" to "11:00", "seat" to "27"))
            sql.insertOrThrow("agenda_tasks", null, row("id" to agendaId, "title" to "$prefix 自建日程", "date" to "2026-10-16",
                "start_time" to "09:00", "end_time" to "10:00", "location" to "图书馆", "notes" to "日程备注", "tags_csv" to JSONArray(listOf("复习")).toString()))
            sql.insertOrThrow("http_cookies", null, row("domain" to "example.invalid", "name" to "session", "value" to "fixture", "path" to "/"))
        }
        val sealed = vault.encrypt("$prefix-password")!!
        AccountRepository(db).save("$prefix-user", "$prefix 姓名", sealed.cipher, sealed.iv)
    }
}
