package cn.wyu.timetable.ui.timetable

/** 保留已出现课程的颜色；新课使用空槽，冲突切换不会给其他课重新上色。 */
object CourseColorSlots {
    const val DEFAULT_PALETTE_SIZE = 12
    fun assign(names: Collection<String>, paletteSize: Int, previous: Map<String, Int> = emptyMap()): Map<String, Int> {
        require(paletteSize > 0)
        val sorted = names.distinct().sorted()
        val occupied = previous.values.toMutableSet()
        val result = LinkedHashMap(previous)
        sorted.forEach { name ->
            if (name in result) return@forEach
            val initial = Math.floorMod(name.hashCode(), paletteSize)
            val slot = (0 until paletteSize).map { (initial + it) % paletteSize }
                .firstOrNull { it !in occupied }
            if (slot != null) {
                result[name] = slot
            } else {
                result[name] = (paletteSize..Int.MAX_VALUE).first { it !in occupied }
            }
            // 扩展色同样需要占位，否则调色盘耗尽后同一批新课程会全拿到一个颜色。
            occupied.add(result.getValue(name))
        }
        return result
    }
}
