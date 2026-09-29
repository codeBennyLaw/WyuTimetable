package cn.wyu.timetable

/** 按课程名称分配颜色槽；同一周的不同课程优先占用不同颜色。 */
object CourseColorSlots {
    fun assign(names: Collection<String>, paletteSize: Int): Map<String, Int> {
        require(paletteSize > 0)
        val sorted = names.distinct().sorted()
        val occupied = BooleanArray(paletteSize)
        val result = LinkedHashMap<String, Int>(sorted.size)
        sorted.forEach { name ->
            val initial = Math.floorMod(name.hashCode(), paletteSize)
            val slot = (0 until paletteSize).map { (initial + it) % paletteSize }
                .firstOrNull { !occupied[it] }
            if (slot != null) {
                occupied[slot] = true
                result[name] = slot
            } else {
                result[name] = result.size
            }
        }
        return result
    }
}
