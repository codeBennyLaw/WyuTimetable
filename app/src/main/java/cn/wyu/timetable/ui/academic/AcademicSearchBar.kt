package cn.wyu.timetable.ui.academic

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.drawable.RippleDrawable
import android.text.InputType
import android.view.Gravity
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import androidx.core.view.SoftwareKeyboardControllerCompat
import androidx.core.widget.doAfterTextChanged
import cn.wyu.timetable.R
import cn.wyu.timetable.ui.Glass
import cn.wyu.timetable.ui.ThemePalette
import cn.wyu.timetable.ui.Widgets
import cn.wyu.timetable.ui.setAppTextSize

internal class AcademicSearchBar(context: Context, label: String, onTextChanged: (String) -> Unit) :
    FrameLayout(context) {
    private val icon = requireNotNull(context.getDrawable(R.drawable.ic_search)).mutate().apply {
        val size = Glass.dp(context, 20)
        setBounds(0, 0, size, size)
    }
    private val field = EditText(context).apply {
        hint = label
        isSaveEnabled = false
        inputType = InputType.TYPE_CLASS_TEXT
        setSingleLine(true)
        imeOptions = EditorInfo.IME_ACTION_SEARCH or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
        Widgets.styleField(this)
        setAppTextSize(14f)
        minimumHeight = Glass.dp(context, 48)
        setPaddingRelative(Glass.dp(context, 14), Glass.dp(context, 8),
            Glass.dp(context, 48), Glass.dp(context, 8))
        compoundDrawablePadding = Glass.dp(context, 9)
        setCompoundDrawablesRelative(icon, null, null, null)
        setOnEditorActionListener { _, action, _ ->
            if (action != EditorInfo.IME_ACTION_SEARCH) return@setOnEditorActionListener false
            finishEditing()
            true
        }
    }
    private val clear = ImageButton(context).apply {
        setImageResource(R.drawable.ic_clear)
        scaleType = ImageView.ScaleType.CENTER
        background = context.getDrawable(R.drawable.glass_row)
        contentDescription = "清空搜索"
        visibility = INVISIBLE
        setOnClickListener {
            if (hasFocus()) field.requestFocus()
            clearQuery()
        }
    }

    init {
        isFocusableInTouchMode = true
        addView(field, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        val touchSize = Glass.dp(context, 48)
        addView(clear, LayoutParams(touchSize, touchSize, Gravity.END or Gravity.CENTER_VERTICAL))
        field.doAfterTextChanged {
            clear.visibility = if (it.isNullOrEmpty()) INVISIBLE else VISIBLE
            onTextChanged(it?.toString().orEmpty().trim())
        }
        val night = Glass.isNight(context)
        retheme(ThemePalette(context), 1f, night, night)
    }

    fun clearQuery() { field.text.clear() }

    fun finishEditing() {
        if (!field.hasFocus()) return
        requestFocus()
        SoftwareKeyboardControllerCompat(field).hide()
    }

    fun retheme(palette: ThemePalette, fraction: Float, from: Boolean, to: Boolean) {
        Widgets.retheme(this, palette, fraction, from, to)
        icon.setTint(palette.color(R.color.on_surface_muted, fraction, from, to))
        clear.setColorFilter(palette.color(R.color.accent, fraction, from, to))
        (clear.background as RippleDrawable).setColor(
            ColorStateList.valueOf(palette.color(R.color.row_ripple, fraction, from, to)))
    }
}
