package cn.wyu.timetable.data

/** 同一数据库共用设置快照，写入成功后更新；未保存的键仍使用调用方默认值。 */
internal class PreferenceCache(
    private val load: () -> Map<String, String>,
    private val save: (String, String) -> Unit,
    private val inTransaction: () -> Boolean = { false }
) {
    @Volatile private var values: Map<String, String>? = null

    fun get(key: String, default: String): String {
        // 事务读自己的写入；只把已提交的记录发布到进程缓存。
        if (inTransaction()) return load()[key] ?: default
        val snapshot = values ?: synchronized(this) {
            values ?: load().toMap().also { values = it }
        }
        return snapshot[key] ?: default
    }

    fun put(key: String, value: String) {
        val transactional = inTransaction()
        if (!transactional && values?.get(key) == value) return
        save(key, value)
        if (!transactional) invalidate()
    }

    @Synchronized
    fun invalidate() { values = null }
}
