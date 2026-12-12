package cn.wyu.timetable.ui.academic

import android.content.Context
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
import cn.wyu.timetable.ui.GlassMaterial
import cn.wyu.timetable.ui.AnchoredTouch
import androidx.core.graphics.ColorUtils
import com.qmdeve.liquidglass.widget.LiquidGlassView
import cn.wyu.timetable.ui.ThemePalette
import cn.wyu.timetable.ui.Widgets
import cn.wyu.timetable.ui.setAppTextSize

internal class AcademicSearchBar(context: Context, source: ViewGroup, label: String, onTextChanged: (String) -> Unit,
    private val onEditingChanged: (Boolean) -> Unit = {}) :
    LinearLayout(context) {
    private var restoring = false
    private val icon = requireNotNull(context.getDrawable(R.drawable.ic_search)).mutate().apply {
        val size = Glass.dp(context, 20)
        setBounds(0, 0, size, size)
    }
    private val material = Glass.surface(context, 24)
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
    private val focusRing = GradientDrawable().apply { cornerRadius = Glass.dp(context, 24).toFloat() }
    private var focusAmount = 0f
    private var focusMotion: android.animation.ValueAnimator? = null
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
        setPaddingRelative(Glass.dp(context, 18), Glass.dp(context, 8),
            Glass.dp(context, 48), Glass.dp(context, 8))
        setOnEditorActionListener { _, action, _ ->
            if (action != EditorInfo.IME_ACTION_SEARCH) return@setOnEditorActionListener false
            finishEditing()
            true
        }
    }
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
        minimumHeight = Glass.dp(context, 22)
        accessibilityLiveRegion = ACCESSIBILITY_LIVE_REGION_POLITE
        setPaddingRelative(Glass.dp(context, 60), Glass.dp(context, 6), Glass.dp(context, 4), 0)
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
        setPadding(0, Glass.dp(context, 4), 0, Glass.dp(context, 6))
        field.setOnFocusChangeListener { _, focused ->
            animateFocus(focused)
            onEditingChanged(focused)
            removeCallbacks(revealInput)
            if (focused) post(revealInput) else removeCallbacks(showKeyboard)
        }
        val input = FrameLayout(context).apply {
            foreground = focusRing
            addView(material, FrameLayout.LayoutParams(-1, -1))
            addView(field, FrameLayout.LayoutParams(-1, -2))
            addView(clear, FrameLayout.LayoutParams(Glass.dp(context, 48), Glass.dp(context, 48),
                Gravity.END or Gravity.CENTER_VERTICAL))
        }
        (material as? LiquidGlassView)?.apply {
            GlassMaterial.applyInteractive(this, GlassMaterial.Tier.ACCENT, context, 24)
            setTouchEffectEnabled(false)
            setDraggableEnabled(false)
            setElasticEnabled(false)
        }
        Glass.bind(material, source)
        Glass.bind(searchControl, source)
        AnchoredTouch.installGlow(clear, 24)
        addView(LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            clipChildren = false
            clipToPadding = false
            addView(searchControl, LayoutParams(Glass.dp(context, 48), Glass.dp(context, 48)))
            addView(input, LayoutParams(0, -2, 1f).apply { marginStart = Glass.dp(context, 8) })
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
        focusMotion?.cancel()
        focusMotion = null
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
        field.background = null
        this.palette = palette
        tone = Triple(fraction, from, to)
        field.setTextColor(palette.color(R.color.on_surface, fraction, from, to))
        field.setHintTextColor(palette.color(R.color.on_surface_muted, fraction, from, to))
        (material as? LiquidGlassView)?.let {
            GlassMaterial.rethemeDockButton(it, palette.color(R.color.app_bg, fraction, from, to), fraction, from, to)
        }
        updateOutline()
        result.setTextColor(palette.color(if (resultAction == null) R.color.on_surface_muted else R.color.accent, fraction, from, to))
        (searchControl as? LiquidGlassView)?.let {
            GlassMaterial.rethemeDockButton(it, palette.color(R.color.app_bg, fraction, from, to), fraction, from, to)
        }
        icon.setTint(palette.color(R.color.accent, fraction, from, to))
        val accent = palette.color(R.color.accent, fraction, from, to)
        field.highlightColor = ColorUtils.setAlphaComponent(accent, 66)
        if (android.os.Build.VERSION.SDK_INT >= 29) field.textCursorDrawable?.mutate()?.setTint(accent)
        clear.setColorFilter(palette.color(R.color.accent, fraction, from, to))

    }
    private fun animateFocus(focused: Boolean) {
        focusMotion?.cancel()
        val target = if (focused) 1f else 0f
        if (!isAttachedToWindow || !isLaidOut || !android.animation.ValueAnimator.areAnimatorsEnabled()) {
            focusAmount = target
            updateOutline()
            return
        }
        focusMotion = android.animation.ValueAnimator.ofFloat(focusAmount, target).apply {
            duration = 180L
            interpolator = android.view.animation.DecelerateInterpolator()
            addUpdateListener { focusAmount = it.animatedValue as Float; updateOutline() }
            start()
        }
    }

    private fun updateOutline() {
        val (fraction, from, to) = tone
        val color = palette.color(R.color.field_focus_outline, fraction, from, to)
        focusRing.setStroke(Glass.dp(context, 1), ColorUtils.setAlphaComponent(color,
            (android.graphics.Color.alpha(color) * focusAmount).toInt()))
    }
}
