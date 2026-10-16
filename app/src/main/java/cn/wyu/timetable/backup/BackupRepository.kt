package cn.wyu.timetable.backup

import android.content.ContentValues
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import cn.wyu.timetable.auth.PasswordVault
import cn.wyu.timetable.data.DaySwapPlan
import cn.wyu.timetable.data.DaySwapStore
import cn.wyu.timetable.data.ManualAgenda
import cn.wyu.timetable.data.TimetableDb
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate

enum class BackupSection(val key: String, val label: String, val description: String) {
    ACCOUNT("account", "账号与密码", "已保存的教务账号和密码"),
    TIMETABLE("timetable", "学期课表", "所有学期、考试、课程修改和自定义调课"),
    AGENDA("agenda", "自建日程", "手动添加的日程、标签及标签颜色"),
    SETTINGS("settings", "设置选项", "应用字号、深浅色模式及各项提醒设置")
}

/** 只恢复固定表和固定设置范围，所有选中数据库内容在同一事务中替换。 */
class BackupRepository(private val db: TimetableDb, private val daySwaps: DaySwapStore,
    private val vault: PasswordVault = PasswordVault()) {
    private val timetableTables = listOf("semesters", "week_dates", "courses", "exams")
    private val settingKeys = setOf("themeMode", "appFontPercent", "reminderEnabled", "reminderMinutes",
        "examReminderEnabled", "examReminderMinutes", "liveNotifEnabled", "liveEndNotifEnabled",
        "liveExamNotifEnabled", "liveExamLeadMinutes", "liveExamDurationMinutes", "liveLeadMinutes",
        "liveDurationMinutes", "liveDismissMinutes")

    fun capture(selected: Set<BackupSection>): JSONObject = synchronized(db.preferenceCache) {
        require(selected.isNotEmpty()) { "请至少选择一项数据" }
        db.withTransaction { sql ->
            val sections = JSONObject()
            selected.forEach { section ->
                val data = JSONObject()
                if (section == BackupSection.ACCOUNT) {
                    sql.query("account", null, "id = 1", null, null, null, null).use { cursor ->
                        if (cursor.moveToFirst()) {
                            fun text(name: String) = cursor.getString(cursor.getColumnIndexOrThrow(name)).orEmpty()
                            val cipher = cursor.getBlob(cursor.getColumnIndexOrThrow("password_cipher"))
                            val iv = cursor.getBlob(cursor.getColumnIndexOrThrow("password_iv"))
                            val password = if (cipher == null && iv == null) null else {
                                require(cipher != null && iv != null) { "保存的教务密码无法读取，请重新登录后再导出账号" }
                                requireNotNull(vault.decrypt(PasswordVault.Sealed(cipher, iv))) {
                                    "保存的教务密码无法读取，请重新登录后再导出账号"
                                }
                            }
                            data.put("username", text("username")).put("displayName", text("display_name"))
                                .put("password", password ?: JSONObject.NULL)
                        }
                    }
                } else {
                    val tables = JSONObject()
                    tables(section).forEach { table -> tables.put(table, readTable(sql, table)) }
                    data.put("tables", tables).put("preferences", preferences(sql, section))
                    if (section == BackupSection.TIMETABLE) data.put("daySwaps", JSONArray().apply {
                        daySwaps.load().pairs.forEach { (a, b) -> put(JSONArray().put(a).put(b)) }
                    })
                }
                sections.put(section.key, data)
            }
            JSONObject().put("databaseVersion", TimetableDb.DATABASE_VERSION).put("createdAt", Instant.now().toString())
                .put("sections", sections)
        }
    }

    fun available(payload: JSONObject): Set<BackupSection> = BackupSection.entries
        .filterTo(linkedSetOf()) { payload.getJSONObject("sections").has(it.key) }

    fun validate(payload: JSONObject) {
        require(payload.getInt("databaseVersion") in 1..TimetableDb.DATABASE_VERSION) { "备份来自较新的应用版本，请先更新应用" }
        Instant.parse(payload.getString("createdAt"))
        val sections = payload.getJSONObject("sections")
        require(sections.length() > 0 && sections.keys().asSequence().all { key -> BackupSection.entries.any { it.key == key } })
        available(payload).forEach { section ->
            val data = sections.getJSONObject(section.key)
            if (section == BackupSection.ACCOUNT) {
                if (data.length() > 0) {
                    require(data.get("username") is String && data.getString("username").isNotBlank())
                    require(data.get("displayName") is String)
                    require(data.has("password") && (data.isNull("password") || data.get("password") is String))
                }
            } else {
                val rows = data.getJSONObject("tables")
                require(rows.keys().asSequence().toSet() == tables(section).toSet())
                tables(section).forEach { table ->
                    val schema = schema(db.readableDatabase, table)
                    val records = rows.getJSONArray(table)
                    require(records.length() <= 100_000) { "备份记录过多" }
                    for (index in 0 until records.length()) {
                        val row = records.getJSONObject(index)
                        values(row, schema)
                        if (table == "agenda_tasks") {
                            val tags = JSONArray(row.getString("tags_csv"))
                            require((0 until tags.length()).all { tags.get(it) is String })
                            val agenda = ManualAgenda(row.getLong("id"), row.getString("title"), row.getString("date"),
                                row.getString("start_time"), row.getString("end_time"))
                            require(agenda.validationError() == null) { "备份包含无效日程" }
                        }
                    }
                }
                val prefs = data.getJSONObject("preferences")
                prefs.keys().forEach { key ->
                    require(ownsPreference(section, key) && prefs.get(key) is String)
                    validatePreference(key, prefs.getString(key))
                }
                if (section == BackupSection.TIMETABLE) swapPlan(data.getJSONArray("daySwaps"))
            }
        }
    }

    fun describe(payload: JSONObject, section: BackupSection): String {
        val data = payload.getJSONObject("sections").getJSONObject(section.key)
        return when (section) {
            BackupSection.ACCOUNT -> if (data.length() == 0) "未保存账号" else "已保存账号" +
                if (data.isNull("password")) "，不含密码" else "，包含密码"
            BackupSection.TIMETABLE -> data.getJSONObject("tables").let {
                "${it.getJSONArray("semesters").length()} 个学期 · ${it.getJSONArray("courses").length()} 条课程记录"
            }
            BackupSection.AGENDA -> "${data.getJSONObject("tables").getJSONArray("agenda_tasks").length()} 条自建日程，包含标签"
            BackupSection.SETTINGS -> "字号、主题及提醒设置"
        }
    }

    fun restore(payload: JSONObject, selected: Set<BackupSection>) = synchronized(db.preferenceCache) {
        validate(payload)
        require(selected.isNotEmpty() && available(payload).containsAll(selected)) { "请选择备份内包含的数据" }
        val sections = payload.getJSONObject("sections")
        // 在开始写入前完成凭据加密，失败时保留全部原数据。
        val account = if (BackupSection.ACCOUNT in selected) sections.getJSONObject("account") else null
        val sealed = if (account != null && account.length() > 0 && !account.isNull("password"))
            requireNotNull(vault.encrypt(account.getString("password"))) { "无法安全保存密码，未导入数据" } else null
        val oldSwaps = daySwaps.load()
        var swapsChanged = false
        try {
            db.withTransaction { sql ->
                selected.forEach { section ->
                    val data = sections.getJSONObject(section.key)
                    if (section == BackupSection.ACCOUNT) {
                        sql.delete("account", null, null)
                        sql.delete("http_cookies", null, null)
                        if (data.length() > 0) sql.insertOrThrow("account", null, ContentValues().apply {
                            put("id", 1); put("username", data.getString("username")); put("display_name", data.getString("displayName"))
                            if (sealed == null) { putNull("password_cipher"); putNull("password_iv") }
                            else { put("password_cipher", sealed.cipher); put("password_iv", sealed.iv) }
                            put("last_login_at", 0L)
                        })
                    } else {
                        tables(section).forEach { table ->
                            sql.delete(table, null, null)
                            val schema = schema(sql, table)
                            val rows = data.getJSONObject("tables").getJSONArray(table)
                            for (index in 0 until rows.length()) sql.insertOrThrow(table, null, values(rows.getJSONObject(index), schema))
                        }
                        replacePreferences(sql, section, data.getJSONObject("preferences"))
                        if (section == BackupSection.TIMETABLE) {
                            swapsChanged = true
                            daySwaps.save(swapPlan(data.getJSONArray("daySwaps")))
                        }
                    }
                }
            }
        } catch (error: Exception) {
            if (swapsChanged) runCatching { daySwaps.save(oldSwaps) }
            throw error
        }
        db.preferenceCache.invalidate()
    }

    private fun tables(section: BackupSection) = when (section) {
        BackupSection.TIMETABLE -> timetableTables
        BackupSection.AGENDA -> listOf("agenda_tasks")
        else -> emptyList()
    }
    private fun ownsPreference(section: BackupSection, key: String) = when (section) {
        BackupSection.TIMETABLE -> key == "selectedSemester" || key.startsWith("lastWeek:") || key.startsWith("conflict.v1.")
        BackupSection.AGENDA -> key in setOf("agendaTags", "agendaTagColors")
        BackupSection.SETTINGS -> key in settingKeys
        else -> false
    }
    private fun preferences(sql: SQLiteDatabase, section: BackupSection) = JSONObject().apply {
        sql.query("app_prefs", arrayOf("key", "value"), null, null, null, null, null).use { cursor ->
            while (cursor.moveToNext()) if (ownsPreference(section, cursor.getString(0))) put(cursor.getString(0), cursor.getString(1))
        }
    }
    private fun validatePreference(key: String, value: String) {
        // 旧版会用空字符串表示未设置，类型化设置在读取时回退到默认值。
        if (value.isBlank()) return
        when {
            key == "themeMode" -> require(value in setOf("light", "dark", "system")) { "备份中的主题设置无效" }
            key == "appFontPercent" -> require(value.toIntOrNull() in 80..150) { "备份中的字号设置无效" }
            key in settingKeys && (key.endsWith("Enabled") || key.endsWith("NotifEnabled")) ->
                require(value.toBooleanStrictOrNull() != null) { "备份中的开关设置无效" }
            key in settingKeys -> require(value.toIntOrNull() in 0..60) { "备份中的提醒设置无效" }
            key == "agendaTagColors" -> {
                val colors = JSONObject(value)
                colors.keys().forEach {
                    val color = colors.get(it)
                    require(color is Number && color.toString().toLongOrNull()?.let { number -> number in Int.MIN_VALUE..Int.MAX_VALUE } == true) {
                        "备份中的标签颜色无效"
                    }
                }
            }
        }
    }
    private fun replacePreferences(sql: SQLiteDatabase, section: BackupSection, prefs: JSONObject) {
        preferences(sql, section).keys().forEach { sql.delete("app_prefs", "key = ?", arrayOf(it)) }
        prefs.keys().forEach { key -> sql.insertOrThrow("app_prefs", null, ContentValues().apply {
            put("key", key); put("value", prefs.getString(key))
        }) }
    }
    private fun readTable(sql: SQLiteDatabase, table: String) = JSONArray().apply {
        sql.query(table, null, null, null, null, null, null).use { cursor ->
            while (cursor.moveToNext()) put(JSONObject().apply {
                cursor.columnNames.forEachIndexed { index, column -> put(column, when (cursor.getType(index)) {
                    Cursor.FIELD_TYPE_NULL -> JSONObject.NULL
                    Cursor.FIELD_TYPE_INTEGER -> cursor.getLong(index)
                    Cursor.FIELD_TYPE_STRING -> cursor.getString(index)
                    else -> error("备份包含不支持的数据类型")
                }) }
            })
        }
    }
    private data class Column(val name: String, val integer: Boolean, val nullable: Boolean)
    private fun schema(sql: SQLiteDatabase, table: String): List<Column> = sql.rawQuery("PRAGMA table_info($table)", null).use { cursor ->
        buildList { while (cursor.moveToNext()) add(Column(cursor.getString(1), cursor.getString(2) == "INTEGER",
            cursor.getInt(3) == 0 && cursor.getInt(5) == 0)) }
    }
    private fun values(row: JSONObject, schema: List<Column>): ContentValues {
        require(row.keys().asSequence().toSet() == schema.map { it.name }.toSet()) { "备份记录格式不完整" }
        return ContentValues().apply {
            schema.forEach { column ->
                val value = row.get(column.name)
                when {
                    value === JSONObject.NULL -> { require(column.nullable); putNull(column.name) }
                    column.integer -> { require(value is Number); put(column.name, requireNotNull(value.toString().toLongOrNull())) }
                    else -> { require(value is String); put(column.name, value) }
                }
            }
        }
    }
    private fun swapPlan(array: JSONArray): DaySwapPlan {
        var plan = DaySwapPlan()
        for (index in 0 until array.length()) {
            val pair = array.getJSONArray(index)
            require(pair.length() == 2 && pair.get(0) is String && pair.get(1) is String)
            LocalDate.parse(pair.getString(0)); LocalDate.parse(pair.getString(1))
            plan = requireNotNull(plan.add(pair.getString(0), pair.getString(1))) { "调课日期存在冲突" }
        }
        return plan
    }
}
