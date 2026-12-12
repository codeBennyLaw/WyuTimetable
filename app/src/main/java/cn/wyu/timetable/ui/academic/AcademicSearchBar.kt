package cn.wyu.timetable.ui.academic

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.drawable.RippleDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.Rect
import android.os.Bundle
import android.view.ViewGroup
import android.text.InputType
import android.view.Gravity
import android.view.inputmethod.EditorInfo
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.SoftwareKeyboardControllerCompat
import androidx.core.widget.doAfterTextChanged
import cn.wyu.timetable.R
import cn.wyu.timetable.ui.Glass
import cn.wyu.timetable.ui.ThemePalette
import cn.wyu.timetable.ui.Widgets
import cn.wyu.timetable.ui.setAppTextSize

internal class AcademicSearchBar(context: Context, label: String, onTextChanged: (String) -> Unit,
    private val onEditingChanged: (Boolean) -> Unit = {}) :
    LinearLayout(context) {
    private var restoring = false
    private val icon = requireNotNull(context.getDrawable(R.drawable.ic_search)).mutate().apply {
        val size = Glass.dp(context, 20)
        setBounds(0, 0, size, size)
    }
    private val surface = GradientDrawable().apply { cornerRadius = Glass.dp(context, 16).toFloat() }
    private var palette = ThemePalette(context)
    private var tone = Triple(1f, Glass.isNight(context), Glass.isNight(context))
    private val field = androidx.appcompat.widget.AppCompatEditText(context).apply {
        hint = label
        isSaveEnabled = false
        inputType = InputType.TYPE_CLASS_TEXT
        setSingleLine(true)
        imeOptions = EditorInfo.IME_ACTION_SEARCH or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
        Widgets.styleField(this)
        background = null
        isFocusable = true
        isFocusableInTouchMode = true
        contentDescription = label
        setAppTextSize(14f)
        minimumHeight = Glass.dp(context, 46)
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
            field.requestFocus()
            clearQuery()
        }
    }

    private val result = TextView(context).apply {
        setAppTextSize(12f)
        visibility = GONE
        accessibilityLiveRegion = ACCESSIBILITY_LIVE_REGION_POLITE
        setPadding(Glass.dp(context, 4), Glass.dp(context, 6), Glass.dp(context, 4), 0)
    }
    private var resultAction: (() -> Unit)? = null

    private val revealInput = Runnable {
        field.requestRectangleOnScreen(Rect(0, 0, field.width, field.height), false)
    }

    init {
        orientation = VERTICAL
        descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
        setPadding(0, Glass.dp(context, 4), 0, Glass.dp(context, 6))
        field.setOnFocusChangeListener { _, focused ->
            updateOutline()
            onEditingChanged(focused)
            removeCallbacks(revealInput)
            if (focused) post(revealInput)
        }
        val input = FrameLayout(context).apply {
            background = surface
            addView(field, FrameLayout.LayoutParams(-1, -2))
            addView(clear, FrameLayout.LayoutParams(Glass.dp(context, 48), Glass.dp(context, 48),
                Gravity.END or Gravity.CENTER_VERTICAL))
        }
        addView(input, LayoutParams(-1, -2))
        addView(result, LayoutParams(-1, -2))
        field.doAfterTextChanged {
            clear.visibility = if (it.isNullOrEmpty()) INVISIBLE else VISIBLE
            if (!restoring) onTextChanged(it?.toString().orEmpty().trim())
        }
        val night = Glass.isNight(context)
        retheme(ThemePalette(context), 1f, night, night)
    }

    fun showResult(text: String, action: (() -> Unit)? = null) {
        resultAction = action
        if (result.text != text) result.text = text
        result.visibility = if (text.isEmpty()) GONE else VISIBLE
        result.setOnClickListener(if (action == null) null else OnClickListener { if (isAttachedToWindow) action() })
        result.isClickable = action != null
        val (fraction, from, to) = tone
        result.setTextColor(palette.color(if (action == null) R.color.on_surface_muted else R.color.accent, fraction, from, to))
    }

    fun saveState(): Bundle = Bundle().apply {
        putString("text", field.text?.toString().orEmpty())
        putInt("start", field.selectionStart)
        putInt("end", field.selectionEnd)
        putBoolean("editing", field.hasFocus())
    }

    fun restoreState(state: Bundle) {
        restoring = true
        try {
            val text = state.getString("text").orEmpty()
            field.setText(text)
            field.setSelection(state.getInt("start", text.length).coerceIn(0, text.length),
                state.getInt("end", text.length).coerceIn(0, text.length))
        } finally { restoring = false }
    }

    fun startEditing() {
        field.requestFocus()
        SoftwareKeyboardControllerCompat(field).show()
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(revealInput)
        super.onDetachedFromWindow()
    }

    fun clearQuery() { field.setText("") }

    fun finishEditing() {
        if (!field.hasFocus()) return
        field.clearFocus()
        SoftwareKeyboardControllerCompat(field).hide()
    }

    fun retheme(palette: ThemePalette, fraction: Float, from: Boolean, to: Boolean) {
        field.background = null
        this.palette = palette
        tone = Triple(fraction, from, to)
        field.setTextColor(palette.color(R.color.on_surface, fraction, from, to))
        field.setHintTextColor(palette.color(R.color.on_surface_muted, fraction, from, to))
        surface.setColor(palette.color(R.color.field_fill, fraction, from, to))
        updateOutline()
        result.setTextColor(palette.color(if (resultAction == null) R.color.on_surface_muted else R.color.accent, fraction, from, to))
        icon.setTint(palette.color(R.color.on_surface_muted, fraction, from, to))
        clear.setColorFilter(palette.color(R.color.accent, fraction, from, to))
        (clear.background as RippleDrawable).setColor(
            ColorStateList.valueOf(palette.color(R.color.row_ripple, fraction, from, to)))
    }
    private fun updateOutline() {
        val (fraction, from, to) = tone
        surface.setStroke(Glass.dp(context, 1), palette.color(
            if (field.hasFocus()) R.color.field_focus_outline else R.color.field_outline, fraction, from, to))
    }

}
