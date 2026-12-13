package cn.wyu.timetable.ui.academic

import android.content.Context
import android.graphics.Rect
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.ViewGroup
import android.view.autofill.AutofillValue
import android.view.inputmethod.EditorInfo
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import androidx.appcompat.widget.AppCompatEditText
import androidx.core.view.SoftwareKeyboardControllerCompat
import androidx.core.widget.doAfterTextChanged
import cn.wyu.timetable.R
import cn.wyu.timetable.ui.Glass
import cn.wyu.timetable.ui.GlassFieldFrame
import cn.wyu.timetable.ui.GlassMaterial
import cn.wyu.timetable.ui.AnchoredTouch
import com.qmdeve.liquidglass.widget.LiquidGlassView
import cn.wyu.timetable.ui.ThemePalette
import cn.wyu.timetable.ui.Widgets
import cn.wyu.timetable.ui.setAppTextSize

internal class AcademicSearchBar(context: Context, source: ViewGroup, label: String, onTextChanged: (String) -> Unit,
    private val onEditingChanged: (Boolean) -> Unit = {}) :
    LinearLayout(context) {
    private var restoring = false
    private val icon = requireNotNull(context.getDrawable(R.drawable.ic_search)).mutate()
    private val searchControl = Glass.dockButton(context).apply {
        contentDescription = "开始检索"
        addView(ImageView(context).apply {
            setImageDrawable(icon)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            val inset = Glass.dp(context, 14)
            setPadding(inset, inset, inset, inset)
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        }, FrameLayout.LayoutParams(-1, -1))
        setOnClickListener { startEditing() }
        AnchoredTouch.install(this, cornerDp = 24, pull = GlassMaterial.AnchoredPull(this,
            maxDragDp = 4f, maxStretch = .025f, pressSwell = .04f))
    }
    private var palette = ThemePalette(context)
    private var tone = Triple(1f, Glass.isNight(context), Glass.isNight(context))
    private val field = object : AppCompatEditText(context) {
        // 显式请求也不提供检索词，或接受服务传入的文本。
        override fun getAutofillType() = AUTOFILL_TYPE_NONE
        override fun getAutofillValue(): AutofillValue? = null
        override fun autofill(value: AutofillValue) = Unit
    }.apply {
        hint = label
        isSaveEnabled = false
        importantForAutofill = IMPORTANT_FOR_AUTOFILL_NO
        inputType = InputType.TYPE_CLASS_TEXT
        setSingleLine(true)
        imeOptions = EditorInfo.IME_ACTION_SEARCH or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
        Widgets.styleField(this)
        isFocusable = true
        isFocusableInTouchMode = true
        contentDescription = label
        setAppTextSize(14f)
        minimumHeight = Glass.dp(context, 48)
        setPaddingRelative(Glass.dp(context, 18), Glass.dp(context, 8),
            Glass.dp(context, 48), Glass.dp(context, 8))
        setOnEditorActionListener { _, action, _ ->
            if (action != EditorInfo.IME_ACTION_SEARCH) return@setOnEditorActionListener false
            finishEditing()
            true
        }
    }
    private val glassField = GlassFieldFrame(field, source)
    private val clear = ImageButton(context).apply {
        setImageResource(R.drawable.ic_clear)
        scaleType = ImageView.ScaleType.CENTER
        background = null
        contentDescription = "清空搜索"
        visibility = INVISIBLE
        setOnClickListener {
            field.requestFocus()
            clearQuery()
        }
    }

    private val result = DataValueText(context).apply {
        setAppTextSize(12f)
        visibility = GONE
        accessibilityLiveRegion = ACCESSIBILITY_LIVE_REGION_POLITE
        setPaddingRelative(Glass.dp(context, 18), Glass.dp(context, 4), Glass.dp(context, 4), 0)
    }
    private var resultAction: (() -> Unit)? = null

    private val revealInput = Runnable {
        field.requestRectangleOnScreen(Rect(0, 0, field.width, field.height), false)
    }
    private val showKeyboard = Runnable {
        if (field.hasFocus() && isAttachedToWindow) SoftwareKeyboardControllerCompat(field).show()
    }

    init {
        orientation = VERTICAL
        clipChildren = false
        clipToPadding = false
        descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
        // 检索作为考试列表的一项绘制，两侧留出玻璃拖拽和回弹的空间。
        val gutter = Glass.dp(context, 18)
        setPaddingRelative(gutter, Glass.dp(context, 12), gutter, Glass.dp(context, 2))
        field.setOnFocusChangeListener { _, focused ->
            onEditingChanged(focused)
            removeCallbacks(revealInput)
            if (focused) post(revealInput) else removeCallbacks(showKeyboard)
        }
        val input = FrameLayout(context).apply {
            clipChildren = false
            clipToPadding = false
            addView(glassField, FrameLayout.LayoutParams(-1, -2))
            addView(clear, FrameLayout.LayoutParams(Glass.dp(context, 48), Glass.dp(context, 48),
                Gravity.END or Gravity.CENTER_VERTICAL))
        }
        Glass.bind(searchControl, source)
        AnchoredTouch.installGlow(clear, 24)
        addView(LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            clipChildren = false
            clipToPadding = false
            addView(input, LayoutParams(0, -2, 1f).apply { marginEnd = Glass.dp(context, 14) })
            addView(searchControl, LayoutParams(Glass.dp(context, 48), Glass.dp(context, 48)))
        }, LayoutParams(-1, -2))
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
        result.visibility = if (text.isEmpty()) GONE else VISIBLE
        if (result.text != text) result.show(text, result.text.takeIf { isShown && it.isNotEmpty() },
            numbersOnly = true, duration = 220L)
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
        removeCallbacks(showKeyboard)
        post(showKeyboard)
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(revealInput)
        removeCallbacks(showKeyboard)
        result.finish()
        super.onDetachedFromWindow()
    }

    fun clearQuery() { field.setText("") }

    fun finishEditing() {
        removeCallbacks(showKeyboard)
        if (!field.hasFocus()) return
        field.clearFocus()
        SoftwareKeyboardControllerCompat(field).hide()
    }

    fun retheme(palette: ThemePalette, fraction: Float, from: Boolean, to: Boolean) {
        this.palette = palette
        tone = Triple(fraction, from, to)
        glassField.retheme(palette, fraction, from, to)
        val night = (if (from) 1f - fraction else 0f) + (if (to) fraction else 0f)
        val backdrop = palette.color(R.color.app_bg, fraction, from, to)
        val accent = palette.color(R.color.accent, fraction, from, to)
        result.setTextColor(palette.color(if (resultAction == null) R.color.on_surface_muted else R.color.accent, fraction, from, to))
        (searchControl as? LiquidGlassView)?.let {
            GlassMaterial.rethemeBorderlessControl(it, backdrop, night, tintAlpha = .27f - .11f * night)
        } ?: run {
            searchControl.background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = Glass.dp(context, 24).toFloat()
                setColor(ThemePalette.blend(backdrop, accent, .12f))
            }
        }
        icon.setTint(accent)
        clear.setColorFilter(accent)
    }
}
