package cn.wyu.timetable.ui.settings

import android.content.Context
import android.graphics.Typeface
import android.view.Gravity
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.LinearLayout
import android.widget.TextView
import cn.wyu.timetable.R
import cn.wyu.timetable.net.StudentProfile
import cn.wyu.timetable.ui.Glass
import cn.wyu.timetable.ui.setAppTextSize

/** 姓名和学号作为身份摘要，较长的院系和专业使用可换行的全宽行。 */
internal class StudentProfileView(context: Context) : LinearLayout(context) {
    private val name = label(19f).apply { setTypeface(typeface, Typeface.BOLD) }
    private val number = label(13f)
    private val detailLabels = listOf("院系", "专业", "班级").map { label(13f).apply { text = it } }
    private val detailValues = List(detailLabels.size) { label(14f) }
    val details = LinearLayout(context).apply { orientation = VERTICAL }
    private val error = label(13f).apply { visibility = GONE }

    init {
        orientation = VERTICAL
        addView(name)
        addView(number, LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(2) })
        detailLabels.forEachIndexed { index, label ->
            details.addView(LinearLayout(context).apply {
                gravity = Gravity.TOP
                addView(label, LayoutParams(dp(52), WRAP_CONTENT))
                addView(detailValues[index], LayoutParams(0, WRAP_CONTENT, 1f))
            }, LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(5) })
        }
        addView(details, LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(5) })
        addView(error, LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(8) })
        retheme(context::getColor)
    }

    fun bind(studentNumber: String, displayName: String, profile: StudentProfile? = null, failure: String? = null) {
        name.text = profile?.name.orEmpty().ifBlank { displayName.ifBlank { "姓名未提供" } }
        number.text = "学号 ${profile?.studentNumber.orEmpty().ifBlank { studentNumber }}"
        details.visibility = if (profile == null) GONE else VISIBLE
        error.text = failure.orEmpty()
        error.visibility = if (failure == null) GONE else VISIBLE
        val values = listOf(profile?.department, profile?.major, profile?.className)
        detailValues.forEachIndexed { index, view -> view.text = values[index].orEmpty().ifBlank { "—" } }
    }

    fun retheme(color: (Int) -> Int) {
        val primary = color(R.color.on_surface)
        val secondary = color(R.color.on_surface_muted)
        name.setTextColor(primary)
        detailValues.forEach { it.setTextColor(primary) }
        detailLabels.forEach { it.setTextColor(secondary) }
        number.setTextColor(secondary)
        error.setTextColor(secondary)
    }

    private fun label(size: Float) = TextView(context).apply { setAppTextSize(size) }
    private fun dp(value: Int) = Glass.dp(context, value)
}
