package cn.wyu.timetable.reminder

/** 提醒窗口时间策略，边界统一使用毫秒。 */
object LiveNotificationWindow {
    private const val MINUTE = 60_000L

    data class Window(val opensAt: Long, val closesAt: Long) {
        fun isVisible(now: Long): Boolean = now >= opensAt && now < closesAt

        fun nextTickAt(now: Long): Long? = when {
            now < opensAt -> opensAt
            now < closesAt -> {
        // 对齐倒计时刷新，并确保命中关闭边界。
                val nextMinute = now + MINUTE - (now - opensAt) % MINUTE
                minOf(nextMinute, closesAt)
            }
            else -> null
        }

        fun elapsedMillis(now: Long): Int =
            (now - opensAt).coerceIn(0L, closesAt - opensAt).toInt()

        val durationMillis: Int get() = (closesAt - opensAt).toInt()
    }

    data class Candidate<T>(val course: T, val startMillis: Long, val window: Window)

    fun <T> visibleCandidate(candidates: Iterable<Candidate<T>>, now: Long): Candidate<T>? =
        candidates.filter { it.window.isVisible(now) }.minByOrNull { it.startMillis }

    fun <T> nextOpening(candidates: Iterable<Candidate<T>>, now: Long): Long? =
        candidates.map { it.window.opensAt }.filter { it > now }.minOrNull()

    fun forClass(startMillis: Long, leadMinutes: Int, durationMinutes: Int): Window {
        val lead = leadMinutes.coerceIn(10, 60)
        val duration = durationMinutes.coerceIn(1, lead)
        val opensAt = startMillis - lead * MINUTE
        return Window(opensAt, minOf(startMillis, opensAt + duration * MINUTE))
    }

/** 跳过已过期窗口，即使课程尚未开始。 */
    fun <T> nextCandidate(
        courses: Iterable<T>, now: Long, leadMinutes: Int, durationMinutes: Int,
        startMillis: (T) -> Long?
    ): Candidate<T>? = courses.mapNotNull { course ->
        val start = startMillis(course) ?: return@mapNotNull null
        val window = forClass(start, leadMinutes, durationMinutes)
        if (now >= window.closesAt) null else Candidate(course, start, window)
    }.minByOrNull { it.startMillis }

/** 显示分钟数向上取整。 */
    fun remainingMinutes(startMillis: Long, now: Long): Int {
        val remaining = (startMillis - now).coerceAtLeast(0L)
        return (remaining / MINUTE + if (remaining % MINUTE == 0L) 0 else 1).toInt()
    }

    /** 数字兜底与系统倒计时共用绝对目标；不足一秒向上取整，不提前显示归零。 */
    fun remainingTime(targetMillis: Long, now: Long): String {
        val remaining = (targetMillis - now).coerceAtLeast(0L)
        val seconds = remaining / 1_000L + if (remaining % 1_000L == 0L) 0 else 1
        return listOf(seconds / 3_600L, seconds / 60L % 60L, seconds % 60L)
            .joinToString(":") { it.toString().padStart(2, '0') }
    }

    fun migrateDurationMinutes(leadMinutes: Int, oldDismissMinutes: Int): Int {
        val lead = leadMinutes.coerceIn(10, 60)
    // 旧版空窗口按最短一分钟处理。
        return (lead - oldDismissMinutes.coerceIn(0, lead)).coerceIn(1, lead)
    }
}
