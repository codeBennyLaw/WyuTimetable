package cn.wyu.timetable.data

/** 同一数据库共用设置快照，写入成功后更新；未保存的键仍使用调用方默认值。 */
internal class PreferenceCache(
    private val load: () -> Map<String, String>,
    private val save: (String, String) -> Unit
) {
    @Volatile private var values: Map<String, String>? = null

    fun get(key: String, default: String): String {
        val snapshot = values ?: synchronized(this) {
            values ?: load().toMap().also { values = it }
        }
        return snapshot[key] ?: default
    }

    @Synchronized
    fun put(key: String, value: String) {
        val snapshot = values
        if (snapshot?.get(key) == value) return
        save(key, value)
        values = snapshot?.plus(key to value)
    }

    @Synchronized
    fun invalidate() { values = null }
}
