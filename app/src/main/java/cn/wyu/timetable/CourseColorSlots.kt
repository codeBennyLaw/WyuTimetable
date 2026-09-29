package cn.wyu.timetable

/** 保留已出现课程的颜色；新课使用空槽，冲突切换不会给其他课重新上色。 */
object CourseColorSlots {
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
                occupied.add(slot)
                result[name] = slot
            } else {
                result[name] = (paletteSize..Int.MAX_VALUE).first { it !in occupied }
            }
        }
        return result
    }
}
